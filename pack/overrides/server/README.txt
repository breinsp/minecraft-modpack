Stillwild server set (Minecraft 26.2, Fabric)

You need Java 25 or newer.

Follow these steps in order. The order matters.

1. CREATE THE WORLD
   Keep the folder world/datapacks/still_life in place. It is the terrain's biome pack and must
   be present BEFORE the world is created. (For a different world folder name, move the
   datapacks folder into it first.)
   Start with start.bat / start.sh, accept the EULA in eula.txt, start again and wait for "Done".
   Do not move anything out of add-after-world-creation/ yet.

2. PRE-GENERATE
   From the server console, generate the area you want to play in:
       chunky radius 3000
       chunky start
   Generation is slow by design of the terrain (dense vegetation). A radius of 3000 blocks is
   about 140,000 chunks; expect a few hours. Wait until Chunky reports the task finished.
   Recommended: set the world border to the same size so nobody walks into ungenerated land:
       worldborder set 6000

3. SWAP CHUNKY FOR DISTANT HORIZONS
   Stop the server. Move the Chunky jar OUT of mods/ and the Distant Horizons jar from
   add-after-world-creation/ INTO mods/, then start again.
   Never run the two together: with both installed the server crashes or hangs whenever a chunk
   loads during start-up (while creating the world, or later because of a force-loaded chunk).
   To pre-generate more land later, swap them back for that session.
   config/DistantHorizons.toml is preset so that Distant Horizons only shows terrain that
   already exists and never generates terrain itself. Leave that setting alone.

4. PLAYERS
   Players install the client pack file (.mrpack) with Modrinth App or Prism Launcher.

5. VILLAGE CHARACTERS (optional: let Claude write what they say)
   The questgivers mod puts two characters in each village. They walk about, talk and hand out
   the jobs of the Village Bounties mod. Without further setup they use written lines.
   To have Claude write their dialogue, set the environment variable ANTHROPIC_API_KEY before
   starting the server. Model, language, tone and limits are in config/questgivers.json.
   The default model is claude-opus-5-5; a refused request falls back to another model on the
   API side. For lower cost set "model" to "claude-haiku-5-5".

Do not add other biome or terrain mods: Still Life replaces every surface biome and must not be
combined with them. The world cannot be switched to different terrain mods later.
