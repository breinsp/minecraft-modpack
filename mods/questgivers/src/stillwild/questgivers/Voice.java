package stillwild.questgivers;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.parzival000.villagebounties.data.ActiveBounty;
import com.parzival000.villagebounties.data.BoardFlavor;
import com.parzival000.villagebounties.data.BountyDefinition;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.gossip.GossipType;
import net.minecraft.world.entity.npc.villager.Villager;

/**
 * The villagers' voice. MCA Reborn sends every line a player says to a villager to a chat address
 * (villagerChatAIEndpoint in config/mca.json) in the common chat-completions format, together with its
 * own description of the villager. This class is that address, on this machine only: it adds what the
 * villager knows about jobs and earlier meetings, lets the writer produce the reply, and carries out
 * what the villager decided (handing out a job, taking one back).
 */
final class Voice {

    private static final Gson GSON = new Gson();
    private static final Pattern PLAYER = Pattern.compile("\\[player_id:([0-9a-fA-F-]{36})]");
    private static final Pattern CHARACTER = Pattern.compile("\\[character_id:([0-9a-fA-F-]{36})]");
    private static final Pattern TAGS = Pattern.compile("\\[(world_id|player_id|character_id|use_memory|shared_memory):[^\\]]*]");
    /** MCA appends its list of things a villager can be told to do (follow, stay, ...) after this sentence. */
    private static final String COMMANDS_MARK = "The reply MUST be in this JSON format";
    private static final Pattern COMMAND_LINE = Pattern.compile("^\\s*\\*\\s*([^:\\s]+):\\s*(.+)$", Pattern.MULTILINE);

    private record Turn(String speaker, String content) {
    }

    /** What the game knows at the moment of the question; gathered on the server thread. */
    private record Scene(String facts, List<String> actions, BoardFlavor flavor, List<Rumours.Place> places, Model.Story telling) {
    }

    /** What is known about the country around a villager, and whether it is still being searched. */
    private record Country(List<Rumours.Place> known, boolean searching) {
    }

    private final QuestGivers mod;
    private HttpServer http;
    private ExecutorService pool;

    Voice(QuestGivers mod) {
        this.mod = mod;
    }

