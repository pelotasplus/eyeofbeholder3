"""Running the shipped AESOP.EXE (16-bit, 14-Apr-1993) under Spice86.

The addresses here are of that one binary, relative to the segment it is loaded at; the emulator
starts paused at load:0000, so `Addresses(load=cpu()["CS"])` at the first pause is the whole setup.
"""

import os
import time

import spice86_mcp as s


class Addresses:
    """Physical linear addresses in AESOP.EXE for a given load segment."""

    def __init__(self, load):
        self.load = load
        # the game's fatal-error handler; its far char* message is at SS:SP+4 on entry
        self.abend = (load + 0x07FA) * 16 + 0x02AB
        # the C runtime's chdir, on the instruction after its int 21h
        self.after_chdir = load * 16 + 0x097D


def dos_would_refuse_chdir(cdrive, dos_dir):
    """True when `dos_dir`, the directory the emulator now reports as current on C:, is not a
    directory in the game's folder. DOS refuses such a chdir and leaves the directory as it was;
    the emulator accepts it, after which every file the game opens is looked for in a folder that
    does not exist."""
    if dos_dir in ("", "\\"):
        return False
    path = cdrive
    for part in dos_dir.replace("\\", "/").strip("/").split("/"):
        try:
            match = next((n for n in os.listdir(path) if n.lower() == part.lower()), None)
        except NotADirectoryError:
            return True
        if match is None:
            return True
        path = os.path.join(path, match)
    return not os.path.isdir(path)


def framebuffer(client):
    """The 320x200 mode 13h screen as 64000 colour indices."""
    return client.read(0xA000, 0, 320 * 200)


def dac(client):
    """The 256-colour palette as the VGA holds it: 768 six-bit values, r g b per colour. Reading
    moves the DAC's index, so the write index the game set is put back afterwards."""
    write_index = client.io_read(0x3C8)
    client.io_write(0x3C7, 0)
    values = bytes(client.io_read(0x3C9) for _ in range(768))
    client.io_write(0x3C8, write_index)
    return values


def click_at(client, cycle, x, y):
    """A click as a hand makes it, as (cycle, action) pairs: arrive, press, let go, drift. The game
    takes a click only once a later mouse event follows it."""
    step = 2_000_000
    return [(cycle, lambda: client.mouse_move(x, y)),
            (cycle + step, lambda: client.button(True)),
            (cycle + 2 * step, lambda: client.button(False)),
            (cycle + 3 * step, lambda: client.mouse_move(x + 1, y))]


class Abend(RuntimeError):
    """The game stopped on its fatal-error handler."""


def wait_paused(client, poll=0.3):
    """The CPU state once the emulator has stopped advancing (a breakpoint or a pause)."""
    last = None
    while True:
        time.sleep(poll)
        st = client.cpu()
        if st["Cycles"] == last:
            return st
        last = st["Cycles"]


class Run:
    """A paused emulator session on AESOP.EXE with the emulator's DOS gaps covered."""

    def __init__(self, client, cdrive, load=None):
        """`load` is the segment AESOP.EXE was loaded at; without it the emulator must still stand
        on its first instruction, where CS is the load segment."""
        self.c = client
        self.cdrive = cdrive
        if load is None:
            st = client.cpu()
            if st["Cycles"] != 0:
                raise RuntimeError("the run is past its first instruction: pass the load segment")
            load = st["CS"]
        self.at = Addresses(load)
        self.fixups = []

    def run_to(self, cycle):
        """Run until exactly `cycle`, fixing chdirs on the way; a real abend before it is raised."""
        now = self.c.cpu()["Cycles"]
        if now >= cycle:
            raise RuntimeError(f"cycle {cycle} is already passed: the run is at {now}")
        self.c.bp_add(cycle, kind="CPU_CYCLES")
        while True:
            st = self.resume_until_stop()
            if self.is_abend(st):
                raise Abend(f"abend at cycle {st['Cycles']}: {self.abend_message(st)!r}")
            if st["Cycles"] >= cycle:
                return st

    def run_to_site(self, segment, offset):
        """Run until CS:IP is exactly `segment:offset`; code at the same linear address under another
        segment is run past, and a real abend on the way is raised."""
        bp = self.c.bp_add(segment * 16 + offset)
        try:
            while True:
                st = self.resume_until_stop()
                if self.is_abend(st):
                    raise Abend(f"abend at cycle {st['Cycles']}: {self.abend_message(st)!r}")
                if (st["CS"], st["IP"]) == (segment, offset):
                    return st
        finally:
            self.c.bp_remove(bp)

    def is_abend(self, st):
        return st["CS"] * 16 + st["IP"] == self.at.abend and st["CS"] == self.at.load + 0x07FA

    def arm(self):
        self.c.bp_add(self.at.after_chdir)
        self.c.bp_add(self.at.abend)

    def current_dir(self):
        return self.c.call("read_dos_state")["Drives"][0]["CurrentDosDirectory"]

    def resume_until_stop(self, seconds=None, poll=0.3):
        """Resume, correct every chdir DOS would have refused, and return the state at the first
        pause that is not one of those: a breakpoint of the caller's or abend. With `seconds`, a run
        still going after that long is paused and TimeoutError raised. A stop is seen once two
        looks `poll` seconds apart find the same cycle count."""
        deadline = time.time() + seconds if seconds else None
        while True:
            self.fix_chdir_if_here(self.c.cpu())
            self.c.resume()
            last = None
            while True:
                time.sleep(poll)
                st = self.c.cpu()
                if st["Cycles"] == last:
                    break
                last = st["Cycles"]
                if deadline and time.time() > deadline:
                    self.c.pause()
                    st = wait_paused(self.c)
                    raise TimeoutError(f"still running after {seconds} s, paused at cycle {st['Cycles']}")
            if not self.fix_chdir_if_here(st) and not self.is_stray_abend(st):
                return st

    def is_stray_abend(self, st):
        """A launched program runs in memory abend once had; only abend's own segment is abend."""
        return st["CS"] * 16 + st["IP"] == self.at.abend and st["CS"] != self.at.load + 0x07FA

    def fix_chdir_if_here(self, st):
        """True when the CPU stands just after a chdir; puts the directory back if DOS would
        have refused that chdir."""
        if st["CS"] * 16 + st["IP"] != self.at.after_chdir:
            return False
        directory = self.current_dir()
        if dos_would_refuse_chdir(self.cdrive, directory):
            self.c.call("dos_set_current_directory", {"path": "C:\\"})
            self.fixups.append((st["Cycles"], directory))
        return True

    def abend_message(self, st):
        sp = st["SP"] if "SP" in st else st["ESP"] & 0xFFFF
        raw = self.c.read(st["SS"], sp, 8)
        off, seg = raw[4] | raw[5] << 8, raw[6] | raw[7] << 8
        return self.c.read(seg, off, 120).split(b"\0")[0].decode("latin1")
