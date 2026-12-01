# Atmosphere modpack — design

Date: 2026-11-30
Status: version 0.1.0 of the pack is built from this design (see the repository README). The
owner asked for the pack to be built without further review rounds; open points are listed in
the README under "Known limits".

## Intent

A Minecraft modpack for a small group of friends to share one world. The point of the
pack is atmosphere: the feeling of a large, cold, quiet wilderness that is worth walking across.
The reference is Skyrim, explicitly its atmosphere and not its content.

What "atmosphere" means here (the builder's reading; "sparse and lonely" was chosen for the world,
the other points are not yet confirmed):

- Scale and quiet: mountains on the horizon that you can actually reach, long stretches with nobody around.
- Weather and light: valley fog, snow, storms, dark nights, warm firelight indoors.
- Sound: wind, cave echo, footsteps that change with the ground, sparse music.
- Old things in the landscape: ruins and towers you spot from far away and decide to visit.
- Lived-in settlements: villagers with names and routines.

## Decisions

- **Minecraft 26.2 on Fabric, with a private port of Still Life 0.3.** The path there: the first
  wish was the latest version (26.3); Still Life has no 26.3 build and 26.3 rewrote the world-generation
  data format, so a port would mean converting about 1,300 files. 1.21.1 was chosen briefly, then
  a port attempt was requested. The attempt showed 26.2 still uses the old format with a handful of
  changes, the port worked there, and 26.2 was chosen.
- Atmosphere, not Skyrim content.
- A shared world for a small group. All players are on gaming PCs. Hosting is handled separately
  and is not covered here.
- Textures: detailed but still Minecraft-like, not photoreal.
- Vanilla villagers for now.
- World: sparse and lonely.
- Liked reference list: ArdaGrass, Continuity, Distant Horizons, Iris, Lithosphere, Still Life,
  Sodium, Xaero's World Map, Mod Menu, Roughly Enough Items, Bliss shader (Ardacraft edit).
- No Conquest Reforged or its sub-mod Hearthfire, and in general no mods that add thousands of
  blocks or block variants for decoration or world generation.
- Commit and push as the work progresses. The repository is public: no names or personal
  details in tracked files.

The original wishlist: Distant Horizons; realistic biome generation that makes good
use of it; shaders and high-resolution texture packs; ambience (sound effects, particles etc.);
exploration mods; NPCs that give procedural quests (LLM-based dialogue and backstory?); magic;
new mobs; "it should all work seamlessly".

## Goals

1. One world, several players, on Minecraft 26.2.
2. Terrain built for long sightlines, with Distant Horizons showing it.
3. A full visual preset (shaders, PBR textures) for the main gaming PC, and a light preset for anyone
   who wants more frames.
4. Sound and particle ambience on by default.
5. Things to find: structures, ruins, dungeons, villages.
6. Magic, melee combat with weight, and new creatures.
7. Seamless: installs from one file, starts without errors, one consistent look, no duplicated
   systems, configs already tuned.

## Non-goals

- Skyrim content (draugr, shouts, Skyrim-style HUD, dragons).
- The LLM quest-giver NPC mod. It is a separate project that comes after this pack is playable and
  gets its own design. This pack only has to leave room for it (see "Room for the NPC mod").
- Server hosting. The pack delivers a server-side mod set and the steps to create the world.
- Tech, automation or factory mods.
- NeoForge.
- Minecraft 26.3 or later, until Still Life has an official build there or the larger conversion
  is done as its own piece of work.

## Anti-goals (would make it a failure even if it runs)

