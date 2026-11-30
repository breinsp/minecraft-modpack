package stillwild.questgivers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Plain data that is saved to the world folder as JSON. */
public final class Model {

    public static final class Npc {
        public String id;            // entity UUID
        public String name;
        public String occupation;
        public String skin;          // built-in player skin name
        public String dimension;
        public int x, y, z;          // home: where they stand at night and return to
        public String place;         // short description of where they live, for the writer
        public String flavor;        // which kind of jobs their village has (Village Bounties flavour)
        public String backstory;     // written text; null until generated
        public String greeting;
        public List<String> remarks; // things they say unprompted; null until generated
        /** A request to the writer is under way. Not saved: a request cut short by a restart must be asked again. */
        public transient boolean textRequested;
        /** After a failed request, do not ask again before this time (milliseconds). */
        public transient long textRetryAt;

        public UUID uuid() {
            return UUID.fromString(id);
        }

        /** Short handle used in commands and dialog buttons. */
        public String handle() {
            return id.substring(0, 8);
        }
    }

    /** What one character remembers about one player. */
    public static final class Memory {
        public int visits;
        public int jobsDone;
        public long lastVisit;
        public List<String> lines = new ArrayList<>(); // the last few things said, oldest first

        public void remember(String line, int keep) {
            lines.add(line);
            while (lines.size() > keep) {
                lines.remove(0);
            }
        }
    }

    public static final class Data {
        public Map<String, Npc> npcs = new HashMap<>();
        /** player UUID -> (npc UUID -> memory) */
        public Map<String, Map<String, Memory>> memories = new HashMap<>();

        public Memory memory(UUID player, Npc npc) {
            return memories.computeIfAbsent(player.toString(), k -> new HashMap<>())
                    .computeIfAbsent(npc.id, k -> new Memory());
        }
    }

    private Model() {
    }
}
