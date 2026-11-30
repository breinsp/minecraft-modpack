package stillwild.questgivers;

import com.parzival000.villagebounties.BountyText;
import com.parzival000.villagebounties.VillageBountiesState;
import com.parzival000.villagebounties.data.ActiveBounty;
import com.parzival000.villagebounties.data.BoardFlavor;
import com.parzival000.villagebounties.data.BoardRoller;
import com.parzival000.villagebounties.data.BountyDefinition;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * The jobs themselves come from the Village Bounties mod: it rolls them from its data-driven pools,
 * tracks kills and deliveries, shows progress on its HUD and pays the reward. A character here acts
 * as a walking bounty board for that system.
 */
public final class Bounties {

    private record Offers(long day, List<BountyDefinition> list) {
    }

    private final QuestGivers mod;
    private final Map<String, Offers> offers = new HashMap<>();

    Bounties(QuestGivers mod) {
        this.mod = mod;
    }

    /** The jobs this character has today. Rolled once per in-game day. */
    List<BountyDefinition> offers(Model.Npc npc, ServerLevel level) {
        long day = level.getGameTime() / 24000L;
        Offers current = offers.get(npc.id);
        if (current == null || current.day != day) {
            List<BountyDefinition> previous = current == null ? List.of() : current.list;
            List<BountyDefinition> rolled = BoardRoller.roll(flavor(npc), npc.uuid(), mod.config.jobsOnOffer, previous);
            current = new Offers(day, rolled.stream().limit(Math.max(1, mod.config.jobsOnOffer)).toList());
            offers.put(npc.id, current);
        }
        return current.list;
    }

    static BoardFlavor flavor(Model.Npc npc) {
        try {
            return npc.flavor == null ? BoardFlavor.GENERIC : BoardFlavor.valueOf(npc.flavor);
        } catch (IllegalArgumentException e) {
            return BoardFlavor.GENERIC;
        }
    }

    /** Village Bounties knows vanilla biomes; this maps the pack's own biome names onto its job themes. */
    static String flavorForBiome(String biomePath) {
        String b = biomePath.toLowerCase();
        if (containsAny(b, "snow", "frozen", "arctic", "tundra", "glacier", "ice")) {
            return BoardFlavor.SNOWY.name();
        }
        if (containsAny(b, "taiga", "boreal", "spruce", "fir", "pine", "conifer", "larch", "aspen")) {
            return BoardFlavor.TAIGA.name();
        }
        if (containsAny(b, "desert", "arid", "xeric", "painted", "salt", "badlands", "scrub")) {
            return BoardFlavor.DESERT.name();
        }
        if (containsAny(b, "savanna", "tropical", "monsoon", "mediterranean")) {
            return BoardFlavor.SAVANNA.name();
        }
        if (containsAny(b, "swamp", "marsh", "bog", "fen", "bayou", "mire", "muskeg", "wetland", "mangrove")) {
            return BoardFlavor.SWAMP.name();
        }
        if (containsAny(b, "plains", "prairie", "meadow", "field", "steppe", "grass", "forest", "wood")) {
            return BoardFlavor.PLAINS.name();
        }
        return BoardFlavor.GENERIC.name();
    }

    private static boolean containsAny(String s, String... parts) {
        for (String p : parts) {
            if (s.contains(p)) {
                return true;
            }
        }
        return false;
    }

    static String describe(BountyDefinition job) {
        return BountyText.bountyName(job).getString() + " (" + job.emeraldReward() + " emeralds)";
    }

    static String describe(ActiveBounty job) {
        return BountyText.bountyName(job).getString() + ": " + BountyText.progressText(job).getString();
    }

    Optional<ActiveBounty> active(ServerPlayer player) {
        VillageBountiesState.updateDeliverProgress(player);
        return VillageBountiesState.get(player).activeBounty();
    }

    boolean givenBy(ActiveBounty job, Model.Npc npc) {
        return npc.uuid().equals(job.sourceBoardId());
    }

    /** @return false when the player already has a job or Village Bounties' cooldown applies */
    boolean accept(ServerPlayer player, Model.Npc npc, int index) {
        List<BountyDefinition> list = offers(npc, player.level());
        if (index < 0 || index >= list.size()) {
            return false;
        }
        return VillageBountiesState.accept(player, list.get(index), npc.uuid());
    }

    /** Take the goods or count the kills and pay out, next to the character. */
    boolean handIn(ServerPlayer player, Model.Npc npc) {
        Optional<ActiveBounty> job = active(player);
        if (job.isEmpty() || !job.get().complete()) {
            return false;
        }
        if (!VillageBountiesState.complete(player, new BlockPos(npc.x, npc.y + 1, npc.z))) {
            return false;
        }
        mod.store.data.memory(player.getUUID(), npc).jobsDone++;
        mod.store.markDirty();
        return true;
    }

    void giveUp(ServerPlayer player) {
        VillageBountiesState.cancel(player);
    }
}
