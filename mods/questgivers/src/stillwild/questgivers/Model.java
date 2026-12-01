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

        public void remember(String line, int keep) {
            lines.add(line);
            while (lines.size() > keep) {
                lines.remove(0);
            }
        }
    }

    public static final class Data {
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
