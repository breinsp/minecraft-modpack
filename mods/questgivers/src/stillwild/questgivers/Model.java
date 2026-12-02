package stillwild.questgivers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Plain data that is saved to the world folder as JSON. */
public final class Model {

    /** What one villager remembers about one player. */
    public static final class Memory {
        public int jobsDone;
        public List<String> lines = new ArrayList<>(); // the last few things said and done, oldest first

        /** In-game day on which {@link #warmth} was last counted, and how much goodwill talk has earned that day. */
        public long warmthDay = -1;
        public int warmth;
        /** In-game day on which this villager last drew the player a map. */
        public long mapDay = -1;
        /** Stories this player has settled for this villager, and the in-game day the last one ended. */
        public int storiesDone;
        public long storyDay = -1;

        /** True while the villager's last trouble was settled too recently for them to have a new one. */
        public boolean finished(long day, int daysBetween) {
            return storyDay >= 0 && day - storyDay < daysBetween;
        }

        public void remember(String line, int keep) {
            lines.add(line);
            while (lines.size() > keep) {
                lines.remove(0);
            }
        }
    }

    /**
     * The background of this world: who lives in it, what happened, what people believe, and the word
     * parts its place names are built from. Written once when the world is set up.
     */
    public static final class Lore {
        public String realm = "";
        public String people = "";
        public String history = "";
        public String powers = "";
        public String faith = "";
        public String dangers = "";
        public String sayings = "";
        /** kind of place (tower, ruin, crypt, ...) -> what people say about such places */
        public Map<String, String> beliefs = new HashMap<>();
        /** kind of country (forest, moor, ...) -> first and second parts of place names */
        public Map<String, List<String>> first = new HashMap<>();
        public Map<String, List<String>> second = new HashMap<>();

        public boolean hasNames() {
            return !first.isEmpty() && !second.isEmpty();
        }
    }

    /** A real place in the world that villagers nearby can speak of. */
    public static final class Spot {
        public String kind;
        public String name;
        public int x;
        public int y;
        public int z;

        public Spot() {
        }

        public Spot(String kind, String name, int x, int y, int z) {
            this.kind = kind;
            this.name = name;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    /** One step of a story: something the game itself can check. */
    public static final class Step {
        /** "go" to the story's place, "slay" whoever holds it, or "speak" to someone. */
        public String type;
        /** What the traveller's journal says while this step is open. */
        public String line;
        /** speak: the villager to speak to, by UUID; null when anyone grown in {@link #village} will do. */
        public String villager;
        public String who;
        public int village = -1;
        /** speak: the part of the story ("thing", "answer") the traveller must have with them and hands over; null for none. */
        public String bring;
        /** speak: the part the traveller is handed here; null for none. */
        public String receive;
    }

    /** A villager's trouble: bones built by the game from real people and places, told once by Claude in a chat reply. */
    public static final class Story {
        public String id;
        /** kin, seek, raiders or letter */
        public String kind;
        public String giver;
        public String giverName;
        public int gx;
        public int gy;
        public int gz;
        /** The real place it leads to; null for a letter. */
        public Spot place;
        /** The real name it turns on: the dead relative, or the other village. */
        public String subject;
        /** The bones, as given to the writer. */
        public String matter;
        /** True once the villager has spoken of it and the text below is filled in. */
        public boolean told;
        public String title = "";
        public String premise = "";
        public String thing = "";
        public String foe = "";
        public String arrival = "";
        public String note = "";
        public List<Step> steps = new ArrayList<>();
        /** The step that is open. */
        public int at;
        /** UUID of the foe while it lives. */
        public String foeId;
        public int reward;
        public long day;
    }

    public static final class Data {
        /** player UUID -> (villager UUID -> the story that villager has for them, not yet taken on) */
        public Map<String, Map<String, Story>> offers = new HashMap<>();
        /** player UUID -> the story they are seeing to */
        public Map<String, Story> active = new HashMap<>();
        /** neighbourhood ("x,z" of a coarse grid) -> the places found around it. Searched once, kept for good. */
        public Map<String, List<Spot>> places = new HashMap<>();
        /** Null until the world's background has been written. */
        public Lore lore;
        /** player UUID -> regions ("x,z" of the region grid) they have set foot in */
        public Map<String, List<String>> discovered = new HashMap<>();

        /** player UUID -> (villager UUID -> memory) */
        public Map<String, Map<String, Memory>> memories = new HashMap<>();

        public Memory memory(UUID player, UUID villager) {
            return memories.computeIfAbsent(player.toString(), k -> new HashMap<>())
                    .computeIfAbsent(villager.toString(), k -> new Memory());
        }
    }

    private Model() {
    }
}