- Block bloat: no mod whose main contribution is a large block palette (Conquest Reforged and its
  sub-mods, Biomes O' Plenty and similar). World generation should work with vanilla blocks.
- A kitchen-sink pack. Every mod must serve the brief; target is roughly 80 to 110 mods including
  libraries and performance mods.
- Visual clash, such as modded items or mobs standing out against the chosen textures.
- A world so full of structures that the wilderness stops feeling empty.
- Depending on a mod that corrupts or bricks the shared world.
- A Still Life port that loads but generates something other than Still Life. Loading without
  errors is not evidence; only comparison against the original is.

## Constraints

- **Main gaming PC:** a current mid-range machine (8 cores, 32 GB RAM, 16 GB graphics card).
  Monitor resolution not known.
- **Other players' PCs:** gaming PCs (dedicated graphics card, 16 GB RAM or more).
- **The development machine is not the gaming PC.** It has plenty of CPU and RAM but an old
  graphics card. Server-side checks run there; how the game looks and performs on the full preset
  must be judged on the gaming PC by the owner.
- **Licences:** Still Life, Lithosphere, Bliss and many texture packs are all-rights-reserved or
  custom-licensed. The repo never contains their files or converted copies of them. The converter
  and the helper mod are our own code and are committed; the converted Still Life pack exists only
  on the owner's machines and server.
- **Minecraft 26.x needs Java 25.**
- **Mods without a 26.2 Fabric build** (checked on Modrinth 2026-11-30): ArdaGrass (1.21.1 only,
  MIT, source available), More Density Functions (ends at 1.21.11), AdventureZ, RpgDifficulty,
  Dynamic Surroundings, Noisium, YUNG's Better Dungeons, When Dungeons Arise, Simply Swords,
  Aquamirae, Bosses of Mass Destruction, Iron's Spells, Cataclysm, Epic Fight, Mowzie's Mobs.
- **Still Life replaces every vanilla surface biome** and must not be combined with other biome
  mods. Its page lists built-in compatibility only for Dungeons and Taverns and Towns and Towers.
  Any other structure or creature mod may fail to generate or spawn in its biomes until the
  biomes are added to the right tags.

## Approaches considered

1. **Curate from scratch, versions pinned in the repo (chosen).** Each mod is picked against the
   brief. More work up front, full control over what is in the world, reproducible builds.
2. **Fork an existing pack.** No existing pack combines this terrain, Distant Horizons and a
   vanilla-block world; a fork would mostly be removal work.
3. **Use an existing Skyrim-style pack.** They are content-heavy and built on other terrain;
   ruled out by "atmosphere, not content" and by the terrain choice.

For the version, three options were weighed: 26.3 with a full conversion of Still Life (days of
work, fidelity only checkable by eye), 1.21.1 with the official but older Still Life 0.1.1 and the
widest mod choice, and 26.2 with a small private port of Still Life 0.3. 26.2 was chosen.

## What the port test established (2026-11-30)

Test harness and results are in `spike/` (scripts and helper mod committed, downloads and worlds
git-ignored).

- Minecraft 26.3 changed the format of features, carvers, noise definitions, density functions,
  noise settings and biomes. Minecraft 26.2 changed only biomes (effects moved to attributes) and a
  few feature details.
- Still Life 0.3 runs on 26.2 with:
  - a helper mod (`spike/zshim`) that registers the `moredfs:z` density function and restores the
    removed `minecraft:random_patch` feature type (checked against the 1.21.8 bytecode);
  - a converter (`spike/scripts/port_still_life.py`) that rewrites biome effects, tree
    `dirt_provider`/`force_dirt` into `below_trunk_provider`, untyped rule-based block providers,
    `alter_ground` providers (must carry their own "only replace ground" condition in 26.x),
    giant mushroom `can_place_on`, wrapped number providers, the `chain` to `iron_chain` rename,
    wolf variant baby textures, one reference to a biome that does not exist, the pack metadata,
    and merges Still Life's climate functions, spawn target and surface rule into Lithosphere's
    26.2 noise settings.
- Pair it with **Lithosphere 1.8.2**, the version Still Life 0.3 was written for. Lithosphere 1.9
  reworked mountains and rivers and has not been compared.
- Compared with the unmodified Still Life 0.3 on 1.21.8, same seed, 1.76 million columns around
  spawn: surface biome identical in 100% of columns; highest point y=145 in both; land height
  percentiles equal within one block; tree cover 75.3% vs 75.8%; mean canopy height 19.9 vs 20.0.
  Individual trees stand in different places.
- Compared again at 18 latitudes from arctic to tropical (z -14000 to 24500 at x 1552, 30,233
  chunks, 7.7 million columns, 40 surface biomes): surface biome identical in 99.9997% of columns;
  mean heights per biome within 0.5 blocks; nothing reaches the sky in either world; both worlds
  contain the same 376 block types apart from the renamed chain. Full report in
  `spike/results/`. One possible small difference: stripped jungle logs occur in about 1.5 times
  as many chunks in the port (51 vs 32 chunks), which may be chance.
- Not yet verified: the remaining surface biomes (126 of 166 have not appeared in a
  test area yet), the in-game look, structures, joining with a client, C2ME.
- Known side effect: 26.2 logs an "unsafe terrain read" error for wide feature groups, a new
  diagnostic. Generation completes, but the log grows fast (about 705,000 lines for 30,000
  chunks), so the server needs a log filter before the real world is pre-generated.
- Speed on the development machine without C2ME: about 26 chunks per second on forested land.
- Distant Horizons 3.3.3 on the server makes creating a new world hang with this terrain (a chunk
  fails after 30 seconds during spawn search, also with its own generator switched off). On an
  existing world it starts and Chunky pre-generation runs. The server set therefore ships it in
  a separate folder to be added after world creation, preset to `PRE_EXISTING_ONLY`.

## Design

### Layers

Every mod is tagged client, server or both. The server set is the "both" and "server" mods; the
client set is "both" and "client".

Candidates below had a Minecraft 26.2 Fabric build on Modrinth on 2026-11-30 unless marked.
Resource packs, shaders, Mod Menu and Roughly Enough Items were not checked for 26.2 specifically.

| Layer | Purpose | Candidates |
|---|---|---|
| Performance | Headroom for everything else | Sodium, Lithium, FerriteCore, ImmediatelyFast, Entity Culling, C2ME (alpha on 26.2), Immersive Optimization, Chunky (pre-generation) |
| Far terrain | See the world | Distant Horizons on client and server. Its page states that with DH on both sides the server sends distant terrain to each player. |
| Terrain | Shape of the world | Lithosphere 1.8.2 + Lithostitched for landforms, the private Still Life 0.3 port for biomes, and our helper mod. No other biome or terrain mod. |
| Structures | Things to find | Dungeons and Taverns and Towns and Towers (both supported by Still Life). Further candidates, each to be proven to generate in Still Life biomes: Structory + Structory Towers, Moog's Voyager Structures, Explorify, Better Archeology, The Graveyard. Sparse Structures to control density. |
| Light and textures | The look | Iris; Bliss as the first shader candidate (the reference list uses an "Ardacraft edit" of Bliss, source not found yet), Complementary Unbound and Photon as comparisons. PBR textures that keep the vanilla style: Pixlli, rotrBLOCKS, PrettyRealistic PBR, Faithful 64x. Connected grass as in ArdaGrass: port it (MIT) or use the Fast Better Grass resource pack. Continuity, Fresh Animations with Entity Model/Texture Features. |
| Sound | The feel | Sound Physics Remastered, AmbientSounds, Presence Footsteps, Cool Rain |
| Particles and weather | The feel | Particle Rain, Subtle Effects, Falling Leaves, Wakes, Visuality, LambDynamicLights |
| Magic | Gameplay | Spell Engine with the RPG Series: Wizards, Paladins & Priests, Rogues & Warriors, Archers, Runes, Jewelry, Skill Tree, Arsenal, Armory, Relics, Village Taverns |
| Combat | Gameplay | Better Combat, Combat Roll |
| Creatures | Gameplay | Naturalist (wildlife), The Graveyard, Variants&Ventures, Friends&Foes, Mutant Monsters. Each must pass the visual-clash check and be proven to spawn in Still Life biomes. |
| Villagers | Lived-in settlements | Changed 2026-12-01: MCA Reborn replaces all villagers; a third are armed guards and archers. The pack's own mod gives them their voice (Claude, through the Claude Code CLI) and lets them hand out Village Bounties jobs. Emeralds stay the currency; a generated data pack balances trades and loot. |
| Travel and interface | Exploration | Xaero's World Map, Waystones, Nature's Compass, Explorer's Compass, Traveler's Backpack, Lootr, Shoulder Surfing Reloaded, Not Enough Animations, First-person Model, Mod Menu, Roughly Enough Items |

The table is a candidate list, not the final list. The builder cuts it down by the rules below.
Axiom from the reference list is left out (a building tool, not needed to play).

### Selection rules

- A candidate is dropped if it fails to start with the rest, adds a large block palette, or
  clashes visually under the full preset.
- Where two candidates do the same job, keep one.
- A mod that is a beta or looks abandoned is allowed only if a world created with it still loads
  after the mod is removed. Still Life and the helper mod are the exception: the world depends on
  them by design.

### World

- Lithosphere gives continents, mountain ranges, river valleys and big lakes; Still Life replaces
  the surface biomes with denser, more natural ones using only vanilla blocks, and makes climate
  follow latitude (colder towards one end of the Z axis).
- **Terrain is proven before anything else is added.** The port must be compared with the
  original on 1.21.8 across several latitudes, so that cold, dry and tropical biomes are covered:
  same surface biomes, same height statistics, same vegetation density, same set of block types,
  no blocks in the sky. Every difference is explained or fixed. Then the owner looks at it in-game.
- Sparse and lonely: mostly cold and temperate wilderness. Because climate follows latitude, the
  spawn latitude largely decides this; choose seed and spawn for it.
- A small custom data pack adds Still Life's biomes to the biome tags that structure and creature
  mods rely on, so the kept candidates actually appear.
- Structure density is turned down with Sparse Structures so ruins are events, not wallpaper.
- Terrain and structure settings cannot change once the shared world exists. They are frozen
  before the real world is created.

### Visual presets

- **Full:** shaders on, PBR textures, long Distant Horizons range. Sized for the main gaming PC.
- **Light:** no shader or a low shader profile, vanilla-resolution textures, shorter Distant
  Horizons range. Same mods, same world.

A preset is a set of client settings and enabled packs, not a different mod list, so both can join
the same server.

The choice of shader and texture pack is a matter of taste and is the owner's. The builder prepares
two or three shader and texture combinations; the owner looks at them in the same spot in the
world and picks.

### Room for the NPC mod

The later quest-giver mod will run on the server and attach quests to its own characters and to
nearby structures. To keep that open, the pack does not include a quest system that owns villager
interaction.

### Repository and delivery

- The pack is defined as text in this repo with every mod version pinned (packwiz or an
  equivalent tool; builder's choice).
- The helper mod and the Still Life converter move from `spike/` into proper places in the repo,
  with a build that does not depend on a hand-prepared test server.
- Outputs: one client pack file importable into Modrinth App or Prism Launcher, and one server
  mod set with start scripts for Windows and Linux. The converted Still Life pack is produced
  locally by running the converter on a downloaded Still Life 0.3 and is delivered to the server
  outside the repo.
- Custom configs and the custom data pack live in the repo next to the pack definition.
- A short README says how to install the client pack, how to apply the two presets, how to build
  the Still Life port, and the steps to create and pre-generate the world.

## How we know it works

On the development machine (automated):

- The pack definition resolves; every mod downloads.
- The port comparison against the 1.21.8 original passes across latitudes (see World).
- A dedicated server with the server set starts, generates a world, pre-generates a small area and
  stops, with no errors in the log other than the known "unsafe terrain read" diagnostic.
- Each kept structure and creature mod is shown to generate or spawn in the test world.
- If possible, the client boots there too as a start-up smoke test.

On the gaming PC (by the owner, with a checklist the builder writes):

- The client pack imports and joins the server.
- Full preset holds a comfortable frame rate at the monitor's resolution. Target 60 fps; the real
  number is measured, then settings are tuned.
- Light preset runs with shaders off.
- The atmosphere walk: stand on a mountain and look at the horizon, sit through a storm, walk into
  a cave, enter a village at night, find a ruin from a distance. Each should feel right.

## Working assumptions (builder's calls)

- **Server sizing:** tune for the hardest case: the server shares the gaming PC with a
  full-preset client, 2 to 5 players.
- **Review rounds:** assume few, large rounds. Cut candidates on paper and with server and
  start-up tests first, then give the owner one comparison session for the look (shader, textures,
  terrain) and one for play feel, each with a checklist. Screenshots and logs come back.
- **Updates:** hand-off by pack file for now. Publishing the pack anywhere is the owner's decision.
  Presets must survive a re-import, so keep them as separate settings files with a one-line apply step.
- **Pre-generation:** the real world is pre-generated with Chunky before play, because Still Life
  generates slowly. Whether C2ME speeds it up safely is tested first.

## Left to the builder

- Final mod list within the rules above, and exact versions.
- All config values.
- Pack tooling and repo layout.
- Whether to port ArdaGrass or use Fast Better Grass.
- Order of work, as long as terrain is proven first and a startable server exists early and stays
  startable.

## Builder's calls made in this document (for the owner to check)

- The five-point reading of "atmosphere".
- Curating from scratch instead of forking a pack.
- Two visual presets instead of one fixed look.
- Roughly 80 to 110 mods as the size limit.
- Keeping the quest-giver NPC mod out of this pack.
- Leaving out Axiom.
- Pairing the port with Lithosphere 1.8.2 instead of the newer 1.9.
- Writing a small data pack so other mods' structures and creatures appear in Still Life biomes.
