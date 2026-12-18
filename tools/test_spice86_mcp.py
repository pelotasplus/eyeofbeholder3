"""Offline tests for the Spice86 harness: no emulator is started."""

import contextlib
import io
import json
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import unittest
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import spice86_mcp as s  # noqa: E402


class EnvelopeTest(unittest.TestCase):
    def test_tool_call_is_a_jsonrpc_tools_call(self):
        self.assertEqual(
            s.envelope("read_memory", {"segment": 0xA000, "offset": 0, "length": 16}),
            {"jsonrpc": "2.0", "id": 1, "method": "tools/call",
             "params": {"name": "read_memory",
                        "arguments": {"segment": 0xA000, "offset": 0, "length": 16}}},
        )

    def test_explicit_empty_arguments_are_sent_as_an_empty_object(self):
        self.assertEqual({}, s.envelope("pause_emulator", {})["params"]["arguments"])

    def test_no_arguments_is_an_empty_object(self):
        self.assertEqual(s.envelope("pause_emulator")["params"]["arguments"], {})

    def test_an_unconditional_breakpoint_still_sends_a_null_condition(self):
        self.assertEqual(s.breakpoint_args(0x9A1B),
                         {"address": 0x9A1B, "type": "CPU_EXECUTION_ADDRESS", "condition": None})

    def test_a_breakpoint_can_carry_another_kind_and_a_condition(self):
        self.assertEqual(
            s.breakpoint_args(0x1234, kind="CPU_CYCLES", condition="AX == 1"),
            {"address": 0x1234, "type": "CPU_CYCLES", "condition": "AX == 1"},
        )


class DefaultPathsTest(unittest.TestCase):
    def test_environment_overrides_work_and_game_dirs(self):
        with mock.patch.dict(os.environ, {"EOB3_WORK": "/work/x", "EOB3_GAME": "/game/x"}):
            self.assertEqual("/work/x", s.default_work())
            self.assertEqual("/game/x", s.default_game())
        with mock.patch.dict(os.environ, {}, clear=True):
            self.assertEqual(os.path.join(s.REPO, "..", "eob3-work"), s.default_work())
            self.assertEqual(os.path.join(s.REPO, "..", "EOB3"), s.default_game())


class ResponseTest(unittest.TestCase):
    def test_event_stream_answer_is_read_from_its_data_line(self):
        raw = b'event: message\ndata: {"jsonrpc":"2.0","id":1,"result":{"structuredContent":{"CS":4096}}}\n\n'
        self.assertEqual(s.parse_response("read_cpu_state", raw)["CS"], 4096)

    def test_the_last_event_stream_data_line_wins(self):
        raw = (b'event: message\ndata: {"jsonrpc":"2.0","id":1,"result":{"structuredContent":{"CS":1}}}\n'
               b'data: {"jsonrpc":"2.0","id":1,"result":{"structuredContent":{"CS":4096}}}\n\n')
        self.assertEqual(4096, s.parse_response("read_cpu_state", raw)["CS"])

    def test_plain_json_answer(self):
        raw = b'{"jsonrpc":"2.0","id":1,"result":{"structuredContent":{"Id":"7"}}}'
        out = s.parse_response("add_breakpoint", raw)
        self.assertEqual(out["Id"], "7")
        self.assertEqual([], out["_content"])

    def test_structured_content_keeps_the_content_list_beside_it(self):
        raw = (b'{"jsonrpc":"2.0","id":1,"result":{"structuredContent":{"CS":4096},'
               b'"content":[{"type":"text","text":"ok"}]}}')
        out = s.parse_response("read_cpu_state", raw)
        self.assertEqual(4096, out["CS"])
        self.assertEqual([{"type": "text", "text": "ok"}], out["_content"])

    def test_result_without_structured_content_returns_its_content_list(self):
        raw = b'{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"ok"}]}}'
        out = s.parse_response("state", raw)
        self.assertEqual({"_content": [{"type": "text", "text": "ok"}]}, out)

    def test_a_missing_result_is_an_empty_response(self):
        raw = b'{"jsonrpc":"2.0","id":1}'
        self.assertEqual({"_content": []}, s.parse_response("ping", raw))

    def test_rpc_error_raises(self):
        raw = b'{"jsonrpc":"2.0","id":1,"error":{"code":-32602,"message":"bad args"}}'
        with self.assertRaisesRegex(s.McpError, "bad args"):
            s.parse_response("read_memory", raw)

    def test_tool_error_raises(self):
        raw = b'{"jsonrpc":"2.0","id":1,"result":{"isError":true,"content":[{"type":"text","text":"paused?"}]}}'
        with self.assertRaisesRegex(s.McpError, "paused"):
            s.parse_response("step", raw)

    def test_tool_error_joins_all_content_texts(self):
        raw = (b'{"jsonrpc":"2.0","id":1,"result":{"isError":true,"content":['
               b'{"type":"text","text":"first"},{"type":"text","text":"second"}]}}')
        with self.assertRaisesRegex(s.McpError, "first second"):
            s.parse_response("step", raw)


class Recording(s.Client):
    def __init__(self, response=None):
        super().__init__(0)
        self.calls = []
        self.response = {} if response is None else response

    def call(self, tool, args=None, timeout=None):
        self.calls.append((tool, args))
        return self.response


