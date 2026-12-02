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

    public static final class Data {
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
