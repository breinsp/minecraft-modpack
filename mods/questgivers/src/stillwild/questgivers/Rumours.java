package stillwild.questgivers;

import com.mojang.datafixers.util.Pair;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/**
 * What lies out in the country around a villager: the real structures of the world, found the way the
 * game's own /locate finds them, sorted into kinds a villager would have a word for. A villager who
 * speaks of "an old tower a day's walk north-east" is telling the truth, and can draw a map to it.
 *
 * Nothing here calls Claude. The country around a village is searched once, when a player first comes
 * near its people, in small pieces between the server's ticks, and the result is kept in the world's
 * save for good.
 */
final class Rumours {

    /** Rings of the structure grid searched around a villager. Kept small: the game's /locate uses 100 and can stall a server. */
    private static final int RINGS = 2;
    /** Places further than this are not spoken of. */
    private static final int FAR = 4500;
    /** A place this close is the village itself. */
    private static final int NEAR = 72;
    private static final int NEIGHBOURHOOD = 384;

    /** kind of place -> words in a structure's name that mark it as one. The first kind that matches wins. */
    private static final LinkedHashMap<String, String[]> WORDS = new LinkedHashMap<>();
    /** kind of place -> what a villager calls one when the structure's own name is no use. */
    private static final Map<String, String> PLAIN = Map.of("tavern", "wayside inn", "fort", "raiders' camp", "crypt", "crypt",
            "temple", "shrine", "tower", "tower", "mine", "old mine", "wreck", "shipwreck", "great_house", "great house",
            "ruin", "ruin", "dwelling", "lone house");
    private static final String[] NEVER = {"nether", "bastion", "fortress", "end_city", "ancient_city", "stronghold", "trial",
            "fossil", "buried", "geode", "trail", "well"};

    static {
        WORDS.put("tavern", new String[] {"tavern", "inn"});
        WORDS.put("fort", new String[] {"fort", "outpost", "camp", "bandit", "pillager", "illager", "barrack", "stockade", "hideout"});
        WORDS.put("crypt", new String[] {"crypt", "tomb", "grave", "catacomb", "mausoleum", "barrow", "dungeon", "labyrinth", "vault", "undercroft", "ossuary"});
        WORDS.put("temple", new String[] {"temple", "shrine", "altar", "church", "chapel", "monastery", "pyramid", "sanctum", "henge", "totem", "gazebo"});
        WORDS.put("tower", new String[] {"tower", "lighthouse", "beacon", "watch"});
        WORDS.put("mine", new String[] {"mine", "quarry", "shaft"});
        WORDS.put("wreck", new String[] {"ship", "wreck", "galleon", "boat"});
        WORDS.put("great_house", new String[] {"mansion", "castle", "keep", "manor", "citadel", "palace", "hall"});
        WORDS.put("ruin", new String[] {"ruin", "abandoned", "remnant", "rubble", "derelict", "overgrown", "portal"});
        WORDS.put("dwelling", new String[] {"hut", "house", "cabin", "cottage", "igloo", "farm", "mill", "lodge", "tent"});
    }

    /** A real place in the world. */
    record Place(String kind, String name, BlockPos pos) {
    }