class ClientTest(unittest.TestCase):
    def test_call_wraps_network_errors(self):
        client = s.Client(1234, timeout=0.1)
        with mock.patch.object(s.urllib.request, "urlopen", side_effect=OSError("refused")) as urlopen:
            with self.assertRaisesRegex(s.McpError, "no answer on port 1234"):
                client.call("mcp_about")
        self.assertEqual(0.1, urlopen.call_args.kwargs["timeout"])

    def test_call_wraps_errors_while_reading_the_response(self):
        class Broken:
            def __enter__(self):
                return self

            def __exit__(self, *a):
                return False

            def read(self):
                raise OSError("reset")

        client = s.Client(1234)
        with mock.patch.object(s.urllib.request, "urlopen", return_value=Broken()):
            with self.assertRaisesRegex(s.McpError, "mcp_about: no answer on port 1234"):
                client.call("mcp_about")

    def test_call_posts_jsonrpc_and_returns_the_parsed_result(self):
        class Reply:
            def __enter__(self):
                return self

            def __exit__(self, *a):
                return False

            def read(self):
                return b'{"jsonrpc":"2.0","id":1,"result":{"structuredContent":{"CS":4096}}}'

        client = s.Client(1234, timeout=5)
        with mock.patch.object(s.urllib.request, "urlopen", return_value=Reply()) as urlopen:
            out = client.call("read_cpu_state")
        self.assertEqual(4096, out["CS"])
        self.assertEqual([], out["_content"])
        request = urlopen.call_args.args[0]
        self.assertEqual("http://127.0.0.1:1234/mcp", request.full_url)
        self.assertEqual("POST", request.get_method())
        self.assertEqual("application/json", request.headers["Content-type"])
        self.assertEqual("application/json, text/event-stream", request.headers["Accept"])
        self.assertEqual(s.envelope("read_cpu_state"), json.loads(request.data))
        self.assertEqual(5, urlopen.call_args.kwargs["timeout"])

    def test_call_honours_an_explicit_timeout(self):
        class Reply:
            def __enter__(self):
                return self

            def __exit__(self, *a):
                return False

            def read(self):
                return b'{"jsonrpc":"2.0","id":1,"result":{}}'

        client = s.Client(1234, timeout=60)
        with mock.patch.object(s.urllib.request, "urlopen", return_value=Reply()) as urlopen:
            client.call("ping", timeout=2)
        self.assertEqual(2, urlopen.call_args.kwargs["timeout"])

    def test_read_of_an_empty_answer_faults_instead_of_looping(self):
        class Empty(Recording):
            def call(self, tool, args=None, timeout=None):
                self.calls.append((tool, args))
                return {"Data": ""}

        client = Empty()
        with self.assertRaisesRegex(s.McpError, "returned no bytes at a000:0000$"):
            client.read(0xA000, 0, 4)
        self.assertEqual(1, len(client.calls))

    def test_read_advances_by_the_bytes_actually_returned(self):
        calls = []

        class Short(s.Client):
            def call(self, tool, args=None, timeout=None):
                calls.append(dict(args))
                n = min(3, args["length"])
                return {"Data": "01" * n}

        self.assertEqual(b"\x01" * 5, Short(0).read(0xA000, 0x10, 5))
        self.assertEqual(
            [{"segment": 0xA000, "offset": 0x10, "length": 5},
             {"segment": 0xA000, "offset": 0x13, "length": 2}],
            calls,
        )

    def test_read_trims_bytes_beyond_the_requested_length(self):
        class Long(s.Client):
            def __init__(self):
                super().__init__(0)
                self.calls = []

            def call(self, tool, args=None, timeout=None):
                self.calls.append(dict(args))
                return {"Data": "01" * 10}

        client = Long()
        self.assertEqual(b"\x01" * 5, client.read(0xA000, 0, 5))
        self.assertEqual([{"segment": 0xA000, "offset": 0, "length": 5}], client.calls)

    def test_read_of_zero_bytes_makes_no_calls(self):
        client = Recording()
        self.assertEqual(b"", client.read(0xA000, 0, 0))
        self.assertEqual([], client.calls)

    def test_alive_is_false_on_mcp_error_and_true_on_reply(self):
        class Down(s.Client):
            def __init__(self):
                super().__init__(0)
                self.calls = 0

            def call(self, tool, args=None, timeout=None):
                self.calls += 1
                raise s.McpError("down")

        down = Down()
        self.assertFalse(down.alive())
        self.assertEqual(1, down.calls)
        client = Recording()
        self.assertTrue(client.alive())
        self.assertEqual([("mcp_about", None)], client.calls)

    def test_key_sends_press_then_release(self):
        client = Recording()
        client.key("Escape")
        self.assertEqual([
            ("send_keyboard_key", {"key": "Escape", "isPressed": True}),
            ("send_keyboard_key", {"key": "Escape", "isPressed": False}),
        ], client.calls)

    def test_simple_client_wrappers_call_their_tools(self):
        client = Recording()
        client.about()
        client.cpu()
        client.video_state()
        client.stack(4)
        client.pause()
        client.resume()
        client.step()
        client.shot()
        client.bp_clear()
        self.assertEqual([
            ("mcp_about", None),
            ("read_cpu_state", None),
            ("read_video_state_detailed", None),
            ("read_stack", {"count": 4}),
            ("pause_emulator", None),
            ("resume_emulator", None),
            ("step", None),
            ("screenshot", None),
            ("clear_breakpoints", None),
        ], client.calls)

    def test_io_and_disassembly_wrappers_unwrap_results(self):
        client = Recording({"Value": 0x42, "Instructions": [{"op": 1}]})
        self.assertEqual(0x42, client.io_read(0x3C8))
        client.io_write(0x3C8, 7)
        self.assertEqual([{"op": 1}], client.dis(0x100, 0x20, count=4))
        self.assertEqual([
            ("read_io_port", {"port": 0x3C8}),
            ("write_io_port", {"port": 0x3C8, "value": 7}),
            ("read_disassembly", {"segment": 0x100, "offset": 0x20, "instructionCount": 4}),
        ], client.calls)

    def test_mouse_move_and_button_wrap_coordinates_and_state(self):
        client = Recording()
        client.mouse_move(160, 100)
        client.mouse_move(64, 40, width=320, height=200)
        client.button(True)
        client.button(False, "Right")
        self.assertEqual([
            ("send_mouse_move", {"x": 0.5, "y": 0.5}),
            ("send_mouse_move", {"x": 0.2, "y": 0.2}),
            ("send_mouse_button", {"button": "Left", "isPressed": True}),
            ("send_mouse_button", {"button": "Right", "isPressed": False}),
        ], client.calls)

    def test_write_sends_hex_bytes_and_breakpoints_use_id(self):
        client = Recording({"Id": 7})
        client.write(0xA000, 0x10, b"\x01\xAB")
        bp = client.bp_add(0x1234, kind="CPU_CYCLES", condition="AX == 1")
        client.bp_remove(bp)
        self.assertEqual([
            ("write_memory", {"segment": 0xA000, "offset": 0x10, "data": "01ab"}),
            ("add_breakpoint", {"address": 0x1234, "type": "CPU_CYCLES", "condition": "AX == 1"}),
            ("remove_breakpoint", {"id": 7}),
        ], client.calls)


class PortTest(unittest.TestCase):
    def test_free_port_skips_a_bound_port(self):
        port = s.free_port(45000)
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as held:
            held.bind(("127.0.0.1", port))
            held.listen()
            second = s.free_port(45000)
        self.assertTrue(45000 <= port < 45100, port)
        self.assertGreater(second, port)
        self.assertLess(second, 45100)

    def test_free_port_raises_when_no_port_is_available(self):
        class Occupied:
            attempts = []

            def __init__(self, *a, **k):
                pass

            def __enter__(self):
                return self

            def __exit__(self, *a):
                return False

            def bind(self, addr):
                Occupied.attempts.append(addr)
                raise OSError("busy")

        Occupied.attempts = []
        with mock.patch.object(s.socket, "socket", Occupied):
            with self.assertRaisesRegex(RuntimeError, "no free port in 45000\\.\\.45099"):
                s.free_port(45000)
        self.assertEqual(100, len(Occupied.attempts))


