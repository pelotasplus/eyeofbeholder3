"""Offline tests for how native_trace.py pairs native calls with their returns."""

import os
import struct
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import capture  # noqa: E402
import native_trace as trace  # noqa: E402


class CallsTest(unittest.TestCase):
    """`stack` is the linear address of the stack top at the call; nested calls sit lower."""

    def test_a_return_closes_the_call_still_open_innermost(self):
        calls = trace.Calls({0: "dispatch_event", 1: "draw_bitmap"})
        calls.call(0, [], 10, stack=0x9000)
        calls.call(1, [1, 2], 20, stack=0x8F00)
        calls.ret(0x00010002)
        calls.ret(7)
        outer, inner = calls.entries
        self.assertEqual(("dispatch_event", 0, 7), (outer["name"], outer["depth"], outer["ret"]))
        self.assertEqual(("draw_bitmap", 1, 0x00010002), (inner["name"], inner["depth"], inner["ret"]))

    def test_entries_stay_in_the_order_the_calls_were_made(self):
        calls = trace.Calls({0: "a", 1: "b"})
        calls.call(0, [], 1, stack=0x9000)
        calls.call(1, [], 2, stack=0x8F00)
        self.assertEqual(["a", "b"], [e["name"] for e in calls.entries])

    def test_a_call_still_open_at_the_end_has_no_result(self):
        calls = trace.Calls({0: "create_program"})
        calls.call(0, [0xFFFFFFFF, 0x52A], 5, stack=0x9000)
        self.assertNotIn("ret", calls.entries[0])
        self.assertNotIn("unwound", calls.entries[0])

    def test_a_call_whose_stack_was_given_up_is_closed_as_unwound(self):
        calls = trace.Calls({0: "launch", 1: "hide_mouse", 2: "peekmem"})
        calls.call(0, [], 1, stack=0x9000)
        calls.call(1, [], 2, stack=0x8F00)
        calls.ret(0)
        calls.call(2, [0x4F0], 3, stack=0x9100)
        launch, hide, peek = calls.entries
        self.assertTrue(launch["unwound"])
        self.assertNotIn("ret", launch)
        self.assertEqual(0, peek["depth"])

    def test_a_stack_jump_unwinds_every_open_call(self):
        calls = trace.Calls({0: "launch", 1: "hide_mouse", 2: "peekmem"})
        calls.call(0, [], 1, stack=0x9000)
        calls.call(1, [], 2, stack=0x8F00)
        calls.call(2, [0x4F0], 3, stack=0x9100)
        launch, hide, peek = calls.entries
        self.assertTrue(launch["unwound"])
        self.assertNotIn("ret", launch)
        self.assertEqual(1, hide["depth"])
        self.assertTrue(hide["unwound"])
        self.assertNotIn("ret", hide)
        self.assertEqual(0, peek["depth"])

    def test_a_call_at_the_same_stack_marks_the_open_call_unwound_first(self):
        calls = trace.Calls({0: "a", 1: "b"})
        calls.call(0, [], 1, stack=0x9000)
        calls.call(1, [2], 2, stack=0x9000)
        outer, inner = calls.entries
        self.assertTrue(outer["unwound"])
        self.assertNotIn("ret", outer)
        self.assertEqual((0, [2]), (inner["depth"], inner["args"]))

    def test_a_return_with_no_call_open_fails(self):
        with self.assertRaises(RuntimeError):
            trace.Calls({}).ret(0)

    def test_a_slot_the_table_does_not_name_fails(self):
        with self.assertRaises(RuntimeError):
            trace.Calls({0: "a"}).call(3, [], 0, stack=0)


class FilterTest(unittest.TestCase):
    def test_noop_dispatches_are_dropped_and_dispatching_ones_kept(self):
        entries = [
            {"name": "dispatch_event", "depth": 0},
            {"name": "beep", "depth": 1},
            {"name": "dispatch_event", "depth": 0},
            {"name": "dispatch_event", "depth": 0},
            {"name": "dispatch_event", "depth": 2},
            {"name": "draw_bitmap", "depth": 1},
            {"name": "peekmem", "depth": 0},
            {"name": "dispatch_event", "depth": 0},
        ]
        kept = trace.filter_noop_dispatches(entries)
        self.assertEqual([e["name"] for e in kept], [
            "dispatch_event", "beep", "dispatch_event", "draw_bitmap", "peekmem",
        ])
        self.assertIs(entries[0], kept[0])
        self.assertIs(entries[3], kept[2])


    def test_a_trailing_dispatch_with_no_nested_call_is_dropped(self):
        self.assertEqual([], trace.filter_noop_dispatches([{"name": "dispatch_event", "depth": 0}]))


