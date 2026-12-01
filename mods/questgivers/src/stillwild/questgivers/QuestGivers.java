package stillwild.questgivers;

import com.mojang.brigadier.CommandDispatcher;
import java.util.LinkedHashMap;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.world.entity.Entity;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gives the villagers of MCA Reborn their voice and their work. MCA makes every villager a person
 * who lives, works and fights in the village; this mod answers what players say to them, written by
 * Claude, and lets them hand out and take back the jobs of the Village Bounties mod in conversation.
 */
public final class QuestGivers implements ModInitializer {

    public static final Logger LOG = LoggerFactory.getLogger("questgivers");

    Config config;
    Store store;
    Writer writer;
    MinecraftServer server;
    final Bounties bounties = new Bounties(this);
    final Voice voice = new Voice(this);
    private int ticks;

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            config = Config.load(FabricLoader.getInstance().getConfigDir().resolve("questgivers.json"));
            store = new Store(s.getWorldPath(LevelResource.ROOT).resolve("data").resolve("questgivers.json"));
            store.load();
            writer = new Writer(config.llm);
            voice.start(config.chatPort);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            voice.stop();
            if (store != null) {
                store.saveIfDirty();
            }
            if (writer != null) {
                writer.shutdown();
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            if (store != null && ++ticks % 1200 == 0) {
                store.saveIfDirty();
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> registerCommands(dispatcher));
    }

    private void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("questgiver")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("status").executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> Component.literal("Writer: " + writer.describe()
                            + (writer.enabled() ? "" : " (not answering)") + ". Villager chat address: "
                            + (voice.running() ? "http://127.0.0.1:" + config.chatPort + "/v1/chat/completions" : "not open")
                            + ". Villagers give jobs: " + config.villagersGiveJobs + "."), false);
                    return 1;
                }))
                .then(Commands.literal("senses").then(Commands.argument("villager", EntityArgument.entity()).executes(ctx -> {
                    // What this villager would know if spoken to now; the traveller is the one who asks, if a player.
                    Entity villager = EntityArgument.getEntity(ctx, "villager");
                    String senses = Senses.describe(ctx.getSource().getPlayer(), villager);
                    ctx.getSource().sendSuccess(() -> Component.literal(senses.isEmpty()
                            ? "Nothing is known about that." : villager.getName().getString() + ":\n" + senses.strip()), false);
                    return 1;
                })))
                .then(Commands.literal("testwriter").executes(ctx -> {
                    CommandSourceStack src = ctx.getSource();
                    if (!writer.enabled()) {
                        src.sendFailure(Component.literal("The writer is off: " + writer.describe() + ". See the server log from start-up."));
                        return 0;
                    }
                    LinkedHashMap<String, String> fields = new LinkedHashMap<>();
                    fields.put("greeting", "What an innkeeper says when a traveller walks in. One sentence.");
                    writer.write("Villager: an innkeeper in a small northern village. Write their greeting.", fields)
                            .thenAccept(r -> server.execute(() -> LOG.info("Writer test: {}",
                                    r.map(m -> m.get("greeting")).orElse("no answer; see the warnings above"))));
                    src.sendSuccess(() -> Component.literal("Asked (" + writer.describe() + "); the answer appears in the server log."), false);
                    return 1;
                })));
    }
}
