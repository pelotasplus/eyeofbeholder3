"""Running the shipped AESOP.EXE (16-bit, 14-Apr-1993) under Spice86.

The addresses here are of that one binary, relative to the segment it is loaded at; the emulator
starts paused at load:0000, so `Addresses(load=cpu()["CS"])` at the first pause is the whole setup.
"""

import time

import spice86_mcp as s


class Addresses:
    """Physical linear addresses in AESOP.EXE for a given load segment."""

    def __init__(self, load):
        self.load = load
        # the game's fatal-error handler; its far char* message is at SS:SP+4 on entry
        self.abend = (load + 0x07FA) * 16 + 0x02AB


SEQ, GC, CRTC = 0x3C4, 0x3CE, 0x3D4
SEQ_MEMORY_MODE, GC_READ_MAP, CRTC_START_HIGH, CRTC_START_LOW = 0x04, 0x04, 0x0C, 0x0D
CHAIN_4 = 0x08


def _reg(client, port, index):
    client.io_write(port, index)
    return client.io_read(port + 1)


def framebuffer(client):
    """The page shown, 320x200, as 64000 colour indices. Chained (mode 13h) memory is read as it
    lies; unchained (Mode X) memory is read plane by plane from the CRTC start address and
    interleaved, pixel x in plane x & 3. The index registers and Read Map Select are put back."""
    seq_index, gc_index, crtc_index = client.io_read(SEQ), client.io_read(GC), client.io_read(CRTC)
    try:
        if _reg(client, SEQ, SEQ_MEMORY_MODE) & CHAIN_4:
            return client.read(0xA000, 0, 320 * 200)
        start = _reg(client, CRTC, CRTC_START_HIGH) << 8 | _reg(client, CRTC, CRTC_START_LOW)
        read_map = _reg(client, GC, GC_READ_MAP)
        planes = []
        try:
            for plane in range(4):
                client.io_write(GC + 1, plane)
                planes.append(client.read(0xA000, start, 80 * 200))
        finally:
            client.io_write(GC, GC_READ_MAP)
            client.io_write(GC + 1, read_map)
        out = bytearray(320 * 200)
        for p, data in enumerate(planes):
            out[p::4] = data
        return bytes(out)
    finally:
        client.io_write(SEQ, seq_index)
        client.io_write(GC, gc_index)
        client.io_write(CRTC, crtc_index)


def dac(client):
    """The 256-colour palette as the VGA holds it: 768 six-bit values, r g b per colour. Reading
    moves the DAC's index, so the write index the game set is put back afterwards."""
    write_index = client.io_read(0x3C8)
    client.io_write(0x3C7, 0)
    try:
        return bytes(client.io_read(0x3C9) for _ in range(768))
    finally:
        # Put the index back even when a read fails.
        client.io_write(0x3C8, write_index)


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
    """A paused emulator session on AESOP.EXE."""

    def __init__(self, client, load=None):
        """`load` is the segment AESOP.EXE was loaded at; without it the emulator must still stand
        on its first instruction, where CS is the load segment."""
        self.c = client
        if load is None:
            st = client.cpu()
            if st["Cycles"] != 0:
                raise RuntimeError("the run is past its first instruction: pass the load segment")
            load = st["CS"]
        self.at = Addresses(load)

    def run_to(self, cycle):
        """Run until exactly `cycle`; a real abend before it is raised."""
        now = self.c.cpu()["Cycles"]
        if now >= cycle:
            raise RuntimeError(f"cycle {cycle} is already passed: the run is at {now}")
        bp = self.c.bp_add(cycle, kind="CPU_CYCLES")
        try:
            while True:
                st = self.resume_until_stop()
                if self.is_abend(st):
                    raise Abend(f"abend at cycle {st['Cycles']}: {self.abend_message(st)!r}")
                if st["Cycles"] >= cycle:
                    return st
        finally:
            self.c.bp_remove(bp)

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
        self.c.bp_add(self.at.abend)

    def resume_until_stop(self, seconds=None, poll=0.3):
        """Resume and return the state at the first pause that is a breakpoint of the caller's or
        abend. With `seconds`, a run still going after that long is paused and TimeoutError raised.
        A stop is seen once two looks `poll` seconds apart find the same cycle count."""
        deadline = time.time() + seconds if seconds is not None else None
        while True:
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
            if not self.is_stray_abend(st):
                return st

    def is_stray_abend(self, st):
        """A launched program runs in memory abend once had; only abend's own segment is abend."""
        return st["CS"] * 16 + st["IP"] == self.at.abend and st["CS"] != self.at.load + 0x07FA

    def abend_message(self, st):
        sp = st["SP"] if "SP" in st else st["ESP"] & 0xFFFF
        raw = self.c.read(st["SS"], sp, 8)
        off, seg = raw[4] | raw[5] << 8, raw[6] | raw[7] << 8
        return self.c.read(seg, off, 120).split(b"\0")[0].decode("latin1")
