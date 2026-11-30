# Still Life port test

Throwaway harness that showed Still Life 0.3 (made for Minecraft 1.21.5 to 1.21.8) can run on
Minecraft 26.2. Results are summarised in
`docs/superpowers/specs/2026-11-30-atmosphere-modpack-design.md`.

Still Life and Lithosphere are all-rights-reserved. Nothing of theirs is in this repo, and the
converted pack must not be published.

## What is here

- `zshim/` — helper mod: the `moredfs:z` density function and the removed `random_patch` feature type.
- `scripts/fetch.py` — downloads a server, mods, Still Life and a JDK into `dl/`.
- `scripts/port_still_life.py` — converts an unpacked Still Life 0.3 to the 26.2 format.
- `scripts/build_and_run.sh` — compiles the helper mod, converts, resets the test world, starts the server.
- `scripts/pregen_run.py` — starts a server, pre-generates a square with Chunky, stops it.
- `scripts/worldmap.py` — biome census, height statistics and a top-down PNG from region files.
- `scripts/schemadiff.py` — summarises format differences between two vanilla server jars.
- `scripts/errsum.py`, `scripts/waitlog.py`, `scripts/rcon.py` — log and server helpers.

The scripts expect to be run from this directory and assume the folder layout the first run
created (`dl/`, `work/`, `tools/`, `server-26.2/`, `server-1.21.8/`). They are not yet a clean
build; that is part of the pack work.
