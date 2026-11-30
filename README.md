# Stillwild

A Minecraft 26.2 (Fabric) modpack built around atmosphere: wide, quiet wilderness from Lithosphere
and Still Life terrain, Distant Horizons, shaders, sound and particle ambience, and a light RPG
layer (Spell Engine classes, weightier melee, wildlife, ruins and dungeons).

World generation uses vanilla blocks only. No mods that add large block palettes.

Status: version 0.1.0. The server set has been started and pre-generated on a test machine, and a
client built from the same lock file (the plain game folder, see below) has joined it and played.
The .mrpack import itself has not been tried in a launcher yet.

## What you get

- `dist/Stillwild-0.1.0-client.mrpack` — the client pack. Import it in Modrinth App or Prism
  Launcher; the launcher downloads every mod, resource pack and shader from Modrinth.
- `dist/server/` — the server: mods, Fabric launcher, start scripts, the Still Life data pack for
  the world, and a README with the start-up order. **Read `dist/server/README.txt` before the
  first start; the order of steps matters.**

Neither is committed. Build them:

```
python tools/build_zshim.py           # compiles the helper mod (downloads a JDK 25 if needed)
python tools/build_pack.py build      # client .mrpack and dist/server from pack/lock.json
python tools/make_still_life_port.py  # converts Still Life 0.3 into dist/server/world/datapacks
```

Requirements: Python 3.11 or newer and `curl`. Everything else is downloaded into `.cache/`.

For the official Minecraft launcher, which cannot import `.mrpack`: run
`python tools/build_pack.py client`, install the Fabric loader for the pack's Minecraft version,
and set that profile's game directory to `dist/client`.

## Client notes

- Shaders are on by default (Bliss). Toggle with `K`, pick another pack with `O`. Complementary
  Unbound and Photon are installed as alternatives.
- Fresh Animations and Fast Better Grass are enabled. Two PBR texture packs (Pixlli, rotrBLOCKS)
  are installed but off: enable one under Options > Resource Packs and keep the one you prefer.
- For a weaker PC: turn shaders off, leave the PBR packs off, and lower the Distant Horizons
  quality preset in its settings.
- Distant terrain comes from the server and covers the pre-generated area.

## Still Life on 26.2

Still Life 0.3 was made for Minecraft 1.21.5 to 1.21.8 and is all-rights-reserved. This repo
contains no Still Life or Lithosphere files. It contains:

- `tools/port_still_life.py` — a converter for the data format changes between 1.21.8 and 26.2;
- `mods/zshim` — a small server-side helper mod: the `moredfs:z` density function, the
  `random_patch` feature type that 26.x removed, and a filter for one very noisy log message.

`make_still_life_port.py` downloads Still Life from Modrinth on your machine and converts it for
your own server. Do not publish or pass on the converted pack.

The port was compared against the original on 1.21.8 with the same seed (see
`docs/superpowers/specs/` and `spike/results/`): identical surface biomes, heights and block types
across 18 latitudes. 40 of the 166 surface biomes appeared in those test areas; the rest are
converted the same way but were not compared.

## Changing the pack

Edit `pack/manifest.toml`, then:

```
python tools/build_pack.py resolve    # rewrites pack/lock.json with exact versions and hashes
python tools/build_pack.py build
```

Do not add other biome or terrain mods, and do not change the terrain mods once the shared world
exists.

## Known limits

- Distant Horizons cannot be present while the world is first created (world creation hangs). The
  server README covers this. It is preset to show existing terrain only and never to generate.
- Terrain generation is slow. Pre-generate before playing.
- Structure and creature mods other than Dungeons and Taverns and Towns and Towers have not been
  checked for whether they appear in every Still Life biome.
- No ArdaGrass (no 26.2 build); Fast Better Grass stands in for it.
- Moving to Minecraft 26.3 or later needs a much larger conversion of Still Life, because 26.3
  changed the world-generation data format.
