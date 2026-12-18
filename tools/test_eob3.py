"""Offline tests for the AESOP.EXE run helpers."""

import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import eob3  # noqa: E402
import spice86_mcp as s  # noqa: E402


class StoppingEmulator:
    """Starts paused at load:0000, and each resume runs to the next of `stops`."""

    def __init__(self, load, stops, cycles=0):
        self.state = {"CS": load, "IP": 0, "Cycles": cycles, "SS": 0, "SP": 0}
        self.stops = list(stops)
        self.resumes = 0
        self.breakpoints = []

    def cpu(self):
        return dict(self.state)

    def resume(self):
        self.resumes += 1
        self.state = dict({"SS": 0, "SP": 0}, **self.stops.pop(0))

    def bp_add(self, address, kind="CPU_EXECUTION_ADDRESS", condition=None):
        self.breakpoints.append((address, kind))
        return (address, kind)

    def bp_remove(self, breakpoint):
        self.breakpoints.remove(breakpoint)

    def read(self, segment, offset, length):
        return bytes(length)


class LoadTest(unittest.TestCase):
    """Every address is the load segment plus a constant, and the load is only CS at the first pause."""

    def test_a_run_made_mid_run_without_its_load_is_refused(self):
        with self.assertRaises(RuntimeError):
            eob3.Run(StoppingEmulator(0x12F1, [], cycles=500))

    def test_a_run_made_mid_run_with_its_load_uses_it(self):
        run = eob3.Run(StoppingEmulator(0x12F1, [], cycles=500), load=0x17E)
        self.assertEqual(0x17E, run.at.load)

    def test_a_run_at_the_first_pause_takes_its_load_from_cs(self):
        run = eob3.Run(StoppingEmulator(0x12F1, [], cycles=0))
        self.assertEqual(0x12F1, run.at.load)


class RunToTest(unittest.TestCase):
    def test_runs_to_the_cycle_through_a_cycle_breakpoint(self):
        emu = StoppingEmulator(0x17E, [{"CS": 0x1000, "IP": 5, "Cycles": 200}])
        st = eob3.Run(emu).run_to(200)
        self.assertEqual(200, st["Cycles"])
        self.assertEqual([], emu.breakpoints)

    def test_a_cycle_already_passed_is_refused_rather_than_waited_for(self):
        emu = StoppingEmulator(0x17E, [], cycles=0)
        run = eob3.Run(emu)
        emu.state["Cycles"] = 300
        with self.assertRaises(RuntimeError):
            run.run_to(200)
        self.assertEqual(0, emu.resumes)

    def test_a_target_equal_to_the_current_cycle_is_refused(self):
        emu = StoppingEmulator(0x17E, [], cycles=0)
        run = eob3.Run(emu)
        emu.state["Cycles"] = 200
        with self.assertRaises(RuntimeError):
            run.run_to(200)
        self.assertEqual(0, emu.resumes)

    def test_a_real_abend_on_the_way_is_raised_not_run_past(self):
        load = 0x17E
        abend = {"CS": load + 0x7FA, "IP": 0x2AB, "Cycles": 100}
        emu = StoppingEmulator(load, [abend, {"CS": 0x1000, "IP": 5, "Cycles": 200}])
        with self.assertRaises(eob3.Abend):
            eob3.Run(emu).run_to(200)
        self.assertEqual([], emu.breakpoints)

    def test_a_stray_abend_on_the_way_is_run_past(self):
        load = 0x17E
        at = eob3.Addresses(load)
        stray = {"CS": 0x7BA, "IP": at.abend - 0x7BA * 16, "Cycles": 100}
        emu = StoppingEmulator(load, [stray, {"CS": 0x1000, "IP": 5, "Cycles": 200}])
        st = eob3.Run(emu).run_to(200)
        self.assertEqual(200, st["Cycles"])
        self.assertEqual([], emu.breakpoints)


class PollTest(unittest.TestCase):
    """Thousands of breakpoint stops are only affordable when the wait between looks is short."""

    def test_the_caller_sets_how_often_a_stop_is_looked_for(self):
        emu = StoppingEmulator(0x17E, [{"CS": 0x1000, "IP": 5, "Cycles": 200}])
        slept = []
        real = eob3.time.sleep
        eob3.time.sleep = slept.append
        try:
            eob3.Run(emu).resume_until_stop(poll=0.01)
        finally:
            eob3.time.sleep = real
        self.assertTrue(slept)
        self.assertEqual({0.01}, set(slept))


