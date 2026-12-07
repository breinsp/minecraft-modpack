package stillwild.smalllogs;

import java.util.List;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry;
import net.minecraft.client.color.block.BlockTintSources;

/** The grass of the sod roof takes the biome's grass colour, like a grass block (tint index 0 in the models). */
public class SmallLogsClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        BlockColorRegistry.register(List.of(BlockTintSources.grass()),
            SmallLogs.SOD_ROOF, SmallLogs.SOD_ROOF_STAIRS, SmallLogs.SOD_ROOF_SLAB);
    }
}
