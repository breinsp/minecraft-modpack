package stillwild.questgivers;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Chore;
import net.conczin.mca.entity.ai.MoveState;
import net.conczin.mca.entity.ai.relationship.RelationshipState;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/**
 * What only MCA Reborn knows about a villager: their family by name, their village, and what they have
 * been asked to do. This is the one class that touches MCA's own code; Senses calls it only when MCA is
 * installed and survives it failing.
 */
final class McaFacts {

    private McaFacts() {
    }

    /** @param player the traveller being spoken to, or null when nobody is */
    static String describe(ServerPlayer player, Entity entity) {
        if (!(entity instanceof VillagerEntityMCA villager) || !(entity.level() instanceof ServerLevel level)) {
            return "";
        }
        StringBuilder s = new StringBuilder();
        UUID traveller = player == null ? null : player.getUUID();

        if (villager.isGuard()) {
            s.append("They are one of the village's armed guards; keeping monsters away from the village is their duty.\n");
        }
        if (villager.getInfectionProgress() > 0) {
            s.append("A zombie's bite has infected them and it is getting worse.\n");
        }
        if (villager.getVillagerBrain().isPanicking()) {
            s.append("They are badly frightened right now.\n");
        }
        MoveState move = villager.getVillagerBrain().getMoveState();
        if (move == MoveState.FOLLOW) {
            s.append("They agreed to come along and are walking with the one who asked.\n");
        } else if (move == MoveState.STAY) {
            s.append("They were asked to stay where they are, and are doing so.\n");
        }
        Chore chore = villager.getVillagerBrain().getCurrentJob();
        if (chore != null && chore != Chore.NONE) {
            s.append("They were asked to ").append(switch (chore) {
                case PROSPECT -> "search the ground for ore";
                case HARVEST -> "bring in the harvest";
                case CHOP -> "cut wood";
                case HUNT -> "hunt";
                case FISH -> "fish";
                default -> "do a chore";
            }).append(" and are at it.\n");
        }

        Optional<Village> village = villager.getResidency().getHomeVillage();
        if (village.isPresent()) {
            Village v = village.get();
            String name = v.getName();
            s.append("Their village");
            if (name != null && !name.isBlank()) {
                s.append(" is called ").append(name).append(". It");
            }
            s.append(" has ").append(v.getPopulation()).append(v.getPopulation() == 1 ? " inhabitant" : " inhabitants")
                    .append("; its middle is ").append(Senses.whereFrom(villager.blockPosition(), new BlockPos(v.getCenter())))
                    .append(".\n");
        } else {
            s.append("They belong to no village.\n");
        }

        FamilyTreeNode node = villager.getRelationships().getFamilyEntry();
        FamilyTree tree = FamilyTree.get(level);
        RelationshipState state = villager.getRelationships().getRelationshipState();
        String partner = FamilyTreeNode.isValid(node.partner())
                ? tree.getOrEmpty(node.partner()).map(n -> who(n, traveller)).orElse("") : "";
        if (!partner.isEmpty() && state != null) {
            switch (state) {
                case MARRIED_TO_VILLAGER, MARRIED_TO_PLAYER -> s.append("They are married to ").append(partner).append(".\n");
                case ENGAGED -> s.append("They are engaged to ").append(partner).append(".\n");
                case PROMISED -> s.append("They are promised to ").append(partner).append(".\n");
                case WIDOW -> s.append("They are widowed; they were married to ").append(partner).append(".\n");
                default -> {
                }
            }
        } else if (villager.isBaby()) {
            // a child: nothing to say about marriage
        } else if (state == RelationshipState.WIDOW) {
            s.append("They are widowed.\n");
        } else {
            s.append("They have no husband or wife.\n");
        }
        if (villager.getRelationships().getPregnancy().isPregnant()) {
            s.append("They are expecting a child.\n");
        }
        family(s, "Their parents: ", node.getParents(), traveller);
        family(s, "Their brothers and sisters: ", node.getSiblings().filter(n -> !n.id().equals(node.id())), traveller);
        family(s, "Their children: ", node.lookup(node.streamChildren()), traveller);
        return s.toString();
    }

