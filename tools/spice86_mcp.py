"""Drive Eye of the Beholder III's DOS executable under Spice86, over the emulator's MCP HTTP server.

Every run gets its own copy of the game in the work area, so the game's writes to its saves never
reach the owner's copy. Used as a library (Client) or from the command line:

    spice86_mcp.py start [--dry-run] [Spice86 options...]   stage a run and start the emulator
    spice86_mcp.py status | stop
    spice86_mcp.py call <tool> ['{"json": "args"}']          one MCP tool call, printed as JSON
    spice86_mcp.py assert-scratch <path>                     exit 1 unless path is a scratch copy
"""

import json
import os
import shutil
import signal
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
SPICE86_DIR = os.environ.get("SPICE86_DIR", os.path.join(REPO, "..", "..", "old-games-tooling", "Spice86"))
READ_CHUNK = 4096


def default_work():
    return os.environ.get("EOB3_WORK", os.path.join(REPO, "..", "eob3-work"))


def default_game():
    return os.environ.get("EOB3_GAME", os.path.join(REPO, "..", "EOB3"))


class McpError(RuntimeError):
    pass


class NotScratch(RuntimeError):
    pass


# ---------------------------------------------------------------- protocol

def envelope(tool, args=None):
    return {"jsonrpc": "2.0", "id": 1, "method": "tools/call",
            "params": {"name": tool, "arguments": args or {}}}


def parse_response(tool, raw):
    """The structured result of one tool call. The server answers either as plain JSON or as an
    event stream whose last data: line holds the JSON."""
    payload = None
    for line in raw.split(b"\n"):
        if line.startswith(b"data:"):
            payload = json.loads(line[5:].strip())
    if payload is None:
        payload = json.loads(raw)
    if "error" in payload:
        raise McpError(f"{tool}: {payload['error'].get('message', payload['error'])}")
    result = payload.get("result", {})
    if result.get("isError"):
        texts = " ".join(c.get("text", "") for c in result.get("content", []))
        raise McpError(f"{tool}: {texts or result}")
    out = dict(result.get("structuredContent") or {})
    out["_content"] = result.get("content", [])
    return out


def breakpoint_args(linear, kind="CPU_EXECUTION_ADDRESS", condition=None):
    # the server rejects a call that leaves condition out, even though null is allowed
    return {"address": linear, "type": kind, "condition": condition}


class Client:
    def __init__(self, port, timeout=60):
        self.port = port
        self.timeout = timeout

    def call(self, tool, args=None, timeout=None):
        body = json.dumps(envelope(tool, args)).encode()
        request = urllib.request.Request(
            f"http://127.0.0.1:{self.port}/mcp", data=body, method="POST",
            headers={"Content-Type": "application/json",
                     "Accept": "application/json, text/event-stream"})
        try:
            with urllib.request.urlopen(request, timeout=timeout or self.timeout) as r:
                raw = r.read()
        except (urllib.error.URLError, TimeoutError, OSError) as e:
            raise McpError(f"{tool}: no answer on port {self.port} ({e})") from e
        return parse_response(tool, raw)

    def alive(self):
        try:
            self.call("mcp_about", timeout=3)
            return True
        except McpError:
            return False

    def about(self):
        return self.call("mcp_about")

    def cpu(self):
        return self.call("read_cpu_state")

    def read(self, segment, offset, length):
        """Bytes at segment:offset. The server answers at most 4096 bytes per call."""
        data = b""
        while len(data) < length:
            n = min(READ_CHUNK, length - len(data))
            part = self.call("read_memory", {"segment": segment, "offset": offset + len(data), "length": n})
            chunk = bytes.fromhex(part["Data"])
            if not chunk:
                raise McpError(f"read_memory returned no bytes at {segment:04x}:{offset + len(data):04x}")
            data += chunk[:length - len(data)]
        return data

    def write(self, segment, offset, data):
        return self.call("write_memory", {"segment": segment, "offset": offset, "data": data.hex()})

    def io_read(self, port):
        return self.call("read_io_port", {"port": port})["Value"]

    def io_write(self, port, value):
        return self.call("write_io_port", {"port": port, "value": value})

    def stack(self, count=8):
        return self.call("read_stack", {"count": count})

    def dis(self, segment, offset, count=16):
        return self.call("read_disassembly", {"segment": segment, "offset": offset,
                                              "instructionCount": count})["Instructions"]

    def video_state(self):
        return self.call("read_video_state_detailed")

    def bp_add(self, linear, kind="CPU_EXECUTION_ADDRESS", condition=None):
        """A breakpoint at a physical linear address (segment * 16 + offset)."""
        return self.call("add_breakpoint", breakpoint_args(linear, kind, condition))

    def bp_remove(self, breakpoint):
        """`breakpoint` as bp_add returned it."""
        return self.call("remove_breakpoint", {"id": breakpoint["Id"]})

    def bp_clear(self):
        return self.call("clear_breakpoints")

    def pause(self):
        return self.call("pause_emulator")

    def resume(self):
        return self.call("resume_emulator")

    def step(self):
        return self.call("step")

    def shot(self):
        return self.call("screenshot")

    # Input is queued and applied when the emulator next runs, so send it while paused and let a
    # cycle breakpoint decide when it lands; sending while running makes the moment wall-clock time.
    def key(self, name):
        self.call("send_keyboard_key", {"key": name, "isPressed": True})
        self.call("send_keyboard_key", {"key": name, "isPressed": False})

    def mouse_move(self, x, y, width=320, height=200):
        return self.call("send_mouse_move", {"x": x / width, "y": y / height})

    def button(self, pressed, button="Left"):
        return self.call("send_mouse_button", {"button": button, "isPressed": pressed})


