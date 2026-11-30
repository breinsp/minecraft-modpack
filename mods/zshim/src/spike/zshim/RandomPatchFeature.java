package spike.zshim;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

/**
 * The "random_patch" feature type that Minecraft removed in 26.x: try a placed feature a number of
 * times at random offsets around the origin. Still Life uses it 232 times, so restoring the type
 * keeps its ground cover identical instead of approximating it with placement modifiers.
 */
public final class RandomPatchFeature extends Feature<RandomPatchFeature.Config> {

    public record Config(int tries, int xzSpread, int ySpread, Holder<PlacedFeature> feature)
            implements FeatureConfiguration {
        public static final Codec<Config> CODEC = RecordCodecBuilder.create(i -> i.group(
                ExtraCodecs.POSITIVE_INT.fieldOf("tries").orElse(128).forGetter(Config::tries),
                ExtraCodecs.NON_NEGATIVE_INT.fieldOf("xz_spread").orElse(7).forGetter(Config::xzSpread),
                ExtraCodecs.NON_NEGATIVE_INT.fieldOf("y_spread").orElse(3).forGetter(Config::ySpread),
                PlacedFeature.CODEC.fieldOf("feature").forGetter(Config::feature)
        ).apply(i, Config::new));
    }

    public RandomPatchFeature() {
        super(Config.CODEC);
    }

    @Override
    public boolean place(FeaturePlaceContext<Config> context) {
        Config config = context.config();
        RandomSource random = context.random();
        BlockPos origin = context.origin();
        WorldGenLevel level = context.level();
        int placed = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int xz = config.xzSpread() + 1;
        int y = config.ySpread() + 1;
        for (int i = 0; i < config.tries(); i++) {
            pos.setWithOffset(origin,
                    random.nextInt(xz) - random.nextInt(xz),
                    random.nextInt(y) - random.nextInt(y),
                    random.nextInt(xz) - random.nextInt(xz));
            if (config.feature().value().place(level, context.chunkGenerator(), random, pos)) {
                placed++;
            }
        }
        return placed > 0;
    }
}
