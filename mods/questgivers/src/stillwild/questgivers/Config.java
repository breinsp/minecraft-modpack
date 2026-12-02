package stillwild.questgivers;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Settings, read from config/questgivers.json. The file is created with defaults on first start. */
public final class Config {

    public static final class Llm {
        /**
         * How dialogue is written:
         * "cli"  the Claude Code command-line program, using the login of the user who runs the server (default);
         * "api"  the Claude API, with a key from the environment variable named in apiKeyEnv;
         * "auto" the command line if it is installed, otherwise the API;
         * "off"  villagers do not answer free talk.
         */
        public String mode = "cli";
        /** Command used to start Claude Code. Give a full path if it is not on the server's PATH. */
        public String cliPath = "claude";
        /** Model for the command line: an alias such as haiku, sonnet or opus, or a full model name. */
        public String cliModel = "sonnet";
        /**
         * Let the command-line model think before it answers. Sonnet at low effort thinks only when it needs
         * to and answers in three to five seconds either way. Haiku with thinking on deliberates over
         * everything it is told about the villager and takes half a minute: with "haiku", set this to false.
         */
        public boolean cliThinking = true;
        /** Model for the API. */
        public String model = "claude-opus-5-5";
        /** low, medium, high. Short dialogue rarely needs more than low. */
        public String effort = "low";
        /** Name of the environment variable holding the API key. The key itself never goes in this file. */
        public String apiKeyEnv = "ANTHROPIC_API_KEY";
        /** Language the villagers fall back to when it is unclear which one the player is using. */
        public String language = "English";
        /** One or two sentences of tone for the writer. */
        public String tone = "Quiet, weathered, understated. A cold and sparsely settled land. No modern words, no jokes about being in a game.";
        public int maxRequestsPerHour = 240;
        public int timeoutSeconds = 60;
    }

    public Llm llm = new Llm();
    /**
     * Port on this machine where the villagers' chat is answered. MCA Reborn's villagerChatAIEndpoint in
     * config/mca.json must point here: http://127.0.0.1:PORT/v1/chat/completions
     */
    public int chatPort = 8766;
    /**
     * Villagers offer the errands of the Village Bounties mod (deliver this, kill that) when the talk turns
     * to work. Off by default: villagers have stories instead, and the bounty boards still hold the errands.
     */
    public boolean villagersGiveJobs = false;
    /**
     * Some villagers have a trouble of their own and ask a traveller to see to it: a story in several steps,
     * built from their real family, real places nearby and other real villages, each step checked by the game.
     */
    public boolean storyQuests = true;
    /** One grown villager in this many has a trouble. */
    public int troubledOneIn = 3;
    /** In-game days before a villager whose trouble was settled has a new one for the same player. */
    public int daysBetweenStories = 3;
    /** How many jobs a villager has on offer at a time. */
    public int jobsOnOffer = 3;
    /**
     * Villagers know their own state and surroundings when they answer: health, what they hold, wear, carry
     * and trade, what they are doing, where home and work are, their family, who and what is nearby, and how
     * the traveller in front of them looks.
     */
    public boolean villagerSenses = true;
    /**
     * Have Claude write this world's history and the parts its place names are built from, once, when a
     * world without them first starts (two requests). Villagers then share that background, and every
     * region has a name. Nothing is written again afterwards.
     */
    public boolean worldLore = true;
    /** Show a region's name when a player walks into it. */
    public boolean regionTitles = true;
    /** Villagers know of real places in the wild and of other villages, and say where they lie. */
    public boolean rumours = true;
    /** A villager who likes a player well enough draws them a map to such a place, once a day. */
    public int heartsForAMap = 10;
    /**
     * How a player speaks to a villager changes how the villager regards them: their liking (MCA's
     * hearts), their mood, and through the game's own reputation the prices they ask.
     */
    public boolean talkHasConsequences = true;
    /** How many lines of earlier meetings a villager keeps in mind per player. */
    public int memoryLines = 12;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public static Config load(Path file) {
        try {
            if (Files.exists(file)) {
                Config c = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Config.class);
                if (c != null) {
                    if (c.llm == null) {
                        c.llm = new Llm();
                    }
                    return c;
                }
            }
            Config c = new Config();
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(c), StandardCharsets.UTF_8);
            return c;
        } catch (IOException | RuntimeException e) {
            QuestGivers.LOG.error("Could not read {}, using defaults: {}", file, e.toString());
            return new Config();
        }
    }
}
