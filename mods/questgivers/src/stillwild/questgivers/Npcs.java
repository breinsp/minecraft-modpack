package stillwild.questgivers;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;

/** Creates the characters at village meeting points and keeps their written identity. */
public final class Npcs {

    private static final int[][] OFFSETS = {{3, 1}, {-3, -2}, {2, -4}, {-4, 3}};

    private final QuestGivers mod;

    Npcs(QuestGivers mod) {
        this.mod = mod;
    }

    /** Called now and then for each player: give the nearest village its characters if it has none. */
    void populateAround(ServerPlayer player) {
        ServerLevel level = player.level();
        if (!level.dimension().equals(Level.OVERWORLD)) {
            return;
        }
        Optional<BlockPos> bell = level.getPoiManager().findClosest(type -> type.is(PoiTypes.MEETING),
                player.blockPosition(), mod.config.villageSearchRadius, PoiManager.Occupancy.ANY);
        if (bell.isEmpty()) {
            return;
        }
        BlockPos centre = bell.get();
        long here = mod.store.data.npcs.values().stream()
                .filter(n -> Math.abs(n.x - centre.getX()) <= 80 && Math.abs(n.z - centre.getZ()) <= 80)
                .count();
        for (int i = (int) here; i < mod.config.npcsPerVillage && i < OFFSETS.length; i++) {
            int x = centre.getX() + OFFSETS[i][0];
            int z = centre.getZ() + OFFSETS[i][1];
            if (!level.isLoaded(new BlockPos(x, centre.getY(), z))) {
                return;
            }
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            create(level, x, y, z, centre);
        }
    }

    Model.Npc create(ServerLevel level, int x, int y, int z, BlockPos facing) {
        UUID uuid = UUID.randomUUID();
        Random random = new Random(uuid.getMostSignificantBits() ^ uuid.getLeastSignificantBits());
        List<String> occupations = new ArrayList<>(Templates.OCCUPATIONS.keySet());
        occupations.sort(null);
        BlockPos pos = new BlockPos(x, y, z);
        String biome = level.getBiome(pos).unwrapKey().map(k -> k.identifier().getPath()).orElse("wilderness");
        Model.Npc npc = new Model.Npc();
        npc.id = uuid.toString();
        npc.name = Templates.pick(Templates.FIRST, random) + " " + Templates.pick(Templates.LAST, random);
        npc.occupation = Templates.pick(occupations, random);
        npc.skin = Templates.pick(Templates.SKINS, random);
        npc.dimension = level.dimension().identifier().toString();
        npc.x = x;
        npc.y = y;
        npc.z = z;
        npc.flavor = Bounties.flavorForBiome(biome);
        String height = y > 140 ? "high in the hills" : y < 70 ? "close to the water" : "in the lowlands";
        npc.place = "a small village " + height + ", in " + biome.replace('_', ' ') + " country";
        float yaw = (float) Math.toDegrees(Math.atan2(-(facing.getX() - x), facing.getZ() - z));
        long most = uuid.getMostSignificantBits();
        long least = uuid.getLeastSignificantBits();
        // A mannequin is a vanilla entity with a player model, so players need no client mod to see it.
        // It is left movable so that Life can walk it around; it cannot be hurt.
        String command = "summon minecraft:mannequin " + (x + 0.5) + " " + y + " " + (z + 0.5)
                + " {UUID:[I;" + (int) (most >> 32) + "," + (int) most + "," + (int) (least >> 32) + "," + (int) least + "]"
                + ",CustomName:" + quote(npc.name) + ",CustomNameVisible:1b,Invulnerable:1b,immovable:0b"
                + ",description:" + quote(npc.occupation)
                + ",profile:{texture:\"minecraft:entity/player/wide/" + npc.skin + "\",model:\"wide\"}"
                + ",equipment:{mainhand:{id:\"" + Templates.OCCUPATIONS.get(npc.occupation) + "\",count:1}}"
                + ",Tags:[\"questgiver\"],Rotation:[" + yaw + "f,0f]}";
        MinecraftServer server = level.getServer();
        try {
            // The new entity only becomes findable by UUID a tick later, so rely on the command's own result.
            int placed = server.getCommands().getDispatcher().execute(command,
                    server.createCommandSourceStack().withLevel(level).withSuppressedOutput());
            if (placed < 1) {
                QuestGivers.LOG.warn("Could not place a character at {} {} {}", x, y, z);
                return null;
            }
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            QuestGivers.LOG.warn("Could not place a character at {} {} {}: {}", x, y, z, e.getMessage());
            return null;
        }
        mod.store.data.npcs.put(npc.id, npc);
        mod.store.markDirty();
        QuestGivers.LOG.info("{} ({}) settled at {} {} {}", npc.name, npc.occupation, x, y, z);
        requestIdentity(npc);
        return npc;
    }

    void remove(MinecraftServer server, Model.Npc npc) {
        for (ServerLevel level : server.getAllLevels()) {
            Entity e = level.getEntity(npc.uuid());
            if (e != null) {
                e.discard();
            }
        }
        mod.store.data.npcs.remove(npc.id);
        mod.store.data.memories.values().forEach(m -> m.remove(npc.id));
        mod.store.markDirty();
    }

    Model.Npc byHandle(String handle) {
        for (Model.Npc n : mod.store.data.npcs.values()) {
            if (n.handle().equals(handle) || n.id.equals(handle)) {
                return n;
            }
        }
        return null;
    }

    /** Ask the writer who this person is; the templates stay in place until it answers. */
    void requestIdentity(Model.Npc npc) {
        if (npc.backstory != null || npc.textRequested || !mod.writer.enabled()
                || System.currentTimeMillis() < npc.textRetryAt) {
            return;
        }
        npc.textRequested = true;
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("backstory", "Two or three sentences about who this person is and how they came to live here.");
        fields.put("greeting", "What they say when a traveller first walks up to them. One or two sentences.");
        fields.put("remarks", "Six short things they might mutter to someone standing nearby, about their work, the "
                + "weather, the village or their day. One per line, each under twelve words.");
        String task = "Character: " + npc.name + ", a " + npc.occupation.toLowerCase() + ".\n"
                + "Where they live: " + npc.place + ".\n"
                + "Write this character's backstory, greeting and remarks.";
        mod.writer.write(task, fields).thenAccept(result -> mod.server.execute(() -> {
            npc.textRequested = false;
            if (result.isEmpty()) {
                npc.textRetryAt = System.currentTimeMillis() + 5 * 60_000L;
            }
            if (result.isPresent() && mod.store.data.npcs.containsKey(npc.id)) {
                npc.backstory = result.get().get("backstory");
                npc.greeting = result.get().get("greeting");
                List<String> remarks = new ArrayList<>();
                for (String line : result.get().get("remarks").split("\n")) {
                    String cleaned = line.replaceFirst("^[\\s\\-*\\d.)]+", "").strip();
                    if (!cleaned.isEmpty()) {
                        remarks.add(cleaned);
                    }
                }
                npc.remarks = remarks;
                mod.store.markDirty();
            }
        }));
    }

    private static String quote(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
