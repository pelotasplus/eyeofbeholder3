"""Trace what the title screen does with a hover, two keys and a click, into
fixtures/eob3/trace-title-input.json.

    tools/run-eob3.sh start && python3 -I tools/title_trace.py
"""

import hashlib
import json
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import capture  # noqa: E402
import eob3  # noqa: E402
import native_trace  # noqa: E402
import spice86_mcp as s  # noqa: E402

OUT = os.path.join(s.REPO, "fixtures", "eob3", "trace-title-input.json")
M = 1_000_000
TITLE_READY_CYCLE = 60 * M
ACTION_CYCLE_LIMIT = 200_000
CLICK_CYCLE_LIMIT = 30 * M

BIOS_KEY_NAMES = {
    0x5000: "Down",
    0x4800: "Up",
    0x4B00: "Left",
    0x4D00: "Right",
    0x1C0D: "Return",
    0x011B: "Escape",
}

DEFAULT_ACTIONS = [
    {"do": "hover", "x": 160, "y": 110},
    {"do": "hover", "x": 160, "y": 118},
    {"do": "key", "key": 0x5000},
    {"do": "key", "key": 0x4800},
    {"do": "click", "x": 160, "y": 118},
]


def _sha256(data):
    return hashlib.sha256(data).hexdigest()


def _send_action(c, action):
    kind = action["do"]
    if kind == "hover":
        c.mouse_move(action["x"], action["y"])
    elif kind == "key":
        if action["key"] not in BIOS_KEY_NAMES:
            raise ValueError(f"unknown key {action['key']!r}")
        c.key(BIOS_KEY_NAMES[action["key"]])
    elif kind == "click":
        c.button(True)
    else:
        raise ValueError(f"unknown action {kind!r}")


def trace_actions(
    c,
    run,
    names,
    actions,
    poll=0.02,
    action_limit=ACTION_CYCLE_LIMIT,
    click_limit=CLICK_CYCLE_LIMIT,
    click_step=100_000,
    verbose=False,
):
    """Assumes the emulator is paused at WAIT_SITE (without WAIT_SITE armed). Runs each action,
    records filtered calls, and hashes frame+palette for non-click actions."""
    code = run.at.load + native_trace.INTERPRETER
    call_site = code * 16 + native_trace.CALL_SITE
    return_site = code * 16 + native_trace.RETURN_SITE
    wait_seg = run.at.load + capture.WAIT_SITE[0]
    wait_off = capture.WAIT_SITE[1]
    wait_lin = wait_seg * 16 + wait_off
    table = run.at.load * 16 + native_trace.TABLE_LINEAR
    by_target = native_trace.slots(c.read(table >> 4, table & 15, 4 * native_trace.SLOTS))

    all_calls = []
    recorded_actions = []
    frames = []

    for idx, action in enumerate(actions):
        recorded_actions.append({"after_call": len(all_calls), **action})
        calls = native_trace.Calls(names)
        start_cycle = c.cpu()["Cycles"]
        is_click = action["do"] == "click"
        limit = click_limit if is_click else action_limit

        bp_call = c.bp_add(call_site)
        bp_ret = c.bp_add(return_site)
        bp_wait = None
        saw_work = False
        click_phase = 0
        try:
            _send_action(c, action)
            while True:
                st = run.resume_until_stop(seconds=120, poll=poll)
                if run.is_abend(st):
                    raise eob3.Abend(f"abend at cycle {st['Cycles']}: {run.abend_message(st)!r}")
                if is_click and not saw_work:
                    if click_phase == 0 and st["Cycles"] >= start_cycle + click_step:
                        c.button(False)
                        click_phase = 1
                    elif click_phase == 1 and st["Cycles"] >= start_cycle + 2 * click_step:
                        c.mouse_move(action["x"] + 1, action["y"])
                        click_phase = 2
                if bp_wait is not None and (st["CS"], st["IP"]) == (wait_seg, wait_off):
                    break
                if st["CS"] * 16 + st["IP"] == return_site and not calls.open:
                    continue
                kind = native_trace.record_call_stop(c, st, code, call_site, return_site, by_target, calls)
                if kind == "call" and calls.entries[-1]["name"] != "dispatch_event":
                    if not saw_work:
                        saw_work = True
                        if is_click:
                            bp_wait = c.bp_add(wait_lin)
                if not is_click and saw_work and len(calls.open) == 0:
                    break
                if (is_click or not saw_work) and st["Cycles"] >= start_cycle + limit:
                    break
        finally:
            if is_click and click_phase == 0:
                c.button(False)
            c.bp_remove(bp_call)
            c.bp_remove(bp_ret)
            if bp_wait is not None:
                c.bp_remove(bp_wait)

        all_calls.extend(native_trace.filter_noop_dispatches(calls.entries))
        if verbose:
            end_cycle = c.cpu()["Cycles"]
            filtered = native_trace.filter_noop_dispatches(calls.entries)
            print(f"action {idx} {action['do']:5} saw_work={saw_work} raw={len(calls.entries)} filtered={len(filtered)} +{end_cycle - start_cycle} cycles", flush=True)

        if not is_click:
            bp_wait = c.bp_add(wait_lin)
            try:
                while True:
                    st = run.resume_until_stop(seconds=120, poll=poll)
                    if run.is_abend(st):
                        raise eob3.Abend(f"abend at cycle {st['Cycles']}: {run.abend_message(st)!r}")
                    if (st["CS"], st["IP"]) == (wait_seg, wait_off):
                        break
            finally:
                c.bp_remove(bp_wait)
            frame = eob3.framebuffer(c)
            pal = eob3.dac(c)
            frames.append({
                "after_action": idx,
                "frame_sha256": _sha256(frame),
                "palette_sha256": _sha256(pal),
            })

    return {
        "source": "reference",
        "actions": recorded_actions,
        "calls": all_calls,
        "frames": frames,
    }


def main():
    t0 = time.monotonic()
    names = {int(k): v for k, v in capture.read_json(os.path.join(s.default_work(), "natives.json")).items()}
    c = s.current_client()
    run = eob3.Run(c)
    run.arm()
    run.run_to(native_trace.SKIP_INTRO)
    c.key("Escape")
    run.run_to(TITLE_READY_CYCLE)
    wait_seg = run.at.load + capture.WAIT_SITE[0]
    wait_off = capture.WAIT_SITE[1]
    run.run_to_site(wait_seg, wait_off)

    doc = trace_actions(c, run, names, DEFAULT_ACTIONS, verbose=True)
    with open(OUT, "w") as f:
        json.dump(doc, f, indent=2)
    elapsed = time.monotonic() - t0
    print(f"{len(doc['calls'])} calls, {len(doc['frames'])} frames in {elapsed:.1f}s -> {OUT}")


if __name__ == "__main__":
    main()