    void start(int port) {
        try {
            http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 16);
            pool = Executors.newFixedThreadPool(4, r -> {
                Thread t = new Thread(r, "questgivers-voice");
                t.setDaemon(true);
                return t;
            });
            http.setExecutor(pool);
            http.createContext("/", this::handle);
            http.start();
            QuestGivers.LOG.info("Villager chat is answered at http://127.0.0.1:{}/v1/chat/completions", port);
        } catch (IOException | RuntimeException e) {
            http = null;
            QuestGivers.LOG.error("Could not open port {} for villager chat ({}). Villagers will not answer free talk. "
                    + "Set another chatPort in config/questgivers.json and the same port in config/mca.json.", port, e.toString());
        }
    }

    void stop() {
        if (http != null) {
            http.stop(0);
        }
        if (pool != null) {
            pool.shutdownNow();
        }
    }

    boolean running() {
        return http != null;
    }

    private void handle(HttpExchange exchange) {
        String body;
        try {
            if (!"POST".equals(exchange.getRequestMethod())) {
                body = error("This address only answers villager chat requests.");
            } else {
                byte[] raw = exchange.getRequestBody().readNBytes(512 * 1024);
                body = answer(GSON.fromJson(new String(raw, StandardCharsets.UTF_8), JsonObject.class));
            }
        } catch (Exception e) {
            QuestGivers.LOG.warn("Villager chat request failed: {}", e.toString());
            body = error("The villager says nothing. (Their voice failed; see the server log.)");
        }
        try {
            // Always 200: MCA only reads the body of a successful answer, and shows its "error" text to the player.
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        } catch (IOException e) {
            QuestGivers.LOG.debug("Villager chat answer could not be sent: {}", e.toString());
        } finally {
            exchange.close();
        }
    }

    private static String error(String text) {
        JsonObject o = new JsonObject();
        o.addProperty("error", text);
        return GSON.toJson(o);
    }

    private String answer(JsonObject request) throws Exception {
        if (request == null || !request.has("messages")) {
            return error("The villager says nothing. (Empty request.)");
        }
        if (!mod.writer.enabled()) {
            return error("The villager says nothing. (No writer: " + mod.writer.describe() + ".)");
        }
        StringBuilder described = new StringBuilder();
        List<Turn> turns = new ArrayList<>();
        JsonArray messages = request.getAsJsonArray("messages");
        for (JsonElement element : messages) {
            JsonObject m = element.getAsJsonObject();
            String role = text(m, "role", "user");
            String content = text(m, "content", "");
            if (role.equals("system")) {
                described.append(content).append("\n");
            } else {
                turns.add(new Turn(text(m, "name", role.equals("assistant") ? "Villager" : "Traveller"), content));
            }
        }
        if (turns.isEmpty()) {
            return error("The villager says nothing. (Nothing was said to them.)");
        }
        Turn last = turns.remove(turns.size() - 1);
        String said = last.content().replaceAll("\\p{Cntrl}", " ").strip();
        if (said.length() > 400) {
            said = said.substring(0, 400);
        }

        String system = described.toString();
        UUID playerId = find(PLAYER, system);
        UUID villagerId = find(CHARACTER, system);
        system = TAGS.matcher(system).replaceAll("");
        LinkedHashMap<String, String> commands = new LinkedHashMap<>();
        int mark = system.indexOf(COMMANDS_MARK);
        if (mark >= 0) {
            Matcher lines = COMMAND_LINE.matcher(system.substring(mark));
            while (lines.find()) {
                commands.put(lines.group(1), lines.group(2).strip());
            }
            system = system.substring(0, mark);
        }
        system = system.strip();

        final boolean fresh = turns.isEmpty();
        final List<Rumours.Place> places = playerId == null || villagerId == null || !mod.config.rumours
                ? List.of() : placesNear(villagerId);
        Scene scene = playerId == null || villagerId == null ? null
                : onServer(() -> scene(playerId, villagerId, fresh, places));

        StringBuilder task = new StringBuilder();
        String background = mod.world.background();
        if (!background.isEmpty()) {
            task.append("The land the villager lives in, as everyone there knows it:\n").append(background).append("\n\n");
        }
        task.append("Who the villager is and what surrounds them, as the game describes it:\n").append(system).append("\n\n");
        if (scene != null && !scene.facts().isEmpty()) {
            task.append(scene.facts()).append("\n");
        }
        if (!turns.isEmpty()) {
            task.append("The conversation so far:\n");
            for (Turn t : turns) {
                task.append(t.speaker()).append(": ").append(t.content()).append("\n");
            }
            task.append("\n");
        }
        task.append(last.speaker()).append(" now says: \"").append(said).append("\"\n")
                .append("Give what the villager says next.");

        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("message", "What the villager says, one to three short sentences.");
        if (scene != null && !scene.actions().isEmpty()) {
            fields.put("action", "What the villager does because of this exchange. take_job_N only when the traveller has "
                    + "just clearly agreed to take job number N; hand_in only when the traveller says the job is done or "
                    + "asks for their pay; draw_map_N only when the traveller has just asked for a map, or to be shown the "
                    + "way, to place number N and the villager is willing; take_task only when the traveller has just clearly "
                    + "agreed to see to the villager's trouble; story_next only as the facts above say; otherwise none. One of: none, "
                    + String.join(", ", scene.actions()) + ".");
        }
        if (scene != null && scene.telling() != null) {
            fields.putAll(mod.stories.fields(scene.telling()));
        }
        if (scene != null && mod.config.talkHasConsequences) {
            fields.put("feeling", "How this exchange leaves the villager feeling about the traveller. warmer: the traveller "
                    + "did something for the villager or was notably kind, generous or good company. same: ordinary talk, "
                    + "questions and requests, which is most exchanges. colder: rude, pushy or dismissive. "
                    + "offended: they insulted, mocked or lied to the villager. threatened: they threatened the villager or "
                    + "their own. One of: warmer, same, colder, offended, threatened.");
        }
        if (!commands.isEmpty()) {
            StringBuilder list = new StringBuilder("Something the traveller asked the villager to do. Only when they asked "
                    + "for it just now, otherwise none. One of: none");
            commands.forEach((name, meaning) -> list.append("; ").append(name).append(" (").append(meaning).append(")"));
            fields.put("command", list.append(".").toString());
        }

        Optional<Map<String, String>> written = mod.writer.write(Writer.Occasion.CHAT, mod.writer.voicePrompt(), task.toString(), fields)
                .get(mod.config.llm.timeoutSeconds + 15L, TimeUnit.SECONDS);
        if (written.isEmpty()) {
            return error("The villager looks at you and says nothing. (Their voice is not available right now.)");
        }
        String message = written.get().get("message");
        String action = written.get().getOrDefault("action", "none").strip().toLowerCase();
        String command = written.get().getOrDefault("command", "none").strip();
        final String feeling = written.get().getOrDefault("feeling", "same").strip().toLowerCase();
        final Map<String, String> pieces = written.get();
        if (!commands.containsKey(command)) {
            command = "";
        }
        if (scene != null) {
            final String speaker = last.speaker();
            final String heard = said;
            Supplier<Boolean> after = () -> {
                afterReply(playerId, villagerId, scene, speaker, heard, message, action, feeling, pieces);
                return true;
            };
            onServer(after);
        }

        // MCA strips everything up to the first colon from a plain-text answer, so the answer always goes
        // back in its structured form.
        JsonObject structured = new JsonObject();
        structured.addProperty("message", message);
        structured.addProperty("optionalCommand", command);
        JsonObject assistant = new JsonObject();
        assistant.addProperty("role", "assistant");
        assistant.addProperty("content", GSON.toJson(structured));
        JsonObject choice = new JsonObject();
        choice.add("message", assistant);
        JsonArray choices = new JsonArray();
        choices.add(choice);
        JsonObject response = new JsonObject();
        response.add("choices", choices);
        return GSON.toJson(response);
    }

    /** Server thread: what this villager knows about work and about this player. */
    private Scene scene(UUID playerId, UUID villagerId, boolean fresh, List<Rumours.Place> places) {
        ServerPlayer player = mod.server.getPlayerList().getPlayer(playerId);
        Entity villager = findEntity(villagerId);
        if (player == null || villager == null) {
            return null;
        }
        StringBuilder facts = new StringBuilder();
        List<String> actions = new ArrayList<>();
        Model.Memory memory = mod.store.data.memory(playerId, villagerId);
        String biome = villager.level().getBiome(villager.blockPosition()).unwrapKey()
                .map(k -> k.identifier().getPath()).orElse("wilderness");
        BoardFlavor flavor = Bounties.flavorForBiome(biome);
        boolean adult = !(villager instanceof LivingEntity living && living.isBaby());
        if (mod.config.villagersGiveJobs && adult) {
            Optional<ActiveBounty> carried = mod.bounties.active(player);
            if (carried.isPresent() && mod.bounties.givenBy(carried.get(), villagerId)) {
                facts.append("The traveller is doing a job this villager gave them: ").append(Bounties.describe(carried.get()));
                if (carried.get().complete()) {
                    facts.append(". It is done; the villager only has to take it and pay.\n");
                    actions.add("hand_in");
                } else {
                    facts.append(". It is not finished yet.\n");
                }
            } else if (carried.isPresent()) {
                facts.append("The traveller already carries a job from elsewhere (").append(Bounties.describe(carried.get()))
                        .append("), so this villager cannot give them work until that is settled.\n");
            } else {
                List<BountyDefinition> jobs = mod.bounties.offers(villagerId, flavor, (ServerLevel) villager.level());
                if (!jobs.isEmpty()) {
                    facts.append("Paid work this villager can offer today. They bring it up only when the talk turns to "
                            + "work, and offer no other work:\n");
                    for (int i = 0; i < jobs.size(); i++) {
                        facts.append("  job ").append(i + 1).append(": ").append(Bounties.describe(jobs.get(i))).append("\n");
                        actions.add("take_job_" + (i + 1));
                    }
                }
            }
            if (memory.jobsDone > 0) {
                facts.append("The traveller has finished ").append(memory.jobsDone)
                        .append(memory.jobsDone == 1 ? " job" : " jobs").append(" for this villager before.\n");
            }
        }
        if (mod.config.villagerSenses) {
            String senses = Senses.describe(player, villager);
            if (!senses.isEmpty()) {
                facts.append("\nWhat the villager knows about themselves and this moment. It is background: they speak "
                        + "from it when the talk comes to it, and never recite it:\n").append(senses).append("\n");
            }
        }
        Model.Story telling = null;
        if (mod.config.storyQuests && villager.level() instanceof ServerLevel level) {
            Stories.Talk talk = mod.stories.talk(player, villager, memory, places, level);
            facts.append(talk.facts());
            actions.addAll(talk.actions());
            telling = talk.telling();
        }
        List<Rumours.Place> shown = places.subList(0, Math.min(5, places.size()));
        if (villager.level() instanceof ServerLevel level) {
            BlockPos pos = villager.blockPosition();
            String around = mod.world.around(level, pos);
            if (!around.isEmpty()) {
                facts.append(around).append("\n");
            }
            List<String> villages = otherVillages(level, pos);
            if (!shown.isEmpty() || !villages.isEmpty()) {
                facts.append("\nPlaces out in the country that the villager knows of. They are real, and the only ones "
                        + "the villager knows:\n");
                for (int i = 0; i < shown.size(); i++) {
                    facts.append("  place ").append(i + 1).append(": ").append(mod.rumours.describe(level, pos, shown.get(i))).append("\n");
                }
                villages.forEach(line -> facts.append("  ").append(line).append("\n"));
            }
            if (!shown.isEmpty() && adult) {
                long day = level.getDefaultClockTime() / 24000L;
                if (memory.mapDay == day) {
                    facts.append("They have already drawn the traveller a map today and will not draw another; pointing the way costs nothing.\n");
                } else if (memory.jobsDone > 0 || hearts(player, villager) >= mod.config.heartsForAMap) {
                    facts.append("They think well enough of the traveller to draw them a map to one of these places, if asked.\n");
                    for (int i = 0; i < shown.size(); i++) {
                        actions.add("draw_map_" + (i + 1));
                    }
                } else {
                    facts.append("They do not know the traveller well enough to draw them a map; pointing the way costs nothing.\n");
                }
            }
        }
        if (villager instanceof Villager trader) {
            int reputation = trader.getPlayerReputation(player);
            if (reputation <= -15) {
                facts.append("Because of how the traveller has behaved, the villager asks more from them than from others.\n");
            } else if (reputation >= 15) {
                facts.append("The villager thinks well of the traveller and gives them better prices than others.\n");
            }
        }
        if (fresh && !memory.lines.isEmpty()) {
            facts.append("From earlier meetings the villager remembers:\n");
            for (String line : memory.lines) {
                facts.append("  ").append(line).append("\n");
            }
        }
        return new Scene(facts.toString(), actions, flavor, shown, telling);
    }

    /** Server thread: remember the exchange and do what the villager decided. */
    private void afterReply(UUID playerId, UUID villagerId, Scene scene, String speaker, String said, String reply,
                            String action, String feeling, Map<String, String> pieces) {
        Model.Memory memory = mod.store.data.memory(playerId, villagerId);
        int keep = mod.config.memoryLines;
        memory.remember(speaker + ": " + said, keep);
        memory.remember("Villager: " + reply, keep);
        mod.store.markDirty();
        ServerPlayer player = mod.server.getPlayerList().getPlayer(playerId);
        Entity villager = findEntity(villagerId);
        if (player == null || villager == null) {
            return;
        }
        if (mod.config.talkHasConsequences) {
            feel(player, villager, memory, feeling, keep);
        }
        if (scene.telling() != null && mod.stories.told(scene.telling(), pieces)) {
            memory.remember("(The villager told the traveller of their trouble: " + scene.telling().title + ".)", keep);
        }
        if (!scene.actions().contains(action)) {
            return;
        }
        if (action.equals("take_task") && villager.level() instanceof ServerLevel level) {
            String taken = mod.stories.accept(player, villager, level);
            if (taken != null) {
                memory.remember("(The traveller agreed to see to it.)", keep);
                note(player, taken, ChatFormatting.GREEN);
            }
            return;
        }
        if (action.equals("story_next") && villager.level() instanceof ServerLevel level) {
            String moved = mod.stories.next(player, villager, memory, level);
            if (moved != null) {
                note(player, moved, ChatFormatting.GREEN);
            }
            return;
        }
        if (action.equals("hand_in")) {
            if (mod.bounties.handIn(player, villagerId, villager.blockPosition().above())) {
                memory.remember("(The traveller finished the job and was paid.)", keep);
                note(player, "Job handed in.", ChatFormatting.GREEN);
            } else {
                note(player, "The job is not finished yet.", ChatFormatting.GRAY);
            }
        } else if (action.startsWith("draw_map_") && villager.level() instanceof ServerLevel level) {
            int index = action.charAt(action.length() - 1) - '1';
            if (index >= 0 && index < scene.places().size()) {
                Rumours.Place place = scene.places().get(index);
                mod.rumours.drawMap(level, player, place, villager.getName().getString());
                memory.mapDay = level.getDefaultClockTime() / 24000L;
                memory.remember("(The villager drew the traveller a map to the " + place.name() + ".)", keep);
                note(player, villager.getName().getString() + " draws you a map to the " + place.name() + ".", ChatFormatting.GREEN);
            }
        } else if (action.startsWith("take_job_")) {
            int index = action.charAt(action.length() - 1) - '1';
            if (mod.bounties.accept(player, villagerId, scene.flavor(), index)) {
                String job = mod.bounties.active(player).map(Bounties::describe).orElse("a job");
                memory.remember("(The traveller took the job: " + job + ")", keep);
                note(player, "Job taken: " + job, ChatFormatting.GREEN);
            } else {
                note(player, "No job was taken: you already carry one, or took one only moments ago.", ChatFormatting.GRAY);
            }
        }
    }

    /**
     * How the traveller spoke changes how the villager regards them: liking and mood in MCA's own terms,
     * and the game's reputation, which sets the prices this villager asks from this player.
     */
    private void feel(ServerPlayer player, Entity villager, Model.Memory memory, String feeling, int keep) {
        String name = villager.getName().getString();
        int hearts;
        int mood;
        GossipType gossip;
        int weight;
        String note;
        ChatFormatting colour = ChatFormatting.GRAY;
        switch (feeling) {
            case "warmer" -> {
                long day = villager.level() instanceof ServerLevel level ? level.getDefaultClockTime() / 24000L : 0;
                if (memory.warmthDay != day) {
                    memory.warmthDay = day;
                    memory.warmth = 0;
                }
                if (memory.warmth >= 3) {
                    return;  // pleasant talk only goes so far in one day
                }
                memory.warmth++;
                hearts = 2;
                mood = 1;
                gossip = GossipType.MINOR_POSITIVE;
                weight = 1;
                note = name + " thinks a little better of you.";
            }
            case "colder" -> {
                hearts = -3;
                mood = -1;
                gossip = GossipType.MINOR_NEGATIVE;
                weight = 2;
                note = name + " thinks less of you.";
            }
            case "offended" -> {
                hearts = -10;
                mood = -3;
                gossip = GossipType.MINOR_NEGATIVE;
                weight = 10;
                note = name + " is offended.";
                colour = ChatFormatting.RED;
                memory.remember("(The traveller offended the villager.)", keep);
            }
            case "threatened" -> {
                hearts = -25;
                mood = -6;
                gossip = GossipType.MAJOR_NEGATIVE;
                weight = 10;
                note = name + " is afraid of you, and will not forget it.";
                colour = ChatFormatting.RED;
                memory.remember("(The traveller threatened the villager.)", keep);
            }
            default -> {
                return;
            }
        }
        if (villager instanceof Villager trader) {
            trader.getGossips().add(player.getUUID(), gossip, weight);
        }
        if (FabricLoader.getInstance().isModLoaded("mca")) {
            try {
                McaFacts.regard(player, villager, hearts, mood);
            } catch (Throwable t) {
                QuestGivers.LOG.debug("A villager's regard could not be changed: {}", t.toString());
            }
        }
        mod.store.markDirty();
        note(player, note, colour);
    }

    private static int hearts(ServerPlayer player, Entity villager) {
        if (FabricLoader.getInstance().isModLoaded("mca")) {
            try {
                return McaFacts.hearts(player, villager);
            } catch (Throwable t) {
                return 0;
            }
        }
        return 0;
    }

    private static List<String> otherVillages(ServerLevel level, BlockPos from) {
        if (FabricLoader.getInstance().isModLoaded("mca")) {
            try {
                return McaFacts.otherVillages(level, from, 6000, 3);
            } catch (Throwable t) {
                QuestGivers.LOG.debug("Other villages could not be listed: {}", t.toString());
            }
        }
        return List.of();
    }

    /**
     * The real places around a villager. The country is searched when a player first comes near; if that is
     * still going on when they speak, this waits a few seconds for it and otherwise answers without places.
     */
    private List<Rumours.Place> placesNear(UUID villagerId) {
        try {
            for (int waited = 0; waited < 32; waited++) {
                Country country = onServer(() -> {
                    Entity villager = findEntity(villagerId);
                    if (villager == null || !(villager.level() instanceof ServerLevel level)) {
                        return new Country(List.of(), false);
                    }
                    mod.rumours.lookAround(level, villager.blockPosition());
                    return new Country(mod.rumours.remembered(level, villager.blockPosition()), mod.rumours.searching(villager.blockPosition()));
                });
                if (country.known() != null) {
                    return country.known();
                }
                if (!country.searching()) {
                    break;
                }
                Thread.sleep(250);
            }
        } catch (Exception e) {
            QuestGivers.LOG.warn("The country around a villager could not be read: {}", e.toString());
        }
        return List.of();
    }

    private static void note(ServerPlayer player, String text, ChatFormatting colour) {
        player.sendSystemMessage(Component.literal(text).withStyle(colour));
    }

    private Entity findEntity(UUID id) {
        for (ServerLevel level : mod.server.getAllLevels()) {
            Entity e = level.getEntity(id);
            if (e != null) {
                return e;
            }
        }
        return null;
    }

    private <T> T onServer(Supplier<T> work) throws Exception {
        return mod.server.submit(work).get(10, TimeUnit.SECONDS);
    }

    private static UUID find(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        try {
            return m.find() ? UUID.fromString(m.group(1)) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String text(JsonObject o, String key, String fallback) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : fallback;
    }
}
