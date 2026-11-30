package spike.zshim;

import com.mojang.serialization.MapCodec;
import net.fabricmc.api.ModInitializer;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Filter;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.filter.AbstractFilter;

/**
 * Server-side helper for running Still Life 0.3 on Minecraft 26.2:
 * registers the one density function Still Life uses from More Density Functions ("moredfs:z",
 * the block Z coordinate, that mod has no 26.x build), restores the removed random_patch feature
 * type, and quiets one very noisy world-generation diagnostic.
 */
public final class ZShim implements ModInitializer {

    public enum ZCoordinate implements DensityFunction.SimpleFunction {
        INSTANCE;

        public static final KeyDispatchDataCodec<ZCoordinate> CODEC = KeyDispatchDataCodec.of(MapCodec.unit(INSTANCE));

        @Override
        public double compute(DensityFunction.FunctionContext context) {
            return context.blockZ();
        }

        @Override
        public double minValue() {
            return -30_000_000;
        }

        @Override
        public double maxValue() {
            return 30_000_000;
        }

        @Override
        public KeyDispatchDataCodec<? extends DensityFunction> codec() {
            return CODEC;
        }
    }

    @Override
    public void onInitialize() {
        Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE,
                Identifier.fromNamespaceAndPath("moredfs", "z"), ZCoordinate.CODEC.codec());
        Registry.register(BuiltInRegistries.FEATURE,
                Identifier.fromNamespaceAndPath("minecraft", "random_patch"), new RandomPatchFeature());
        quietUnsafeReadDiagnostic();
    }

    /**
     * Minecraft 26.x logs an error every time a feature reads terrain two chunks away. Still Life's
     * wide tree groups do that constantly (hundreds of thousands of lines while pre-generating),
     * and generation is unaffected. Hide that one message unless -Dzshim.showUnsafeReads=true.
     */
    private static void quietUnsafeReadDiagnostic() {
        if (Boolean.getBoolean("zshim.showUnsafeReads")) {
            return;
        }
        if (LogManager.getRootLogger() instanceof org.apache.logging.log4j.core.Logger root) {
            root.addFilter(new AbstractFilter() {
                @Override
                public Filter.Result filter(LogEvent event) {
                    String message = event.getMessage() == null ? null : event.getMessage().getFormattedMessage();
                    return message != null && message.startsWith("Detected unsafe terrain read")
                            ? Filter.Result.DENY : Filter.Result.NEUTRAL;
                }
            });
        }
    }
}