class StopTest(unittest.TestCase):
    def test_unrelated_addresses_are_ignored_and_a_foreign_segment_is_stray(self):
        code, call_site, return_site = 0x100, 0x1E43, 0x1E46
        calls = trace.Calls({0: "a"})
        other = {"CS": 0x100, "IP": 0x0E44, "Cycles": 1}
        self.assertIsNone(trace.record_call_stop(None, other, code, call_site, return_site, {}, calls))
        stray = {"CS": 0x101, "IP": 0x0E33, "Cycles": 2}
        self.assertEqual("stray", trace.record_call_stop(None, stray, code, call_site, return_site, {}, calls))
        self.assertEqual([], calls.entries)

    def test_a_foreign_segment_at_the_return_site_is_stray_and_leaves_the_call_open(self):
        code, call_site, return_site = 0x100, 0x1E43, 0x1E46
        calls = trace.Calls({0: "a"})
        calls.call(0, [], 1, stack=0x9000)
        st = {"CS": 0x101, "IP": 0x0E36, "Cycles": 2, "SS": 0x2000, "SP": 0x0FF0}
        self.assertEqual("stray", trace.record_call_stop(None, st, code, call_site, return_site, {}, calls))
        self.assertEqual(1, len(calls.open))
        self.assertNotIn("ret", calls.entries[0])

    def test_a_call_stop_reads_the_arguments_and_the_far_pointer(self):
        class Reader:
            def read(self, segment, offset, length):
                if (segment, offset) == (0x2000, 0x0FF0):
                    return struct.pack("<H2I", 2, 10, 0x20) + b"\0" * (length - 10)
                if (segment, offset) == (0x3000, 0x0100):
                    return struct.pack("<HH", 0x0008, 0x0CBA)
                raise AssertionError((segment, offset, length))

        calls = trace.Calls({3: "beep"})
        st = {"CS": 0x100, "IP": 0x0E43, "Cycles": 42, "SS": 0x2000, "SP": 0x0FF0, "ES": 0x3000, "DI": 0x0100}
        self.assertEqual("call", trace.record_call_stop(
            Reader(), st, 0x100, 0x1E43, 0x1E46, {0xCBA8: 3}, calls,
        ))
        entry = calls.entries[0]
        self.assertEqual(("beep", 42, [10, 0x20]), (entry["name"], entry["cycle"], entry["args"]))
        self.assertEqual(0x20FF0, calls.open[0][1])

    def test_a_call_stop_accepts_the_maximum_sixteen_arguments(self):
        class Reader:
            def read(self, segment, offset, length):
                if offset == 0x0FF0:
                    return struct.pack("<H16I", 16, *range(16))
                return struct.pack("<HH", 0x0008, 0x0CBA)

        calls = trace.Calls({3: "beep"})
        st = {"CS": 0x100, "IP": 0x0E43, "Cycles": 42, "SS": 0x2000, "SP": 0x0FF0, "ES": 0x3000, "DI": 0x0100}
        self.assertEqual("call", trace.record_call_stop(
            Reader(), st, 0x100, 0x1E43, 0x1E46, {0xCBA8: 3}, calls,
        ))
        self.assertEqual(list(range(16)), calls.entries[0]["args"])

    def test_a_return_stop_joins_dx_and_ax(self):
        calls = trace.Calls({0: "a"})
        calls.call(0, [], 1, stack=0x9000)
        st = {"CS": 0x100, "IP": 0x0E46, "Cycles": 2, "DX": 0x1234, "AX": 0x5678}
        self.assertEqual("ret", trace.record_call_stop(
            None, st, 0x100, 0x1E43, 0x1E46, {}, calls,
        ))
        self.assertEqual(0x12345678, calls.entries[0]["ret"])

    def test_a_return_stop_with_no_open_call_raises(self):
        calls = trace.Calls({0: "a"})
        st = {"CS": 0x100, "IP": 0x0E46, "Cycles": 2, "DX": 0, "AX": 0}
        with self.assertRaises(RuntimeError):
            trace.record_call_stop(None, st, 0x100, 0x1E43, 0x1E46, {}, calls)

    def test_a_call_stop_rejects_too_many_arguments_and_an_unknown_target(self):
        class Reader:
            def __init__(self, argc, far_bytes):
                self.argc = argc
                self.far_bytes = far_bytes

            def read(self, segment, offset, length):
                if offset == 0x0FF0:
                    return struct.pack("<H", self.argc) + b"\0" * (length - 2)
                return self.far_bytes

        st = {"CS": 0x100, "IP": 0x0E43, "Cycles": 7, "SS": 0x2000, "SP": 0x0FF0, "ES": 0x3000, "DI": 0x0100}
        with self.assertRaisesRegex(RuntimeError, "17 arguments"):
            trace.record_call_stop(
                Reader(17, struct.pack("<HH", 0, 0)), st, 0x100, 0x1E43, 0x1E46, {}, trace.Calls({}),
            )
        with self.assertRaisesRegex(RuntimeError, "in no slot"):
            trace.record_call_stop(
                Reader(0, struct.pack("<HH", 0x0008, 0x0CBA)), st, 0x100, 0x1E43, 0x1E46, {}, trace.Calls({}),
            )