# ---------------------------------------------------------------- the scratch copy

def _within(path, folder):
    """True when `path` is `folder` or lies under it. Folders are compared as the disk sees them, so
    another spelling of the same folder (a different case, a link) still counts. `path` need not
    exist yet."""
    if not os.path.exists(folder):
        return False
    p = os.path.realpath(path)
    while True:
        if os.path.exists(p) and os.path.samefile(p, folder):
            return True
        parent = os.path.dirname(p)
        if parent == p:
            return False
        p = parent


def assert_scratch(path, work=None, game=None):
    """The real path of `path`, provided it lies inside the work area and nowhere in the game."""
    real = os.path.realpath(path)
    work = work or default_work()
    game = game or default_game()
    if _within(real, game):
        raise NotScratch(f"{path} is in the game's own folder ({game})")
    if not _within(os.path.dirname(real), work):
        raise NotScratch(f"{path} is outside the work area ({work})")
    return real


def stage_run(work=None, game=None):
    """A new run-NNN in the work area, holding cdrive/ (a copy of the game) and dumps/."""
    work = work or default_work()
    game = game or default_game()
    if not os.path.isfile(os.path.join(game, "EYE.RES")):
        raise NotScratch(f"no game at {game}")
    if _within(work, game):
        raise NotScratch(f"the work area {work} is in the game's own folder ({game})")
    os.makedirs(work, exist_ok=True)
    taken = [int(n[4:]) for n in os.listdir(work) if n.startswith("run-") and n[4:].isdigit()]
    run = os.path.join(work, f"run-{(max(taken) + 1 if taken else 1):03d}")
    cdrive = os.path.join(run, "cdrive")
    assert_scratch(run, work=work, game=game)
    os.makedirs(run)
    shutil.copytree(game, cdrive, symlinks=False)
    assert_scratch(cdrive, work=work, game=game)
    os.makedirs(os.path.join(run, "dumps"))
    return os.path.realpath(run)


def free_port(start):
    for port in range(start, start + 100):
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
            try:
                s.bind(("127.0.0.1", port))
                return port
            except OSError:
                continue
    raise RuntimeError(f"no free port in {start}..{start + 99}")


def spice86_dll(root=SPICE86_DIR):
    override = os.environ.get("SPICE86_DLL")
    if override:
        return override
    # A build older than an option ignores it without a word: an old Release build silently
    # dropped --ReproducibleRun. So the newest build is the one that runs.
    built = [dll for flavour in ("Release", "Debug")
             if os.path.isfile(dll := os.path.join(root, "src", "Spice86", "bin", flavour, "net10.0", "Spice86.dll"))]
    if built:
        return os.path.realpath(max(built, key=os.path.getmtime))
    raise RuntimeError(f"Spice86 is not built under {root} (dotnet build -c Release src/Spice86)")


# The run's own copy is the only drive, program, dump folder and ports the emulator may be given.
FIXED_OPTIONS = (
    "-c", "--CDrive", "-e", "--Exe", "-r", "--RecordedDataDirectory",
    "--McpHttpPort", "--GdbPort", "-g", "--HttpApiPort", "--http-api-port",
)


def _flag_supplied(extra, *flags):
    return any(arg == flag or arg.startswith(flag + "=") for arg in extra for flag in flags)


def spice86_command(run, mcp_port, extra):
    for arg in extra:
        if arg.split("=", 1)[0] in FIXED_OPTIONS:
            raise NotScratch(f"{arg}: the drive, program, dump folder and ports are the run's own")
    cdrive = os.path.join(run, "cdrive")
    command = ["dotnet", "<dll>", "--Exe", os.path.join(cdrive, "AESOP.EXE")]
    if not _flag_supplied(extra, "--ExeArgs", "-a"):
        command += ["--ExeArgs", "eye start"]
    command += [
        "--CDrive", cdrive,
        "--RecordedDataDirectory", os.path.join(run, "dumps"),
        "--McpHttpPort", str(mcp_port),
        "--GdbPort", str(free_port(mcp_port + 2000)),
        "--HttpApiPort", str(free_port(mcp_port + 4000)),
        "--ReloadCfgGraph", "false",
    ]
    if not _flag_supplied(extra, "--Debug"):
        command.append("--Debug")
    defaults = [
        (("--ReproducibleRun",), "3000000"),
        (("--HeadlessMode", "-h"), "Minimal"),
        (("--AudioEngine",), "Dummy"),
    ]
    for flags, value in defaults:
        if not _flag_supplied(extra, *flags):
            command += [flags[0], value]
    return command + extra


# ---------------------------------------------------------------- lifecycle

