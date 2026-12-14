"""Trace every native call from a fresh run's first instruction to the title, into
fixtures/eob3/trace-boot-to-title.json.

    ./gradlew :probe:run --args="natives ../EOB3/EYE.RES ../eob3-work/natives.json"
    tools/run-eob3.sh start && python3 -I tools/native_trace.py

The interpreter makes every native call from one instruction, `call far es:[di]`, with ES:DI on a
far pointer to the function; the call is named by the slot of the runtime's table holding that
same pointer. Arguments are on the stack as a u16 count and then one u32 each; the result comes back
in DX:AX on the instruction after the call. A native can run scripts that call natives in turn, so
returns close calls innermost first.

The trace stops once the title menu is up and waiting: the first time, after the title has flushed
its input, that the event dispatcher finds its queue empty. From there the boot only polls that
queue, some three thousand calls per million cycles, which would cost hours to trace and say
nothing new.
"""

import json
import os
import struct
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import capture  # noqa: E402
import eob3  # noqa: E402
import spice86_mcp as s  # noqa: E402

OUT = os.path.join(s.REPO, "fixtures", "eob3", "trace-boot-to-title.json")
M = 1_000_000
INTERPRETER = 0x0967
CALL_SITE, RETURN_SITE = 0x0E43, 0x0E46
TABLE_LINEAR = 0x19AD4
SLOTS = 132
MAX_ARGS = 16
SKIP_INTRO = 30 * M
TITLE_READY = "flush_input_events"


def slots(table):
    """Linear address of each function -> its slot, from the table's far pointers."""
    found = {}
    for index in range(len(table) // 4):
        offset, segment = struct.unpack_from("<HH", table, index * 4)
        target = segment * 16 + offset
        if target in found:
            raise RuntimeError(f"slots {found[target]} and {index} both land on {target:#x}")
        found[target] = index
    return found


class Calls:
    """Native calls in the order made, each closed by the next return while it is innermost.

    A native can give up its caller's stack rather than return (one that ends the process does).
    A call made with the stack at or above where an open call was made can only follow that call's
    end, so the open call is closed then, marked unwound and with no result."""

    def __init__(self, names):
        self.names = names
        self.entries = []
        self.open = []

    def call(self, index, args, cycle, stack):
        if index not in self.names:
            raise RuntimeError(f"slot {index} has no name")
        while self.open and self.open[-1][1] <= stack:
            self.open.pop()[0]["unwound"] = True
        entry = {"call": index, "name": self.names[index], "cycle": cycle, "depth": len(self.open), "args": args}
        self.entries.append(entry)
        self.open.append((entry, stack))

    def ret(self, value):
        if not self.open:
            raise RuntimeError("a return with no call open")
        self.open.pop()[0]["ret"] = value


def sp(st):
    return st["SP"] if "SP" in st else st["ESP"] & 0xFFFF


def reg16(st, name):
    return st[name] if name in st else st["E" + name] & 0xFFFF


def filter_noop_dispatches(entries):
    """Drop dispatch_event calls that ran no nested call (D6)."""
    return [
        entry for i, entry in enumerate(entries)
        if entry["name"] != "dispatch_event"
        or (i + 1 < len(entries) and entries[i + 1]["depth"] > entry["depth"])
    ]


def record_call_stop(c, st, code, call_site, return_site, by_target, calls):
    """Handle one breakpoint stop at call_site or return_site. Returns 'call', 'ret', 'stray', or None."""
    here = st["CS"] * 16 + st["IP"]
    if here not in (call_site, return_site):
        return None
    if st["CS"] != code:
        return "stray"
    if here == call_site:
        raw = c.read(st["SS"], sp(st), 2 + 4 * MAX_ARGS)
        argc = struct.unpack_from("<H", raw)[0]
        if argc > MAX_ARGS:
            raise RuntimeError(f"cycle {st['Cycles']}: {argc} arguments")
        args = list(struct.unpack_from(f"<{argc}I", raw, 2))
        offset, segment = struct.unpack_from("<HH", c.read(st["ES"], reg16(st, "DI"), 4))
        target = segment * 16 + offset
        if target not in by_target:
            raise RuntimeError(f"cycle {st['Cycles']}: a call to {segment:04x}:{offset:04x}, in no slot")
        calls.call(by_target[target], args, st["Cycles"], stack=st["SS"] * 16 + sp(st))
        return "call"
    calls.ret(reg16(st, "DX") << 16 | reg16(st, "AX"))
    return "ret"


def main():
    names = {int(k): v for k, v in capture.read_json(os.path.join(s.default_work(), "natives.json")).items()}
    c = s.current_client()
    run = eob3.Run(c)
    run.arm()
    code = run.at.load + INTERPRETER
    call_site, return_site = code * 16 + CALL_SITE, code * 16 + RETURN_SITE
    table = run.at.load * 16 + TABLE_LINEAR
    by_target = slots(c.read(table >> 4, table & 15, 4 * SLOTS))
    wait_site = (run.at.load + capture.WAIT_SITE[0]) * 16 + capture.WAIT_SITE[1]
    for address in (call_site, return_site):
        c.bp_add(address)
    c.bp_add(SKIP_INTRO, kind="CPU_CYCLES")
    calls, stray, ready = Calls(names), 0, False
    while True:
        st = run.resume_until_stop(seconds=120, poll=0.02)
        if run.is_abend(st):
            raise eob3.Abend(f"abend at cycle {st['Cycles']}: {run.abend_message(st)!r}")
        if ready and (st["CS"], st["IP"]) == (run.at.load + capture.WAIT_SITE[0], capture.WAIT_SITE[1]):
            break
        if st["Cycles"] == SKIP_INTRO:
            c.key("Escape")
        kind = record_call_stop(c, st, code, call_site, return_site, by_target, calls)
        if kind == "stray":
            stray += 1
        elif kind == "call" and calls.entries[-1]["name"] == TITLE_READY and not ready:
            ready = True
            c.bp_add(wait_site)
    trace = {"source": "reference",
             "stopsAt": {"site": f"dispatcher, queue empty, after {TITLE_READY}", "cycle": st["Cycles"]},
             "strayHits": stray, "calls": calls.entries}
    with open(OUT, "w") as f:
        json.dump(trace, f, indent=0)
    print(f"{len(calls.entries)} calls, {len(calls.open)} still open, {stray} stray hits, "
          f"stopped at cycle {st['Cycles']} -> {OUT}")


if __name__ == "__main__":
    main()