class RegistersTest(unittest.TestCase):
    def test_sp_and_reg16_prefer_the_16_bit_register_and_mask_the_32_bit_one(self):
        self.assertEqual(0x1234, trace.sp({"SP": 0x1234, "ESP": 0xABCDEFFF}))
        self.assertEqual(0x5678, trace.sp({"ESP": 0x12345678}))
        self.assertEqual(0x7FFF, trace.reg16({"AX": 0x7FFF, "EAX": 0x12345678}, "AX"))
        self.assertEqual(0x5678, trace.reg16({"EAX": 0x12345678}, "AX"))


def far(segment, offset):
    return offset.to_bytes(2, "little") + segment.to_bytes(2, "little")


class SlotsTest(unittest.TestCase):
    """A call is named by where it lands, looked up in the runtime's table of far pointers."""

    def test_each_function_is_found_at_its_slot(self):
        table = far(0x0CBA, 0x0008) + far(0x0CBA, 0x00DB) + far(0x10D9, 0x06CA)
        self.assertEqual({0xCBA8: 0, 0xCC7B: 1, 0x1145A: 2}, trace.slots(table))

    def test_an_empty_or_partial_table_has_no_slots(self):
        self.assertEqual({}, trace.slots(b""))
        self.assertEqual({}, trace.slots(b"\x01\x02"))

    def test_two_slots_landing_on_one_function_fail(self):
        with self.assertRaises(RuntimeError):
            trace.slots(far(0x0CBA, 0x0008) + far(0x0CB9, 0x0018))


class EmptySlotsTest(unittest.TestCase):
    def test_an_empty_table_has_no_slots(self):
        self.assertEqual({}, trace.slots(b""))


class EmptyDispatchFilterTest(unittest.TestCase):
    def test_filtering_no_calls_returns_empty(self):
        self.assertEqual([], trace.filter_noop_dispatches([]))


class MainStrayTest(unittest.TestCase):
    def test_main_counts_foreign_segment_call_site_hits(self):
        import contextlib
        import io
        import json
        from unittest import mock

        with tempfile.TemporaryDirectory() as d:
            with open(os.path.join(d, "natives.json"), "w") as f:
                json.dump({"0": trace.TITLE_READY}, f)
            load = 0x17E
            code = load + trace.INTERPRETER
            table = b"".join(struct.pack("<HH", i * 16, 0) for i in range(trace.SLOTS))
            wait_seg = load + capture.WAIT_SITE[0]
            wait_off = capture.WAIT_SITE[1]

            class Client:
                def __init__(self):
                    self.bps = []

                def read(self, segment, offset, length):
                    if length == 4 * trace.SLOTS:
                        return table
                    if length == 2 + 4 * trace.MAX_ARGS:
                        return bytes(length)
                    if length == 4:
                        return bytes(4)
                    raise AssertionError((segment, offset, length))

                def bp_add(self, address, kind="CPU_EXECUTION_ADDRESS", condition=None):
                    self.bps.append((address, kind))
                    return address

            class Run:
                def __init__(self, client):
                    self.at = type("At", (), {"load": load})()
                    stray_cs = 0xA00
                    stray_ip = code * 16 + trace.CALL_SITE - stray_cs * 16
                    self.stops = [
                        {"CS": stray_cs, "IP": stray_ip, "Cycles": 50},
                        {"CS": code, "IP": trace.CALL_SITE, "Cycles": 100, "SS": 0, "SP": 0x1000, "ES": 0, "DI": 0},
                        {"CS": wait_seg, "IP": wait_off, "Cycles": 200},
                    ]

                def arm(self):
                    pass

                def is_abend(self, st):
                    return False

                def resume_until_stop(self, seconds=None, poll=0.02):
                    return self.stops.pop(0)

            out = os.path.join(d, "trace.json")
            with mock.patch.dict(os.environ, {"EOB3_WORK": d}), \
                    mock.patch.object(trace.s, "current_client", return_value=Client()), \
                    mock.patch.object(trace.eob3, "Run", Run), \
                    mock.patch.object(trace, "OUT", out), \
                    contextlib.redirect_stdout(io.StringIO()):
                trace.main()
            with open(out) as f:
                doc = json.load(f)
            self.assertEqual(1, doc["strayHits"])
            self.assertEqual([trace.TITLE_READY], [c["name"] for c in doc["calls"]])