class TimeoutTest(unittest.TestCase):
    """A run that never stops within its time is a hang, and a hang must not pass as a stop."""

    def test_running_past_the_deadline_pauses_the_run_and_raises(self):
        class Running:
            def __init__(self):
                self.cycles, self.paused = 0, False

            def cpu(self):
                if not self.paused:
                    self.cycles += 1000
                return {"CS": 0x1000, "IP": 0, "Cycles": self.cycles, "SS": 0, "SP": 0}

            def resume(self):
                self.paused = False

            def pause(self):
                self.paused = True

        emu = Running()
        run = eob3.Run(emu, load=0x17E)
        with self.assertRaises(TimeoutError):
            run.resume_until_stop(seconds=0.05, poll=0.01)
        self.assertTrue(emu.paused)

    def test_a_zero_deadline_is_immediate_not_no_timeout(self):
        class Stable:
            def __init__(self):
                self.paused = False

            def cpu(self):
                return {"CS": 0x1000, "IP": 0, "Cycles": 1, "SS": 0, "SP": 0}

            def resume(self):
                self.paused = False

            def pause(self):
                self.paused = True

        now = [0.0]

        def fake_time():
            now[0] += 1.0
            return now[0]

        real_time, real_sleep = eob3.time.time, eob3.time.sleep
        eob3.time.time, eob3.time.sleep = fake_time, lambda _: None
        try:
            emu = Stable()
            run = eob3.Run(emu, load=0x17E)
            with self.assertRaises(TimeoutError):
                run.resume_until_stop(seconds=0, poll=0.01)
            self.assertTrue(emu.paused)
        finally:
            eob3.time.time, eob3.time.sleep = real_time, real_sleep


class ClickTest(unittest.TestCase):
    def test_a_click_is_arrive_press_let_go_drift_two_million_cycles_apart(self):
        calls = []

        class Hand:
            def mouse_move(self, x, y):
                calls.append(("move", x, y))

            def button(self, pressed):
                calls.append(("button", pressed))

        schedule = eob3.click_at(Hand(), 10_000_000, 146, 133)
        self.assertEqual([10_000_000, 12_000_000, 14_000_000, 16_000_000], [at for at, _ in schedule])
        for _, act in schedule:
            act()
        self.assertEqual([("move", 146, 133), ("button", True), ("button", False), ("move", 147, 133)], calls)


class DacTest(unittest.TestCase):
    """Reading the palette must leave the DAC's write index where the game left it."""

    def test_the_dac_is_768_six_bit_values_and_the_write_index_is_put_back(self):
        writes = []
        values = iter(range(768))

        class Vga:
            def io_read(self, port):
                if port == 0x3C8:
                    return 0x42
                if port != 0x3C9:
                    raise AssertionError(f"read of port {port:#x}")
                return next(values) & 0x3F

            def io_write(self, port, value):
                writes.append((port, value))

        dac = eob3.dac(Vga())
        self.assertEqual(bytes(v & 0x3F for v in range(768)), dac)
        self.assertEqual([(0x3C7, 0), (0x3C8, 0x42)], writes)

    def test_the_write_index_is_put_back_when_a_read_fails(self):
        writes = []

        class Failing:
            def io_read(self, port):
                if port == 0x3C8:
                    return 0x42
                if port == 0x3C9:
                    raise RuntimeError("boom")
                raise AssertionError(port)

            def io_write(self, port, value):
                writes.append((port, value))

        with self.assertRaisesRegex(RuntimeError, "boom"):
            eob3.dac(Failing())
        self.assertEqual([(0x3C7, 0), (0x3C8, 0x42)], writes)


class RunToSiteTest(unittest.TestCase):
    """A screen is taken only where the game waits, never at whatever else stopped the run."""

    def test_stops_elsewhere_are_run_past_and_the_breakpoint_goes_after(self):
        load = 0x17E
        other = {"CS": 0x1000, "IP": 5, "Cycles": 100}
        foreign = {"CS": 0x0F57, "IP": 0x06E5 + 0x40, "Cycles": 150}
        site = {"CS": 0x0F5B, "IP": 0x06E5, "Cycles": 200}
        emu = StoppingEmulator(load, [other, foreign, site])
        st = eob3.Run(emu).run_to_site(0x0F5B, 0x06E5)
        self.assertEqual(200, st["Cycles"])
        self.assertEqual([], emu.breakpoints)

    def test_an_abend_on_the_way_is_raised(self):
        load = 0x17E
        abend = {"CS": load + 0x7FA, "IP": 0x2AB, "Cycles": 100}
        emu = StoppingEmulator(load, [abend])
        with self.assertRaises(eob3.Abend):
            eob3.Run(emu).run_to_site(0x0F5B, 0x06E5)
        self.assertEqual([], emu.breakpoints)

    def test_a_stray_abend_is_run_past(self):
        load = 0x17E
        at = eob3.Addresses(load)
        stray = {"CS": 0x7BA, "IP": at.abend - 0x7BA * 16, "Cycles": 100}
        site = {"CS": 0x0F5B, "IP": 0x06E5, "Cycles": 200}
        emu = StoppingEmulator(load, [stray, site])
        st = eob3.Run(emu).run_to_site(0x0F5B, 0x06E5)
        self.assertEqual(200, st["Cycles"])
        self.assertEqual([], emu.breakpoints)


