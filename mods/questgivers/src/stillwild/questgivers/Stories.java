package stillwild.questgivers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.gossip.GossipType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.Level;

/**
 * Stories: what a troubled villager asks of a traveller, in several steps, in place of an errand.
 *
 * The game builds the bones of each story from what is really there: the villager's own dead by name,
 * a real place found by Rumours, another real village. It then checks every step itself: reaching the
 * place, the death of whoever holds it, the thing carried back, the word passed on.
 *
 * Claude gives the story its telling, and only inside a reply to something the player has just said:
 * the reply in which the villager first speaks of their trouble also carries the story's title, its
 * premise, the names of the thing and the foe, and what is found at the place. Those are stored, and
 * nothing is asked for again. No request is made when a step is reached or a foe dies.
 */
final class Stories {

    /** How close a traveller must come to a place for it to count as reached. */
    private static final int REACHED = 40;
    private static final String TAG = "questgivers_story";

    /** What the scene of a conversation needs to know about stories. */
    record Talk(String facts, List<String> actions, Model.Story telling) {
    }

    private final QuestGivers mod;
    private final Map<String, Long> lastSpawn = new HashMap<>();

    Stories(QuestGivers mod) {
        this.mod = mod;
    }

    private Map<String, Model.Story> active() {
        return mod.store.data.active;
    }

    private static long day(ServerLevel level) {
        return level.getDefaultClockTime() / 24000L;
    }

    // ----- who has a trouble, and what it is -----

    boolean troubled(Entity villager) {
        UUID id = villager.getUUID();
        boolean adult = !(villager instanceof LivingEntity living && living.isBaby());
        return adult && Math.floorMod(id.getLeastSignificantBits() ^ id.getMostSignificantBits(), (long) Math.max(1, mod.config.troubledOneIn)) == 0;
    }

