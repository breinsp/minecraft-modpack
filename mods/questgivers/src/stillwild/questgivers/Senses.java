package stillwild.questgivers;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;

/**
 * What a villager can tell about themselves and the moment they are in: their body, what they carry and
 * trade, what they are doing, where things are, who and what is around them, and how the traveller in
 * front of them looks. Everything here is read from the game on the server thread and written as plain
 * sentences for the writer. Nothing is in numbers a person would not use: no coordinates, no health points.
 */
final class Senses {

    private static final int NEAR = 16;
    private static final int DANGER = 24;
    private static final EquipmentSlot[] WORN = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private Senses() {
    }

    /** @param player the traveller being spoken to, or null when nobody is */
    static String describe(ServerPlayer player, Entity entity) {
        StringBuilder out = new StringBuilder();
        if (!(entity instanceof LivingEntity self) || !(entity.level() instanceof ServerLevel level)) {
            return "";
        }
        part(out, () -> body(self));
        part(out, () -> gear(self));
        if (self instanceof Villager villager) {
            part(out, () -> pack(villager));
            part(out, () -> trades(villager));
        }
        part(out, () -> doing(self, level));
        part(out, () -> places(self));
        if (FabricLoader.getInstance().isModLoaded("mca")) {
            // Family, village and standing orders live in MCA's own data. Kept in a class of its own so that
            // this mod still starts, and still answers, when MCA is missing or has changed underneath it.
            part(out, () -> McaFacts.describe(player, entity));
        }
        part(out, () -> company(self, player, level));
        part(out, () -> danger(self, level));
        if (player != null) {
            part(out, () -> traveller(self, player));
        }
        return out.toString();
    }

    private interface Part {
        String text();
    }

    /** One part failing (another mod's entity behaving oddly) must never cost the villager their voice. */
    private static void part(StringBuilder out, Part part) {
        try {
            String text = part.text();
            if (text != null && !text.isBlank()) {
                out.append(text.strip()).append("\n");
            }
        } catch (Throwable t) {
            QuestGivers.LOG.debug("A detail about a villager could not be read: {}", t.toString());
        }
    }

    // ----- the villager themselves -----

    private static String body(LivingEntity self) {
        StringBuilder s = new StringBuilder("The villager is ").append(condition(self)).append(".");
        if (self.isOnFire()) {
            s.append(" They are on fire.");
        }
        LivingEntity attacker = self.getLastHurtByMob();
        if (attacker != null && attacker.isAlive()) {
            s.append(" ").append(capital(a(kind(attacker)))).append(" struck them moments ago.");
        }
        LivingEntity fought = self.getLastHurtMob();
        if (fought != null && fought != attacker && self.tickCount - self.getLastHurtMobTimestamp() < 1200) {
            s.append(" They fought ").append(a(kind(fought))).append(fought.isAlive() ? "" : " and killed it").append(" a short while ago.");
        }
        return s.toString();
    }

    private static String condition(LivingEntity e) {
        float share = e.getMaxHealth() <= 0 ? 1 : e.getHealth() / e.getMaxHealth();
        if (share >= 0.95f) {
            return "unhurt";
        }
        if (share >= 0.7f) {
            return "lightly hurt";
        }
        if (share >= 0.4f) {
            return "wounded";
        }
        if (share >= 0.15f) {
            return "badly wounded";
        }
        return "close to death";
    }

    private static String gear(LivingEntity e) {
        List<String> held = new ArrayList<>();
        addNamed(held, e.getMainHandItem());
        addNamed(held, e.getOffhandItem());
        List<String> worn = new ArrayList<>();
        for (EquipmentSlot slot : WORN) {
            addNamed(worn, e.getItemBySlot(slot));
        }
        if (held.isEmpty() && worn.isEmpty()) {
            return "They carry nothing in their hands and wear no armour.";
        }
        return (held.isEmpty() ? "Their hands are empty." : "In their hands: " + String.join(" and ", held) + ".")
                + (worn.isEmpty() ? " They wear no armour." : " They wear: " + String.join(", ", worn) + ".");
    }