class BuildChoiceTest(unittest.TestCase):
    """An old build ignores options it does not know, so the newest build must win."""

    def setUp(self):
        env = mock.patch.dict(os.environ, {"SPICE86_DLL": ""})
        env.start()
        self.addCleanup(env.stop)
        self.root = tempfile.mkdtemp()
        self.dlls = {}
        for flavour in ("Release", "Debug"):
            d = os.path.join(self.root, "src", "Spice86", "bin", flavour, "net10.0")
            os.makedirs(d)
            self.dlls[flavour] = os.path.join(d, "Spice86.dll")
            open(self.dlls[flavour], "w").close()

    def tearDown(self):
        shutil.rmtree(self.root)

    def age(self, flavour, seconds):
        t = 1_700_000_000 - seconds
        os.utime(self.dlls[flavour], (t, t))

    def test_a_newer_debug_build_beats_an_older_release(self):
        self.age("Release", 1000)
        self.age("Debug", 0)
        self.assertEqual(os.path.realpath(self.dlls["Debug"]), s.spice86_dll(self.root))

    def test_the_environment_override_wins_over_builds(self):
        with mock.patch.dict(os.environ, {"SPICE86_DLL": "/custom/Spice86.dll"}):
            self.assertEqual("/custom/Spice86.dll", s.spice86_dll(self.root))

    def test_a_missing_build_fails_loudly(self):
        empty = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, empty)
        with self.assertRaisesRegex(RuntimeError, "not built") as raised:
            s.spice86_dll(empty)
        self.assertIn(empty, str(raised.exception))

    def test_a_missing_release_build_uses_debug(self):
        shutil.rmtree(os.path.dirname(os.path.dirname(self.dlls["Release"])))
        self.assertEqual(os.path.realpath(self.dlls["Debug"]), s.spice86_dll(self.root))

    def test_a_missing_debug_build_uses_release(self):
        shutil.rmtree(os.path.dirname(os.path.dirname(self.dlls["Debug"])))
        self.assertEqual(os.path.realpath(self.dlls["Release"]), s.spice86_dll(self.root))

    def test_a_newer_release_build_beats_an_older_debug(self):
        self.age("Release", 0)
        self.age("Debug", 1000)
        self.assertEqual(os.path.realpath(self.dlls["Release"]), s.spice86_dll(self.root))