    /** The story this villager has for this player: one already begun, or new bones if they have a trouble now. Null if none. */
    private Model.Story offer(ServerPlayer player, Entity villager, Model.Memory memory, List<Rumours.Place> places, ServerLevel level) {
        Map<String, Model.Story> mine = mod.store.data.offers.computeIfAbsent(player.getUUID().toString(), k -> new HashMap<>());
        Model.Story known = mine.get(villager.getUUID().toString());
        if (known != null) {
            return known;
        }
        if (!troubled(villager) || level.dimension() != Level.OVERWORLD
                || (memory.storyDay >= 0 && day(level) - memory.storyDay < mod.config.daysBetweenStories)) {
            return null;
        }
        Random random = new Random(villager.getUUID().getLeastSignificantBits() * 31 + memory.storiesDone * 7919L);
        BlockPos home = villager.blockPosition();
        List<String[]> dead = mca() ? safe(() -> McaFacts.deadKin(villager), List.of()) : List.of();
        Object[] otherVillage = mca() ? safe(() -> McaFacts.nearestOtherVillage(level, home, 6000), null) : null;
        List<Rumours.Place> forts = places.stream().filter(p -> p.kind().equals("fort")).toList();
        List<Rumours.Place> elsewhere = places.stream().filter(p -> !p.kind().equals("tavern") && !p.kind().equals("dwelling")).toList();

        List<String> kinds = new ArrayList<>();
        if (!dead.isEmpty() && !elsewhere.isEmpty()) {
            kinds.add("kin");
        }
        if (!elsewhere.isEmpty()) {
            kinds.add("seek");
        }
        if (!forts.isEmpty()) {
            kinds.add("raiders");
        }
        if (otherVillage != null) {
            kinds.add("letter");
        }
        if (kinds.isEmpty()) {
            return null;
        }
        Model.Story story = new Model.Story();
        story.id = UUID.randomUUID().toString().substring(0, 8);
        story.kind = kinds.get(random.nextInt(kinds.size()));
        story.giver = villager.getUUID().toString();
        story.giverName = villager.getName().getString();
        story.gx = home.getX();
        story.gy = home.getY();
        story.gz = home.getZ();
        story.day = day(level);
        Rumours.Place place = null;
        switch (story.kind) {
            case "kin" -> {
                place = elsewhere.get(random.nextInt(elsewhere.size()));
                String[] kin = dead.get(random.nextInt(dead.size()));
                story.subject = kin[0];
                story.matter = kin[0] + ", the villager's " + kin[1] + ", died years ago and lies unhonoured at the " + place.name()
                        + ", " + where(home, place.pos()) + ". Something that was " + kin[0] + "'s is still there, and whatever now "
                        + "holds the place keeps it. The villager wants it brought home.";
                story.steps.add(step("go", "Go to the " + place.name() + ", " + where(home, place.pos()) + " of " + story.giverName + "'s village."));
                story.steps.add(step("slay", "Deal with whatever holds the " + place.name() + "."));
                story.steps.add(speak(story.giver, story.giverName, true, "Bring what you found back to " + story.giverName + "."));
            }
            case "raiders" -> {
                place = forts.get(random.nextInt(forts.size()));
                story.matter = "Raiders from the " + place.name() + ", " + where(home, place.pos()) + ", have been taking from the "
                        + "village's flocks and stores, and one of them leads the rest. The villager wants that leader dead.";
                story.steps.add(step("go", "Go to the " + place.name() + ", " + where(home, place.pos()) + " of " + story.giverName + "'s village."));
                story.steps.add(step("slay", "Kill the one who leads the raiders at the " + place.name() + "."));
                story.steps.add(speak(story.giver, story.giverName, false, "Tell " + story.giverName + " it is done."));
            }
            case "letter" -> {
                story.subject = (String) otherVillage[1];
                BlockPos there = (BlockPos) otherVillage[2];
                story.matter = "The villager has kin or an old debt in the village of " + story.subject + ", " + where(home, there)
                        + ", and has heard nothing from there for a long time. They want a letter carried to any grown person "
                        + "of that village, and the answer brought back.";
                Model.Step carry = speak(null, "any grown villager of " + story.subject, true,
                        "Carry the letter to the village of " + story.subject + ", " + where(home, there) + " of " + story.giverName + "'s village, and give it to anyone grown there.");
                carry.village = (Integer) otherVillage[0];
                carry.receive = "answer";
                story.steps.add(carry);
                Model.Step back = speak(story.giver, story.giverName, true, "Bring the answer back to " + story.giverName + ".");
                back.bring = "answer";
                story.steps.add(back);
            }
            default -> {
                place = elsewhere.get(random.nextInt(elsewhere.size()));
                String belief = mod.world.belief(place.kind());
                story.matter = "The villager has long wondered what became of the " + place.name() + ", " + where(home, place.pos())
                        + (belief.isBlank() ? "" : " (of such places people say: " + belief + ")")
                        + ". They want someone to go there and bring back whatever writing or sign is left.";
                story.steps.add(step("go", "Go to the " + place.name() + ", " + where(home, place.pos()) + " of " + story.giverName + "'s village, and look for what was left there."));
                story.steps.add(speak(story.giver, story.giverName, true, "Bring what you found back to " + story.giverName + "."));
            }
        }
        if (place != null) {
            story.place = new Model.Spot(place.kind(), place.name(), place.pos().getX(), place.pos().getY(), place.pos().getZ());
        }
        double far = place == null ? Math.sqrt(((BlockPos) otherVillage[2]).distSqr(home)) : Math.sqrt(place.pos().distSqr(home));
        story.reward = (int) Math.min(36, 8 + far / 120 + (story.kind.equals("kin") || story.kind.equals("raiders") ? 6 : 0));
        mine.put(story.giver, story);
        mod.store.markDirty();
        return story;
    }

    private static String where(BlockPos from, BlockPos to) {
        return Rumours.howFar(from, to) + " to the " + Rumours.compass(from, to);
    }

    private static Model.Step step(String type, String line) {
        Model.Step s = new Model.Step();
        s.type = type;
        s.line = line;
        return s;
    }

    private static Model.Step speak(String villager, String who, boolean bring, String line) {
        Model.Step s = step("speak", line);
        s.villager = villager;
        s.who = who;
        s.bring = bring ? "thing" : null;
        return s;
    }

