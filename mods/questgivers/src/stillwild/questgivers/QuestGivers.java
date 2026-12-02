package stillwild.questgivers;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.world.entity.Entity;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gives the villagers of MCA Reborn their voice, their work and a world to belong to. MCA makes every
 * villager a person who lives, works and fights in the village. This mod answers what players say to
 * them, written by Claude; lets them hand out and take back the jobs of the Village Bounties mod in
 * conversation; gives the world a written history and names for its regions; lets villagers tell of
 * real places out in the country; and makes how a player speaks to them matter.
 *
 * THE RULE ABOUT CLAUDE. This mod calls Claude on exactly two occasions:
 *   1. when a world is set up: its history and name parts are written once and stored
 *      (again only if an operator types /questgiver world write);
 *   2. when a player says something to a villager: one request per line the player speaks.
 * Nothing else may call it. No timers, no background jobs, no villagers who speak unasked, no text
 * prepared ahead of need. Everything between those two occasions (region names, titles on the screen,
 * finding places, reputation, maps) works from what is stored and from the game itself. Writer.write
 * makes every caller name its occasion, and /questgiver status shows the count of each.
 */
public final class QuestGivers implements ModInitializer {

    public static final Logger LOG = LoggerFactory.getLogger("questgivers");

    Config config;
    Store store;
    Writer writer;
    MinecraftServer server;
    final Bounties bounties = new Bounties(this);
    final Voice voice = new Voice(this);
    final World world = new World(this);
    final Rumours rumours = new Rumours(this);
    final Stories stories = new Stories(this);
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
            if (config.worldLore && store.data.lore == null) {
                world.setUp(LOG::info);  // occasion 1: once per world
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            voice.stop();
            rumours.stop();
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
            if (ticks % 40 == 0) {
                world.tick(s);  // region names on the screen; reads stored names only
                if (config.storyQuests) {
                    stories.tick(s);  // has a traveller reached the place their story sends them to?
                }
                if (config.rumours) {
                    rumours.tick(s);  // searches the country around villagers a player has come near; the game's own search
                }
            }
            if (ticks % 1200 == 0) {
                store.saveIfDirty();
            }
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (store != null && config.storyQuests) {
                stories.died(entity);
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> registerCommands(dispatcher));
    }

    private void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        // For every player: the story they are seeing to.
        dispatcher.register(Commands.literal("quest").executes(ctx -> {
            net.minecraft.server.level.ServerPlayer player = ctx.getSource().getPlayerOrException();
            ctx.getSource().sendSuccess(() -> Component.literal(stories.journal(player)), false);
            return 1;
        }).then(Commands.literal("drop").executes(ctx -> {
            net.minecraft.server.level.ServerPlayer player = ctx.getSource().getPlayerOrException();
            ctx.getSource().sendSuccess(() -> Component.literal(stories.drop(player)), false);
            return 1;
        })));
        dispatcher.register(Commands.literal("questgiver")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("status").executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> Component.literal("Writer: " + writer.describe()
                            + (writer.enabled() ? "" : " (not answering)") + ". Villager chat address: "
                            + (voice.running() ? "http://127.0.0.1:" + config.chatPort + "/v1/chat/completions" : "not open")
                            + ". Villagers give jobs: " + config.villagersGiveJobs + ". World background: "
                            + (store.data.lore == null ? (world.settingUp() ? "being written" : "none") : "written (" + store.data.lore.realm + ")")
                            + ". Requests to Claude since the server started: " + writer.callCount() + "."), false);
                    return 1;
                }))
                .then(Commands.literal("troubled").executes(ctx -> {
                    // Which villagers near here have a trouble of their own, for an operator who wants to find a story.
                    CommandSourceStack src = ctx.getSource();
                    net.minecraft.world.phys.AABB box = net.minecraft.world.phys.AABB.ofSize(src.getPosition(), 160, 64, 160);
                    java.util.List<String> names = new java.util.ArrayList<>();
                    for (net.minecraft.world.entity.npc.villager.Villager v
                            : src.getLevel().getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class, box)) {
                        if (stories.troubled(v)) {
                            names.add(v.getName().getString());
                        }
                    }
                    src.sendSuccess(() -> Component.literal(names.isEmpty() ? "Nobody near here has a trouble."
                            : "Troubled near here: " + String.join(", ", names) + "."), false);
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
                .then(Commands.literal("world").executes(ctx -> {
                    CommandSourceStack src = ctx.getSource();
                    String background = world.background();
                    if (background.isEmpty()) {
                        src.sendSuccess(() -> Component.literal(world.settingUp() ? "The world's background is being written."
                                : "This world has no written background. /questgiver world write has it written."), false);
                        return 0;
                    }
                    ServerLevel level = src.getLevel();
                    String here = world.around(level, net.minecraft.core.BlockPos.containing(src.getPosition()));
                    src.sendSuccess(() -> Component.literal(background + (here.isEmpty() ? "" : "\n" + here)), false);
                    return 1;
                }).then(Commands.literal("write").executes(ctx -> {
                    // An operator asks for the background to be written (again). Two requests to Claude.
                    CommandSourceStack src = ctx.getSource();
                    world.setUp(line -> {
                        LOG.info(line);
                        src.sendSuccess(() -> Component.literal(line), false);
                    });
                    return 1;
                })))
                .then(Commands.literal("places").then(Commands.argument("villager", EntityArgument.entity()).executes(ctx -> {
                    // The real places a villager at this spot knows of. Searches the world if need be; calls nobody.
                    Entity villager = EntityArgument.getEntity(ctx, "villager");
                    if (!(villager.level() instanceof ServerLevel level)) {
                        return 0;
                    }
                    rumours.lookAround(level, villager.blockPosition());
                    java.util.List<Rumours.Place> places = rumours.remembered(level, villager.blockPosition());
                    if (places == null) {
                        ctx.getSource().sendSuccess(() -> Component.literal("The country around " + villager.getName().getString()
                                + " is being searched. Ask again in a little while."), false);
                        return 0;
                    }
                    StringBuilder out = new StringBuilder(villager.getName().getString() + " knows of " + places.size() + " places:");
                    for (Rumours.Place place : places) {
                        out.append("\n  ").append(rumours.describe(level, villager.blockPosition(), place))
                                .append("  [").append(place.pos().getX()).append(" ").append(place.pos().getZ()).append("]");
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal(out.toString()), false);
                    return 1;
                }))));
    }
}
