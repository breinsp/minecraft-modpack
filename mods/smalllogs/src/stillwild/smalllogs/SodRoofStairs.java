package stillwild.smalllogs;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/**
 * Sod roof stairs. The logs under the turf run along the roof, across the slope; where a stair is the
 * last of its row (a gable), their ends reach out past it, as on a log cabin. LEFT_END and RIGHT_END:
 * nothing is in the way on the left or the right, seen looking the way the stair faces (up the slope).
 */
public class SodRoofStairs extends StairBlock {
    public static final BooleanProperty LEFT_END = BooleanProperty.create("left_end");
    public static final BooleanProperty RIGHT_END = BooleanProperty.create("right_end");

    public SodRoofStairs(BlockState base, Properties properties) {
        super(base, properties);  // the constructor of StairBlock is not public
        registerDefaultState(defaultBlockState().setValue(LEFT_END, false).setValue(RIGHT_END, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(LEFT_END, RIGHT_END);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = super.getStateForPlacement(context);
        return state == null ? null : withEnds(state, context.getLevel(), context.getClickedPos());
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction direction, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        BlockState updated = super.updateShape(state, level, ticks, pos, direction, neighborPos, neighbor, random);
        return direction.getAxis().isHorizontal() ? withEnds(updated, level, pos) : updated;
    }

    private static BlockState withEnds(BlockState state, LevelReader level, BlockPos pos) {
        Direction facing = state.getValue(FACING);
        return state.setValue(LEFT_END, open(level.getBlockState(pos.relative(facing.getCounterClockWise()))))
            .setValue(RIGHT_END, open(level.getBlockState(pos.relative(facing.getClockWise()))));
    }

    private static boolean open(BlockState state) {
        return state.isAir() || state.canBeReplaced();
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        BlockState mirrored = super.mirror(state, mirror);
        // a mirror swaps left and right
        return mirror == Mirror.NONE ? mirrored
            : mirrored.setValue(LEFT_END, state.getValue(RIGHT_END)).setValue(RIGHT_END, state.getValue(LEFT_END));
    }
}