    /** The pieces of text a story needs, asked for in the reply in which the villager first speaks of their trouble. */
    LinkedHashMap<String, String> fields(Model.Story story) {
        String unless = " Write none here unless the villager speaks of their trouble in this very reply.";
        LinkedHashMap<String, String> f = new LinkedHashMap<>();
        f.put("story_title", "A name for this matter as a traveller's journal would head it, three to five words." + unless);
        f.put("story_premise", "Two or three sentences in the third person and past tense that fix the story: what happened, to "
                + "whom, and what the villager asks. Keep the real names and places given, and add small details of your own "
                + "that fit the land's history." + unless);
        f.put("story_thing", switch (story.kind) {
            case "letter" -> "The letter the traveller is to carry, named in a few words, such as a sealed letter in a birch-bark case.";
            case "raiders" -> "Something the raiders' leader took from the village, named in a few words. Decide what it is.";
            case "kin" -> "The keepsake to be brought home, named in a few words with whose it was. Decide what it is: a ring, a knife, a brooch, a pipe or the like.";
            default -> "The writing that is found at the place, named in a few words. Decide what it is: a ledger, a last letter, a carved slate or the like.";
        } + unless);
        if (story.kind.equals("kin") || story.kind.equals("raiders")) {
            f.put("story_foe", "A name and byname for whoever holds the place, two or three words." + unless);
        }
        if (!story.kind.equals("letter")) {
            f.put("story_arrival", "One or two sentences in the second person: what the traveller sees on reaching the place." + unless);
        }
        if (story.kind.equals("seek") || story.kind.equals("letter")) {
            f.put("story_note", (story.kind.equals("seek")
                    ? "What the writing found there says: three or four sentences in the words of whoever wrote it long ago."
                    : "What the answer that comes back from " + story.subject + " says: two or three sentences, as a letter.") + unless);
        }
        return f;
    }

    /** Server thread. The reply told the story: keep its text. Returns false if the villager did not speak of it after all. */
    boolean told(Model.Story story, Map<String, String> written) {
        String premise = written.getOrDefault("story_premise", "none");
        String title = written.getOrDefault("story_title", "none");
        if (story.told || premise.equalsIgnoreCase("none") || premise.length() < 20 || title.equalsIgnoreCase("none")) {
            return false;
        }
        story.title = title;
        story.premise = premise;
        story.thing = clean(written.get("story_thing"), "a keepsake");
        story.foe = clean(written.get("story_foe"), "the one who holds it");
        story.arrival = clean(written.get("story_arrival"), "");
        story.note = clean(written.get("story_note"), "");
        story.told = true;
        mod.store.markDirty();
        return true;
    }

    private static String clean(String text, String fallback) {
        return text == null || text.isBlank() || text.equalsIgnoreCase("none") ? fallback : text.strip();
    }

    // ----- what a villager knows of stories when spoken to -----

    /** Server thread. */
    Talk talk(ServerPlayer player, Entity villager, Model.Memory memory, List<Rumours.Place> places, ServerLevel level) {
        StringBuilder facts = new StringBuilder();
        List<String> actions = new ArrayList<>();
        String me = villager.getUUID().toString();
        Model.Story going = active().get(player.getUUID().toString());
        if (going != null) {
            Model.Step step = going.steps.get(Math.min(going.at, going.steps.size() - 1));
            boolean own = me.equals(going.giver);
            if (step.type.equals("speak") && meant(step, villager, going)) {
                boolean has = step.bring == null || holds(player, going, step.bring);
                facts.append("The traveller is seeing to a matter").append(own ? " this villager put to them" : " that " + going.giverName
                        + " of another village put to them").append(": ").append(going.premise).append("\n");
                if (step.bring != null) {
                    facts.append(has ? "The traveller has " + partName(going, step.bring) + " with them, meant for this villager. "
                            : "The traveller does not have " + partName(going, step.bring) + " with them yet, so nothing can be settled. ");
                }
                if (has) {
                    if (step.receive != null) {
                        facts.append("This villager reads it and gives an answer to carry back, which says: ").append(going.note).append(" ");
                    }
                    facts.append(going.at == going.steps.size() - 1
                            ? "That settles the matter: the villager is moved, thanks them and pays " + going.reward + " emeralds. "
                            : "The villager takes it up with them. ");
                    facts.append("When the traveller says why they have come or hands it over, the villager does this: action story_next.\n");
                    actions.add("story_next");
                }
            } else if (own) {
                facts.append("The traveller has taken on this villager's trouble: ").append(going.premise).append(" Where it stands: ")
                        .append(step.line).append(" The villager has no other work for them until it is settled.\n");
            }
            return new Talk(facts.toString(), actions, null);
        }
        Model.Story offer = offer(player, villager, memory, places, level);
        if (offer != null && !offer.told) {
            facts.append("Something weighs on this villager, and they would ask a capable traveller to see to it. They speak of it "
                    + "when the talk turns to work, to help, or to how they are; otherwise they keep it to themselves. The matter, "
                    + "with real names and places that must be kept: ").append(offer.matter).append(" They would pay ")
                    .append(offer.reward).append(" emeralds.\n");
            return new Talk(facts.toString(), actions, offer);
        }
        if (offer != null) {
            facts.append("The villager has told the traveller of their trouble: ").append(offer.premise).append(" They would pay ")
                    .append(offer.reward).append(" emeralds. If the traveller now clearly agrees to see to it: action take_task.\n");
            actions.add("take_task");
            return new Talk(facts.toString(), actions, null);
        }
        for (Villager other : level.getEntitiesOfClass(Villager.class, villager.getBoundingBox().inflate(48, 12, 48))) {
            if (other != villager && troubled(other) && !mod.store.data.memory(player.getUUID(), other.getUUID()).finished(day(level), mod.config.daysBetweenStories)) {
                facts.append("This villager has no work to give, but ").append(other.getName().getString())
                        .append(" has been troubled of late; a traveller looking for work could ask them.\n");
                break;
            }
        }
        return new Talk(facts.toString(), actions, null);
    }