class ScratchTest(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp()
        self.game = os.path.join(self.root, "EOB3")
        self.work = os.path.join(self.root, "eob3-work")
        os.makedirs(os.path.join(self.game, "SAVEGAME"))
        os.makedirs(self.work)
        with open(os.path.join(self.game, "EYE.RES"), "wb") as f:
            f.write(b"AESOP/16 V1.00\0")
        with open(os.path.join(self.game, "SAVEGAME", "ITEMS.TMP"), "wb") as f:
            f.write(b"seed")

    def tearDown(self):
        shutil.rmtree(self.root)

    def test_the_game_folder_is_refused(self):
        with self.assertRaises(s.NotScratch):
            s.assert_scratch(self.game, work=self.work, game=self.game)

    def test_a_folder_inside_the_game_is_refused(self):
        with self.assertRaises(s.NotScratch):
            s.assert_scratch(os.path.join(self.game, "SAVEGAME"), work=self.work, game=self.game)

    def test_a_link_in_the_work_area_to_the_game_is_refused(self):
        link = os.path.join(self.work, "sneaky")
        os.symlink(self.game, link)
        with self.assertRaises(s.NotScratch):
            s.assert_scratch(link, work=self.work, game=self.game)

    def test_a_file_inside_the_work_area_is_accepted(self):
        path = os.path.join(self.work, "notes.txt")
        open(path, "w").close()
        self.assertEqual(os.path.realpath(path), s.assert_scratch(path, work=self.work, game=self.game))

    def test_a_missing_file_inside_the_work_area_is_accepted(self):
        path = os.path.join(self.work, "not-created.txt")
        self.assertEqual(os.path.realpath(path), s.assert_scratch(path, work=self.work, game=self.game))

    def test_a_link_to_a_folder_outside_the_work_area_is_refused(self):
        outside = os.path.join(self.root, "outside")
        os.makedirs(outside)
        link = os.path.join(self.work, "escape")
        os.symlink(outside, link)
        with self.assertRaises(s.NotScratch):
            s.assert_scratch(link, work=self.work, game=self.game)

    def test_a_missing_work_area_is_refused(self):
        missing = os.path.join(self.root, "missing-work")
        with self.assertRaises(s.NotScratch):
            s.assert_scratch(os.path.join(missing, "x"), work=missing, game=self.game)

    def test_a_folder_outside_the_work_area_is_refused(self):
        with self.assertRaises(s.NotScratch):
            s.assert_scratch(self.root, work=self.work, game=self.game)

    def test_the_work_root_itself_is_not_a_run_folder(self):
        with self.assertRaises(s.NotScratch):
            s.assert_scratch(self.work, work=self.work, game=self.game)

    def test_a_sibling_with_a_shared_name_prefix_is_outside_the_work_area(self):
        inside = os.path.join(self.work + "2", "x")
        os.makedirs(inside)
        with self.assertRaises(s.NotScratch):
            s.assert_scratch(inside, work=self.work, game=self.game)

    def test_a_symlink_inside_the_work_area_resolves_to_its_target(self):
        target = os.path.join(self.work, "target")
        os.makedirs(target)
        link = os.path.join(self.work, "link")
        os.symlink(target, link)
        self.assertEqual(os.path.realpath(target), s.assert_scratch(link, work=self.work, game=self.game))

    def test_a_run_folder_is_accepted(self):
        run = os.path.join(self.work, "run-001", "cdrive")
        os.makedirs(run)
        self.assertEqual(s.assert_scratch(run, work=self.work, game=self.game), os.path.realpath(run))

    def test_a_work_area_inside_the_game_is_refused_before_anything_is_made(self):
        work = os.path.join(self.game, "work")
        with self.assertRaises(s.NotScratch):
            s.stage_run(work=work, game=self.game)
        self.assertFalse(os.path.exists(work))

    def test_the_game_spelt_in_another_case_is_still_the_game(self):
        other_case = os.path.join(self.root, "eob3")
        if not os.path.exists(other_case):
            self.skipTest("this file system tells cases apart")
        with self.assertRaises(s.NotScratch):
            s.stage_run(work=os.path.join(other_case, "work"), game=self.game)
        self.assertFalse(os.path.exists(os.path.join(self.game, "work")))

    def test_the_command_cannot_point_the_emulator_elsewhere(self):
        for extra in (["--CDrive", self.game], ["-c", self.game], ["--CDrive=" + self.game],
                      ["-r", self.game], ["--RecordedDataDirectory", self.game], ["-e", "x.exe"],
                      ["--McpHttpPort", "9999"], ["--McpHttpPort=9999"], ["--GdbPort", "9999"],
                      ["-g", "9999"], ["--HttpApiPort=9999"], ["--http-api-port=9999"]):
            with self.assertRaises(s.NotScratch, msg=extra):
                s.spice86_command(self.work, 8370, extra)

    def test_staging_refuses_a_work_area_linked_into_the_game(self):
        link = os.path.join(self.root, "work-link")
        os.symlink(self.game, link)
        with self.assertRaisesRegex(s.NotScratch, "in the game's own folder"):
            s.stage_run(work=link, game=self.game)
        self.assertFalse(os.path.exists(os.path.join(self.game, "run-001")))

    def test_the_command_also_refuses_short_and_equals_fixed_options(self):
        for extra in (
            ["--Exe", "x.exe"],
            ["--Exe=x.exe"],
            ["-e=x.exe"],
            ["-c=" + self.game],
            ["-r=" + self.game],
            ["--RecordedDataDirectory=" + self.game],
            ["-g=9999"],
            ["--GdbPort=9999"],
        ):
            with self.assertRaises(s.NotScratch, msg=extra):
                s.spice86_command(self.work, 8370, extra)

    def test_staging_without_a_game_fails_loudly(self):
        empty = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, empty)
        with self.assertRaisesRegex(s.NotScratch, "no game at"):
            s.stage_run(work=self.work, game=empty)

    def test_a_file_named_like_a_run_still_reserves_its_number(self):
        open(os.path.join(self.work, "run-007"), "w").close()
        run = s.stage_run(work=self.work, game=self.game)
        self.assertEqual("run-008", os.path.basename(run))

    def test_staging_ignores_non_numeric_run_entries(self):
        for name in ("run-abc", "run-", "run-001x", "notes"):
            open(os.path.join(self.work, name), "w").close()
        run = s.stage_run(work=self.work, game=self.game)
        self.assertEqual("run-001", os.path.basename(run))

    def test_staging_copies_nested_game_files(self):
        nested = os.path.join(self.game, "DATA", "extra.bin")
        os.makedirs(os.path.dirname(nested))
        with open(nested, "wb") as f:
            f.write(b"extra")
        run = s.stage_run(work=self.work, game=self.game)
        with open(os.path.join(run, "cdrive", "DATA", "extra.bin"), "rb") as f:
            self.assertEqual(b"extra", f.read())

    def test_staging_copies_the_game_into_numbered_runs(self):
        first = s.stage_run(work=self.work, game=self.game)
        second = s.stage_run(work=self.work, game=self.game)
        self.assertEqual(os.path.basename(first), "run-001")
        self.assertEqual(os.path.basename(second), "run-002")
        self.assertTrue(os.path.isfile(os.path.join(first, "cdrive", "EYE.RES")))
        self.assertTrue(os.path.isdir(os.path.join(first, "dumps")))

    def test_command_defaults_can_be_overridden_by_extra_arguments(self):
        command = s.spice86_command(self.work, 8370, ["--Debug", "--ExeArgs", "foo"])
        self.assertEqual(1, command.count("--Debug"))
        self.assertEqual(1, command.count("--ExeArgs"))
        self.assertEqual("foo", command[command.index("--ExeArgs") + 1])
        self.assertNotIn("eye start", command)
        self.assertIn("--ReproducibleRun", command)
        self.assertEqual(os.path.join(self.work, "cdrive"), command[command.index("--CDrive") + 1])

    def test_command_includes_default_exe_args_and_flags(self):
        command = s.spice86_command(self.work, 8370, [])
        self.assertEqual("eye start", command[command.index("--ExeArgs") + 1])
        self.assertIn("--Debug", command)
        for flag, value in (
            ("--ReproducibleRun", "3000000"),
            ("--HeadlessMode", "Minimal"),
            ("--AudioEngine", "Dummy"),
        ):
            self.assertEqual(value, command[command.index(flag) + 1], flag)

    def test_command_defaults_are_not_repeated_when_supplied(self):
        command = s.spice86_command(
            self.work, 8370,
            ["--ReproducibleRun", "100", "--HeadlessMode", "Full", "--AudioEngine", "SDL"],
        )
        for flag, value in (("--ReproducibleRun", "100"), ("--HeadlessMode", "Full"), ("--AudioEngine", "SDL")):
            self.assertEqual(1, command.count(flag), flag)
            self.assertEqual(value, command[command.index(flag) + 1], flag)

    def test_command_defaults_are_not_repeated_with_equals_syntax(self):
        command = s.spice86_command(
            self.work, 8370,
            ["--ExeArgs=foo", "--ReproducibleRun=100", "--HeadlessMode=Full", "--AudioEngine=SDL", "--Debug=false"],
        )
        self.assertEqual(1, command.count("--ExeArgs=foo"))
        self.assertNotIn("eye start", command)
        self.assertNotIn("--ExeArgs", command)
        self.assertIn("--ReproducibleRun=100", command)
        self.assertNotIn("--ReproducibleRun", command)
        self.assertNotIn("3000000", command)
        self.assertNotIn("--HeadlessMode", command)
        self.assertNotIn("Minimal", command)
        self.assertNotIn("--AudioEngine", command)
        self.assertNotIn("Dummy", command)
        self.assertNotIn("--Debug", command)
        self.assertIn("--Debug=false", command)

    def test_command_defaults_are_not_repeated_with_short_syntax(self):
        command = s.spice86_command(self.work, 8370, ["-a", "foo", "-h", "Full"])
        self.assertEqual(1, command.count("-a"))
        self.assertNotIn("--ExeArgs", command)
        self.assertNotIn("eye start", command)
        self.assertEqual(1, command.count("-h"))
        self.assertNotIn("--HeadlessMode", command)
        self.assertNotIn("Minimal", command)
        self.assertIn("--ExeArgs", s.spice86_command(self.work, 8370, []))

    def test_command_defaults_are_not_repeated_with_short_equals_syntax(self):
        command = s.spice86_command(self.work, 8370, ["-a=foo", "-h=Full"])
        self.assertNotIn("--ExeArgs", command)
        self.assertNotIn("eye start", command)
        self.assertNotIn("--HeadlessMode", command)
        self.assertNotIn("Minimal", command)
        self.assertIn("-a=foo", command)
        self.assertIn("-h=Full", command)

    def test_a_dotdot_path_outside_the_work_area_is_refused(self):
        with self.assertRaises(s.NotScratch):
            s.assert_scratch(os.path.join(self.work, "..", "escape"), work=self.work, game=self.game)

    def test_staging_creates_a_missing_work_area(self):
        work = os.path.join(self.root, "new-work")
        run = s.stage_run(work=work, game=self.game)
        self.assertTrue(os.path.isdir(run))
        self.assertTrue(os.path.isfile(os.path.join(run, "cdrive", "EYE.RES")))

    def test_staging_copies_the_seed_saves(self):
        run = s.stage_run(work=self.work, game=self.game)
        with open(os.path.join(run, "cdrive", "SAVEGAME", "ITEMS.TMP"), "rb") as f:
            self.assertEqual(b"seed", f.read())

    def test_writes_to_a_run_never_reach_the_seed_saves(self):
        run = s.stage_run(work=self.work, game=self.game)
        with open(os.path.join(run, "cdrive", "SAVEGAME", "ITEMS.TMP"), "wb") as f:
            f.write(b"played")
        with open(os.path.join(self.game, "SAVEGAME", "ITEMS.TMP"), "rb") as f:
            self.assertEqual(f.read(), b"seed")

    def test_status_and_stop_without_a_run_report_no_run(self):
        env = dict(os.environ, EOB3_WORK=self.work)
        script = os.path.join(HERE, "run-eob3.sh")
        for command in ("status", "stop"):
            out = subprocess.run([script, command], env=env, capture_output=True, text=True, check=True).stdout
            self.assertEqual("no run", out.strip(), command)

    def test_pid_alive_reports_a_current_process_and_a_reaped_child(self):
        self.assertTrue(s._pid_alive(os.getpid()))
        finished = subprocess.Popen([sys.executable, "-c", "pass"])
        finished.wait()
        self.assertFalse(s._pid_alive(finished.pid))
        with mock.patch.object(s.os, "kill", side_effect=ProcessLookupError):
            self.assertFalse(s._pid_alive(123))
        with mock.patch.object(s.os, "kill", side_effect=PermissionError):
            self.assertTrue(s._pid_alive(123))

    def test_status_reports_a_live_run_and_its_csip(self):
        with open(os.path.join(self.work, "current.json"), "w") as f:
            json.dump({"run": "run-001", "pid": 99999, "port": 8370}, f)
        client = mock.Mock()
        client.alive.return_value = True
        client.cpu.return_value = {"CS": 0x12F1, "IP": 0x0012, "Cycles": 42}
        out = io.StringIO()
        with mock.patch.dict(os.environ, {"EOB3_WORK": self.work}), \
                mock.patch.object(s, "_pid_alive", return_value=True), \
                mock.patch.object(s, "Client", return_value=client) as client_cls, \
                contextlib.redirect_stdout(out):
            s.cmd_status([])
        self.assertEqual(
            "RUN_DIR=run-001\nMCP_PORT=8370\nPID=99999 up\nCSIP=12f1:0012 cycles=42\n",
            out.getvalue(),
        )
        self.assertEqual(1, client.alive.call_count)
        self.assertEqual(1, client.cpu.call_count)
        self.assertEqual(2, client_cls.call_count)
        for call in client_cls.call_args_list:
            self.assertEqual((8370,), call.args)

    def test_status_reports_a_gone_run_without_a_client(self):
        with open(os.path.join(self.work, "current.json"), "w") as f:
            json.dump({"run": "run-001", "pid": 99999, "port": 8370}, f)
        out = io.StringIO()
        with mock.patch.dict(os.environ, {"EOB3_WORK": self.work}), \
                mock.patch.object(s, "_pid_alive", return_value=False), \
                mock.patch.object(s, "Client", side_effect=AssertionError("no client expected")), \
                contextlib.redirect_stdout(out):
            s.cmd_status([])
        self.assertEqual("RUN_DIR=run-001\nMCP_PORT=8370\nPID=99999 gone\n", out.getvalue())

    def test_status_reports_a_live_pid_when_the_client_is_down(self):
        with open(os.path.join(self.work, "current.json"), "w") as f:
            json.dump({"run": "run-001", "pid": 99999, "port": 8370}, f)
        client = mock.Mock()
        client.alive.return_value = False
        out = io.StringIO()
        with mock.patch.dict(os.environ, {"EOB3_WORK": self.work}), \
                mock.patch.object(s, "_pid_alive", return_value=True), \
                mock.patch.object(s, "Client", return_value=client), \
                contextlib.redirect_stdout(out):
            s.cmd_status([])
        self.assertEqual("RUN_DIR=run-001\nMCP_PORT=8370\nPID=99999 up\n", out.getvalue())
        client.cpu.assert_not_called()

    def test_start_refuses_while_recorded_run_is_alive(self):
        with open(os.path.join(self.work, "current.json"), "w") as f:
            json.dump({"run": "run-001", "pid": os.getpid(), "port": 8370}, f)
        env = dict(os.environ, EOB3_WORK=self.work, EOB3_GAME=self.game)
        proc = subprocess.run(
            [os.path.join(HERE, "run-eob3.sh"), "start", "--dry-run"],
            env=env, capture_output=True, text=True,
        )
        self.assertNotEqual(0, proc.returncode)
        self.assertIn("a run is already up", proc.stderr)

    def test_start_early_exit_removes_record_when_killpg_is_denied(self):
        proc = mock.Mock(pid=99999, returncode=1)
        proc.poll.return_value = 1
        client = mock.Mock()
        client.alive.return_value = False
        env = {"EOB3_WORK": self.work, "EOB3_GAME": self.game}
        with mock.patch.dict(os.environ, env), \
                mock.patch.object(s, "spice86_dll", return_value="/builds/Spice86.dll"), \
                mock.patch.object(s, "free_port", side_effect=[8370, 10370, 12370]), \
                mock.patch.object(s.subprocess, "Popen", return_value=proc), \
                mock.patch.object(s, "Client", return_value=client), \
                mock.patch.object(s.os, "killpg", side_effect=PermissionError) as killpg, \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(SystemExit, r"emulator exited \(rc=1\)"):
                s.cmd_start([])
        killpg.assert_called_once_with(99999, s.signal.SIGTERM)
        self.assertFalse(os.path.exists(os.path.join(self.work, "current.json")))

    def test_start_reports_an_emulator_that_exits_before_mcp_comes_up(self):
        proc = mock.Mock(pid=99999, returncode=1)
        proc.poll.return_value = 1
        client = mock.Mock()
        client.alive.return_value = False
        out = io.StringIO()
        env = {"EOB3_WORK": self.work, "EOB3_GAME": self.game}
        with mock.patch.dict(os.environ, env), \
                mock.patch.object(s, "spice86_dll", return_value="/builds/Spice86.dll"), \
                mock.patch.object(s, "free_port", side_effect=[8370, 10370, 12370]), \
                mock.patch.object(s.subprocess, "Popen", return_value=proc), \
                mock.patch.object(s, "Client", return_value=client), \
                mock.patch.object(s.os, "killpg") as killpg, \
                contextlib.redirect_stdout(out):
            with self.assertRaisesRegex(SystemExit, r"emulator exited \(rc=1\)"):
                s.cmd_start([])
        self.assertIn("MCP_PORT=8370", out.getvalue())
        self.assertTrue(client.alive.called)
        killpg.assert_called_once_with(99999, s.signal.SIGTERM)
        self.assertFalse(os.path.exists(os.path.join(self.work, "current.json")))

    def test_start_timeout_removes_the_record_even_when_killpg_is_denied(self):
        proc = mock.Mock(pid=99999)
        proc.poll.return_value = None
        client = mock.Mock()
        client.alive.return_value = False
        env = {"EOB3_WORK": self.work, "EOB3_GAME": self.game}
        with mock.patch.dict(os.environ, env), \
                mock.patch.object(s, "spice86_dll", return_value="/builds/Spice86.dll"), \
                mock.patch.object(s, "free_port", side_effect=[8370, 10370, 12370]), \
                mock.patch.object(s.subprocess, "Popen", return_value=proc), \
                mock.patch.object(s, "Client", return_value=client), \
                mock.patch.object(s.os, "killpg", side_effect=PermissionError), \
                mock.patch.object(s.time, "sleep"), \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(SystemExit, "MCP never came up"):
                s.cmd_start([])
        self.assertFalse(os.path.exists(os.path.join(self.work, "current.json")))

    def test_start_timeout_cleans_up_when_the_process_group_is_gone(self):
        proc = mock.Mock(pid=99999)
        proc.poll.return_value = None
        client = mock.Mock()
        client.alive.return_value = False
        env = {"EOB3_WORK": self.work, "EOB3_GAME": self.game}
        with mock.patch.dict(os.environ, env), \
                mock.patch.object(s, "spice86_dll", return_value="/builds/Spice86.dll"), \
                mock.patch.object(s, "free_port", side_effect=[8370, 10370, 12370]), \
                mock.patch.object(s.subprocess, "Popen", return_value=proc), \
                mock.patch.object(s, "Client", return_value=client), \
                mock.patch.object(s.os, "killpg", side_effect=ProcessLookupError), \
                mock.patch.object(s.time, "sleep"), \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(SystemExit, "MCP never came up"):
                s.cmd_start([])
        self.assertFalse(os.path.exists(os.path.join(self.work, "current.json")))

    def test_start_timeout_tolerates_a_missing_current_record(self):
        proc = mock.Mock(pid=99999)
        proc.poll.return_value = None
        client = mock.Mock()
        client.alive.return_value = False
        env = {"EOB3_WORK": self.work, "EOB3_GAME": self.game}
        with mock.patch.dict(os.environ, env), \
                mock.patch.object(s, "spice86_dll", return_value="/builds/Spice86.dll"), \
                mock.patch.object(s, "free_port", side_effect=[8370, 10370, 12370]), \
                mock.patch.object(s.subprocess, "Popen", return_value=proc), \
                mock.patch.object(s, "Client", return_value=client), \
                mock.patch.object(s.os, "remove", side_effect=FileNotFoundError) as remove, \
                mock.patch.object(s.os, "killpg") as killpg, \
                mock.patch.object(s.time, "sleep"), \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(SystemExit, "MCP never came up"):
                s.cmd_start([])
        remove.assert_called_once_with(os.path.join(self.work, "current.json"))
        killpg.assert_called_once_with(99999, s.signal.SIGTERM)

    def test_start_records_the_live_run_once_mcp_answers(self):
        proc = mock.Mock(pid=99999)
        proc.poll.return_value = None
        client = mock.Mock()
        client.alive.side_effect = [False, True]
        client.cpu.return_value = {"CS": 0x12F1, "IP": 0x0012}
        out = io.StringIO()
        env = {"EOB3_WORK": self.work, "EOB3_GAME": self.game}
        with mock.patch.dict(os.environ, env), \
                mock.patch.object(s, "spice86_dll", return_value="/builds/Spice86.dll"), \
                mock.patch.object(s, "free_port", side_effect=[8370, 10370, 12370]), \
                mock.patch.object(s.subprocess, "Popen", return_value=proc), \
                mock.patch.object(s, "Client", return_value=client), \
                mock.patch.object(s.time, "sleep") as sleep, \
                contextlib.redirect_stdout(out):
            s.cmd_start([])
        self.assertEqual(1, sleep.call_count)
        self.assertEqual(2, client.alive.call_count)
        self.assertIn("PID=99999", out.getvalue())
        self.assertIn("CSIP=12f1:0012", out.getvalue())
        record = s._current(self.work)
        self.assertEqual(99999, record["pid"])
        self.assertEqual(8370, record["port"])
        self.assertEqual(os.path.realpath(self.work), os.path.dirname(record["run"]))

    def test_start_times_out_when_mcp_never_comes_up(self):
        proc = mock.Mock(pid=99999)
        proc.poll.return_value = None
        client = mock.Mock()
        client.alive.return_value = False
        out = io.StringIO()
        env = {"EOB3_WORK": self.work, "EOB3_GAME": self.game}
        with mock.patch.dict(os.environ, env), \
                mock.patch.object(s, "spice86_dll", return_value="/builds/Spice86.dll"), \
                mock.patch.object(s, "free_port", side_effect=[8370, 10370, 12370]), \
                mock.patch.object(s.subprocess, "Popen", return_value=proc), \
                mock.patch.object(s, "Client", return_value=client), \
                mock.patch.object(s.os, "killpg") as killpg, \
                mock.patch.object(s.time, "sleep") as sleep, \
                contextlib.redirect_stdout(out):
            with self.assertRaisesRegex(SystemExit, "MCP never came up"):
                s.cmd_start([])
        self.assertEqual(900, sleep.call_count)
        self.assertEqual(900, client.alive.call_count)
        self.assertIn("MCP_PORT=8370", out.getvalue())
        killpg.assert_called_once_with(99999, s.signal.SIGTERM)
        self.assertFalse(os.path.exists(os.path.join(self.work, "current.json")))

    def test_stop_removes_a_stale_run_record(self):
        finished = subprocess.Popen([sys.executable, "-c", "pass"])
        finished.wait()
        dead = finished.pid
        path = os.path.join(self.work, "current.json")
        with open(path, "w") as f:
            json.dump({"run": "run-001", "pid": dead, "port": 8370}, f)
        env = dict(os.environ, EOB3_WORK=self.work)
        out = subprocess.run(
            [os.path.join(HERE, "run-eob3.sh"), "stop"],
            env=env, capture_output=True, text=True, check=True,
        ).stdout
        self.assertEqual("stopped run-001", out.strip())
        self.assertFalse(os.path.exists(path))

    def test_stop_removes_the_record_when_the_process_group_is_gone(self):
        path = os.path.join(self.work, "current.json")
        with open(path, "w") as f:
            json.dump({"run": "run-001", "pid": 99999, "port": 8370}, f)
        env = dict(os.environ, EOB3_WORK=self.work)
        with mock.patch.dict(os.environ, env), mock.patch.object(s, "_pid_alive", return_value=True), \
                mock.patch.object(s.os, "killpg", side_effect=ProcessLookupError):
            s.cmd_stop([])
        self.assertFalse(os.path.exists(path))

    def test_stop_uses_sigterm_and_removes_the_record_when_the_run_stops(self):
        path = os.path.join(self.work, "current.json")
        with open(path, "w") as f:
            json.dump({"run": "run-001", "pid": 99999, "port": 8370}, f)
        out = io.StringIO()
        with mock.patch.dict(os.environ, {"EOB3_WORK": self.work}), \
                mock.patch.object(s, "_pid_alive", side_effect=[True, False]), \
                mock.patch.object(s.os, "killpg") as killpg, \
                contextlib.redirect_stdout(out):
            s.cmd_stop([])
        killpg.assert_called_once_with(99999, s.signal.SIGTERM)
        self.assertEqual("stopped run-001", out.getvalue().strip())
        self.assertFalse(os.path.exists(path))

    def test_stop_keeps_the_record_when_signalling_is_denied(self):
        path = os.path.join(self.work, "current.json")
        with open(path, "w") as f:
            json.dump({"run": "run-001", "pid": 99999, "port": 8370}, f)
        env = dict(os.environ, EOB3_WORK=self.work)
        with mock.patch.dict(os.environ, env), mock.patch.object(s, "_pid_alive", return_value=True), \
                mock.patch.object(s.os, "killpg", side_effect=PermissionError):
            with self.assertRaisesRegex(SystemExit, "could not stop pid 99999"):
                s.cmd_stop([])
        self.assertTrue(os.path.exists(path))

    def test_stop_escalates_to_sigkill_when_sigterm_does_not_end_the_run(self):
        path = os.path.join(self.work, "current.json")
        with open(path, "w") as f:
            json.dump({"run": "run-001", "pid": 99999, "port": 8370}, f)
        signals = []
        alive = True

        def killpg(pid, sig):
            nonlocal alive
            signals.append((pid, sig))
            if sig == s.signal.SIGKILL:
                alive = False

        env = {"EOB3_WORK": self.work}
        out = io.StringIO()
        with mock.patch.dict(os.environ, env), \
                mock.patch.object(s, "_pid_alive", side_effect=lambda _: alive), \
                mock.patch.object(s.os, "killpg", side_effect=killpg), \
                mock.patch.object(s.time, "sleep", lambda _: None), \
                contextlib.redirect_stdout(out):
            s.cmd_stop([])
        self.assertEqual("stopped run-001", out.getvalue().strip())
        self.assertEqual([(99999, s.signal.SIGTERM), (99999, s.signal.SIGKILL)], signals)
        self.assertFalse(os.path.exists(path))

    def test_stop_keeps_the_record_when_sigkill_is_denied(self):
        path = os.path.join(self.work, "current.json")
        with open(path, "w") as f:
            json.dump({"run": "run-001", "pid": 99999, "port": 8370}, f)

        signals = []

        def killpg(pid, sig):
            signals.append((pid, sig))
            if sig == s.signal.SIGKILL:
                raise PermissionError

        env = {"EOB3_WORK": self.work}
        with mock.patch.dict(os.environ, env), \
                mock.patch.object(s, "_pid_alive", return_value=True), \
                mock.patch.object(s.os, "killpg", side_effect=killpg), \
                mock.patch.object(s.time, "sleep", lambda _: None):
            with self.assertRaisesRegex(SystemExit, "could not stop pid 99999"):
                s.cmd_stop([])
        self.assertEqual([(99999, s.signal.SIGTERM), (99999, s.signal.SIGKILL)], signals)
        self.assertTrue(os.path.exists(path))

    def test_stop_gives_up_when_the_process_survives_sigkill(self):
        path = os.path.join(self.work, "current.json")
        with open(path, "w") as f:
            json.dump({"run": "run-001", "pid": 99999, "port": 8370}, f)
        signals = []

        def killpg(pid, sig):
            signals.append((pid, sig))

        env = {"EOB3_WORK": self.work}
        with mock.patch.dict(os.environ, env), \
                mock.patch.object(s, "_pid_alive", return_value=True), \
                mock.patch.object(s.os, "killpg", side_effect=killpg), \
                mock.patch.object(s.time, "sleep", lambda _: None):
            with self.assertRaisesRegex(SystemExit, "could not stop pid 99999"):
                s.cmd_stop([])
        self.assertEqual([(99999, s.signal.SIGTERM), (99999, s.signal.SIGKILL)], signals)
        self.assertTrue(os.path.exists(path))

    def test_stop_treats_sigkill_process_lookup_as_stopped(self):
        path = os.path.join(self.work, "current.json")
        with open(path, "w") as f:
            json.dump({"run": "run-001", "pid": 99999, "port": 8370}, f)

        signals = []

        def killpg(pid, sig):
            signals.append((pid, sig))
            if sig == s.signal.SIGKILL:
                raise ProcessLookupError

        out = io.StringIO()
        with mock.patch.dict(os.environ, {"EOB3_WORK": self.work}), \
                mock.patch.object(s, "_pid_alive", return_value=True), \
                mock.patch.object(s.os, "killpg", side_effect=killpg), \
                mock.patch.object(s.time, "sleep", lambda _: None), \
                contextlib.redirect_stdout(out):
            s.cmd_stop([])
        self.assertEqual("stopped run-001", out.getvalue().strip())
        self.assertEqual([(99999, s.signal.SIGTERM), (99999, s.signal.SIGKILL)], signals)
        self.assertFalse(os.path.exists(path))

    def test_stop_terminates_a_live_run_process(self):
        # Integration: runs the shell wrapper against a real child process.
        proc = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(60)"], start_new_session=True)
        try:
            path = os.path.join(self.work, "current.json")
            with open(path, "w") as f:
                json.dump({"run": "run-001", "pid": proc.pid, "port": 8370}, f)
            env = dict(os.environ, EOB3_WORK=self.work)
            stop = subprocess.Popen(
                [os.path.join(HERE, "run-eob3.sh"), "stop"],
                env=env, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
            )
            deadline = time.time() + 15
            while proc.poll() is None and time.time() < deadline:
                time.sleep(0.05)
            out, err = stop.communicate(timeout=15)
            self.assertEqual(0, stop.returncode, err)
            self.assertEqual("stopped run-001", out.strip())
            self.assertIsNotNone(proc.wait(timeout=5))
            self.assertFalse(os.path.exists(path))
        finally:
            if proc.poll() is None:
                proc.kill()
                proc.wait()

    def test_assert_scratch_without_a_path_exits_with_usage(self):
        with self.assertRaisesRegex(SystemExit, "usage: assert-scratch"):
            s.cmd_assert_scratch([])

    def test_assert_scratch_prints_the_accepted_real_path(self):
        path = os.path.join(self.work, "notes.txt")
        open(path, "w").close()
        out = io.StringIO()
        with mock.patch.dict(os.environ, {"EOB3_WORK": self.work, "EOB3_GAME": self.game}), \
                contextlib.redirect_stdout(out):
            s.cmd_assert_scratch([path])
        self.assertEqual(os.path.realpath(path), out.getvalue().strip())

    def test_unknown_cli_command_exits_with_usage(self):
        proc = subprocess.run(
            [sys.executable, os.path.join(HERE, "spice86_mcp.py"), "bogus"],
            capture_output=True, text=True, timeout=10,
        )
        self.assertEqual(2, proc.returncode)
        self.assertIn("call <tool>", proc.stderr)

    def test_assert_scratch_exits_with_refused_for_a_path_in_the_game(self):
        with mock.patch.dict(os.environ, {"EOB3_WORK": self.work, "EOB3_GAME": self.game}):
            with self.assertRaisesRegex(SystemExit, "refused: .* is in the game's own folder"):
                s.cmd_assert_scratch([self.game])

    def test_current_reads_the_record_and_missing_returns_none(self):
        self.assertIsNone(s._current(self.work))
        record = {"run": "run-001", "pid": 123, "port": 8370}
        with open(os.path.join(self.work, "current.json"), "w") as f:
            json.dump(record, f)
        self.assertEqual(record, s._current(self.work))

    def test_current_client_with_a_run_returns_a_client_for_its_port(self):
        with open(os.path.join(self.work, "current.json"), "w") as f:
            json.dump({"run": "run-001", "pid": 99999, "port": 8370}, f)
        with mock.patch.dict(os.environ, {"EOB3_WORK": self.work}):
            client = s.current_client()
        self.assertIsInstance(client, s.Client)
        self.assertEqual(8370, client.port)

    def test_current_client_without_a_run_raises(self):
        with self.assertRaisesRegex(s.McpError, "no run is up"):
            s.current_client(work=self.work)

    def test_call_prints_the_response_without_content_metadata(self):
        with open(os.path.join(self.work, "current.json"), "w") as f:
            json.dump({"run": "run-001", "pid": 99999, "port": 8370}, f)
        client = mock.Mock()
        client.call.return_value = {"CS": 4096, "_content": [{"type": "text", "text": "ok"}]}
        out = io.StringIO()
        with mock.patch.dict(os.environ, {"EOB3_WORK": self.work}), \
                mock.patch.object(s, "Client", return_value=client), \
                contextlib.redirect_stdout(out):
            s.cmd_call(["read_cpu_state", """{"segment":0}"""])
        self.assertEqual({"CS": 4096}, json.loads(out.getvalue()))
        client.call.assert_called_once_with("read_cpu_state", {"segment": 0})

    def test_call_refuses_missing_tool_before_checking_run(self):
        with mock.patch.dict(os.environ, {"EOB3_WORK": self.work}):
            with self.assertRaisesRegex(SystemExit, "usage: call"):
                s.cmd_call([])

    def test_call_refuses_invalid_json_and_non_object_arguments(self):
        with open(os.path.join(self.work, "current.json"), "w") as f:
            json.dump({"run": "run-001", "pid": 99999, "port": 8370}, f)
        with mock.patch.dict(os.environ, {"EOB3_WORK": self.work}):
            with self.assertRaisesRegex(SystemExit, "invalid JSON arguments"):
                s.cmd_call(["mcp_about", "{bad"])
            with self.assertRaisesRegex(SystemExit, "JSON arguments must be an object"):
                s.cmd_call(["mcp_about", "[1]"])

    def test_call_without_a_run_exits_with_an_error(self):
        env = dict(os.environ, EOB3_WORK=self.work)
        proc = subprocess.run(
            [os.path.join(HERE, "run-eob3.sh"), "call", "mcp_about"],
            env=env, capture_output=True, text=True,
        )
        self.assertNotEqual(0, proc.returncode)
        self.assertEqual("no run", proc.stderr.strip())

    def test_dry_run_start_prints_an_existing_run_and_a_port(self):
        env = dict(os.environ, EOB3_WORK=self.work, EOB3_GAME=self.game, SPICE86_DLL="/builds/Spice86.dll")
        out = subprocess.run([os.path.join(HERE, "run-eob3.sh"), "start", "--dry-run"],
                             env=env, capture_output=True, text=True, check=True).stdout
        fields = dict(line.split("=", 1) for line in out.splitlines() if "=" in line)
        self.assertTrue(os.path.isdir(fields["RUN_DIR"]))
        self.assertTrue(os.path.isfile(os.path.join(fields["RUN_DIR"], "cdrive", "EYE.RES")))
        self.assertGreater(int(fields["MCP_PORT"]), 1023)
        with open(os.path.join(fields["RUN_DIR"], "command.json")) as f:
            command = json.load(f)
        self.assertIn("--ReproducibleRun", command)
        self.assertIn("--Debug", command, "starts paused at load:0000")
        self.assertEqual("/builds/Spice86.dll", command[1], "the record names the build that runs")
        self.assertEqual(command[command.index("--CDrive") + 1],
                         os.path.realpath(os.path.join(fields["RUN_DIR"], "cdrive")))
        self.assertFalse(os.path.exists(os.path.join(self.work, "current.json")))


class WithinTest(unittest.TestCase):
    def test_a_folder_contains_itself(self):
        with tempfile.TemporaryDirectory() as d:
            self.assertTrue(s._within(d, d))


class WithinMissingFolderTest(unittest.TestCase):
    def test_a_missing_folder_contains_nothing(self):
        self.assertFalse(s._within("/definitely/missing/eob3-folder/x", "/definitely/missing/eob3-folder"))


if __name__ == "__main__":
    unittest.main()
