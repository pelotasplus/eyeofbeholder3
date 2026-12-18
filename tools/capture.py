"""Capture the reference fixtures from a fresh run: screens and palettes at fixed moments, and the
save the party makes, then distil them into fixtures/eob3/.

    tools/run-eob3.sh start && python3 -I tools/capture.py            # record
    tools/run-eob3.sh start && python3 -I tools/capture.py --check    # replay the schedule, compare

The raw screens (.idx, 64000 colour indices) and palettes (.rgb, 768 six-bit values) stay in the
work area beside the run. Only hashes, sizes and save diffs come into the repository: the diffs say
where a save file changed and what it hashes to, never its bytes.
"""

import hashlib
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import eob3  # noqa: E402
import spice86_mcp as s  # noqa: E402

FIXTURES = os.path.join(s.REPO, "fixtures", "eob3")
M = 1_000_000
WIDTH, HEIGHT = 320, 200
# a frame is the page shown, its four planes interleaved into 320x200 linear indices
LAYOUT = "planar-page"


def sha256(b):
    return hashlib.sha256(b).hexdigest()


def read_json(path):
    with open(path) as f:
        return json.load(f)


def read_bytes(path):
    with open(path, "rb") as f:
        return f.read()


def save_diff(seed, now):
    """Where `now` differs from `seed`, as [offset, length] ranges, with both hashes."""
    ranges = []
    for i in range(max(len(seed), len(now))):
        differs = i >= len(seed) or i >= len(now) or seed[i] != now[i]
        if not differs:
            continue
        if ranges and ranges[-1][0] + ranges[-1][1] == i:
            ranges[-1][1] += 1
        else:
            ranges.append([i, 1])
    return {"seed_size": len(seed), "size": len(now), "changed_bytes": sum(n for _, n in ranges),
            "ranges": ranges, "seed_sha256": sha256(seed), "sha256": sha256(now)}


def save_changes(seed_dir, run_dir):
    """Every file in either folder that is not byte for byte what the seed held, by name."""
    changes = {}
    for n in sorted(set(os.listdir(seed_dir)) | set(os.listdir(run_dir))):
        seed_path, now_path = os.path.join(seed_dir, n), os.path.join(run_dir, n)
        seed = read_bytes(seed_path) if os.path.exists(seed_path) else None
        now = read_bytes(now_path) if os.path.exists(now_path) else None
        if seed != now:
            changes[n] = dict(save_diff(seed or b"", now or b""), seed_exists=seed is not None, exists=now is not None)
    return changes


def without_paths(entry):
    """A screen as captured, without the work-area folder it happens to be kept in."""
    return {k: {f: v for f, v in val.items() if f != "path"} if isinstance(val, dict) else val
            for k, val in entry.items()}


def differences(old, new, old_saves, saves):
    """What a replay recorded differently from the committed run, one line per difference."""
    found = [f"{key}: {old.get(key)!r} then {new.get(key)!r}"
             for key in ("source", "game", "layout", "ended_at_cycle") if old.get(key) != new.get(key)]
    if len(old["fixtures"]) != len(new["fixtures"]):
        found.append(f"{len(old['fixtures'])} screens then {len(new['fixtures'])}")
    for a, b in zip(old["fixtures"], new["fixtures"]):
        if without_paths(a) != without_paths(b):
            found.append(f"screen {a['name']!r} then {b['name']!r}: not the same capture")
    if old_saves != saves:
        found.append(f"saves {sorted(old_saves)} then {sorted(saves)}, or their contents, differ")
    return found


def fixture_entry(name, cycle, folder, frame, palette):
    """The manifest's record of one screen: work-area paths relative to the work area itself."""
    if len(frame) != WIDTH * HEIGHT:
        raise ValueError(f"{name}: a mode 13h screen is {WIDTH * HEIGHT} bytes, not {len(frame)}")
    if len(palette) != 768 or any(not isinstance(v, int) or v < 0 or v > 63 for v in palette):
        raise ValueError(f"{name}: a VGA palette is 768 six-bit values")
    return {"name": name, "cycle": cycle,
            "frame": {"path": f"{folder}/{name}.idx", "sha256": sha256(frame),
                      "width": WIDTH, "height": HEIGHT, "frames": 1},
            "palette": {"path": f"{folder}/{name}.rgb", "sha256": sha256(palette), "colours": 256}}


def checksums(entries):
    lines = [f"{e[k]['sha256']}  {e[k]['path']}" for e in entries for k in ("frame", "palette")]
    if not lines:
        return ""
    return "\n".join(sorted(lines, key=lambda l: l.split("  ")[1])) + "\n"


# ---------------------------------------------------------------- the live part

# The event dispatcher's return when its queue is empty, as (segment from the load, offset): a stop
# here means the game has drawn its screen and is waiting.
WAIT_SITE = (0x10D9 - 0x017E, 0x06E5)