    private boolean meant(Model.Step step, Entity villager, Model.Story story) {
        if (step.villager != null) {
            return step.villager.equals(villager.getUUID().toString());
        }
        boolean adult = !(villager instanceof LivingEntity living && living.isBaby());
        return adult && step.village >= 0 && mca() && safe(() -> McaFacts.villageId(villager), -1) == step.village;
    }

    // ----- taking a story on and moving it along -----

    /** Server thread. The traveller has agreed. */
    String accept(ServerPlayer player, Entity villager, ServerLevel level) {
        String who = player.getUUID().toString();
        Map<String, Model.Story> mine = mod.store.data.offers.get(who);
        Model.Story story = mine == null ? null : mine.get(villager.getUUID().toString());
        if (story == null || !story.told) {
            return null;
        }
        if (active().containsKey(who)) {
            return "You are already seeing to another matter. /quest shows it.";
        }
        mine.remove(story.giver);
        story.at = 0;
        active().put(who, story);
        mod.store.markDirty();
        if (story.kind.equals("letter")) {
            give(player, part(story, "thing"));
        } else if (story.place != null) {
            mod.rumours.drawMap(level, player, new Rumours.Place(story.place.kind, story.place.name,
                    new BlockPos(story.place.x, story.place.y, story.place.z)), story.giverName);
        }
        return "Taken on: " + story.title + ". " + story.steps.get(0).line + " (/quest shows this again.)";
    }

    /** Server thread. The villager spoken to has done their part of a "speak" step. */
    String next(ServerPlayer player, Entity villager, Model.Memory memory, ServerLevel level) {
        String who = player.getUUID().toString();
        Model.Story story = active().get(who);
        if (story == null) {
            return null;
        }
        Model.Step step = story.steps.get(story.at);
        if (!step.type.equals("speak") || !meant(step, villager, story)) {
            return null;
        }
        if (step.bring != null && !take(player, story, step.bring)) {
            return "You do not have " + partName(story, step.bring) + " with you.";
        }
        if (step.receive != null) {
            give(player, part(story, step.receive));
        }
        story.at++;
        mod.store.markDirty();
        if (story.at < story.steps.size()) {
            return story.steps.get(story.at).line;
        }
        active().remove(who);
        give(player, new ItemStack(Items.EMERALD, story.reward));
        memory.jobsDone++;
        memory.storiesDone++;
        memory.storyDay = day(level);
        memory.remember("(The traveller settled the villager's trouble: " + story.title + ".)", mod.config.memoryLines);
        if (villager instanceof Villager trader) {
            trader.getGossips().add(player.getUUID(), GossipType.MAJOR_POSITIVE, 4);
        }
        if (mca()) {
            safe(() -> {
                McaFacts.regard(player, villager, 15, 4);
                return true;
            }, false);
        }
        return story.title + " is settled. " + story.giverName + " pays you " + story.reward + " emeralds.";
    }