class StrayAbendTest(unittest.TestCase):
    """Code loaded later can sit at the linear address abend had; only abend's own segment is abend."""

    def test_a_foreign_segment_at_the_abend_address_is_run_past(self):
        load = 0x17E
        at = eob3.Addresses(load)
        stray = {"CS": 0x7BA, "IP": at.abend - 0x7BA * 16, "Cycles": 100}
        real = {"CS": load + 0x7FA, "IP": 0x2AB, "Cycles": 200}
        emu = StoppingEmulator(load, [stray, real])
        st = eob3.Run(emu).resume_until_stop()
        self.assertEqual(200, st["Cycles"])
        self.assertEqual(2, emu.resumes)

    def test_only_the_abend_segment_is_a_stray_abend(self):
        load = 0x17E
        run = eob3.Run(object(), load=load)
        real = {"CS": load + 0x7FA, "IP": 0x2AB}
        stray = {"CS": load, "IP": run.at.abend - load * 16}
        other_in_segment = {"CS": load + 0x7FA, "IP": 0}
        self.assertTrue(run.is_abend(real))
        self.assertFalse(run.is_abend(other_in_segment))
        self.assertFalse(run.is_abend(stray))
        self.assertFalse(run.is_stray_abend(real))
        self.assertFalse(run.is_stray_abend(other_in_segment))
        self.assertTrue(run.is_stray_abend(stray))


class ArmTest(unittest.TestCase):
    """The emulator's DOS refuses a chdir to a file, so only abend needs a breakpoint."""

    def test_arming_breaks_on_abend_alone(self):
        emu = StoppingEmulator(0x17E, [])
        eob3.Run(emu).arm()
        self.assertEqual([(eob3.Addresses(0x17E).abend, "CPU_EXECUTION_ADDRESS")], emu.breakpoints)


class FakeVga:
    """Sequencer, graphics controller and CRTC behind their index/data ports, and four 64K planes
    that a read of A000 answers from the plane Read Map Select names."""

    PORTS = {0x3C4: "seq", 0x3CE: "gc", 0x3D4: "crtc"}

    def __init__(self, chained=False, start=0, planes=None):
        self.index = {"seq": 0x02, "gc": 0x05, "crtc": 0x11}
        self.regs = {"seq": {4: 0x0E if chained else 0x06}, "gc": {4: 1},
                     "crtc": {0x0C: start >> 8, 0x0D: start & 0xFF}}
        self.planes = planes or [bytes([p * 64 + i % 64 for i in range(0x10000)]) for p in range(4)]
        self.linear = bytes(i & 0xFF for i in range(0x10000))
        self.chained = chained
        self.reads = []

    def io_write(self, port, value):
        if port in self.PORTS:
            self.index[self.PORTS[port]] = value
        elif port - 1 in self.PORTS:
            unit = self.PORTS[port - 1]
            self.regs[unit][self.index[unit]] = value
        else:
            raise AssertionError(f"write of port {port:#x}")

    def io_read(self, port):
        if port in self.PORTS:
            return self.index[self.PORTS[port]]
        if port - 1 in self.PORTS:
            unit = self.PORTS[port - 1]
            return self.regs[unit].get(self.index[unit], 0)
        raise AssertionError(f"read of port {port:#x}")

    def read(self, segment, offset, length):
        self.reads.append((segment, offset, length, self.regs["gc"][4]))
        source = self.linear if self.chained else self.planes[self.regs["gc"][4] & 3]
        return source[offset:offset + length]


