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
         * "off"  always the written templates.
         */
        public String mode = "cli";
        /** Command used to start Claude Code. Give a full path if it is not on the server's PATH. */
        public String cliPath = "claude";
        /** Model for the command line: an alias such as haiku, sonnet or opus, or a full model name. */
        public String cliModel = "haiku";
        /** Model for the API. */
        public String model = "claude-opus-5-5";
        /** low, medium, high. Short dialogue rarely needs more than low. */
        public String effort = "low";
        /** Name of the environment variable holding the API key. The key itself never goes in this file. */
        public String apiKeyEnv = "ANTHROPIC_API_KEY";
        /** Language the characters speak. */
        public String language = "English";
        /** One or two sentences of tone for the writer. */
        public String tone = "Quiet, weathered, understated. A cold and sparsely settled land. No modern words, no jokes about being in a game.";
        public int maxRequestsPerHour = 240;
        public int timeoutSeconds = 60;
    }

    public Llm llm = new Llm();
    public int npcsPerVillage = 2;
    public int villageSearchRadius = 64;
    /** How many jobs a character has on offer at a time. */
    public int jobsOnOffer = 3;
    /** How far from home a character strolls, in blocks. 0 makes them stand still. */
    public int wanderRadius = 7;
    /** Seconds between unprompted remarks to a player standing nearby. 0 switches them off. */
    public int remarkEverySeconds = 75;
    /** How many lines of a conversation a character keeps in mind per player. */
    public int memoryLines = 10;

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
