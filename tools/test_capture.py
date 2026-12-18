"""Offline tests for what capture.py writes into the repository."""

import contextlib
import hashlib
import io
import json
import os
import shutil
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import capture  # noqa: E402


def sha(b):
    return hashlib.sha256(b).hexdigest()


class SaveDiffTest(unittest.TestCase):
    """A save diff says where a file changed and what it hashes to, never which bytes it holds."""

    def test_an_unchanged_file_has_no_ranges(self):
        d = capture.save_diff(b"abcdef", b"abcdef")
        self.assertEqual(0, d["changed_bytes"])
        self.assertEqual([], d["ranges"])

    def test_separate_changes_are_separate_ranges_and_neighbours_merge(self):
        d = capture.save_diff(b"aaaaaaaaaa", b"aXXaaaaYaa")
        self.assertEqual([[1, 2], [7, 1]], d["ranges"])
        self.assertEqual(3, d["changed_bytes"])

    def test_a_shorter_file_changes_from_where_the_new_file_ends(self):
        d = capture.save_diff(b"abcd", b"ab")
        self.assertEqual([[2, 2]], d["ranges"])
        self.assertEqual(4, d["seed_size"])
        self.assertEqual(2, d["size"])
        self.assertEqual(2, d["changed_bytes"])

    def test_a_longer_file_changes_from_where_the_seed_ends(self):
        d = capture.save_diff(b"abc", b"abcde")
        self.assertEqual([[3, 2]], d["ranges"])
        self.assertEqual(3, d["seed_size"])
        self.assertEqual(5, d["size"])

    def test_a_file_that_starts_empty_changes_from_offset_zero(self):
        d = capture.save_diff(b"", b"ab")
        self.assertEqual([[0, 2]], d["ranges"])
        self.assertEqual(0, d["seed_size"])
        self.assertEqual(2, d["size"])
        self.assertEqual(2, d["changed_bytes"])

    def test_the_diff_carries_hashes_and_no_bytes(self):
        d = capture.save_diff(b"secret-seed", b"secret-save")
        self.assertEqual(sha(b"secret-seed"), d["seed_sha256"])
        self.assertEqual(sha(b"secret-save"), d["sha256"])
        self.assertEqual({"seed_size", "size", "changed_bytes", "ranges", "seed_sha256", "sha256"}, set(d))


class SaveChangesTest(unittest.TestCase):
    """Every file either folder holds is accounted for, including ones that vanish or appear empty."""

    def folders(self, seed, run):
        root = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, root)
        for name, files in (("seed", seed), ("run", run)):
            os.makedirs(os.path.join(root, name))
            for n, data in files.items():
                with open(os.path.join(root, name, n), "wb") as f:
                    f.write(data)
        return os.path.join(root, "seed"), os.path.join(root, "run")

    def test_an_untouched_file_is_left_out(self):
        self.assertEqual({}, capture.save_changes(*self.folders({"A.BIN": b"x"}, {"A.BIN": b"x"})))

    def test_a_changed_file_is_diffed(self):
        changes = capture.save_changes(*self.folders({"A.BIN": b"x"}, {"A.BIN": b"y"}))
        self.assertEqual(1, changes["A.BIN"]["changed_bytes"])
        self.assertTrue(changes["A.BIN"]["seed_exists"] and changes["A.BIN"]["exists"])

    def test_a_deleted_file_is_recorded(self):
        changes = capture.save_changes(*self.folders({"A.BIN": b"x"}, {}))
        self.assertFalse(changes["A.BIN"]["exists"])

    def test_a_new_empty_file_is_recorded(self):
        changes = capture.save_changes(*self.folders({}, {"NEW.BIN": b""}))
        self.assertFalse(changes["NEW.BIN"]["seed_exists"])
        self.assertTrue(changes["NEW.BIN"]["exists"])

    def test_a_new_non_empty_file_records_its_bytes_range(self):
        changes = capture.save_changes(*self.folders({}, {"NEW.BIN": b"hi"}))
        entry = changes["NEW.BIN"]
        self.assertFalse(entry["seed_exists"])
        self.assertTrue(entry["exists"])
        self.assertEqual([[0, 2]], entry["ranges"])
        self.assertEqual(0, entry["seed_size"])
        self.assertEqual(2, entry["size"])

    def test_changed_files_are_listed_in_name_order(self):
        names = [f"{c}.BIN" for c in "HGFEDCBA"]
        changes = capture.save_changes(*self.folders({}, {n: b"x" for n in names}))
        self.assertEqual(sorted(names), list(changes))


