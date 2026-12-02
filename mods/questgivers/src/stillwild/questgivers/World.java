package stillwild.questgivers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

/**
 * The world behind the villagers' words: a written history that every villager shares, and names for
 * the country itself.
 *
 * Claude writes the history and a stock of name parts once, when the world is set up. After that
 * nothing here calls Claude again: a region's name is put together from the stored parts by a fixed
 * rule, so every region of an endless world has a name without anything being asked for it.
 */
final class World {

    /** Side of one named region, in blocks. */
    static final int CELL = 768;

    /** Kinds of country, and how to say each in a sentence. */
    static final LinkedHashMap<String, String> KINDS = new LinkedHashMap<>();
    /** Kinds of place found in the wild, and how to say each in a sentence. */
    static final LinkedHashMap<String, String> PLACES = new LinkedHashMap<>();

    static {
        KINDS.put("forest", "woodland");
        KINDS.put("taiga", "pine and spruce country");
        KINDS.put("mountains", "mountains and high ground");
        KINDS.put("plains", "open grassland and steppe");
        KINDS.put("moor", "moor, marsh and bog");
        KINDS.put("desert", "dry, barren country");
        KINDS.put("snow", "frozen tundra");
        KINDS.put("coast", "shore");
        KINDS.put("sea", "open water");
        KINDS.put("river", "river land");
        KINDS.put("jungle", "wet, dense forest");
        PLACES.put("tavern", "inns and taverns");
        PLACES.put("fort", "forts, outposts and camps of raiders");
        PLACES.put("crypt", "tombs, crypts, graveyards and dungeons");
        PLACES.put("temple", "temples and shrines");
        PLACES.put("tower", "towers and watch posts");
        PLACES.put("mine", "old mines");
        PLACES.put("wreck", "wrecked ships");
        PLACES.put("great_house", "mansions, castles and keeps");
        PLACES.put("ruin", "ruins");
        PLACES.put("dwelling", "lone houses and huts");
    }

    record Region(int x, int z, String kind, String name) {
        String key() {
            return x + "," + z;
        }
    }

    private final QuestGivers mod;
    private final Map<Long, Region> regions = new HashMap<>();
    private final Map<UUID, Long> lastCell = new HashMap<>();
    private volatile boolean settingUp;

    World(QuestGivers mod) {
        this.mod = mod;
    }

    boolean settingUp() {
        return settingUp;
    }

    private Model.Lore lore() {
        return mod.store == null ? null : mod.store.data.lore;
    }

    // ----- the country -----

    /** What kind of country lies at a spot, read from the terrain generator without loading anything. */
    String kindAt(ServerLevel level, int blockX, int blockZ) {
        Holder<Biome> biome = level.getChunkSource().getGenerator().getBiomeSource().getNoiseBiome(
                QuartPos.fromBlock(blockX), QuartPos.fromBlock(72), QuartPos.fromBlock(blockZ),
                level.getChunkSource().randomState().sampler());
        return kindOf(biome);
    }