class MainAbendTest(unittest.TestCase):
    def test_main_reports_an_abend(self):
        import contextlib
        import io
        import json
        from unittest import mock

        with tempfile.TemporaryDirectory() as d:
            with open(os.path.join(d, "natives.json"), "w") as f:
                json.dump({}, f)
            table = b"".join(struct.pack("<HH", i * 16, 0) for i in range(trace.SLOTS))

            class Client:
                def read(self, segment, offset, length):
                    if length == 4 * trace.SLOTS:
                        return table
                    return bytes(length)

                def bp_add(self, address, kind="CPU_EXECUTION_ADDRESS", condition=None):
                    return address

            class Run:
                def __init__(self, client):
                    self.at = type("At", (), {"load": 0x17E})()

                def arm(self):
                    pass

                def is_abend(self, st):
                    return True

                def abend_message(self, st):
                    return "fatal"

                def resume_until_stop(self, seconds=None, poll=0.02):
                    return {"CS": 0x1000, "IP": 0, "Cycles": 42}

            with mock.patch.dict(os.environ, {"EOB3_WORK": d}), \
                    mock.patch.object(trace.s, "current_client", return_value=Client()), \
                    mock.patch.object(trace.eob3, "Run", Run), \
                    mock.patch.object(trace, "OUT", os.path.join(d, "trace.json")), \
                    contextlib.redirect_stdout(io.StringIO()):
                with self.assertRaisesRegex(trace.eob3.Abend, "abend at cycle 42"):
                    trace.main()


class MainTest(unittest.TestCase):
    def test_main_records_calls_until_the_title_waits(self):
        import contextlib
        import io
        import json
        from unittest import mock

        with tempfile.TemporaryDirectory() as d:
            with open(os.path.join(d, "natives.json"), "w") as f:
                json.dump({"0": trace.TITLE_READY}, f)
            table = b"".join(struct.pack("<HH", i * 16, 0) for i in range(trace.SLOTS))
            load = 0x17E
            code = load + trace.INTERPRETER
            call_site = code * 16 + trace.CALL_SITE
            wait_seg = load + capture.WAIT_SITE[0]
            wait_off = capture.WAIT_SITE[1]

            class Client:
                def __init__(self):
                    self.bps = []
                    self.keys = []

                def read(self, segment, offset, length):
                    if length == 4 * trace.SLOTS:
                        return table
                    if length == 2 + 4 * trace.MAX_ARGS:
                        return bytes(length)
                    if length == 4:
                        return bytes(4)
                    raise AssertionError((segment, offset, length))

                def bp_add(self, address, kind="CPU_EXECUTION_ADDRESS", condition=None):
                    self.bps.append((address, kind))
                    return address

                def key(self, name):
                    self.keys.append(name)

            class Run:
                def __init__(self, client):
                    self.at = type("At", (), {"load": load})()
                    self.stops = [
                        {"CS": 0, "IP": 0, "Cycles": trace.SKIP_INTRO},
                        {"CS": code, "IP": trace.CALL_SITE, "Cycles": 100, "SS": 0, "SP": 0x1000, "ES": 0, "DI": 0},
                        {"CS": wait_seg, "IP": wait_off, "Cycles": 200},
                    ]

                def arm(self):
                    pass

                def is_abend(self, st):
                    return False

                def resume_until_stop(self, seconds=None, poll=0.02):
                    return self.stops.pop(0)

            client = Client()
            out = os.path.join(d, "trace.json")
            with mock.patch.dict(os.environ, {"EOB3_WORK": d}), \
                    mock.patch.object(trace.s, "current_client", return_value=client), \
                    mock.patch.object(trace.eob3, "Run", Run), \
                    mock.patch.object(trace, "OUT", out), \
                    contextlib.redirect_stdout(io.StringIO()):
                trace.main()
            with open(out) as f:
                doc = json.load(f)
            self.assertEqual("reference", doc["source"])
            self.assertEqual(0, doc["strayHits"])
            self.assertEqual(200, doc["stopsAt"]["cycle"])
            self.assertEqual([trace.TITLE_READY], [c["name"] for c in doc["calls"]])
            self.assertEqual(["Escape"], client.keys)
            addresses = [address for address, _ in client.bps]
            self.assertIn(code * 16 + trace.CALL_SITE, addresses)
            self.assertIn(code * 16 + trace.RETURN_SITE, addresses)
            self.assertIn((trace.SKIP_INTRO, "CPU_CYCLES"), client.bps)
            self.assertIn(wait_seg * 16 + wait_off, addresses)


if __name__ == "__main__":
    unittest.main()