class DifferencesTest(unittest.TestCase):
    """--check says SAME only when nothing it recorded differs."""

    def manifest(self):
        frame, palette = bytes(64000), bytes(768)
        return {"source": "reference", "game": {"EYE.RES": "g"}, "ended_at_cycle": 9, "layout": capture.LAYOUT,
                "fixtures": [capture.fixture_entry("title", 5, "r", frame, palette)]}

    def test_identical_runs_have_no_differences(self):
        self.assertEqual([], capture.differences(self.manifest(), self.manifest(), {}, {}))

    def test_each_recorded_fact_is_compared(self):
        for change in (lambda m: m.update(source="degraded"),
                       lambda m: m.update(game={"EYE.RES": "h"}),
                       lambda m: m.update(ended_at_cycle=10),
                       lambda m: m.update(layout="linear"),
                       lambda m: m["fixtures"][0].update(name="titel"),
                       lambda m: m["fixtures"][0].update(cycle=6),
                       lambda m: m["fixtures"][0]["frame"].update(sha256="0"),
                       lambda m: m["fixtures"][0]["palette"].update(sha256="0"),
                       lambda m: m["fixtures"].append(m["fixtures"][0])):
            new = self.manifest()
            change(new)
            self.assertNotEqual([], capture.differences(self.manifest(), new, {}, {}))

    def test_fixture_count_difference_is_reported(self):
        new = self.manifest()
        new["fixtures"].append(new["fixtures"][0])
        self.assertEqual(["1 screens then 2"], capture.differences(self.manifest(), new, {}, {}))

    def test_the_same_capture_kept_in_another_run_folder_is_the_same(self):
        new = self.manifest()
        new["fixtures"] = [capture.fixture_entry("title", 5, "run-066/fixtures", bytes(64000), bytes(768))]
        self.assertEqual([], capture.differences(self.manifest(), new, {}, {}))

    def test_different_saves_differ(self):
        self.assertEqual(
            ["saves [] then ['A.BIN'], or their contents, differ"],
            capture.differences(self.manifest(), self.manifest(), {}, {"A.BIN": {}}),
        )

    def test_changed_save_contents_differ(self):
        self.assertEqual(
            ["saves ['A.BIN'] then ['A.BIN'], or their contents, differ"],
            capture.differences(
                self.manifest(), self.manifest(),
                {"A.BIN": {"changed_bytes": 1}}, {"A.BIN": {"changed_bytes": 2}},
            ),
        )


class Mode13hTest(unittest.TestCase):
    def test_mode_13h_needs_an_integer_mode_value_equal_to_0x13(self):
        self.assertTrue(capture.mode_13h({"video_mode": 0x13}))
        self.assertTrue(capture.mode_13h({"mode": 0x03, "VIDEO_MODE": 0x13}))
        self.assertFalse(capture.mode_13h({"video_mode": 0x03}))
        self.assertFalse(capture.mode_13h({"video_mode": "13"}))
        self.assertFalse(capture.mode_13h({"other": 0x13}))
        self.assertFalse(capture.mode_13h({}))