    /** Server thread, once a second: has anyone reached the place their story sends them to? No calls to Claude. */
    void tick(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Model.Story story = active().get(player.getUUID().toString());
            if (story == null || story.place == null || story.at >= story.steps.size()
                    || !(player.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) {
                continue;
            }
            Model.Step step = story.steps.get(story.at);
            double dx = player.getX() - story.place.x;
            double dz = player.getZ() - story.place.z;
            if (dx * dx + dz * dz > REACHED * REACHED) {
                continue;
            }
            boolean peaceful = level.getDifficulty() == Difficulty.PEACEFUL;
            if (step.type.equals("go")) {
                if (!story.arrival.isBlank()) {
                    tell(player, story.arrival, ChatFormatting.GRAY);
                }
                story.at++;
                mod.store.markDirty();
                Model.Step then = story.steps.get(story.at);
                if (then.type.equals("slay")) {
                    if (peaceful) {
                        slain(story, player, null);
                    } else {
                        spawnFoe(level, player, story);
                        tell(player, then.line, ChatFormatting.YELLOW);
                    }
                } else {
                    give(player, part(story, "thing"));
                    tell(player, "Among what is left here you find " + story.thing + ". " + then.line, ChatFormatting.YELLOW);
                }
            } else if (step.type.equals("slay")) {
                // The foe is gone without having died where we could see it (the world was set to peaceful, or it was cleared away).
                boolean gone = story.foeId == null || level.getEntity(UUID.fromString(story.foeId)) == null;
                long now = level.getGameTime();
                if (gone && now - lastSpawn.getOrDefault(story.id, 0L) > 400) {
                    if (peaceful) {
                        slain(story, player, null);
                    } else {
                        spawnFoe(level, player, story);
                    }
                }
            }
        }
    }

    /** Server thread. Something died: was it the one a story is about? */
    void died(LivingEntity entity) {
        String id = entity.getUUID().toString();
        for (Map.Entry<String, Model.Story> e : active().entrySet()) {
            Model.Story story = e.getValue();
            if (id.equals(story.foeId) && story.at < story.steps.size() && story.steps.get(story.at).type.equals("slay")) {
                ServerPlayer player = mod.server.getPlayerList().getPlayer(UUID.fromString(e.getKey()));
                slain(story, player, entity);
                return;
            }
        }
    }

    private void slain(Model.Story story, ServerPlayer player, LivingEntity foe) {
        story.at++;
        story.foeId = null;
        mod.store.markDirty();
        if (story.kind.equals("kin")) {
            if (foe != null && foe.level() instanceof ServerLevel level) {
                ItemEntity dropped = new ItemEntity(level, foe.getX(), foe.getY() + 0.5, foe.getZ(), part(story, "thing"));
                dropped.setUnlimitedLifetime();
                dropped.setGlowingTag(true);
                level.addFreshEntity(dropped);
            } else if (player != null) {
                give(player, part(story, "thing"));
            }
        }
        if (player != null && story.at < story.steps.size()) {
            tell(player, (foe == null ? "The place is quiet. " : story.foe + " is dead. ")
                    + (story.kind.equals("kin") ? "You find " + story.thing + ". " : "") + story.steps.get(story.at).line, ChatFormatting.YELLOW);
        }
    }