    static String kindOf(Holder<Biome> biome) {
        String id = biome.unwrapKey().map(k -> k.identifier().getPath()).orElse("");
        if (biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_DEEP_OCEAN) || has(id, "ocean", "sea", "reef")) {
            return "sea";
        }
        if (biome.is(BiomeTags.IS_BEACH) || has(id, "beach", "coast", "shore")) {
            return "coast";
        }
        if (biome.is(BiomeTags.IS_RIVER) || has(id, "river")) {
            return "river";
        }
        if (has(id, "swamp", "marsh", "bog", "mire", "fen", "wetland", "bayou", "floodplain", "flooded", "mangrove")) {
            return "moor";
        }
        if (has(id, "arctic", "tundra", "snow", "ice", "glacier", "frozen", "polar")) {
            return "snow";
        }
        if (has(id, "desert", "dune", "badland", "arid", "scrub", "yucca")) {
            return "desert";
        }
        if (biome.is(BiomeTags.IS_MOUNTAIN) || has(id, "mountain", "peak", "highland", "alpine", "cliff", "crag", "plateau", "ridge", "summit")) {
            return "mountains";
        }
        if (has(id, "taiga", "pine", "spruce", "larch", "boreal", "evergreen")) {
            return "taiga";
        }
        if (has(id, "rainforest", "jungle", "tropical")) {
            return "jungle";
        }
        if (has(id, "forest", "wood", "grove", "parkland", "aspen", "birch", "oak")) {
            return "forest";
        }
        return "plains";
    }

    private static boolean has(String id, String... words) {
        for (String w : words) {
            if (id.contains(w)) {
                return true;
            }
        }
        return false;
    }

    /** The named region a spot lies in, or null when this world has no names (yet) or it is not the overworld. */
    Region regionAt(ServerLevel level, BlockPos pos) {
        Model.Lore lore = lore();
        if (lore == null || !lore.hasNames() || level.dimension() != Level.OVERWORLD) {
            return null;
        }
        int cx = Math.floorDiv(pos.getX(), CELL);
        int cz = Math.floorDiv(pos.getZ(), CELL);
        long key = ((long) cx << 32) ^ (cz & 0xffffffffL);
        Region known = regions.get(key);
        if (known != null) {
            return known;
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                counts.merge(kindAt(level, cx * CELL + CELL / 6 + i * CELL / 3, cz * CELL + CELL / 6 + j * CELL / 3), 1, Integer::sum);
            }
        }
        // A region is named for its land. Only one that is nearly all water is a stretch of sea.
        int water = counts.getOrDefault("sea", 0) + counts.getOrDefault("river", 0);
        String best = "sea";
        int most = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            boolean wet = e.getKey().equals("sea") || e.getKey().equals("river");
            if ((water >= 8 || !wet) && e.getValue() > most) {
                best = e.getKey();
                most = e.getValue();
            }
        }
        Region region = new Region(cx, cz, best, name(lore, best, level.getSeed(), cx, cz));
        regions.put(key, region);
        return region;
    }

    /** One first part and one second part, chosen by the region's place in the world: always the same name for the same region. */
    private static String name(Model.Lore lore, String kind, long seed, int cx, int cz) {
        List<String> first = lore.first.get(kind);
        List<String> second = lore.second.get(kind);
        if (first == null || second == null || first.isEmpty() || second.isEmpty()) {
            first = lore.first.values().iterator().next();
            second = lore.second.values().iterator().next();
        }
        long h = seed * 0x9E3779B97F4A7C15L + cx * 0xC2B2AE3D27D4EB4FL + cz * 0x165667B19E3779F9L;
        h ^= h >>> 29;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 32;
        String a = first.get((int) Math.floorMod(h, (long) first.size()));
        String b = second.get((int) Math.floorMod(h >>> 20, (long) second.size()));
        return a.endsWith(b.substring(0, 1)) && b.length() > 2 ? a + b.substring(1) : a + b;
    }

    /** Where a villager stands and what country lies around them, as sentences for the writer. */
    String around(ServerLevel level, BlockPos pos) {
        Region here = regionAt(level, pos);
        if (here == null) {
            return "";
        }
        StringBuilder s = new StringBuilder("This part of the land is called ").append(here.name()).append(": ")
                .append(KINDS.get(here.kind())).append(".");
        String[] names = {"north", "east", "south", "west"};
        int[][] steps = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        for (int i = 0; i < 4; i++) {
            Region next = regionAt(level, pos.offset(steps[i][0] * CELL, 0, steps[i][1] * CELL));
            if (next != null && !next.name().equals(here.name())) {
                s.append(" To the ").append(names[i]).append(" lies ").append(next.name()).append(" (")
                        .append(KINDS.get(next.kind())).append(").");
            }
        }
        return s.toString();
    }

    /** The shared background, as every villager knows it. Empty until the world has been set up. */
    String background() {
        Model.Lore l = lore();
        if (l == null || l.realm.isBlank()) {
            return "";
        }
        return "The land is called " + l.realm + ". " + l.people + "\n"
                + "Its past: " + l.history + "\n"
                + "Who holds power: " + l.powers + "\n"
                + "What people believe: " + l.faith + "\n"
                + "What they fear: " + l.dangers + "\n"
                + "Things they say: " + l.sayings;
    }

    String belief(String place) {
        Model.Lore l = lore();
        return l == null ? "" : l.beliefs.getOrDefault(place, "");
    }

    // ----- names on the screen -----

    /** Server thread, a few times a second at most: tell players when they walk into another region. No calls to Claude. */
    void tick(MinecraftServer server) {
        Model.Lore lore = lore();
        if (lore == null || !lore.hasNames() || !mod.config.regionTitles) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!(player.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) {
                lastCell.remove(player.getUUID());
                continue;
            }
            BlockPos pos = player.blockPosition();
            long cell = ((long) Math.floorDiv(pos.getX(), CELL) << 32) ^ (Math.floorDiv(pos.getZ(), CELL) & 0xffffffffL);
            Long before = lastCell.put(player.getUUID(), cell);
            if (before != null && before == cell) {
                continue;
            }
            Region region = regionAt(level, pos);
            if (region == null) {
                continue;
            }
            List<String> seen = mod.store.data.discovered.computeIfAbsent(player.getUUID().toString(), k -> new ArrayList<>());
            if (!seen.contains(region.key())) {
                seen.add(region.key());
                mod.store.markDirty();
                player.connection.send(new ClientboundSetTitlesAnimationPacket(15, 70, 25));
                player.connection.send(new ClientboundSetSubtitleTextPacket(
                        Component.literal(KINDS.get(region.kind())).withStyle(ChatFormatting.GRAY)));
                player.connection.send(new ClientboundSetTitleTextPacket(Component.literal(region.name())));
            } else {
                player.sendOverlayMessage(Component.literal(region.name()));
            }
        }
    }

    void forget(UUID player) {
        lastCell.remove(player);
    }

    // ----- writing the background: the one piece of work done at world set-up -----

    /**
     * Server thread. Has Claude write this world's history and name parts, in two requests, and stores
     * them. Called when a world without a background starts, and when an operator asks for a rewrite.
     */
    void setUp(Consumer<String> report) {
        if (settingUp) {
            report.accept("The world's background is already being written.");
            return;
        }
        if (!mod.writer.enabled()) {
            report.accept("No writer is available (" + mod.writer.describe() + "); the world keeps no written background.");
            return;
        }
        settingUp = true;
        final String country = survey(mod.server.overworld());
        report.accept("Writing the world's history and place names (two requests to Claude, once per world)...");

        LinkedHashMap<String, String> history = new LinkedHashMap<>();
        history.put("realm", "The name of the land, one or two words.");
        history.put("people", "One sentence: what its people call themselves and how they live.");
        history.put("history", "Four to six sentences: how the land was settled, what greatness it once had, what broke it, "
                + "and how things stand now. Name two or three rulers, battles or lost places from that past.");
        history.put("powers", "Two or three sentences: who holds what power now, each with a name: a distant ruler or "
                + "council, the village elders, a faith, the raiders in the wild.");
        history.put("faith", "Two or three sentences: what the people believe, naming two or three gods, spirits or "
                + "saints and what each is asked for.");
        history.put("dangers", "Two sentences: what people fear beyond the village fence, and what they believe brought it.");
        history.put("sayings", "Four short greetings, oaths or sayings of these people, separated by ' / '.");
        PLACES.forEach((place, words) -> history.put("belief_" + place, "One short sentence of at most twenty-five "
                + "words: what people say about the " + words + " found out in the wild: who made them and why they "
                + "stand empty, guarded or shunned."));
        String task = "Write the background of one world.\n\n"
                + "What is in it: villages of ordinary people, far apart, each with a few armed guards and archers. "
                + "Grey-skinned raiders the villagers call illagers hold forts, towers and outposts in the wild. The dead "
                + "do not always rest in the graveyards and crypts, and monsters walk at night. There are wizards of fire, "
                + "frost and the arcane, priests and paladins, and people who carve runes. Old ruins, towers, mines and "
                + "wrecks lie scattered across an almost empty land. People travel on foot or on horseback, mill with "
                + "wind and water, and trade in emeralds.\n\n"
                + "The country around the place where travellers first arrive:\n" + country + "\n"
                + "Everything you write must fit that country.";

        CompletableFuture<Optional<Model.Lore>> work = mod.writer
                .write(Writer.Occasion.WORLD_SETUP, mod.writer.setupPrompt(), task, history)
                .thenCompose(written -> {
                    if (written.isEmpty()) {
                        return CompletableFuture.completedFuture(Optional.<Model.Lore>empty());
                    }
                    Model.Lore lore = new Model.Lore();
                    Map<String, String> h = written.get();
                    lore.realm = h.get("realm");
                    lore.people = h.get("people");
                    lore.history = h.get("history");
                    lore.powers = h.get("powers");
                    lore.faith = h.get("faith");
                    lore.dangers = h.get("dangers");
                    lore.sayings = h.get("sayings");
                    PLACES.keySet().forEach(place -> lore.beliefs.put(place, h.get("belief_" + place)));

                    LinkedHashMap<String, String> names = new LinkedHashMap<>();
                    KINDS.forEach((kind, words) -> {
                        names.put(kind + "_first", "Twelve first parts for the names of regions of " + words
                                + ", separated by commas. Each is one capitalised word root: a colour, creature, quality, "
                                + "old family or forgotten word.");
                        names.put(kind + "_second", "Eight second parts for the same regions, separated by commas, in lower "
                                + "case. Each is a word for that kind of country in the land's own tongue, and joins "
                                + "straight onto any of the first parts to make one name.");
                    });
                    String namesTask = "This is the background of a world:\n" + "The land is called " + lore.realm + ". "
                            + lore.people + "\n" + lore.history + "\n\n"
                            + "Give the parts its place names are built from. A name is one first part joined to one "
                            + "second part into a single word, the way old northern place names are built. Every first "
                            + "part of a kind must read well with every second part of that kind. Use different parts "
                            + "for different kinds of country, and keep all of them in the one tongue of this land.";
                    return mod.writer.write(Writer.Occasion.WORLD_SETUP, mod.writer.setupPrompt(), namesTask, names)
                            .thenApply(parts -> {
                                parts.ifPresent(p -> KINDS.keySet().forEach(kind -> {
                                    List<String> first = parts(p.get(kind + "_first"), true);
                                    List<String> second = parts(p.get(kind + "_second"), false);
                                    if (first.size() >= 4 && second.size() >= 3) {
                                        lore.first.put(kind, first);
                                        lore.second.put(kind, second);
                                    }
                                }));
                                return Optional.of(lore);
                            });
                });
        work.whenComplete((result, error) -> mod.server.execute(() -> {
            settingUp = false;
            if (error != null || result == null || result.isEmpty()) {
                report.accept("The world's background could not be written" + (error != null ? " (" + error + ")" : "")
                        + ". Villagers talk without it. An operator can try again with /questgiver world write.");
                return;
            }
            mod.store.data.lore = result.get();
            regions.clear();
            lastCell.clear();
            mod.store.markDirty();
            mod.store.saveIfDirty();
            report.accept("The world has its background: the land is called " + result.get().realm + "."
                    + (result.get().hasNames() ? "" : " Its regions have no names; the name parts did not come back."));
        }));
    }

    private static List<String> parts(String list, boolean capital) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (list != null) {
            for (String raw : list.split("[,;/\\n]")) {
                String word = raw.replaceAll("[^\\p{L}'-]", "");
                if (word.length() >= 2 && word.length() <= 14) {
                    out.add(capital ? Character.toUpperCase(word.charAt(0)) + word.substring(1) : word.toLowerCase());
                }
            }
        }
        return new ArrayList<>(out);
    }

    /** What kind of country lies in each direction from where travellers arrive. */
    private String survey(ServerLevel level) {
        BlockPos spawn = level.getRespawnData().pos();
        StringBuilder s = new StringBuilder("  where they arrive: ").append(KINDS.get(kindAt(level, spawn.getX(), spawn.getZ()))).append("\n");
        String[] names = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};
        int[][] steps = {{0, -1}, {1, -1}, {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}};
        for (int d = 0; d < 8; d++) {
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (int distance = 600; distance <= 4200; distance += 600) {
                counts.merge(kindAt(level, spawn.getX() + steps[d][0] * distance, spawn.getZ() + steps[d][1] * distance), 1, Integer::sum);
            }
            List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts.entrySet());
            sorted.sort((a, b) -> b.getValue() - a.getValue());
            s.append("  to the ").append(names[d]).append(": mostly ").append(KINDS.get(sorted.get(0).getKey()));
            if (sorted.size() > 1) {
                s.append(", with some ").append(KINDS.get(sorted.get(1).getKey()));
            }
            s.append("\n");
        }
        return s.toString();
    }
}
