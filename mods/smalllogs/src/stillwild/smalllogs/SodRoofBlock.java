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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/**
 * The full sod roof block: small logs lying under the turf. AXIS is the way the logs run, across the
 * player's view when placed, as on sod roof stairs placed looking the same way. Where nothing is next
 * to the block along AXIS (LOW_END: north or west, HIGH_END: south or east), the logs under the turf
 * reach out past it, as on the gable of a roof.
 */
public class SodRoofBlock extends Block {
    public static final MapCodec<SodRoofBlock> CODEC = simpleCodec(SodRoofBlock::new);
    public static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.HORIZONTAL_AXIS;
    public static final BooleanProperty LOW_END = BooleanProperty.create("low_end");
    public static final BooleanProperty HIGH_END = BooleanProperty.create("high_end");

    public SodRoofBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(AXIS, Direction.Axis.X)
            .setValue(LOW_END, false).setValue(HIGH_END, false));
    }

    @Override
    public MapCodec<? extends SodRoofBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(AXIS, LOW_END, HIGH_END);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return withEnds(defaultBlockState().setValue(AXIS, across(context)), context.getLevel(), context.getClickedPos());
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction direction, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        return direction.getAxis().isHorizontal() ? withEnds(state, level, pos) : state;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return turned(state, rotation);
    }

    /** the horizontal axis across the way the player looks */
    static Direction.Axis across(BlockPlaceContext context) {
        return context.getHorizontalDirection().getClockWise().getAxis();
    }

    /** LOW_END and HIGH_END: whether the log ends reach out, nothing being in the way */
    static BlockState withEnds(BlockState state, LevelReader level, BlockPos pos) {
        boolean x = state.getValue(AXIS) == Direction.Axis.X;
        return state.setValue(LOW_END, open(level.getBlockState(pos.relative(x ? Direction.WEST : Direction.NORTH))))
            .setValue(HIGH_END, open(level.getBlockState(pos.relative(x ? Direction.EAST : Direction.SOUTH))));
    }

    static boolean open(BlockState state) {
        return state.isAir() || state.canBeReplaced();
    }

    static BlockState turned(BlockState state, Rotation rotation) {
        if (rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90) {
            state = state.setValue(AXIS, state.getValue(AXIS) == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X);
        }
        // the ends are worked out again from the neighbours on the next update
        return state.setValue(LOW_END, false).setValue(HIGH_END, false);
    }
}