    /** Other villages this one knows of, nearest first, as lines a villager can speak from. */
    static List<String> otherVillages(ServerLevel level, BlockPos from, int within, int limit) {
        List<Village> others = new java.util.ArrayList<>();
        for (Village v : net.conczin.mca.server.world.data.VillageManager.get(level)) {
            double d = Math.sqrt(new BlockPos(v.getCenter()).distSqr(from));
            if (d > 160 && d < within && v.getPopulation() > 0) {
                others.add(v);
            }
        }
        others.sort((a, b) -> Double.compare(new BlockPos(a.getCenter()).distSqr(from), new BlockPos(b.getCenter()).distSqr(from)));
        List<String> lines = new java.util.ArrayList<>();
        for (Village v : others.subList(0, Math.min(limit, others.size()))) {
            BlockPos centre = new BlockPos(v.getCenter());
            String name = v.getName() == null || v.getName().isBlank() ? "a village without a name" : "the village of " + v.getName();
            lines.add(name + " (" + v.getPopulation() + " people), " + Rumours.howFar(from, centre) + " to the " + Rumours.compass(from, centre));
        }
        return lines;
    }

    /** The villager's dead, as {name, what they were to the villager}: the people a story can be about. */
    static List<String[]> deadKin(Entity entity) {
        List<String[]> out = new java.util.ArrayList<>();
        if (!(entity instanceof VillagerEntityMCA villager) || !(entity.level() instanceof ServerLevel level)) {
            return out;
        }
        FamilyTreeNode node = villager.getRelationships().getFamilyEntry();
        node.getParents().filter(FamilyTreeNode::isDeceased).forEach(n -> add(out, n, female(n) ? "mother" : "father"));
        node.getSiblings().filter(n -> n.isDeceased() && !n.id().equals(node.id())).forEach(n -> add(out, n, female(n) ? "sister" : "brother"));
        if (FamilyTreeNode.isValid(node.partner())) {
            FamilyTree.get(level).getOrEmpty(node.partner()).filter(FamilyTreeNode::isDeceased)
                    .ifPresent(n -> add(out, n, female(n) ? "wife" : "husband"));
        }
        return out;
    }

    private static void add(List<String[]> out, FamilyTreeNode n, String relation) {
        if (n.getName() != null && !n.getName().isBlank() && !n.isPlayer()) {
            out.add(new String[] {n.getName(), relation});
        }
    }

    private static boolean female(FamilyTreeNode n) {
        return String.valueOf(n.gender()).toLowerCase().contains("female");
    }

    /** The nearest other village as {id, name, centre}, or null. */
    static Object[] nearestOtherVillage(ServerLevel level, BlockPos from, int within) {
        Village best = null;
        double bestD = Double.MAX_VALUE;
        for (Village v : net.conczin.mca.server.world.data.VillageManager.get(level)) {
            double d = Math.sqrt(new BlockPos(v.getCenter()).distSqr(from));
            if (d > 200 && d < within && d < bestD && v.getPopulation() > 0 && v.getName() != null && !v.getName().isBlank()) {
                best = v;
                bestD = d;
            }
        }
        return best == null ? null : new Object[] {best.getId(), best.getName(), new BlockPos(best.getCenter())};
    }

    /** The id of the village this villager lives in, or -1. */
    static int villageId(Entity entity) {
        return entity instanceof VillagerEntityMCA villager
                ? villager.getResidency().getHomeVillage().map(Village::getId).orElse(-1) : -1;
    }

    /** How this villager stands with the player, in MCA's own count of hearts. 0 for anything that is not an MCA villager. */
    static int hearts(ServerPlayer player, Entity entity) {
        return entity instanceof VillagerEntityMCA villager ? villager.getVillagerBrain().getMemoriesForPlayer(player).getHearts() : 0;
    }

    /** Move the villager's regard for the player and their mood. */
    static void regard(ServerPlayer player, Entity entity, int hearts, int mood) {
        if (entity instanceof VillagerEntityMCA villager) {
            if (hearts != 0) {
                villager.getVillagerBrain().getMemoriesForPlayer(player).modHearts(hearts);
            }
            if (mood != 0) {
                villager.getVillagerBrain().modifyMoodValue(mood);
            }
        }
    }

    private static void family(StringBuilder s, String label, Stream<FamilyTreeNode> nodes, UUID traveller) {
        List<String> names = nodes.map(n -> who(n, traveller)).filter(n -> !n.isEmpty()).limit(8).toList();
        if (!names.isEmpty()) {
            s.append(label).append(String.join(", ", names)).append(".\n");
        }
    }

    private static String who(FamilyTreeNode n, UUID traveller) {
        if (traveller != null && traveller.equals(n.id())) {
            return "the traveller they are talking to";
        }
        String name = n.getName();
        if (name == null || name.isBlank()) {
            return "";
        }
        return name + (n.isDeceased() ? " (dead)" : "");
    }
}
