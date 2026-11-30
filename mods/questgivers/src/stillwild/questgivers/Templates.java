package stillwild.questgivers;

import java.util.List;
import java.util.Map;
import java.util.Random;

/** Written text used when no language model is configured, or while its answer has not arrived. */
public final class Templates {

    static final List<String> FIRST = List.of("Edda", "Halvar", "Sigrun", "Torvald", "Ysolde", "Bram", "Maren", "Osric",
            "Hilde", "Garrick", "Linnea", "Stig", "Runa", "Aldous", "Freyda", "Corwin", "Thessaly", "Ivar", "Brenna", "Jorun");
    static final List<String> LAST = List.of("Hale", "Ashdown", "Greywater", "Thornfield", "Marrow", "Coldbrook", "Fenwick",
            "Stonehand", "Wintermere", "Blackwood", "Harrow", "Skerry", "Lowmoor", "Reedham", "Vale", "Oakenshaw");
    static final List<String> SKINS = List.of("steve", "alex", "ari", "kai", "noor", "sunny", "zuri", "efe", "makena");

    /** Occupation -> what they carry. */
    static final Map<String, String> OCCUPATIONS = Map.ofEntries(
            Map.entry("Hunter", "minecraft:bow"), Map.entry("Innkeeper", "minecraft:bowl"),
            Map.entry("Herbalist", "minecraft:fern"), Map.entry("Smith", "minecraft:iron_ingot"),
            Map.entry("Shepherd", "minecraft:shears"), Map.entry("Fisher", "minecraft:fishing_rod"),
            Map.entry("Carter", "minecraft:lead"), Map.entry("Scribe", "minecraft:writable_book"),
            Map.entry("Woodcutter", "minecraft:iron_axe"), Map.entry("Trader", "minecraft:bundle"),
            Map.entry("Miller", "minecraft:wheat"), Map.entry("Trapper", "minecraft:rabbit_hide"));

    static <T> T pick(List<T> list, Random r) {
        return list.get(r.nextInt(list.size()));
    }

    static String greeting(Model.Npc npc, Model.Memory memory) {
        if (memory.visits > 1) {
            return switch (Math.floorMod(npc.id.hashCode(), 3)) {
                case 0 -> "You again. Good. I was starting to think the road had kept you.";
                case 1 -> "Back in one piece, I see.";
                default -> "Ah. The traveller returns.";
            };
        }
        return switch (Math.floorMod(npc.id.hashCode(), 4)) {
            case 0 -> "You have the look of someone who has walked a long way. Sit a moment.";
            case 1 -> "Not many come through here. Fewer still stop to talk.";
            case 2 -> "Mind the cold. It gets into everything out here.";
            default -> "Well met, traveller. The roads are quiet this season.";
        };
    }

    static String backstory(Model.Npc npc) {
        return npc.name + " has worked as a " + npc.occupation.toLowerCase() + " here for longer than most can remember.";
    }

    static String remark(Model.Npc npc, boolean night, boolean rain, Random r) {
        if (rain) {
            return pick(List.of("This rain will not let up before dark.", "Wet through again. Always the same."), r);
        }
        if (night) {
            return pick(List.of("Late to be out walking.", "Keep to the lights after dark."), r);
        }
        return pick(List.of("Quiet day.", "Smells like snow coming.", "Hm. Should see to the roof before winter.",
                "The road north has been empty for weeks.", "Could do with a hot meal."), r);
    }

    static String noWriterReply() {
        return "I am not much for talking, traveller. If it is work you want, ask me about that.";
    }

    private Templates() {
    }
}
