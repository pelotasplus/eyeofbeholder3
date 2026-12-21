# Eye of the Beholder III - Kotlin Multiplatform Remake

This project brings *Eye of the Beholder III: Assault on Myth Drannor* to modern platforms. The DOS
game is not written in C but in AESOP, a bytecode language with its own runtime; this is a new
runtime for it, written in Kotlin. It runs the game's own `EYE.RES` programs unchanged, so the game
plays the way it was written. It runs on Desktop, Web, Android and iOS.

*Eye of the Beholder III* is playable end to end, from the opening cinematic to the finale — and
in your browser:

**[eob3.pelotasplus.dev →](https://eob3.pelotasplus.dev/)**

It follows [the remake of the first two games](https://github.com/pelotasplus/EyeOfBeholder), which rebuilt their
engine from its file formats; the third game is a different engine, so this one runs it instead.

## Features

- An AESOP interpreter: the game's programs, objects, messages and events, run as the DOS runtime
  ran them
- The runtime's native functions: VGA drawing, shapes, fonts, palette fades, mouse and keyboard
- Combat, items, spells, resting, camp menus, saving and loading — all the game's own
- The cinematics (`INTRO`, `LICH`, `DARK`, `FINALE`), timed by their music's beats
- Sound effects from the game's 8 kHz samples; music from its AdLib scores through General MIDI
- Walking with `Q W E A S D` as well as the arrows, and Space to attack with everyone marked
- A debug panel: where the party stand, and a map of where they have been, kept with each save
- Bugs, bugs, and more bugs. Help me squash them!

## Platforms

| Platform | Status |
|----------|--------|
| Desktop (JVM) | Played end to end — the one that gets tested |
| **[Web (Wasm)](https://eob3.pelotasplus.dev/)** | Deployed |
| Android | Built, with on-screen touch controls, not play-tested |
| iOS | Compiles, not play-tested |

Everything is one Kotlin Multiplatform codebase, so all four targets build — but the desktop build
is the one actually played. The other three are expected to work rather than known to.

### Controls

The mouse does what it did in DOS. On top of that:

| Key | Action |
|-----|--------|
| `W` `S` / ↑ ↓ | Step forward / back |
| `A` `D` / ← → | Step left / right |
| `Q` `E` / Home PgUp | Turn left / right |
| Space / End / PgDn | Attack with everyone marked: click a character's name to mark them |
| F11 | Full screen |
| F12 | Mute |

Any key or click skips a cinematic. The walking keys only stand in for arrows where the game is
waiting for movement, so they still type in text fields.

### Saves

Saves are the game's own files, kept on the device:

| Platform | Where |
|----------|-------|
| macOS | `~/Library/Application Support/EyeOfBeholder3/saves` |
| Windows | `%APPDATA%\EyeOfBeholder3\saves` |
| Linux | `$XDG_DATA_HOME/EyeOfBeholder3/saves` (`~/.local/share/…`) |
| Web | The browser's `localStorage`, keys `eob3.save.*` |
| Android / iOS | The app's private storage, `eob3-saves/` |

A save that cannot be written — a full browser storage, say — shows a message rather than failing
quietly. Choosing "Abandon Quest" starts the game over.

## Getting the game data

The game's own data files are not in this repository and never will be:
`./gradlew checkNoGameData` (part of `check`) fails if a game file, a save, an emulator dump or
anything over 2 MB is tracked. To build and play it yourself you need your own copy of the DOS
release (English, VGA).

Put it beside the checkout as `../EOB3`:

```
eob/
├── EOB3/          # EYE.RES, AESOP.EXE, SAVEGAME/, … — read only
├── eob3-work/     # emulator runs, dumps, captures (EOB3_WORK overrides)
└── eyeofbeholder3/
```

Then stage it, which copies what the app reads into the git-ignored Compose resources folder:

```bash
./gradlew :app:stageGameData                     # from ../EOB3
./gradlew :app:stageGameData -PeobGame=/games/EOB3
```

That copies `EYE.RES`, the shipped saves and save directory, `CHARGEN/CREATE.SAV`, `TRANSFER.SAV`
and the cinematics (`INTRO`, `LICH`, `DARK`, `FINALE.GFF`) into
`app/src/commonMain/composeResources/files/eob3/`. Run it again whenever the game files change.

## Quick Start

```bash
# Run desktop application
./gradlew :app:run

# Run the web build
./gradlew :app:wasmJsBrowserDevelopmentRun

# Build for Android and iOS
./gradlew :androidApp:assembleDebug
./gradlew :app:compileKotlinIosSimulatorArm64
```

### Tests

Most of the suite builds small synthetic games and needs no game data. The tests that read the real
game files skip when `../EOB3` is missing, so the same command runs everywhere:

```bash
./gradlew :engine:jvmTest :agentServer:test :app:jvmTest
```

## Letting an agent play

The game can be played by an AI agent through MCP. The agent server runs the engine headless and
speaks MCP over stdio: the agent starts the game, loads a save, looks at the screen, moves the
mouse, clicks, presses keys, walks a path, and reads the party, the map and the objects around it.

```bash
# Once, and again after changing it
./gradlew :agentServer:installDist

# The game directory, then (optionally) a folder its saves go to
agentServer/build/install/eob3-agent/bin/eob3-agent ../EOB3 ../eob3-work/agent-saves
```

Register that command as an MCP server in your client (for Claude Code, `claude mcp add`). The
game's own `SAVEGAME/` is never written: saves go to the overlay folder (or `EOB3_AGENT_SAVES`),
and without one they last only as long as the server.

## Research tools

Before the runtime, the game was studied under emulation. These stay for checking the runtime
against the original.

### The probe

```bash
./gradlew :probe:test                # tests skip only when ../EOB3 is missing
./gradlew :probe:run --args="census ../EOB3/EYE.RES ../eob3-work/census.json"
./gradlew :probe:run --args="natives ../EOB3/EYE.RES ../eob3-work/natives.json"
```

They run from the repository root, whatever directory Gradle is started from. `natives` writes the
runtime's native-function names by table slot, which the trace below needs.

### The harness

Needs Spice86 built at `../../old-games-tooling/Spice86` and Python 3.

```bash
tools/run-eob3.sh start      # stages ../eob3-work/run-NNN/cdrive, prints RUN_DIR= and MCP_PORT=
tools/run-eob3.sh status
tools/run-eob3.sh stop
python3 -I -m unittest discover -s tools -p 'test_*.py'
```

The emulator never sees `../EOB3`: each run gets a fresh copy, and the game's writes to its saves
land there.

### The reference fixtures

`fixtures/eob3/` holds what a reference run recorded: hashes of four screens and their palettes,
where the save the run makes differs from the shipped one, and every native call from boot to the
title menu. The screens themselves stay in `../eob3-work`. Each tool takes a fresh run:

```bash
tools/run-eob3.sh start && python3 -I tools/capture.py           # record screens and the save
tools/run-eob3.sh start && python3 -I tools/capture.py --check   # replay and compare: VERDICT SAME
tools/run-eob3.sh start && python3 -I tools/native_trace.py      # record the boot's native calls
```

Stop each run with `tools/run-eob3.sh stop` before starting the next. A capture takes a few minutes
and the trace under a minute.

## Credits

This project would not have been possible without the people who made the game's internals
readable.

- **John Miles**, who wrote AESOP and its runtime. His sources for the AESOP interpreter are what
  this runtime was checked against: what a native function does, how an object is laid out, how a
  save is written. They are used here as documentation rather than as a source of code.
- **[Spice86](https://github.com/OpenRakis/Spice86)** — a PC emulator built for reverse
  engineering, which ran the DOS game for the reference captures and traces.
- **[The Shikadi ModdingWiki](https://moddingwiki.shikadi.net/)** — community documentation of the
  XMIDI format the music is kept in.

And, of course, **SSI**, who made the game in 1993.

## Legal

This is a fan project for educational purposes. The game's own data files are not in this
repository — you need your own copy of the game to run it; see
[Getting the game data](#getting-the-game-data).

One thing derived from the game is here, because the tests need it: `fixtures/eob3/`, which holds
what a reference run of the original recorded — hashes of screens and palettes, where a save
differs from the shipped one, and the native calls made from boot to the title menu.

*Eye of the Beholder* and *Advanced Dungeons & Dragons* are trademarks of their respective owners;
this project is not affiliated with or endorsed by any of them.

## License

MIT, covering the code in this repository. The fixtures described above are derived from the
original game and are not ours to license.