    private final QuestGivers mod;
    private LinkedHashMap<String, List<Holder<Structure>>> kinds;
    private final Set<String> searching = ConcurrentHashMap.newKeySet();
    private final ExecutorService searcher = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "questgivers-places");
        t.setDaemon(true);
        return t;
    });

    Rumours(QuestGivers mod) {
        this.mod = mod;
    }

    void stop() {
        searcher.shutdownNow();
    }

    /** Server thread. The kinds of place this world can hold, each with the structures that count as one. */
    private LinkedHashMap<String, List<Holder<Structure>>> kinds(ServerLevel level) {
        if (kinds == null) {
            Set<Holder<Biome>> biomes = level.getChunkSource().getGenerator().getBiomeSource().possibleBiomes();
            LinkedHashMap<String, List<Holder<Structure>>> sorted = new LinkedHashMap<>();
            WORDS.keySet().forEach(kind -> sorted.put(kind, new ArrayList<>()));
            level.registryAccess().lookupOrThrow(Registries.STRUCTURE).listElements().forEach(structure -> {
                String kind = kindOf(structure.key().identifier().getPath());
                // Only structures that can stand somewhere in this world; a search for one that never can is the slow kind.
                if (kind != null && structure.value().biomes().stream().anyMatch(biomes::contains)) {
                    sorted.get(kind).add(structure);
                }
            });
            sorted.values().removeIf(List::isEmpty);
            kinds = sorted;
            int count = kinds.values().stream().mapToInt(List::size).sum();
            QuestGivers.LOG.info("Villagers can speak of {} kinds of place in the wild ({} kinds of structure).", kinds.size(), count);
        }
        return kinds;
    }

    private static String kindOf(String id) {
        for (String never : NEVER) {
            if (id.contains(never)) {
                return null;
            }
        }
        for (Map.Entry<String, String[]> e : WORDS.entrySet()) {
            for (String word : e.getValue()) {
                if (id.contains(word)) {
                    return e.getKey();
                }
            }
        }
        return null;
    }

    private static String neighbourhood(BlockPos pos) {
        return Math.floorDiv(pos.getX(), NEIGHBOURHOOD) + "," + Math.floorDiv(pos.getZ(), NEIGHBOURHOOD);
    }

    /** Server thread. What is known about the country around this spot, or null if it has not been searched (yet). */
    List<Place> remembered(ServerLevel level, BlockPos from) {
        if (level.dimension() != Level.OVERWORLD) {
            return List.of();
        }
        List<Model.Spot> saved = mod.store.data.places.get(neighbourhood(from));
        if (saved == null) {
            return null;
        }
        List<Place> places = new ArrayList<>();
        saved.forEach(s -> places.add(new Place(s.kind, s.name, new BlockPos(s.x, s.y, s.z))));
        places.sort((a, b) -> Double.compare(a.pos().distSqr(from), b.pos().distSqr(from)));
        return places;
    }

    /** Server thread, every couple of seconds: when a player comes near villagers, find out what lies around them. */
    void tick(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.level() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD) {
                List<Villager> near = level.getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(40, 16, 40));
                if (!near.isEmpty()) {
                    lookAround(level, near.get(0).blockPosition());
                }
            }
        }
    }

    /**
     * Server thread. Search the country around a spot unless that has been done. The search runs one
     * structure at a time, with a pause after each, so the server keeps ticking while it goes on.
     */
    void lookAround(ServerLevel level, BlockPos from) {
        String key = neighbourhood(from);
        if (level.dimension() != Level.OVERWORLD || mod.store.data.places.containsKey(key) || !searching.add(key)) {
            return;
        }
        final LinkedHashMap<String, List<Holder<Structure>>> all = kinds(level);
        searcher.execute(() -> {
            long start = System.currentTimeMillis();
            long busy = 0;
            List<Model.Spot> found = new ArrayList<>();
            try {
                for (Map.Entry<String, List<Holder<Structure>>> kind : all.entrySet()) {
                    Model.Spot nearest = null;
                    double best = Double.MAX_VALUE;
                    for (Holder<Structure> structure : kind.getValue()) {
                        long t = System.nanoTime();
                        Place place = mod.server.submit(() -> find(level, from, kind.getKey(), structure)).get(120, TimeUnit.SECONDS);
                        busy += (System.nanoTime() - t) / 1_000_000;
                        if (place != null && place.pos().distSqr(from) < best) {
                            best = place.pos().distSqr(from);
                            nearest = new Model.Spot(place.kind(), place.name(), place.pos().getX(), place.pos().getY(), place.pos().getZ());
                        }
                        Thread.sleep(100);  // let the server tick
                    }
                    if (nearest != null) {
                        found.add(nearest);
                    }
                }
                mod.server.submit(() -> {
                    mod.store.data.places.put(key, found);
                    mod.store.markDirty();
                }).get(30, TimeUnit.SECONDS);
                QuestGivers.LOG.info("The country around {} {} holds {} places a villager can speak of (searched in {} s, {} ms of it on the server).",
                        from.getX(), from.getZ(), found.size(), (System.currentTimeMillis() - start) / 1000, busy);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                QuestGivers.LOG.warn("The country around {} {} could not be searched: {}", from.getX(), from.getZ(), e.toString());
            } finally {
                searching.remove(key);
            }
        });
    }

    boolean searching(BlockPos from) {
        return searching.contains(neighbourhood(from));
    }

    /** Server thread. The nearest structure of one sort, or null. */
    private Place find(ServerLevel level, BlockPos from, String kind, Holder<Structure> structure) {
        Pair<BlockPos, Holder<Structure>> found = level.getChunkSource().getGenerator()
                .findNearestMapStructure(level, HolderSet.direct(structure), from, RINGS, false);
        if (found == null) {
            return null;
        }
        double dx = found.getFirst().getX() - from.getX();
        double dz = found.getFirst().getZ() - from.getZ();
        double distance = Math.sqrt(dx * dx + dz * dz);
        if (distance > FAR || distance < NEAR) {
            return null;
        }
        String id = found.getSecond().unwrapKey().map(k -> k.identifier().getPath()).orElse(kind);
        return new Place(kind, plainName(kind, id), found.getFirst());
    }

    /**
     * "illager fort" from "illagerinvasion:illager_fort", "lighthouse" from "lighthouse". A structure's own
     * name is used when it reads like something a person would say: one or two words ending in the thing
     * it is. Otherwise the plain word for its kind stands in ("shrine" for "shrine_combat_tier_2").
     */
    private static String plainName(String kind, String id) {
        String last = id.substring(id.lastIndexOf('/') + 1).replaceAll("[_\\-]+", " ").replaceAll("\\d+", " ").strip().replaceAll("\\s+", " ");
        String[] words = last.split(" ");
        boolean plain = !last.isEmpty() && words.length <= 2;
        for (String word : words) {
            // builders' labels, not words a villager would use
            plain &= word.length() >= 4 && !List.of("small", "large", "medium", "mini", "tiny", "simple", "basic", "common",
                    "rare", "epic", "tier", "combat", "variant", "type", "test", "default", "generic").contains(word);
        }
        if (plain) {
            for (String word : WORDS.get(kind)) {
                if (words[words.length - 1].contains(word)) {
                    return last;
                }
            }
        }
        return PLAIN.get(kind);
    }

    // ----- wording -----

    static String compass(BlockPos from, BlockPos to) {
        String[] compass = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};
        double angle = Math.toDegrees(Math.atan2(to.getX() - from.getX(), -(to.getZ() - from.getZ())));
        return compass[(int) Math.floorMod(Math.round(angle / 45.0), 8L)];
    }

    /** How far, the way someone who walks everywhere would put it. A day's walking is about 2600 blocks. */
    static String howFar(BlockPos from, BlockPos to) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d < 300) {
            return "a short walk, about " + Math.round(d / 10.0) * 10 + " paces";
        }
        if (d < 900) {
            return "an hour or two on foot";
        }
        if (d < 1800) {
            return "half a day's walk";
        }
        if (d < 3200) {
            return "a full day's walk";
        }
        return "more than a day's walk";
    }

    /** One line a villager can speak from. */
    String describe(ServerLevel level, BlockPos from, Place place) {
        StringBuilder s = new StringBuilder(Senses.article(place.name())).append(", ").append(howFar(from, place.pos()))
                .append(" to the ").append(compass(from, place.pos()));
        World.Region region = mod.world.regionAt(level, place.pos());
        World.Region here = mod.world.regionAt(level, from);
        if (region != null && (here == null || !region.name().equals(here.name()))) {
            s.append(", in ").append(region.name());
        }
        String belief = mod.world.belief(place.kind());
        if (!belief.isBlank()) {
            s.append(". Of such places people say: ").append(belief);
        }
        return s.toString();
    }

    /** Server thread. A map with the place marked, as a cartographer's explorer map is made. */
    void drawMap(ServerLevel level, ServerPlayer player, Place place, String drawnBy) {
        ItemStack map = MapItem.create(level, place.pos().getX(), place.pos().getZ(), (byte) 2, true, true);
        MapItem.renderBiomePreviewMap(level, map);
        MapItemSavedData.addTargetDecoration(map, place.pos(), "+", MapDecorationTypes.RED_X);
        map.set(DataComponents.ITEM_NAME, Component.literal("Map to the " + place.name()));
        map.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("Drawn by " + drawnBy))));
        player.getInventory().placeItemBackInInventory(map);
    }
}