class ScheduleTest(unittest.TestCase):
    def test_the_session_schedule_is_ordered_and_runs_its_takes_save_and_exit(self):
        class Client:
            def __init__(self):
                self.calls = []

            def key(self, name):
                self.calls.append(("key", name))

            def mouse_move(self, x, y):
                self.calls.append(("move", x, y))

            def button(self, pressed):
                self.calls.append(("button", pressed))

        client = Client()
        takes = []
        saved = []
        current = None

        def take(name):
            takes.append((current, name))

        def save():
            saved.append(current)

        actions = capture.schedule(client, take, save)
        cycles = [at for at, _ in actions]
        self.assertEqual(sorted(cycles), cycles)
        self.assertEqual(42, len(actions))
        self.assertEqual((30_000_000, 357_000_000), (cycles[0], cycles[-1]))
        for at, act in actions:
            current = at
            act()
        self.assertEqual([
            (60_000_000, "title"),
            (100_000_000, "restore-menu"),
            (215_000_000, "quick-start-loaded"),
            (235_000_000, "one-step"),
        ], takes)
        self.assertEqual([330_000_000], saved)
        self.assertEqual(("key", "Escape"), client.calls[0])
        self.assertEqual(18, sum(1 for call in client.calls if call[0] == "button"))


class DegradedTest(unittest.TestCase):
    def test_degraded_writes_an_empty_manifest_and_save_diff(self):
        with tempfile.TemporaryDirectory() as d:
            old = capture.FIXTURES
            capture.FIXTURES = d
            try:
                capture.degraded()
            finally:
                capture.FIXTURES = old
            self.assertEqual({"source": "degraded", "fixtures": []},
                             capture.read_json(os.path.join(d, "fixture-manifest.json")))
            self.assertEqual({}, capture.read_json(os.path.join(d, "save-diff.json")))
            self.assertEqual(b"", capture.read_bytes(os.path.join(d, "CHECKSUMS")))


class WriteCompareTest(unittest.TestCase):
    def test_write_round_trips_and_compare_reports_a_changed_manifest(self):
        with tempfile.TemporaryDirectory() as d:
            old = capture.FIXTURES
            capture.FIXTURES = d
            try:
                manifest = {
                    "source": "reference",
                    "fixtures": [capture.fixture_entry("a", 1, "r", bytes(64000), bytes(768))],
                }
                saves = {"A.BIN": {"changed_bytes": 0}}
                capture.write(manifest, saves)
                self.assertEqual(manifest, capture.read_json(os.path.join(d, "fixture-manifest.json")))
                self.assertEqual(saves, capture.read_json(os.path.join(d, "save-diff.json")))
                self.assertEqual(2, len(capture.read_bytes(os.path.join(d, "CHECKSUMS")).splitlines()))

                out = io.StringIO()
                with contextlib.redirect_stdout(out):
                    capture.compare(manifest, saves)
                self.assertIn("VERDICT SAME", out.getvalue())

                changed = {
                    "source": "reference",
                    "fixtures": [dict(manifest["fixtures"][0], cycle=999)],
                }
                out = io.StringIO()
                with contextlib.redirect_stdout(out):
                    with self.assertRaises(SystemExit) as raised:
                        capture.compare(changed, saves)
                self.assertEqual(1, raised.exception.code)
                self.assertIn("VERDICT DIFFERENT", out.getvalue())
            finally:
                capture.FIXTURES = old


class WriteMissingDirectoryTest(unittest.TestCase):
    def test_write_creates_the_fixtures_directory(self):
        with tempfile.TemporaryDirectory() as d:
            old = capture.FIXTURES
            target = os.path.join(d, "nested", "fixtures")
            capture.FIXTURES = target
            try:
                with contextlib.redirect_stdout(io.StringIO()):
                    capture.write({"source": "degraded", "fixtures": []}, {})
            finally:
                capture.FIXTURES = old
            self.assertTrue(os.path.isfile(os.path.join(target, "fixture-manifest.json")))
            self.assertTrue(os.path.isfile(os.path.join(target, "save-diff.json")))
            self.assertTrue(os.path.isfile(os.path.join(target, "CHECKSUMS")))


