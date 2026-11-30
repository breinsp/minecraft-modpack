package stillwild.questgivers;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.LinkedHashMap;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Village characters who feel like people: they have a name, a trade and a past, walk about, remember
 * who they have met, can be talked to freely, and hand out the jobs of the Village Bounties mod.
 * A language model, when configured, writes what they say; the jobs themselves are never its doing.
 */
public final class QuestGivers implements ModInitializer {

    public static final Logger LOG = LoggerFactory.getLogger("questgivers");

    Config config;
    Store store;
    Writer writer;
    MinecraftServer server;
    final Npcs npcs = new Npcs(this);
    final Bounties bounties = new Bounties(this);
    final Talk talk = new Talk(this);
    final Life life = new Life(this);
    private int ticks;

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            config = Config.load(FabricLoader.getInstance().getConfigDir().resolve("questgivers.json"));
            store = new Store(s.getWorldPath(LevelResource.ROOT).resolve("data").resolve("questgivers.json"));
            store.load();
            writer = new Writer(config.llm);
            LOG.info("{} village characters known in this world.", store.data.npcs.size());
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            if (store != null) {
                store.saveIfDirty();
            }
            if (writer != null) {
                writer.shutdown();
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            if (store == null) {
                return;
            }
            ticks++;
            life.tick(s);
            if (ticks % 200 == 0) {
                for (ServerPlayer p : s.getPlayerList().getPlayers()) {
                    npcs.populateAround(p);
                }
            }
            if (ticks % 1200 == 0) {
                store.saveIfDirty();
            }
        });
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (store == null || !(player instanceof ServerPlayer sp)) {
                return InteractionResult.PASS;
            }
            Model.Npc npc = store.data.npcs.get(entity.getUUID().toString());
            if (npc == null) {
                return InteractionResult.PASS;
            }
            if (hand == InteractionHand.MAIN_HAND) {
                talk.open(sp, npc);
            }
            return InteractionResult.SUCCESS;
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> registerCommands(dispatcher));
    }

    private interface NpcAction {
        void run(ServerPlayer player, Model.Npc npc, CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException;
    }

    private void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        // Player commands. The dialog buttons run these; they only work standing next to the character.
        dispatcher.register(Commands.literal("npc")
                .then(near("talk", (p, n, c) -> talk.open(p, n)))
                .then(near("about", (p, n, c) -> talk.about(p, n)))
                .then(near("work", (p, n, c) -> talk.work(p, n)))
                .then(near("handin", (p, n, c) -> talk.handedIn(p, n, bounties.handIn(p, n))))
                .then(near("giveup", (p, n, c) -> {
                    bounties.giveUp(p);
                    talk.open(p, n);
                }))
                .then(Commands.literal("accept").then(Commands.argument("npc", StringArgumentType.word())
                        .then(Commands.argument("job", IntegerArgumentType.integer(0, 9))
                                .executes(ctx -> withNpc(ctx, (p, n, c) ->
                                        talk.accepted(p, n, bounties.accept(p, n, IntegerArgumentType.getInteger(c, "job"))))))))
                .then(Commands.literal("say").then(Commands.argument("npc", StringArgumentType.word())
                        .then(Commands.argument("words", StringArgumentType.greedyString())
                                .executes(ctx -> withNpc(ctx, (p, n, c) ->
                                        talk.say(p, n, StringArgumentType.getString(c, "words"))))))));

        // Operator commands.
        dispatcher.register(Commands.literal("questgiver")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("spawn").executes(ctx -> {
                    CommandSourceStack src = ctx.getSource();
                    BlockPos pos = BlockPos.containing(src.getPosition());
                    Model.Npc npc = npcs.create(src.getLevel(), pos.getX(), pos.getY(), pos.getZ(), pos.south());
                    src.sendSuccess(() -> Component.literal(npc == null ? "Could not place a character here."
                            : "Placed " + npc.name + " (" + npc.occupation + "), handle " + npc.handle()), true);
                    return npc == null ? 0 : 1;
                }))
                .then(Commands.literal("list").executes(ctx -> {
                    for (Model.Npc n : store.data.npcs.values()) {
                        ctx.getSource().sendSuccess(() -> Component.literal(n.handle() + "  " + n.name + ", " + n.occupation
                                + " at " + n.x + " " + n.y + " " + n.z + ", jobs: " + n.flavor
                                + (n.backstory != null ? "  [written]" : "  [template]")), false);
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal(store.data.npcs.size() + " characters; writer "
                            + (writer.enabled() ? "on (" + config.llm.model + ")" : "off (templates)")), false);
                    return store.data.npcs.size();
                }))
                .then(Commands.literal("jobs").then(Commands.argument("npc", StringArgumentType.word()).executes(ctx -> {
                    Model.Npc n = npcs.byHandle(StringArgumentType.getString(ctx, "npc"));
                    if (n == null) {
                        ctx.getSource().sendFailure(Component.literal("No character with that handle."));
                        return 0;
                    }
                    var jobs = bounties.offers(n, ctx.getSource().getLevel());
                    for (var job : jobs) {
                        ctx.getSource().sendSuccess(() -> Component.literal(Bounties.describe(job)), false);
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal(jobs.size() + " jobs on offer from " + n.name), false);
                    return jobs.size();
                })))
                .then(Commands.literal("remove").then(Commands.argument("npc", StringArgumentType.word()).executes(ctx -> {
                    Model.Npc n = npcs.byHandle(StringArgumentType.getString(ctx, "npc"));
                    if (n == null) {
                        ctx.getSource().sendFailure(Component.literal("No character with that handle."));
                        return 0;
                    }
                    npcs.remove(server, n);
                    ctx.getSource().sendSuccess(() -> Component.literal("Removed " + n.name + "."), true);
                    return 1;
                })))
                .then(Commands.literal("testwriter").executes(ctx -> {
                    CommandSourceStack src = ctx.getSource();
                    if (!writer.enabled()) {
                        src.sendFailure(Component.literal("The writer is off: no credential found, or switched off in the config."));
                        return 0;
                    }
                    LinkedHashMap<String, String> fields = new LinkedHashMap<>();
                    fields.put("greeting", "What an innkeeper says when a traveller walks in. One sentence.");
                    writer.write("Character: an innkeeper in a small northern village. Write their greeting.", fields)
                            .thenAccept(r -> server.execute(() -> LOG.info("Writer test: {}",
                                    r.map(m -> m.get("greeting")).orElse("no answer; see the warnings above"))));
                    src.sendSuccess(() -> Component.literal("Asked " + config.llm.model + "; the answer appears in the server log."), false);
                    return 1;
                })));
    }

    private LiteralArgumentBuilder<CommandSourceStack> near(String name, NpcAction action) {
        return Commands.literal(name).then(Commands.argument("npc", StringArgumentType.word())
                .executes(ctx -> withNpc(ctx, action)));
    }

    private int withNpc(CommandContext<CommandSourceStack> ctx, NpcAction action) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Model.Npc npc = npcs.byHandle(StringArgumentType.getString(ctx, "npc"));
        if (npc == null) {
            ctx.getSource().sendFailure(Component.literal("There is nobody by that name here."));
            return 0;
        }
        double dx = player.getX() - npc.x;
        double dz = player.getZ() - npc.z;
        if (dx * dx + dz * dz > 24 * 24) {
            ctx.getSource().sendFailure(Component.literal("You are too far away from " + npc.name + "."));
            return 0;
        }
        action.run(player, npc, ctx);
        return 1;
    }
}
