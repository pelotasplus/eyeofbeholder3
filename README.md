# eyeofbeholder3

Research toward a recreation of Eye of the Beholder III. For now it holds a probe that reads the
game's own files and a harness that drives the DOS game under the Spice86 emulator.

No game data is in this repository, and nothing may be added: `./gradlew checkNoGameData` (part of
`check`) fails if a game file, a save, an emulator dump or anything over 2 MB is tracked.

## The game data

Put your own copy of the game next to this checkout, so the layout is:

```
eob/
├── EOB3/          # EYE.RES, AESOP.EXE, SAVEGAME/, … — read only
├── eob3-work/     # emulator runs, dumps, captures (EOB3_WORK overrides)
└── eyeofbeholder3/
```

## The app

Stage `EYE.RES` into the git-ignored Compose resources folder, then run desktop or web:

```bash
./gradlew :app:stageGameData                     # copies ../EOB3/EYE.RES (-PeobGame=<dir> overrides)
./gradlew :app:run                               # desktop
./gradlew :app:wasmJsBrowserDevelopmentRun       # web
./gradlew :androidApp:assembleDebug              # android
./gradlew :app:compileKotlinIosSimulatorArm64    # iOS
```

## The agent server (MCP)

A headless stdio MCP server drives the engine directly (`start`, `state`, `screenshot`, `move`, `click`, `key`, `tick`, `save_list`):

```bash
./gradlew :agentServer:installDist
agentServer/build/install/eob3-agent/bin/eob3-agent ../EOB3
```

## The probe

```bash
./gradlew :probe:test                # tests skip only when ../EOB3 is missing
./gradlew :probe:run --args="census ../EOB3/EYE.RES ../eob3-work/census.json"
./gradlew :probe:run --args="natives ../EOB3/EYE.RES ../eob3-work/natives.json"
```

They run from the repository root, whatever directory Gradle is started from. `natives` writes the
runtime's native-function names by table slot, which the trace below needs.

## The harness

Needs Spice86 built at `../../old-games-tooling/Spice86` and Python 3.

```bash
tools/run-eob3.sh start      # stages ../eob3-work/run-NNN/cdrive, prints RUN_DIR= and MCP_PORT=
tools/run-eob3.sh status
tools/run-eob3.sh stop
python3 -I -m unittest discover -s tools -p 'test_*.py'
```

The emulator never sees `../EOB3`: each run gets a fresh copy, and the game's writes to its saves
land there.

## The reference fixtures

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