class LiveFailureTest(unittest.TestCase):
    def test_live_refuses_a_screen_not_in_mode_13h(self):
        with tempfile.TemporaryDirectory() as d:
            work = os.path.join(d, "work")
            game = os.path.join(d, "game")
            run_dir = os.path.join(work, "run-001")
            os.makedirs(work)
            os.makedirs(game)
            with open(os.path.join(work, "current.json"), "w") as f:
                json.dump({"run": run_dir, "pid": 1, "port": 8370}, f)

            # The first schedule action is Escape, then the title capture this stops on.
            class Client:
                def __init__(self):
                    self.keys = []

                def key(self, name):
                    self.keys.append(name)

                def video_state(self):
                    return {"videoMode": 12}

            class Run:
                def __init__(self, client):
                    self.at = type("At", (), {"load": 0x17E})()

                def arm(self):
                    pass

                def run_to(self, at):
                    pass

                def run_to_site(self, segment, offset):
                    return {"Cycles": 60_000_000}

            client = Client()
            with mock.patch.object(capture.s, "current_client", return_value=client), \
                    mock.patch.object(capture.s, "default_work", return_value=work), \
                    mock.patch.object(capture.s, "default_game", return_value=game), \
                    mock.patch.object(capture.eob3, "Run", Run):
                with self.assertRaisesRegex(SystemExit, "title: not mode 13h"):
                    capture.live(check=False)
            self.assertEqual(["Escape"], client.keys)


