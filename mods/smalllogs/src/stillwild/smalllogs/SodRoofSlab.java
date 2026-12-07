package stillwild.smalllogs;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.SlabType;

/** The sod roof slab: like SodRoofBlock, its logs run along AXIS and reach out where nothing is in the way. */
public class SodRoofSlab extends SlabBlock {
    public static final MapCodec<SodRoofSlab> CODEC = simpleCodec(SodRoofSlab::new);

    public SodRoofSlab(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(SodRoofBlock.LOW_END, false).setValue(SodRoofBlock.HIGH_END, false));
    }

    @Override
    public MapCodec<? extends SodRoofSlab> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(SodRoofBlock.AXIS, SodRoofBlock.LOW_END, SodRoofBlock.HIGH_END);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = super.getStateForPlacement(context);
        if (state == null) {
            return null;
        }
        // a second slab into a half one keeps the logs of the first
        if (state.getValue(TYPE) != SlabType.DOUBLE) {
            state = state.setValue(SodRoofBlock.AXIS, SodRoofBlock.across(context));
        }
        return SodRoofBlock.withEnds(state, context.getLevel(), context.getClickedPos());
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction direction, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        BlockState updated = super.updateShape(state, level, ticks, pos, direction, neighborPos, neighbor, random);
        return direction.getAxis().isHorizontal() ? SodRoofBlock.withEnds(updated, level, pos) : updated;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return SodRoofBlock.turned(state, rotation);
    }
}
