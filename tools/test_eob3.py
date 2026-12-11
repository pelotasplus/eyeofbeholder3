"""Offline tests for the AESOP.EXE run helpers."""

import os
import shutil
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import eob3  # noqa: E402
import spice86_mcp as s  # noqa: E402


class ChdirFixupTest(unittest.TestCase):
    def setUp(self):
        self.cdrive = tempfile.mkdtemp()
        open(os.path.join(self.cdrive, "CINE.EXE"), "wb").close()
        os.makedirs(os.path.join(self.cdrive, "SAVEGAME"))

    def tearDown(self):
        shutil.rmtree(self.cdrive)

    def test_a_directory_that_names_a_file_is_wrong(self):
        self.assertTrue(eob3.dos_would_refuse_chdir(self.cdrive, "cine.exe"))

    def test_a_directory_that_does_not_exist_is_wrong(self):
        self.assertTrue(eob3.dos_would_refuse_chdir(self.cdrive, "NOWHERE"))

    def test_a_real_directory_is_kept_whatever_its_case(self):
        self.assertFalse(eob3.dos_would_refuse_chdir(self.cdrive, "savegame"))

    def test_the_root_is_kept(self):
        self.assertFalse(eob3.dos_would_refuse_chdir(self.cdrive, ""))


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
            eob3.Run(StoppingEmulator(0x12F1, [], cycles=500), "/nowhere")

    def test_a_run_made_mid_run_with_its_load_uses_it(self):
        run = eob3.Run(StoppingEmulator(0x12F1, [], cycles=500), "/nowhere", load=0x17E)
        self.assertEqual(0x17E, run.at.load)


class RunToTest(unittest.TestCase):
    def test_runs_to_the_cycle_through_a_cycle_breakpoint(self):
        emu = StoppingEmulator(0x17E, [{"CS": 0x1000, "IP": 5, "Cycles": 200}])
        st = eob3.Run(emu, "/nowhere").run_to(200)
        self.assertEqual(200, st["Cycles"])
        self.assertIn((200, "CPU_CYCLES"), emu.breakpoints)

    def test_a_cycle_already_passed_is_refused_rather_than_waited_for(self):
        emu = StoppingEmulator(0x17E, [], cycles=0)
        run = eob3.Run(emu, "/nowhere")
        emu.state["Cycles"] = 300
        with self.assertRaises(RuntimeError):
            run.run_to(200)
        self.assertEqual(0, emu.resumes)

    def test_a_real_abend_on_the_way_is_raised_not_run_past(self):
        load = 0x17E
        abend = {"CS": load + 0x7FA, "IP": 0x2AB, "Cycles": 100}
        emu = StoppingEmulator(load, [abend, {"CS": 0x1000, "IP": 5, "Cycles": 200}])
        with self.assertRaises(eob3.Abend):
            eob3.Run(emu, "/nowhere").run_to(200)


class PollTest(unittest.TestCase):
    """Thousands of breakpoint stops are only affordable when the wait between looks is short."""

    def test_the_caller_sets_how_often_a_stop_is_looked_for(self):
        emu = StoppingEmulator(0x17E, [{"CS": 0x1000, "IP": 5, "Cycles": 200}])
        slept = []
        real = eob3.time.sleep
        eob3.time.sleep = slept.append
        try:
            eob3.Run(emu, "/nowhere").resume_until_stop(poll=0.01)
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
        run = eob3.Run(emu, "/nowhere", load=0x17E)
        with self.assertRaises(TimeoutError):
            run.resume_until_stop(seconds=0.05, poll=0.01)
        self.assertTrue(emu.paused)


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


class RunToSiteTest(unittest.TestCase):
    """A screen is taken only where the game waits, never at whatever else stopped the run."""

    def test_stops_elsewhere_are_run_past_and_the_breakpoint_goes_after(self):
        load = 0x17E
        other = {"CS": 0x1000, "IP": 5, "Cycles": 100}
        foreign = {"CS": 0x0F57, "IP": 0x06E5 + 0x40, "Cycles": 150}
        site = {"CS": 0x0F5B, "IP": 0x06E5, "Cycles": 200}
        emu = StoppingEmulator(load, [other, foreign, site])
        st = eob3.Run(emu, "/nowhere").run_to_site(0x0F5B, 0x06E5)
        self.assertEqual(200, st["Cycles"])
        self.assertEqual([], emu.breakpoints)

    def test_an_abend_on_the_way_is_raised(self):
        load = 0x17E
        abend = {"CS": load + 0x7FA, "IP": 0x2AB, "Cycles": 100}
        emu = StoppingEmulator(load, [abend])
        with self.assertRaises(eob3.Abend):
            eob3.Run(emu, "/nowhere").run_to_site(0x0F5B, 0x06E5)


class StrayAbendTest(unittest.TestCase):
    """Code loaded later can sit at the linear address abend had; only abend's own segment is abend."""

    def test_a_foreign_segment_at_the_abend_address_is_run_past(self):
        load = 0x17E
        at = eob3.Addresses(load)
        stray = {"CS": 0x7BA, "IP": at.abend - 0x7BA * 16, "Cycles": 100}
        real = {"CS": load + 0x7FA, "IP": 0x2AB, "Cycles": 200}
        emu = StoppingEmulator(load, [stray, real])
        st = eob3.Run(emu, "/nowhere").resume_until_stop()
        self.assertEqual(200, st["Cycles"])
        self.assertEqual(2, emu.resumes)


class FakeClient:
    """Answers reads of video memory the way the emulator does."""

    def __init__(self):
        self.reads = []

    def read(self, segment, offset, length):
        self.reads.append((segment, offset, length))
        return bytes([offset >> 12]) * length


class CaptureTest(unittest.TestCase):
    def test_the_frame_is_all_of_mode_13h_memory(self):
        c = FakeClient()
        self.assertEqual(64000, len(eob3.framebuffer(c)))
        self.assertEqual([(0xA000, 0, 64000)], c.reads)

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


class AddressesTest(unittest.TestCase):
    def test_addresses_follow_the_load_segment(self):
        a = eob3.Addresses(load=0x017D)
        self.assertEqual(a.abend, 0x9770 + 0x02AB)
        self.assertEqual(a.after_chdir, 0x17D0 + 0x097D)


if __name__ == "__main__":
    unittest.main()