class LiveSuccessTest(unittest.TestCase):
    def test_live_writes_fixtures_manifest_and_save_diff(self):
        with tempfile.TemporaryDirectory() as d:
            work = os.path.join(d, "work")
            game = os.path.join(d, "game")
            run_dir = os.path.join(work, "run-001")
            out = os.path.join(d, "fixtures")
            seed_saves = os.path.join(game, "SAVEGAME")
            run_saves = os.path.join(run_dir, "cdrive", "SAVEGAME")
            for path in (work, game, seed_saves, run_saves):
                os.makedirs(path)
            with open(os.path.join(seed_saves, "ITEMS.TMP"), "wb") as f:
                f.write(b"seed")
            with open(os.path.join(run_saves, "ITEMS.TMP"), "wb") as f:
                f.write(b"runs")
            with open(os.path.join(game, "EYE.RES"), "wb") as f:
                f.write(b"EYE")
            with open(os.path.join(work, "current.json"), "w") as f:
                json.dump({"run": run_dir, "pid": 1, "port": 8370}, f)
            dll = os.path.join(d, "Spice86", "bin", "Debug", "net10.0", "Spice86.dll")
            os.makedirs(os.path.dirname(dll))
            with open(dll, "wb") as f:
                f.write(b"dll")
            with open(os.path.join(run_dir, "command.json"), "w") as f:
                json.dump(["dotnet", dll], f)

            class Client:
                def __init__(self):
                    self.resumed = 0

                def video_state(self):
                    return {"videoMode": 19}

                def resume(self):
                    self.resumed += 1

            class Run:
                def __init__(self, client):
                    self.at = type("At", (), {"load": 0x17E})()

                def arm(self):
                    pass

                def run_to(self, at):
                    pass

                def run_to_site(self, segment, offset):
                    return {"Cycles": 123_456}

                def resume_until_stop(self, seconds=None):
                    return {"Cycles": 999_999}

            def fake_schedule(c, take, saved):
                return [(0, lambda: take("title")), (1, saved)]

            def patched(client, output):
                stack = contextlib.ExitStack()
                for patch in (
                    mock.patch.object(capture.s, "current_client", return_value=client),
                    mock.patch.object(capture.s, "default_work", return_value=work),
                    mock.patch.object(capture.s, "default_game", return_value=game),
                    mock.patch.object(capture.eob3, "Run", Run),
                    mock.patch.object(capture.eob3, "framebuffer", return_value=b"\x01" * 64000),
                    mock.patch.object(capture.eob3, "dac", return_value=bytes(768)),
                    mock.patch.object(capture, "schedule", side_effect=fake_schedule),
                    contextlib.redirect_stdout(output),
                ):
                    stack.enter_context(patch)
                return stack

            client = Client()
            old = capture.FIXTURES
            capture.FIXTURES = out
            try:
                with patched(client, io.StringIO()):
                    capture.live(check=False)
            finally:
                capture.FIXTURES = old

            manifest = capture.read_json(os.path.join(out, "fixture-manifest.json"))
            self.assertEqual("reference", manifest["source"])
            self.assertEqual("planar-page", manifest["layout"])
            self.assertEqual("run-001", manifest["run"])
            self.assertEqual(999_999, manifest["ended_at_cycle"])
            self.assertEqual("017E", manifest["load_segment"])
            self.assertEqual(sha(b"EYE"), manifest["game"]["EYE.RES"])
            fixture = manifest["fixtures"][0]
            self.assertEqual("title", fixture["name"])
            self.assertEqual(123_456, fixture["cycle"])
            self.assertEqual((320, 200, 1), (fixture["frame"]["width"], fixture["frame"]["height"], fixture["frame"]["frames"]))
            self.assertEqual(256, fixture["palette"]["colours"])
            self.assertTrue(os.path.isfile(os.path.join(run_dir, "fixtures", "title.idx")))
            self.assertTrue(os.path.isfile(os.path.join(run_dir, "fixtures", "title.rgb")))
            self.assertEqual(1, client.resumed)
            saves = capture.read_json(os.path.join(out, "save-diff.json"))
            self.assertEqual([[0, 4]], saves["ITEMS.TMP"]["ranges"])
            self.assertTrue(saves["ITEMS.TMP"]["seed_exists"])
            self.assertTrue(saves["ITEMS.TMP"]["exists"])

            checked = io.StringIO()
            capture.FIXTURES = out
            try:
                with patched(client, checked):
                    capture.live(check=True)
            finally:
                capture.FIXTURES = old
            self.assertIn("VERDICT SAME", checked.getvalue())

            manifest_path = os.path.join(out, "fixture-manifest.json")
            with open(manifest_path) as f:
                changed = json.load(f)
            changed["ended_at_cycle"] += 1
            with open(manifest_path, "w") as f:
                json.dump(changed, f)
            differing = io.StringIO()
            capture.FIXTURES = out
            try:
                with patched(client, differing):
                    with self.assertRaises(SystemExit) as raised:
                        capture.live(check=True)
            finally:
                capture.FIXTURES = old
            self.assertEqual(1, raised.exception.code)
            self.assertIn("VERDICT DIFFERENT", differing.getvalue())
            self.assertIn("DIFFERENT ended_at_cycle", differing.getvalue())


class ReadHelpersTest(unittest.TestCase):
    def test_read_json_and_bytes_helpers(self):
        with tempfile.TemporaryDirectory() as d:
            j = os.path.join(d, "x.json")
            b = os.path.join(d, "x.bin")
            with open(j, "w") as f:
                f.write('{"a": 1}')
            with open(b, "wb") as f:
                f.write(b"\x00\x01")
            self.assertEqual({"a": 1}, capture.read_json(j))
            self.assertEqual(b"\x00\x01", capture.read_bytes(b))


class WithoutPathsTest(unittest.TestCase):
    def test_paths_are_stripped_without_mutating_the_entry(self):
        entry = {
            "name": "x", "cycle": 5,
            "frame": {"path": "r/x.idx", "sha256": "a"},
            "palette": {"path": "r/x.rgb", "sha256": "b"},
        }
        stripped = capture.without_paths(entry)
        self.assertNotIn("path", stripped["frame"])
        self.assertNotIn("path", stripped["palette"])
        self.assertEqual("a", stripped["frame"]["sha256"])
        self.assertEqual("b", stripped["palette"]["sha256"])
        self.assertEqual("r/x.idx", entry["frame"]["path"])
        self.assertEqual("r/x.rgb", entry["palette"]["path"])
        self.assertEqual(5, stripped["cycle"])
        self.assertEqual("x", stripped["name"])


