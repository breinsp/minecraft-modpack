# Stillwild

A Minecraft 26.2 (Fabric) modpack built around atmosphere: wide, quiet wilderness from Lithosphere
and Still Life terrain, Distant Horizons, shaders, sound and particle ambience, and a light RPG
layer (Spell Engine classes, weightier melee, wildlife, ruins and dungeons). Life on the road is
covered too: cooking (Farmer's Delight), sleeping bags, campfires that heal and keep monsters
away, better riding and a horn that calls your horse, and a grave that keeps your things where
you died.

The landscape is made of vanilla blocks only. Underground, Create adds zinc ore and its layered
stone deposits, at Create's own settings.

For building and storage there is Create (water wheels, windmills, cogs, millstones and presses;
the Create Fly port for Fabric) and Tom's Simple Storage (one terminal for all connected chests;
its wireless terminals cannot be crafted, see `tools/limit_recipes.py`).

Status: version 0.2.0. The server set starts with every mod in the pack, and a client built from
the same lock file (the plain game folder, see below) has joined a test server and played. The
mods added in 0.2.0 (Create, Tom's Simple Storage, Farmer's Delight and the travel mods) have
only been checked on the server, and the .mrpack import has not been tried in a launcher yet.

## What you get

- `dist/Stillwild-0.2.0-client.mrpack` — the client pack. Import it in Modrinth App or Prism
  Launcher; the launcher downloads every mod, resource pack and shader from Modrinth.
- `dist/server/` — the server: mods, Fabric launcher, start scripts, the Still Life data pack for
  the world, and a README with the start-up order. **Read `dist/server/README.txt` before the
  first start; the order of steps matters.**

Neither is committed. Build them:

```
python tools/build_zshim.py           # compiles the helper mod (downloads a JDK 25 if needed)
python tools/build_questgivers.py     # compiles the villager voice mod
python tools/build_pack.py build      # client .mrpack, dist/server and the balance data pack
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

## Villagers

Every villager is a person: the pack uses MCA Reborn, which replaces villagers with named,
player-shaped people who have homes, jobs, moods and relationships. On top of that:

- **They defend themselves.** About a third of them are guards and archers with weapons and
  armour, and they attack every hostile creature, including the ones other mods add. The share
  and the gear are settings in `config/mca.json` on the server.
- **They talk.** Say a villager's name in chat near them and they answer, in character and aware
  of who they are, the weather, the time and what you said before. They also know their own
  situation: whether they are hurt, what they hold, wear, carry and sell, what they were doing,
  where home and work lie, their family by name, who is standing nearby, which monsters are in
  sight, and how you look. `/questgiver senses <villager>` shows an operator what a villager
  knows. `mods/questgivers`, a
  server-side mod written for this pack, answers MCA's chat requests on the server machine and
  has the replies written by Claude through the Claude Code command-line program, using the login
  of the account that runs the server. No API key is needed.
- **They have troubles, not errands.** About one grown villager in three has a trouble of
  their own and speaks of it when you ask after work. Each is a story in several steps, built
  from what is really there: their own dead by name, a real ruin, crypt or raiders' camp nearby,
  another real village. The game checks every step: reaching the place, the death of whoever
  holds it, the thing carried back, the letter delivered. You get a map on taking it on;
  `/quest` shows where it stands and `/quest drop` gives it up. A villager without a trouble
  points you to one who has. The delivery and hunting errands of Village Bounties stay on the
  boards in the villages.
- **They belong to a world.** When a world is first started, its history is written once: what
  the land is called, who settled it, what broke it, who holds power, what people believe and
  fear, and what they say about the ruins, towers and crypts in the wild. Every villager shares
  it. The same step produces the parts that place names are built from, so every region has a
  name, shown on screen when you first walk into it. `/questgiver world` shows the history.
- **They know the country.** When you come near a village, the server looks up the real
  structures around it (ruins, towers, crypts, raiders' camps, shrines, wrecks) and the other
  villages. A villager who tells you of a lighthouse an hour's walk north-east is telling the
  truth, and one who likes you well enough draws you a map to it, once a day.
  `/questgiver places <villager>` lists what a villager knows.
- **How you talk matters.** Each exchange can leave a villager thinking better or worse of you.
  That moves their liking for you in MCA's terms, their mood, and the prices they ask. Insults
  and threats are remembered. Pleasant talk only earns so much in one day.

**When Claude is called.** The villager mod calls Claude on exactly two occasions: once when a
world is set up, to write its history and name parts (two requests; again only if an operator
types `/questgiver world write`), and when a player says something to a villager (one request per
line spoken). A story is told inside such a reply: the reply in which the villager first speaks of
their trouble also carries the story's title, premise and names, and no request is made when a
step is reached or a foe dies. Nothing else calls it: no timers, no background jobs, no villagers who speak
unasked, no text prepared ahead of need. Region names, titles, the search for places, reputation
and maps all work from what is stored and from the game itself. `/questgiver status` shows how
many requests of each kind have been made since the server started.

Emeralds remain the currency.

MCA is toned down to fit the world: its voice clips are off, players keep their own skin
(MCA would otherwise draw them as a villager), its start-up "Destiny" screen is off, nobody is
born with dyed hair, and about a third of its outfits, the neon and candy-coloured ones, are
taken out of the wardrobe. `tools/pick_wardrobe.py` makes that choice from the textures and
writes it into the `stillwild_fixes` data pack; villagers that already exist keep what they
wear.

`mods/debugbridge` and `tools/bridge.py` are a development aid only (they let a script read the
screen and press buttons in a running client). They are not part of the pack.

## Trades and loot

`tools/build_balance_pack.py` runs as part of the build. It reads the villager trades and chest
loot of vanilla and of every mod in the pack and generates a world data pack:

- mod villagers pay vanilla rates for goods (one of them paid 8 emeralds for 6 iron ingots,
  where vanilla pays 1 for 4), and no item can be bought from one villager and sold to another
  at a gain;
- a few sales of end-game items are repriced or removed;
- fitting vanilla professions sell items of the pack's mods: waystone scrolls from clerics,
  the two compasses from cartographers, a backpack from leatherworkers, furniture from
  shepherds and wandering traders; butchers, fishermen and leatherworkers buy the game and
  fish that the creature mods add;
- the handful of structure chests that held far more end-game loot than anything in vanilla
  are thinned.

The magic mods already place their own gear in chests by tier, so that part is left alone.
`dist/balance-report.txt` lists every change. The rules are at the top of the script.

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

- Distant Horizons and Chunky must never be installed on the server together: Distant Horizons
  calls into Chunky before Chunky is ready and the server hangs or crashes. Create and
  pre-generate the world with Chunky, then swap it for Distant Horizons; the server README gives
  the steps. Distant Horizons is preset to show existing terrain only and never to generate.
- A villager's answer takes about four seconds, and each one is a request against the server
  owner's Claude usage.
- Villages generated before MCA Reborn was installed keep their vanilla villagers.
- Terrain generation is slow. Pre-generate before playing.
- Structure and creature mods other than Dungeons and Taverns and Towns and Towers have not been
  checked for whether they appear in every Still Life biome.
- No ArdaGrass (no 26.2 build); Fast Better Grass stands in for it.
- Moving to Minecraft 26.3 or later needs a much larger conversion of Still Life, because 26.3
  changed the world-generation data format.
