"""Offline tests for tools/title_trace.py."""

import contextlib
import hashlib
import io
import os
import re
import struct
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import capture  # noqa: E402
import eob3  # noqa: E402
import native_trace  # noqa: E402
import title_trace  # noqa: E402


class FakeTraceEmulator:
    """Fake emulator for title_trace.trace_actions: scripts stops, tracks breakpoints and inputs."""

    def __init__(self, load, stops, slot_targets, frame_bytes=None, dac_bytes=None):
        self.load = load
        self.code = load + native_trace.INTERPRETER
        self.wait_seg = load + capture.WAIT_SITE[0]
        self.wait_off = capture.WAIT_SITE[1]
        self.state = {"CS": self.wait_seg, "IP": self.wait_off, "Cycles": 60_000_000,
                      "SS": 0x2000, "SP": 0x1000, "ES": 0x3000, "DI": 0, "AX": 0, "DX": 0}
        self.stops = list(stops)
        self.slot_targets = slot_targets  # slot -> (seg, off)
        self.breakpoints = []
        self.bp_log = []
        self.events = []  # ("move"|"key"|"button", value, at_wait, active_bps)
        self.frame_bytes = frame_bytes or bytes(320 * 200)
        self.dac_bytes = dac_bytes or bytes(768)
        self._dac_pos = 0
        self._seq_idx = 0

    def cpu(self):
        return dict(self.state)

    def _at_wait(self):
        return (self.state["CS"], self.state["IP"]) == (self.wait_seg, self.wait_off)

    def bp_add(self, address, kind="CPU_EXECUTION_ADDRESS", condition=None):
        bp = {"Id": len(self.bp_log) + 1, "address": address, "kind": kind}
        self.breakpoints.append(bp)
        self.bp_log.append(("add", address, kind))
        return bp

    def bp_remove(self, bp):
        self.breakpoints.remove(bp)
        self.bp_log.append(("remove", bp["address"], bp["kind"]))

    def resume(self):
        if not self.stops:
            raise AssertionError("ran out of scripted stops")
        nxt = self.stops.pop(0)
        self.state = dict(self.state, **nxt)

    def mouse_move(self, x, y, width=320, height=200):
        self.events.append(("move", (x, y), self._at_wait(), [b["address"] for b in self.breakpoints]))

    def button(self, pressed, button="Left"):
        self.events.append(("button", pressed, self._at_wait(), [b["address"] for b in self.breakpoints]))

    def key(self, name):
        self.events.append(("key", name, self._at_wait(), [b["address"] for b in self.breakpoints]))

    def read(self, segment, offset, length):
        table_lin = self.load * 16 + native_trace.TABLE_LINEAR
        if segment * 16 + offset == table_lin:
            buf = bytearray(length)
            for idx in range(length // 4):
                seg, off = self.slot_targets.get(idx, (0x5000, idx * 4))
                struct.pack_into("<HH", buf, idx * 4, off, seg)
            return bytes(buf)
        if segment == 0xA000:
            return self.frame_bytes[:length]
        if segment == self.state["SS"] and offset == self.state["SP"]:
            args = self.state.get("_args", [])
            return struct.pack(f"<H{len(args)}I", len(args), *args).ljust(length, b"\x00")
        if segment == self.state["ES"] and offset == self.state["DI"]:
            slot = self.state["_slot"]
            seg, off = self.slot_targets[slot]
            return struct.pack("<HH", off, seg)
        return bytes(length)

    def io_read(self, port):
        if port == 0x3C5 and self._seq_idx == 0x04:
            return 0x08  # chained mode 13h for simple framebuffer read
        if port == 0x3C9:
            b = self.dac_bytes[self._dac_pos % len(self.dac_bytes)]
            self._dac_pos += 1
            return b
        return 0

    def io_write(self, port, value):
        if port == 0x3C4:
            self._seq_idx = value
        elif port == 0x3C7:
            self._dac_pos = value * 3


class SendActionTest(unittest.TestCase):
    def test_each_bios_key_is_sent_by_name_and_unknown_actions_raise(self):
        class Client:
            def __init__(self):
                self.keys = []

            def key(self, name):
                self.keys.append(name)

        client = Client()
        for code, expected in {
            0x5000: "Down", 0x4800: "Up", 0x4B00: "Left", 0x4D00: "Right",
            0x1C0D: "Return", 0x011B: "Escape",
        }.items():
            title_trace._send_action(client, {"do": "key", "key": code})
            self.assertEqual(expected, client.keys[-1])
        with self.assertRaises(ValueError):
            title_trace._send_action(client, {"do": "jump"})
        with self.assertRaises(ValueError):
            title_trace._send_action(client, {"do": "key", "key": 0x1234})

    def test_hover_and_click_actions_send_the_mouse_calls(self):
        class Client:
            def __init__(self):
                self.calls = []

            def mouse_move(self, x, y):
                self.calls.append(("move", x, y))

            def button(self, pressed):
                self.calls.append(("button", pressed))

        client = Client()
        title_trace._send_action(client, {"do": "hover", "x": 10, "y": 20})
        title_trace._send_action(client, {"do": "click", "x": 10, "y": 20})
        self.assertEqual([("move", 10, 20), ("button", True)], client.calls)


class TitleTraceTest(unittest.TestCase):
    def _make_stops_for_action(self, code, wait_seg, wait_off, start_cycle, slot_disp, slot_work):
        """Return from the open idle dispatch_event at WAIT_SITE, one idle dispatch_event (dropped),
        then one dispatch_event calling a work native, then wait site."""
        return [
            # return from the open dispatch_event we were paused inside at WAIT_SITE
            {"CS": code, "IP": native_trace.RETURN_SITE, "Cycles": start_cycle + 5, "SP": 0x1000, "AX": 0, "DX": 0},
            # idle dispatch_event (no nested call -> filtered out)
            {"CS": code, "IP": native_trace.CALL_SITE, "Cycles": start_cycle + 10, "SP": 0x1000, "_slot": slot_disp, "_args": []},
            {"CS": code, "IP": native_trace.RETURN_SITE, "Cycles": start_cycle + 20, "SP": 0x1000, "AX": 0, "DX": 0},
            # dispatch_event that invokes a nested work native
            {"CS": code, "IP": native_trace.CALL_SITE, "Cycles": start_cycle + 30, "SP": 0x1000, "_slot": slot_disp, "_args": []},
            {"CS": code, "IP": native_trace.CALL_SITE, "Cycles": start_cycle + 40, "SP": 0x0FE0, "_slot": slot_work, "_args": [1, 2]},
            {"CS": code, "IP": native_trace.RETURN_SITE, "Cycles": start_cycle + 50, "SP": 0x0FE0, "AX": 7, "DX": 0},
            {"CS": code, "IP": native_trace.RETURN_SITE, "Cycles": start_cycle + 60, "SP": 0x1000, "AX": 0, "DX": 0},
            # back to wait site for frame capture
            {"CS": wait_seg, "IP": wait_off, "Cycles": start_cycle + 100, "SP": 0x1000},
        ]

    def test_actions_in_order_wait_site_disarmed_and_filtered_json_shape(self):
        load = 0x017E
        code = load + native_trace.INTERPRETER
        wait_seg, wait_off = load + capture.WAIT_SITE[0], capture.WAIT_SITE[1]
        wait_lin = wait_seg * 16 + wait_off
        names = {1: "dispatch_event", 2: "refresh_window"}
        slot_targets = {1: (0x4000, 0x10), 2: (0x4000, 0x20)}

        frame_bytes = bytes([3]) * (320 * 200)
        dac_bytes = bytes([5]) * 768

        stops = []
        stops += self._make_stops_for_action(code, wait_seg, wait_off, 60_000_000, 1, 2)
        stops += self._make_stops_for_action(code, wait_seg, wait_off, 60_001_000, 1, 2)
        # click action: no frame capture after, ends at wait site
        stops += [
            {"CS": code, "IP": native_trace.CALL_SITE, "Cycles": 60_002_010, "SP": 0x1000, "_slot": 1, "_args": []},
            {"CS": code, "IP": native_trace.CALL_SITE, "Cycles": 60_002_020, "SP": 0x0FE0, "_slot": 2, "_args": [9]},
            {"CS": code, "IP": native_trace.RETURN_SITE, "Cycles": 60_002_030, "SP": 0x0FE0, "AX": 0, "DX": 0},
            {"CS": code, "IP": native_trace.RETURN_SITE, "Cycles": 60_002_040, "SP": 0x1000, "AX": 0, "DX": 0},
            {"CS": wait_seg, "IP": wait_off, "Cycles": 60_002_100, "SP": 0x1000},
        ]

        emu = FakeTraceEmulator(load, stops, slot_targets, frame_bytes, dac_bytes)
        run = eob3.Run(emu, load=load)
        actions = [
            {"do": "hover", "x": 160, "y": 110},
            {"do": "key", "key": 0x5000},
            {"do": "click", "x": 160, "y": 118},
        ]

        doc = title_trace.trace_actions(emu, run, names, actions, poll=0.0)

        # JSON shape
        self.assertEqual("reference", doc["source"])
        self.assertEqual(3, len(doc["actions"]))
        self.assertEqual([0, 2, 4], [a["after_call"] for a in doc["actions"]])
        self.assertEqual(["hover", "key", "click"], [a["do"] for a in doc["actions"]])

        # Filtered dispatch_events dropped: 2 calls per action * 3 actions = 6 calls
        self.assertEqual(6, len(doc["calls"]))
        self.assertEqual(
            ["dispatch_event", "refresh_window"] * 3,
            [c["name"] for c in doc["calls"]],
        )

        # Frames recorded for hover and key, not click
        self.assertEqual(2, len(doc["frames"]))
        self.assertEqual([0, 1], [f["after_action"] for f in doc["frames"]])
        self.assertEqual(hashlib.sha256(frame_bytes).hexdigest(), doc["frames"][0]["frame_sha256"])
        self.assertEqual(hashlib.sha256(dac_bytes).hexdigest(), doc["frames"][0]["palette_sha256"])

        # Each action's input sent while paused at WAIT_SITE, with WAIT_SITE disarmed during tracing
        self.assertEqual("move", emu.events[0][0])
        self.assertTrue(emu.events[0][2])
        self.assertEqual("key", emu.events[1][0])
        self.assertEqual("Down", emu.events[1][1])
        self.assertTrue(emu.events[1][2])
        self.assertEqual("button", emu.events[2][0])
        self.assertTrue(emu.events[2][1])
        self.assertTrue(emu.events[2][2])
        self.assertNotIn(wait_lin, emu.events[0][3])

    def test_a_click_releases_and_drifts_after_the_click_step_limits(self):
        load = 0x017E
        code = load + native_trace.INTERPRETER
        wait_seg, wait_off = load + capture.WAIT_SITE[0], capture.WAIT_SITE[1]
        names = {1: "dispatch_event", 2: "refresh_window"}
        slot_targets = {1: (0x4000, 0x10), 2: (0x4000, 0x20)}
        start = 60_000_000
        stops = [
            {"CS": code, "IP": native_trace.CALL_SITE, "Cycles": start + 100_000,
             "SP": 0x1000, "_slot": 1, "_args": []},
            {"CS": code, "IP": native_trace.CALL_SITE, "Cycles": start + 200_000,
             "SP": 0x0FE0, "_slot": 2, "_args": [9]},
            {"CS": wait_seg, "IP": wait_off, "Cycles": start + 200_100, "SP": 0x1000},
        ]
        emu = FakeTraceEmulator(load, stops, slot_targets)
        run = eob3.Run(emu, load=load)
        doc = title_trace.trace_actions(emu, run, names, [{"do": "click", "x": 160, "y": 118}], poll=0.0)
        self.assertEqual(["dispatch_event", "refresh_window"], [c["name"] for c in doc["calls"]])
        self.assertEqual([], doc["frames"])
        self.assertEqual(
            [("button", True), ("button", False), ("move", (161, 118))],
            [(e[0], e[1]) for e in emu.events[:3]],
        )
        self.assertEqual([], emu.breakpoints)

    def test_an_abend_during_a_click_releases_the_button(self):
        load = 0x017E
        stops = [{"CS": load + 0x07FA, "IP": 0x02AB, "Cycles": 60_000_100,
                  "SS": 0x2000, "SP": 0x1000}]
        emu = FakeTraceEmulator(load, stops, {1: (0x4000, 0x10)})
        run = eob3.Run(emu, load=load)
        with self.assertRaisesRegex(eob3.Abend, "abend at cycle 60000100"):
            title_trace.trace_actions(emu, run, {1: "dispatch_event"},
                                      [{"do": "click", "x": 1, "y": 2}], poll=0.0)
        self.assertEqual(
            [("button", True), ("button", False)],
            [(e[0], e[1]) for e in emu.events],
        )
        self.assertEqual([], emu.breakpoints)

    def test_an_abend_during_an_action_is_raised(self):
        load = 0x017E
        stops = [{"CS": load + 0x07FA, "IP": 0x02AB, "Cycles": 60_000_100,
                  "SS": 0x2000, "SP": 0x1000}]
        emu = FakeTraceEmulator(load, stops, {1: (0x4000, 0x10)})
        run = eob3.Run(emu, load=load)
        with self.assertRaisesRegex(eob3.Abend, "abend at cycle 60000100"):
            title_trace.trace_actions(emu, run, {1: "dispatch_event"},
                                      [{"do": "hover", "x": 1, "y": 2}], poll=0.0)

    def test_an_abend_during_the_post_action_wait_is_raised(self):
        load = 0x017E
        code = load + native_trace.INTERPRETER
        wait_seg, wait_off = load + capture.WAIT_SITE[0], capture.WAIT_SITE[1]
        stops = self._make_stops_for_action(code, wait_seg, wait_off, 60_000_000, 1, 2)[:-1]
        stops.append({"CS": load + 0x07FA, "IP": 0x02AB, "Cycles": 60_000_120,
                      "SS": 0x2000, "SP": 0x1000})
        emu = FakeTraceEmulator(load, stops, {1: (0x4000, 0x10), 2: (0x4000, 0x20)})
        run = eob3.Run(emu, load=load)
        with self.assertRaisesRegex(eob3.Abend, "abend at cycle 60000120"):
            title_trace.trace_actions(emu, run, {1: "dispatch_event", 2: "refresh_window"},
                                      [{"do": "hover", "x": 1, "y": 2}], poll=0.0)

    def test_verbose_trace_prints_an_action_summary(self):
        load = 0x017E
        wait_seg, wait_off = load + capture.WAIT_SITE[0], capture.WAIT_SITE[1]
        start = 60_000_000
        stops = [
            {"CS": wait_seg, "IP": wait_off, "Cycles": start + 5, "SP": 0x1000},
            {"CS": wait_seg, "IP": wait_off, "Cycles": start + 105, "SP": 0x1000},
            {"CS": wait_seg, "IP": wait_off, "Cycles": start + 110, "SP": 0x1000},
        ]
        emu = FakeTraceEmulator(load, stops, {1: (0x4000, 0x10)})
        run = eob3.Run(emu, load=load)
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            title_trace.trace_actions(emu, run, {1: "dispatch_event"},
                                      [{"do": "hover", "x": 1, "y": 2}],
                                      poll=0.0, action_limit=100, verbose=True)
        self.assertRegex(
            out.getvalue(),
            r"action 0 +hover saw_work=False raw=\d+ filtered=\d+ \+\d+ cycles",
        )

    def test_a_click_that_never_works_stops_at_the_click_limit(self):
        load = 0x017E
        wait_seg, wait_off = load + capture.WAIT_SITE[0], capture.WAIT_SITE[1]
        start = 60_000_000
        stops = [
            {"CS": wait_seg, "IP": wait_off, "Cycles": start + 5, "SP": 0x1000},
            {"CS": wait_seg, "IP": wait_off, "Cycles": start + 105, "SP": 0x1000},
        ]
        emu = FakeTraceEmulator(load, stops, {1: (0x4000, 0x10)})
        run = eob3.Run(emu, load=load)
        doc = title_trace.trace_actions(emu, run, {1: "dispatch_event"},
                                        [{"do": "click", "x": 1, "y": 2}],
                                        poll=0.0, click_limit=100, click_step=1000)
        self.assertEqual([], doc["calls"])
        self.assertEqual([], doc["frames"])
        self.assertEqual([], emu.stops)
        self.assertEqual(
            [("button", True), ("button", False)],
            [(e[0], e[1]) for e in emu.events],
        )

    def test_an_action_with_no_work_is_cut_off_at_the_cycle_limit(self):
        load = 0x017E
        wait_seg, wait_off = load + capture.WAIT_SITE[0], capture.WAIT_SITE[1]
        start = 60_000_000
        stops = [
            {"CS": wait_seg, "IP": wait_off, "Cycles": start + 50, "SP": 0x1000},
            {"CS": wait_seg, "IP": wait_off, "Cycles": start + 150, "SP": 0x1000},
            {"CS": wait_seg, "IP": wait_off, "Cycles": start + 160, "SP": 0x1000},
        ]
        emu = FakeTraceEmulator(load, stops, {1: (0x4000, 0x10)})
        run = eob3.Run(emu, load=load)
        doc = title_trace.trace_actions(emu, run, {1: "dispatch_event"},
                                        [{"do": "hover", "x": 1, "y": 2}],
                                        poll=0.0, action_limit=100)
        self.assertEqual([], doc["calls"])
        self.assertEqual([{"after_action": 0,
                           "frame_sha256": hashlib.sha256(bytes(320 * 200)).hexdigest(),
                           "palette_sha256": hashlib.sha256(bytes(768)).hexdigest()}], doc["frames"])
        self.assertEqual([], emu.stops)
        self.assertEqual(start + 160, emu.cpu()["Cycles"])


class MainTest(unittest.TestCase):
    def test_main_traces_the_default_actions_to_the_output(self):
        import json
        import tempfile
        from unittest import mock

        with tempfile.TemporaryDirectory() as d:
            with open(os.path.join(d, "natives.json"), "w") as f:
                json.dump({"0": "work"}, f)
            load = 0x17E
            class Client:
                def __init__(self):
                    self.keys = []

                def key(self, name):
                    self.keys.append(name)

            class Run:
                def __init__(self, client):
                    self.calls = []
                    self.at = type("At", (), {"load": load})()

                def arm(self):
                    self.calls.append(("arm",))

                def run_to(self, cycle):
                    self.calls.append(("run_to", cycle))

                def run_to_site(self, segment, offset):
                    self.calls.append(("run_to_site", segment, offset))
                    return {"Cycles": 0}

            client = Client()
            run = Run(client)
            doc = {"source": "reference", "actions": [], "calls": [], "frames": []}
            out = os.path.join(d, "trace.json")
            with mock.patch.dict(os.environ, {"EOB3_WORK": d}), \
                    mock.patch.object(title_trace.s, "current_client", return_value=client), \
                    mock.patch.object(title_trace.eob3, "Run", return_value=run), \
                    mock.patch.object(title_trace, "trace_actions", return_value=doc) as traced, \
                    mock.patch.object(title_trace, "OUT", out), \
                    contextlib.redirect_stdout(io.StringIO()):
                title_trace.main()
            self.assertEqual(
                [("arm",), ("run_to", native_trace.SKIP_INTRO), ("run_to", title_trace.TITLE_READY_CYCLE),
                 ("run_to_site", load + capture.WAIT_SITE[0], capture.WAIT_SITE[1])],
                run.calls,
            )
            self.assertEqual(["Escape"], client.keys)
            args = traced.call_args.args
            self.assertIs(client, args[0])
            self.assertIs(run, args[1])
            self.assertEqual({0: "work"}, args[2])
            self.assertEqual(title_trace.DEFAULT_ACTIONS, args[3])
            self.assertTrue(traced.call_args.kwargs["verbose"])
            with open(out) as f:
                self.assertEqual(doc, json.load(f))


if __name__ == "__main__":
    unittest.main()