    private void spawnFoe(ServerLevel level, ServerPlayer player, Model.Story story) {
        EntityType<? extends Mob> type = switch (story.place.kind) {
            case "fort", "great_house", "tower" -> EntityTypes.VINDICATOR;
            case "wreck" -> EntityTypes.DROWNED;
            case "crypt", "temple" -> EntityTypes.SKELETON;
            default -> EntityTypes.ZOMBIE;
        };
        Random random = new Random();
        Mob leader = null;
        for (int i = 0; i < 3; i++) {
            Mob mob = type.create(level, EntitySpawnReason.EVENT);
            if (mob == null) {
                continue;
            }
            BlockPos at = standNear(level, player.blockPosition(), random);
            mob.snapTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, random.nextFloat() * 360f, 0f);
            mob.finalizeSpawn(level, level.getCurrentDifficultyAt(at), EntitySpawnReason.EVENT, null);
            mob.setPersistenceRequired();
            if (mob.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) {
                mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));  // the dead burn in daylight without one
                mob.setDropChance(EquipmentSlot.HEAD, 0f);
            }
            if (leader == null) {
                leader = mob;
                mob.setCustomName(Component.literal(story.foe));
                mob.setCustomNameVisible(true);
                AttributeInstance health = mob.getAttribute(Attributes.MAX_HEALTH);
                if (health != null) {
                    health.setBaseValue(health.getBaseValue() * 2.5);
                    mob.setHealth(mob.getMaxHealth());
                }
            }
            level.addFreshEntity(mob);
        }
        if (leader != null) {
            story.foeId = leader.getUUID().toString();
            lastSpawn.put(story.id, level.getGameTime());
            mod.store.markDirty();
        }
    }

    /** A spot to stand on, ten or so blocks from a place, at about the same height: works above ground and below it. */
    private static BlockPos standNear(ServerLevel level, BlockPos from, Random random) {
        for (int tries = 0; tries < 24; tries++) {
            double angle = random.nextDouble() * Math.PI * 2;
            int distance = 8 + random.nextInt(7);
            int x = from.getX() + (int) Math.round(Math.cos(angle) * distance);
            int z = from.getZ() + (int) Math.round(Math.sin(angle) * distance);
            for (int y = from.getY() + 4; y >= from.getY() - 4; y--) {
                BlockPos pos = new BlockPos(x, y, z);
                if (level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir() && level.getBlockState(pos.below()).blocksMotion()) {
                    return pos;
                }
            }
        }
        return from;
    }

    // ----- the things a story is carried by -----

    private static String partName(Model.Story story, String part) {
        return part.equals("answer") ? "the answer from " + story.subject : story.thing;
    }

    private ItemStack part(Model.Story story, String part) {
        boolean paper = part.equals("answer") || story.kind.equals("letter") || story.kind.equals("seek");
        ItemStack stack = new ItemStack(paper ? Items.PAPER : Items.GOLD_NUGGET);
        String name = partName(story, part);
        stack.set(DataComponents.ITEM_NAME, Component.literal(Character.toUpperCase(name.charAt(0)) + name.substring(1)));
        List<Component> lore = new ArrayList<>();
        String text = part.equals("answer") || story.kind.equals("seek") ? story.note : "";
        for (String line : wrap(text, 38)) {
            lore.add(Component.literal(line).withStyle(ChatFormatting.GRAY));
        }
        lore.add(Component.literal(story.title).withStyle(ChatFormatting.DARK_GRAY));
        stack.set(DataComponents.LORE, new ItemLore(lore));
        CompoundTag tag = new CompoundTag();
        tag.putString(TAG, story.id + ":" + part);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    private static List<String> wrap(String text, int width) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split("\\s+")) {
            if (line.length() + word.length() + 1 > width && line.length() > 0) {
                lines.add(line.toString());
                line.setLength(0);
            }
            line.append(line.length() == 0 ? "" : " ").append(word);
        }
        if (line.length() > 0) {
            lines.add(line.toString());
        }
        return lines;
    }

    private static boolean is(ItemStack stack, Model.Story story, String part) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getStringOr(TAG, "").equals(story.id + ":" + part);
    }

    private static boolean holds(ServerPlayer player, Model.Story story, String part) {
        return player.getInventory().contains(stack -> is(stack, story, part));
    }

    private static boolean take(ServerPlayer player, Model.Story story, String part) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty() && is(stack, story, part)) {
                player.getInventory().removeItem(i, stack.getCount());
                return true;
            }
        }
        return false;
    }

    private static void give(ServerPlayer player, ItemStack stack) {
        player.getInventory().placeItemBackInInventory(stack);
    }

    private static void tell(ServerPlayer player, String text, ChatFormatting colour) {
        player.sendSystemMessage(Component.literal(text).withStyle(colour));
    }

    // ----- for the /quest command -----

    String journal(ServerPlayer player) {
        Model.Story story = active().get(player.getUUID().toString());
        if (story == null) {
            return "You have taken on no one's trouble. Villagers who have one speak of it when you ask after work.";
        }
        return story.title + "\n" + story.premise + "\nNow: " + story.steps.get(Math.min(story.at, story.steps.size() - 1)).line;
    }

    String drop(ServerPlayer player) {
        Model.Story story = active().remove(player.getUUID().toString());
        if (story == null) {
            return "You have nothing to give up.";
        }
        mod.store.markDirty();
        return "You have given up on: " + story.title + ".";
    }

    private static boolean mca() {
        return FabricLoader.getInstance().isModLoaded("mca");
    }

    private interface Risky<T> {
        T get();
    }

    private static <T> T safe(Risky<T> work, T fallback) {
        try {
            return work.get();
        } catch (Throwable t) {
            QuestGivers.LOG.debug("A detail for a story could not be read: {}", t.toString());
            return fallback;
        }
    }
}