def schedule(c, take, saved):
    """The session, in millions of cycles: boot, skip the intro, Continue the Quest, restore the
    Quick Start party, one step forward, save over slot 1 by clicking its name twice, then Exit Game
    and Yes."""
    return sorted([
        (30 * M, lambda: c.key("Escape")),
        (60 * M, lambda: take("title")),
        *eob3.click_at(c, 61 * M, 160, 122),
        (100 * M, lambda: take("restore-menu")),
        *eob3.click_at(c, 101 * M, 70, 22),
        (215 * M, lambda: take("quick-start-loaded")),
        *eob3.click_at(c, 216 * M, 146, 133),
        (235 * M, lambda: take("one-step")),
        *eob3.click_at(c, 236 * M, 303, 188),
        *eob3.click_at(c, 256 * M, 95, 73),
        *eob3.click_at(c, 276 * M, 70, 22),
        *eob3.click_at(c, 296 * M, 70, 22),
        (330 * M, saved),
        *eob3.click_at(c, 331 * M, 86, 108),
        *eob3.click_at(c, 351 * M, 90, 91),
    ], key=lambda e: e[0])


def mode_13h(state):
    found = [v for k, v in state.items() if "mode" in k.lower() and isinstance(v, int)]
    return 0x13 in found


def live(check):
    c = s.current_client()
    current = read_json(os.path.join(s.default_work(), "current.json"))
    run_dir = current["run"]
    run = eob3.Run(c)
    run.arm()
    rel = os.path.relpath(os.path.join(run_dir, "fixtures"), s.default_work())
    os.makedirs(os.path.join(run_dir, "fixtures"), exist_ok=True)
    entries, saves = [], {}

    # The pointer is in the picture, wherever the last click left it: input sent while the run is
    # paused only lands after it resumes, so it cannot be moved out of a screen already drawn.
    def take(name):
        st = run.run_to_site(run.at.load + WAIT_SITE[0], WAIT_SITE[1])
        state = c.video_state()
        if not mode_13h(state):
            raise SystemExit(f"{name}: not mode 13h: {state}")
        frame, palette = eob3.framebuffer(c), eob3.dac(c)
        for ext, data in (("idx", frame), ("rgb", palette)):
            with open(os.path.join(run_dir, "fixtures", f"{name}.{ext}"), "wb") as f:
                f.write(data)
        entries.append(fixture_entry(name, st["Cycles"], rel, frame, palette))
        print(f"{name:20} cycle {st['Cycles']:>11}  frame {entries[-1]['frame']['sha256'][:16]}", flush=True)

    def saved():
        saves.update(save_changes(os.path.join(s.default_game(), "SAVEGAME"),
                                  os.path.join(run_dir, "cdrive", "SAVEGAME")))
        print("saves changed:", ", ".join(saves) or "none", flush=True)

    for at, act in schedule(c, take, saved):
        run.run_to(at)
        act()
    # The game ends on its own after Yes; Spice86 then parks, and one more resume writes its dump.
    end = run.resume_until_stop(seconds=120)
    c.resume()
    print("game ended at cycle", end["Cycles"], flush=True)

    with open(os.path.join(run_dir, "command.json")) as f:
        dll = json.load(f)[1]
    with open(os.path.join(s.default_game(), "EYE.RES"), "rb") as f:
        game = sha256(f.read())
    manifest = {
        "source": "reference",
        "game": {"EYE.RES": game},
        "spice86": {"build": os.path.basename(os.path.dirname(os.path.dirname(dll))),
                    "built": int(os.path.getmtime(dll))},
        "run": os.path.basename(run_dir),
        "layout": LAYOUT,
        "ended_at_cycle": end["Cycles"],
        "load_segment": f"{run.at.load:04X}",
        "fixtures": entries,
    }
    if check:
        compare(manifest, saves)
    else:
        write(manifest, saves)


def write(manifest, saves):
    os.makedirs(FIXTURES, exist_ok=True)
    with open(os.path.join(FIXTURES, "fixture-manifest.json"), "w") as f:
        json.dump(manifest, f, indent=1)
        f.write("\n")
    with open(os.path.join(FIXTURES, "CHECKSUMS"), "w") as f:
        f.write(checksums(manifest["fixtures"]))
    with open(os.path.join(FIXTURES, "save-diff.json"), "w") as f:
        json.dump(saves, f, indent=1)
        f.write("\n")
    print("wrote", FIXTURES)


def compare(manifest, saves):
    found = differences(read_json(os.path.join(FIXTURES, "fixture-manifest.json")), manifest,
                        read_json(os.path.join(FIXTURES, "save-diff.json")), saves)
    for line in found:
        print("DIFFERENT", line)
    print(f"compared {len(manifest['fixtures'])} screens, {len(saves)} saves, the game's end and its setup")
    print("VERDICT", "DIFFERENT" if found else "SAME")
    if found:
        raise SystemExit(1)


def degraded():
    """No live oracle: record that, with no screens to compare against."""
    write({"source": "degraded", "fixtures": []}, {})


if __name__ == "__main__":
    if "--degraded" in sys.argv:
        degraded()
    else:
        live(check="--check" in sys.argv)