def _current(work):
    path = os.path.join(work, "current.json")
    if not os.path.exists(path):
        return None
    with open(path) as f:
        return json.load(f)


def _pid_alive(pid):
    try:
        os.kill(pid, 0)
        return True
    except ProcessLookupError:
        return False
    except PermissionError:
        return True


def current_client(work=None):
    """A client for the run that `start` last brought up."""
    current = _current(work or default_work())
    if not current:
        raise McpError("no run is up")
    return Client(current["port"])


def cmd_start(argv):
    dry = "--dry-run" in argv
    extra = [a for a in argv if a != "--dry-run"]
    work = default_work()
    current = _current(work)
    if current and _pid_alive(current["pid"]):
        raise SystemExit(f"a run is already up: {current['run']} (pid {current['pid']}); stop it first")
    run = stage_run(work=work)
    port = free_port(8370)
    command = spice86_command(run, port, extra)
    command[1] = spice86_dll()
    with open(os.path.join(run, "command.json"), "w") as f:
        json.dump(command, f, indent=1)
    print(f"RUN_DIR={run}")
    print(f"MCP_PORT={port}")
    if dry:
        return
    env = dict(os.environ, DOTNET_ROLL_FORWARD="Major")
    with open(os.path.join(run, "spice86.log"), "w") as log:
        proc = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT, cwd=run, env=env,
                                start_new_session=True)
    current_path = os.path.join(work, "current.json")
    with open(current_path, "w") as f:
        json.dump({"run": run, "pid": proc.pid, "port": port}, f)
    client = Client(port)
    for _ in range(900):
        if client.alive():
            break
        if proc.poll() is not None:
            _discard_started(proc, current_path)
            raise SystemExit(f"emulator exited (rc={proc.returncode}); see {run}/spice86.log")
        time.sleep(0.2)
    else:
        _discard_started(proc, current_path)
        raise SystemExit(f"MCP never came up; see {run}/spice86.log")
    st = client.cpu()
    print(f"PID={proc.pid}")
    print(f"CSIP={st['CS']:04x}:{st['IP']:04x}")


def _discard_started(proc, current_path):
    try:
        os.killpg(proc.pid, signal.SIGTERM)
    except (ProcessLookupError, PermissionError):
        pass
    try:
        os.remove(current_path)
    except FileNotFoundError:
        pass


def cmd_status(argv):
    current = _current(default_work())
    if not current:
        print("no run")
        return
    up = _pid_alive(current["pid"])
    print(f"RUN_DIR={current['run']}\nMCP_PORT={current['port']}\nPID={current['pid']} {'up' if up else 'gone'}")
    if up and Client(current["port"]).alive():
        st = Client(current["port"]).cpu()
        print(f"CSIP={st['CS']:04x}:{st['IP']:04x} cycles={st.get('Cycles')}")


def cmd_stop(argv):
    work = default_work()
    current = _current(work)
    if not current:
        print("no run")
        return
    pid = current["pid"]
    if _pid_alive(pid):
        stopped = False
        try:
            os.killpg(pid, signal.SIGTERM)
        except ProcessLookupError:
            stopped = True
        except PermissionError as e:
            raise SystemExit(f"could not stop pid {pid}: {e}")
        if not stopped:
            for _ in range(40):
                if not _pid_alive(pid):
                    stopped = True
                    break
                time.sleep(0.25)
        if not stopped:
            try:
                os.killpg(pid, signal.SIGKILL)
            except ProcessLookupError:
                stopped = True
            except PermissionError as e:
                raise SystemExit(f"could not stop pid {pid}: {e}")
            else:
                for _ in range(20):
                    if not _pid_alive(pid):
                        stopped = True
                        break
                    time.sleep(0.05)
        if not stopped:
            raise SystemExit(f"could not stop pid {pid}")
    os.remove(os.path.join(work, "current.json"))
    print(f"stopped {current['run']}")


def cmd_call(argv):
    if not argv:
        raise SystemExit("usage: call <tool> [json args]")
    current = _current(default_work())
    if not current:
        raise SystemExit("no run")
    try:
        args = json.loads(argv[1]) if len(argv) > 1 else {}
    except json.JSONDecodeError as e:
        raise SystemExit(f"invalid JSON arguments: {e}")
    if not isinstance(args, dict):
        raise SystemExit("JSON arguments must be an object")
    out = Client(current["port"]).call(argv[0], args)
    out.pop("_content", None)
    print(json.dumps(out, indent=1))


def cmd_assert_scratch(argv):
    if not argv:
        raise SystemExit("usage: assert-scratch <path>")
    try:
        print(assert_scratch(argv[0]))
    except NotScratch as e:
        raise SystemExit(f"refused: {e}")


COMMANDS = {"start": cmd_start, "status": cmd_status, "stop": cmd_stop, "call": cmd_call,
            "assert-scratch": cmd_assert_scratch}

if __name__ == "__main__":
    if len(sys.argv) < 2 or sys.argv[1] not in COMMANDS:
        print(__doc__, file=sys.stderr)
        sys.exit(2)
    COMMANDS[sys.argv[1]](sys.argv[2:])