class FramebufferTest(unittest.TestCase):
    """The frame is the picture on the page shown, whichever way the VGA holds it."""

    def test_an_unchained_screen_interleaves_four_planes(self):
        vga = FakeVga()
        frame = eob3.framebuffer(vga)
        self.assertEqual(64000, len(frame))
        for x, y in ((0, 0), (1, 0), (2, 0), (3, 0), (4, 0), (319, 0), (5, 7), (318, 199)):
            self.assertEqual(vga.planes[x & 3][y * 80 + (x >> 2)], frame[y * 320 + x], (x, y))
        self.assertEqual([0, 1, 2, 3], [r[3] for r in vga.reads])
        self.assertEqual({(0xA000, 0, 16000)}, {r[:3] for r in vga.reads})

    def test_the_page_shown_is_the_one_at_the_crtc_start_address(self):
        start = 0x4123
        planes = [bytes(start) + bytes([p + 1]) * (0x10000 - start) for p in range(4)]
        vga = FakeVga(start=start, planes=planes)
        frame = eob3.framebuffer(vga)
        self.assertEqual({(0xA000, start, 16000)}, {r[:3] for r in vga.reads})
        self.assertEqual(bytes([1, 2, 3, 4]) * 16000, frame)

    def test_the_index_registers_and_read_map_are_put_back(self):
        vga = FakeVga()
        eob3.framebuffer(vga)
        self.assertEqual({"seq": 0x02, "gc": 0x05, "crtc": 0x11}, vga.index)
        self.assertEqual(1, vga.regs["gc"][4])

    def test_the_index_registers_are_put_back_when_a_read_fails(self):
        class Failing(FakeVga):
            def read(self, segment, offset, length):
                raise RuntimeError("boom")

        vga = Failing()
        with self.assertRaisesRegex(RuntimeError, "boom"):
            eob3.framebuffer(vga)
        self.assertEqual({"seq": 0x02, "gc": 0x05, "crtc": 0x11}, vga.index)
        self.assertEqual(1, vga.regs["gc"][4])

    def test_the_index_registers_are_put_back_when_a_chained_read_fails(self):
        class Failing(FakeVga):
            def __init__(self):
                super().__init__(chained=True)

            def read(self, segment, offset, length):
                raise RuntimeError("boom")

        vga = Failing()
        with self.assertRaisesRegex(RuntimeError, "boom"):
            eob3.framebuffer(vga)
        self.assertEqual({"seq": 0x02, "gc": 0x05, "crtc": 0x11}, vga.index)
        self.assertEqual(0x0E, vga.regs["seq"][4])

    def test_a_chained_screen_is_read_linearly(self):
        vga = FakeVga(chained=True)
        frame = eob3.framebuffer(vga)
        self.assertEqual(vga.linear[:64000], frame)
        self.assertEqual([(0xA000, 0, 64000)], [r[:3] for r in vga.reads])
        self.assertEqual({"seq": 0x02, "gc": 0x05, "crtc": 0x11}, vga.index)


class CaptureTest(unittest.TestCase):
    def test_a_read_goes_to_the_server_in_chunks_of_at_most_4096(self):
        calls = []

        class Recording(s.Client):
            def call(self, tool, args=None, timeout=None):
                calls.append(args)
                return {"Data": "00" * args["length"]}

        self.assertEqual(64000, len(Recording(0).read(0xA000, 0, 64000)))
        self.assertEqual(16, len(calls))
        self.assertTrue(all(a["length"] <= 4096 for a in calls))
        self.assertEqual(list(range(0, 64000, 4096)), [a["offset"] for a in calls])


class WaitPausedTest(unittest.TestCase):
    def test_waits_until_the_cycle_count_stops_changing(self):
        class Client:
            def __init__(self):
                self.states = [{"Cycles": 1}, {"Cycles": 2}, {"Cycles": 2}]
                self.calls = 0

            def cpu(self):
                st = self.states[self.calls]
                self.calls += 1
                return st

        client = Client()
        self.assertEqual({"Cycles": 2}, eob3.wait_paused(client, poll=0))
        self.assertEqual(3, client.calls)


class AbendMessageTest(unittest.TestCase):
    def test_reads_the_far_pointer_at_sp_plus_four(self):
        class Client:
            def read(self, segment, offset, length):
                if (segment, offset) == (0x1000, 0x2000):
                    return b"\0\0\0\0" + (0x30).to_bytes(2, "little") + (0x2000).to_bytes(2, "little")
                if (segment, offset) == (0x2000, 0x30):
                    return b"fatal\0junk"[:length]
                raise AssertionError((segment, offset, length))

        run = eob3.Run(Client(), load=0x017E)
        self.assertEqual("fatal", run.abend_message({"SS": 0x1000, "SP": 0x2000}))
        self.assertEqual("fatal", run.abend_message({"SS": 0x1000, "ESP": 0x12342000}))


class AddressesTest(unittest.TestCase):
    def test_addresses_follow_the_load_segment(self):
        a = eob3.Addresses(load=0x017D)
        self.assertEqual(a.abend, 0x9770 + 0x02AB)
        self.assertEqual(0xA24B, eob3.Addresses(0x200).abend)


if __name__ == "__main__":
    unittest.main()
