#!/usr/bin/env bash
#
# Run Eye of the Beholder III's DOS executable under Spice86, against a fresh copy of the game.
#
#   tools/run-eob3.sh start [--dry-run] [Spice86 options...]
#   tools/run-eob3.sh status
#   tools/run-eob3.sh stop
#
# start copies ../EOB3 into ../eob3-work/run-NNN/cdrive (EOB3_WORK and EOB3_GAME override), starts
# the emulator paused on AESOP.EXE, and prints RUN_DIR= and MCP_PORT=. --dry-run stages and prints
# without starting anything.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
exec python3 -I "$HERE/spice86_mcp.py" "$@"