class ManifestTest(unittest.TestCase):
    def test_an_entry_names_the_work_area_files_with_their_hashes_and_sizes(self):
        frame, palette = bytes(64000), bytes(range(64)) * 12
        e = capture.fixture_entry("title", 60_000_000, "run-058/fixtures", frame, palette)
        self.assertEqual("title", e["name"])
        self.assertEqual(60_000_000, e["cycle"])
        self.assertEqual("run-058/fixtures/title.idx", e["frame"]["path"])
        self.assertEqual("run-058/fixtures/title.rgb", e["palette"]["path"])
        self.assertEqual(sha(frame), e["frame"]["sha256"])
        self.assertEqual((320, 200, 1), (e["frame"]["width"], e["frame"]["height"], e["frame"]["frames"]))
        self.assertEqual(256, e["palette"]["colours"])

    def test_a_screen_of_the_wrong_size_is_refused(self):
        with self.assertRaises(ValueError):
            capture.fixture_entry("title", 0, "r", bytes(63999), bytes(768))
        with self.assertRaises(ValueError):
            capture.fixture_entry("title", 0, "r", bytes(64000), bytes(767))

    def test_checksums_of_no_entries_is_empty(self):
        self.assertEqual("", capture.checksums([]))

    def test_a_palette_past_six_bits_is_refused(self):
        with self.assertRaises(ValueError):
            capture.fixture_entry("title", 0, "r", bytes(64000), bytes([64]) * 768)

    def test_a_palette_with_a_negative_value_is_refused(self):
        with self.assertRaises(ValueError):
            capture.fixture_entry("title", 0, "r", bytes(64000), [-1] + [0] * 767)

    def test_a_palette_with_non_integer_values_is_refused(self):
        with self.assertRaises(ValueError):
            capture.fixture_entry("title", 0, "r", bytes(64000), [None] + [0] * 767)
        with self.assertRaises(ValueError):
            capture.fixture_entry("title", 0, "r", bytes(64000), [1.5] + [0] * 767)

    def test_checksums_list_every_file_the_manifest_names(self):
        a = capture.fixture_entry("a", 1, "r", bytes(64000), bytes(768))
        b = capture.fixture_entry("b", 2, "r", b"\1" * 64000, bytes(768))
        lines = capture.checksums([a, b]).splitlines()
        self.assertEqual(4, len(lines))
        self.assertIn(f"{sha(bytes(64000))}  r/a.idx", lines)
        self.assertEqual(sorted(lines, key=lambda l: l.split("  ")[1]), lines)


class EmptyCaptureDiffTest(unittest.TestCase):
    def test_two_empty_diffs_have_no_ranges_and_empty_hash(self):
        d = capture.save_diff(b"", b"")
        self.assertEqual([], d["ranges"])
        self.assertEqual(0, d["changed_bytes"])
        self.assertEqual(sha(b""), d["sha256"])


class EmptySaveChangesTest(unittest.TestCase):
    def test_two_empty_save_folders_have_no_changes(self):
        root = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, root)
        seed, run = os.path.join(root, "seed"), os.path.join(root, "run")
        os.makedirs(seed)
        os.makedirs(run)
        self.assertEqual({}, capture.save_changes(seed, run))


class Mode13StringTest(unittest.TestCase):
    def test_mode_13h_ignores_keys_without_mode(self):
        self.assertFalse(capture.mode_13h({"Other": 19}))

    def test_mode_13h_matches_any_integer_mode_key(self):
        self.assertTrue(capture.mode_13h({"firstMode": 3, "secondMode": 19}))
        self.assertFalse(capture.mode_13h({"firstMode": 3, "secondMode": 4}))

    def test_mode_13h_ignores_string_values(self):
        self.assertFalse(capture.mode_13h({"videoMode": "0x13"}))
        self.assertTrue(capture.mode_13h({"videoMode": 19}))


if __name__ == "__main__":
    unittest.main()
