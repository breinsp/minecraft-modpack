package spike.zshim;

import com.mojang.serialization.MapCodec;
import net.fabricmc.api.ModInitializer;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;

/**
 * Registers the one density function Still Life uses from More Density Functions ("moredfs:z",
 * the block Z coordinate), because that mod has no build for Minecraft 26.x.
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
    }
}
