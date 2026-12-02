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

5. VILLAGERS (MCA Reborn, voiced by Claude)
   Every villager is a named person (MCA Reborn). About a third are guards and archers who carry
   weapons and armour and attack monsters. Guard share, their gear per village level and what
   they attack are in config/mca.json (guardSpawnFraction, guardEquipment, archerEquipment,
   guardsTargetMonsters). Villages generated before MCA Reborn was installed keep their old
   villagers; new ones, and villagers born or cured later, are converted.

   Talking: say a villager's name in chat while standing near them, or interact with them first
   and then just type. They answer in chat.

   Stories: about one grown villager in three has a trouble of their own and speaks of it when
   asked after work. It is a story in several steps (go to a real place nearby, deal with
   whoever holds it, bring something back, carry a letter to another village), and the game
   checks each step. "/quest" shows a player where their story stands, "/quest drop" gives it
   up. As an operator, "/questgiver troubled" names the troubled villagers near you. Where the
   difficulty is Peaceful, the step of killing whoever holds a place is skipped. Settings in
   config/questgivers.json: "storyQuests", "troubledOneIn", "daysBetweenStories".

   The delivery and hunting errands of the Village Bounties mod stay on the bounty boards in
   the villages. Set "villagersGiveJobs" to true if villagers should offer those in talk too.

   What they say is written through the Claude Code command-line program. Install Claude Code on
   the server machine and log in once as the user that runs the server (run "claude" in a
   terminal). No API key is needed. Each answer takes about four seconds and uses the usage
   allowance of that login. The program is started with all of its tools switched off, so what
   players type can only ever produce text. Without it, villagers do not answer free talk;
   everything else works.

   config/mca.json points the villagers' chat at this machine (villagerChatAIEndpoint, port
   8766); config/questgivers.json holds the other side: "chatPort" (keep both the same),
   "villagersGiveJobs", "villagerSenses" (villagers know their own health, belongings, trades,
   family and surroundings when they answer), and under "llm": "mode" (cli, api, auto, off),
   "cliModel" (sonnet by default; haiku, opus), "cliThinking" (on by default; set it to false
   when you switch to haiku, which otherwise takes half a minute per answer), "language",
   "tone", "maxRequestsPerHour".

   As an operator, "/questgiver senses <villager>" shows what a villager knows about itself at
   that moment, for example "/questgiver senses @e[type=mca:female_villager,sort=nearest,limit=1]".

   THE WORLD'S HISTORY. The first time the server starts a world with Claude Code available, the
   mod has the world's history and the parts of its place names written (two requests, about a
   minute, in the background; the log says when it is done). It is stored in
   world/data/questgivers.json and never written again by itself. "/questgiver world" shows it;
   "/questgiver world write" has it written anew, which also renames every region. Do this
   before people start playing, not after. Settings: "worldLore", "regionTitles", "rumours"
   (villagers tell of real places and other villages), "heartsForAMap", "talkHasConsequences".

   WHEN CLAUDE IS CALLED. Only on two occasions: that one-time writing of the world's history,
   and when a player says something to a villager (one request per line). Nothing else calls
   it: no timers, no background jobs. "/questgiver status" shows the count of each since start.

   When a player first comes near a village, the server searches the land around it for real
   structures the villagers can speak of. That is the game's own search, not Claude. It runs in
   small pieces for up to half a minute, once per village, and is fastest where the world has
   been pre-generated.

6. TRADES AND LOOT
   world/datapacks/stillwild_balance is generated by the build from the mods in the pack. It
   brings what mod villagers pay for goods down to vanilla rates, closes buy-here-sell-there
   emerald loops, adds trades for items of the pack's mods and thins a few structure chests that
   were far more generous than anything in vanilla. balance-report.txt next to the server
   folder lists every change. Keep the data pack in the world folder together with still_life
   and stillwild_fixes.

Do not add other biome or terrain mods: Still Life replaces every surface biome and must not be
combined with them. The world cannot be switched to different terrain mods later.
