Stillwild server set (Minecraft 26.2, Fabric)

You need Java 25 or newer.

Follow these steps in order. The order matters.

1. CREATE THE WORLD
   Keep the folder world/datapacks/still_life in place. It is the terrain's biome pack and must
   be present BEFORE the world is created. (For a different world folder name, move the
   datapacks folder into it first.)
   Start with start.bat / start.sh, accept the EULA in eula.txt, start again and wait for "Done".
   Do not move anything out of add-after-world-creation/ yet: Distant Horizons makes world
   creation hang with this terrain.

2. PRE-GENERATE
   From the server console, generate the area you want to play in:
       chunky radius 3000
       chunky start
   Generation is slow by design of the terrain (dense vegetation). A radius of 3000 blocks is
   about 140,000 chunks; expect a few hours. Wait until Chunky reports the task finished.
   Recommended: set the world border to the same size so nobody walks into ungenerated land:
       worldborder set 6000

3. ADD DISTANT HORIZONS
   Stop the server, move the jar from add-after-world-creation/ into mods/, start again.
   config/DistantHorizons.toml is preset so that Distant Horizons only shows terrain that
   already exists and never generates terrain itself. Leave that setting alone.

4. PLAYERS
   Players install the client pack file (.mrpack) with Modrinth App or Prism Launcher.

Do not add other biome or terrain mods: Still Life replaces every surface biome and must not be
combined with them. The world cannot be switched to different terrain mods later.