    private static String pack(Villager villager) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (ItemStack stack : villager.getInventory().getItems()) {
            if (!stack.isEmpty()) {
                counts.merge(name(stack), stack.getCount(), Integer::sum);
            }
        }
        return counts.isEmpty() ? "" : "In their pockets: " + counted(counts, 8) + ".";
    }

    private static String trades(Villager villager) {
        if (villager.isBaby()) {
            return "";
        }
        List<String> lines = new ArrayList<>();
        for (MerchantOffer offer : villager.getOffers()) {
            if (lines.size() >= 8) {
                break;
            }
            ItemStack gives = offer.getResult();
            ItemStack wants = offer.getCostA();
            if (gives.isEmpty() || wants.isEmpty()) {
                continue;
            }
            String extra = offer.getCostB().isEmpty() ? "" : " and " + amount(offer.getCostB());
            String line = gives.is(Items.EMERALD) && extra.isEmpty()
                    ? "buys " + amount(wants) + " for " + amount(gives)
                    : "sells " + amount(gives) + " for " + amount(wants) + extra;
            lines.add(line + (offer.isOutOfStock() ? " (none left today)" : ""));
        }
        return lines.isEmpty() ? "" : "What they trade, at prices they do not bargain over; the trade itself is done by hand, "
                + "not by talking: " + String.join("; ", lines) + ".";
    }

    private static String doing(LivingEntity self, ServerLevel level) {
        StringBuilder s = new StringBuilder();
        long time = Math.floorMod(level.getDefaultClockTime(), 24000L);
        s.append("It is ").append(timeOfDay(time)).append(". ");
        s.append(level.canSeeSky(self.blockPosition().above()) ? "They are under the open sky. " : "They are under a roof. ");
        if (self.isSleeping()) {
            return s.append("They were asleep in bed until the traveller spoke to them.").toString();
        }
        LivingEntity target = target(self);
        if (target != null && target.isAlive()) {
            return s.append("They are in the middle of a fight with ").append(a(kind(target))).append(".").toString();
        }
        Optional<Activity> activity = self.getBrain().getActiveNonCoreActivity();
        String what = activity.map(a -> switch (a.getName()) {
            case "work" -> "They are at their work.";
            case "rest" -> "It is their time to rest; they are heading to bed or already home.";
            case "meet" -> "They are spending time at the village gathering place.";
            case "idle" -> "They have no task at the moment and are wandering about.";
            case "play" -> "They are playing.";
            case "panic" -> "They are frightened and running from danger.";
            case "hide" -> "They are hiding from danger.";
            case "raid", "pre_raid" -> "The village is being raided.";
            case "fight" -> "They are in the middle of a fight.";
            case "celebrate" -> "They are celebrating with the village.";
            default -> "";
        }).orElse("");
        return s.append(what).toString();
    }

    private static LivingEntity target(LivingEntity self) {
        if (self instanceof Mob mob && mob.getTarget() != null) {
            return mob.getTarget();
        }
        Brain<?> brain = self.getBrain();
        return brain.hasMemoryValue(MemoryModuleType.ATTACK_TARGET) ? brain.getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null) : null;
    }

    private static String timeOfDay(long t) {
        if (t >= 23000 || t < 1000) {
            return "dawn";
        }
        if (t < 5000) {
            return "morning";
        }
        if (t < 7000) {
            return "midday";
        }
        if (t < 11000) {
            return "afternoon";
        }
        if (t < 13000) {
            return "dusk";
        }
        return t < 17000 || t >= 19000 ? "night" : "the middle of the night";
    }

    private static String places(LivingEntity self) {
        Brain<?> brain = self.getBrain();
        StringBuilder s = new StringBuilder();
        place(s, self, brain, MemoryModuleType.HOME, "Their home (where their bed is)");
        place(s, self, brain, MemoryModuleType.JOB_SITE, "Their workplace");
        place(s, self, brain, MemoryModuleType.MEETING_POINT, "The village bell and gathering place");
        return s.toString();
    }

    private static void place(StringBuilder s, LivingEntity self, Brain<?> brain, MemoryModuleType<GlobalPos> type, String label) {
        if (!brain.hasMemoryValue(type)) {
            return;
        }
        GlobalPos pos = brain.getMemory(type).orElse(null);
        if (pos != null && pos.dimension().equals(self.level().dimension())) {
            s.append(label).append(" is ").append(whereFrom(self.blockPosition(), pos.pos())).append(". ");
        }
    }

    // ----- around them -----

    private static String company(LivingEntity self, ServerPlayer player, ServerLevel level) {
        List<String> people = new ArrayList<>();
        for (LivingEntity other : level.getEntitiesOfClass(LivingEntity.class, self.getBoundingBox().inflate(NEAR, 6, NEAR),
                e -> e != self && e != player && e.isAlive() && (e instanceof Villager || e instanceof ServerPlayer))) {
            if (people.size() >= 6) {
                break;
            }
            String who = other.getName().getString();
            if (other instanceof ServerPlayer) {
                who += " (another traveller)";
            } else if (other instanceof Villager v) {
                String job = v.getVillagerData().profession().unwrapKey().map(k -> k.identifier().getPath()).orElse("none");
                who += v.isBaby() ? " (a child)" : job.equals("none") ? "" : " (" + words(job) + ")";
            }
            people.add(who);
        }
        return people.isEmpty() ? "Nobody else is within earshot." : "Also within earshot: " + String.join(", ", people) + ".";
    }

    private static String danger(LivingEntity self, ServerLevel level) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        LivingEntity nearest = null;
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, self.getBoundingBox().inflate(DANGER, 8, DANGER),
                e -> e != self && e.isAlive() && e instanceof Enemy)) {
            counts.merge(kind(e), 1, Integer::sum);
            if (nearest == null || e.distanceToSqr(self) < nearest.distanceToSqr(self)) {
                nearest = e;
            }
        }
        if (nearest == null) {
            return "No monsters are in sight.";
        }
        return "Monsters in sight: " + counted(counts, 5) + "; the nearest, " + a(kind(nearest)) + ", is "
                + whereFrom(self.blockPosition(), nearest.blockPosition()) + ".";
    }

    private static String traveller(LivingEntity self, ServerPlayer player) {
        StringBuilder s = new StringBuilder("The traveller in front of them is ").append(condition(player));
        if (player.getFoodData().getFoodLevel() <= 6) {
            s.append(" and looks starved");
        }
        s.append(". ");
        List<String> held = new ArrayList<>();
        addNamed(held, player.getMainHandItem());
        addNamed(held, player.getOffhandItem());
        s.append(held.isEmpty() ? "The traveller's hands are empty. " : "The traveller holds " + String.join(" and ", held) + ". ");
        List<String> worn = new ArrayList<>();
        for (EquipmentSlot slot : WORN) {
            addNamed(worn, player.getItemBySlot(slot));
        }
        s.append(worn.isEmpty() ? "The traveller wears no armour." : "The traveller wears: " + String.join(", ", worn) + ".");
        return s.toString();
    }

    // ----- wording -----

    /** "about 40 paces to the north-east", as seen from a place. One block is one pace. */
    static String whereFrom(BlockPos from, BlockPos to) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double distance = Math.sqrt(dx * dx + dz * dz);
        if (distance < 5) {
            return "right here";
        }
        String[] compass = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};
        double angle = Math.toDegrees(Math.atan2(dx, -dz));  // north is towards smaller z, east towards larger x
        String direction = compass[(int) Math.floorMod(Math.round(angle / 45.0), 8L)];
        long paces = distance < 30 ? Math.round(distance / 5.0) * 5 : distance < 200 ? Math.round(distance / 10.0) * 10
                : Math.round(distance / 50.0) * 50;
        return "about " + paces + " paces to the " + direction;
    }

    private static void addNamed(List<String> list, ItemStack stack) {
        if (!stack.isEmpty()) {
            list.add(a(name(stack)));
        }
    }

    private static String amount(ItemStack stack) {
        String name = name(stack);
        // the one item counted in every trade; the rest read well enough as "20 wheat"
        return stack.getCount() + " " + (stack.getCount() != 1 && name.equals("emerald") ? "emeralds" : name);
    }

    /** The plain name of an item, the same whatever language the server runs in: "iron sword". */
    private static String name(ItemStack stack) {
        String plain = words(BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath());
        if (stack.getCustomName() != null) {
            return plain + " named \"" + stack.getCustomName().getString() + "\"";
        }
        return stack.isEnchanted() ? "enchanted " + plain : plain;
    }

    static String kind(Entity e) {
        return words(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath());
    }

    private static String words(String id) {
        return id.replace('_', ' ').replace('/', ' ');
    }

    private static String counted(Map<String, Integer> counts, int limit) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (parts.size() >= limit) {
                parts.add("and more");
                break;
            }
            parts.add(e.getValue() + " " + e.getKey());
        }
        return String.join(", ", parts);
    }

    static String article(String noun) {
        return a(noun);
    }

    private static String a(String noun) {
        if (noun.isEmpty() || noun.endsWith("s")) {
            return noun;  // leggings, boots, shears
        }
        return ("aeiou".indexOf(noun.charAt(0)) < 0 ? "a " : "an ") + noun;
    }

    private static String capital(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
