package stillwild.smalllogs;

import com.mojang.serialization.MapCodec;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A fence of one small log, the same round log as in the small logs blocks, centred in the block. It
 * joins like a wall: a log lies from the centre to each side it connects to (NORTH, EAST, SOUTH, WEST),
 * at mid height, and an upright log stands in the centre (UP) unless the fence runs straight through,
 * when the two lying logs make one (unless a post stands on it). It connects to other log fences, fences, fence gates facing it,
 * small logs blocks and solid faces. Like a fence it cannot be jumped over.
 */
public class SmallLogFenceBlock extends Block {
    public static final MapCodec<SmallLogFenceBlock> CODEC = simpleCodec(SmallLogFenceBlock::new);
    public static final BooleanProperty NORTH = BlockStateProperties.NORTH;
    public static final BooleanProperty EAST = BlockStateProperties.EAST;
    public static final BooleanProperty SOUTH = BlockStateProperties.SOUTH;
    public static final BooleanProperty WEST = BlockStateProperties.WEST;
    public static final BooleanProperty UP = BlockStateProperties.UP;

    /** the log's cross-section starts here: 8 pixels wide, centred */
    private static final int LOW = 4;

    private final Map<BlockState, VoxelShape> shapes = new HashMap<>();
    private final Map<BlockState, VoxelShape> collisions = new HashMap<>();

    public SmallLogFenceBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(NORTH, false).setValue(EAST, false)
            .setValue(SOUTH, false).setValue(WEST, false).setValue(UP, true));
        for (BlockState state : getStateDefinition().getPossibleStates()) {
            VoxelShape shape = Shapes.empty(), collision = Shapes.empty();
            if (state.getValue(UP)) {
                shape = SmallLogsBlock.log(Direction.Axis.Y, LOW, LOW, 0, 16);
                collision = Block.box(LOW, 0, LOW, 16 - LOW, 24, 16 - LOW);
            }
            for (Direction side : Direction.Plane.HORIZONTAL) {
                if (state.getValue(property(side))) {
                    shape = Shapes.or(shape, arm(side));
                    int x0 = side == Direction.EAST ? 8 : LOW, x1 = side == Direction.WEST ? 8 : 16 - LOW;
                    int z0 = side == Direction.SOUTH ? 8 : LOW, z1 = side == Direction.NORTH ? 8 : 16 - LOW;
                    if (side == Direction.WEST) x0 = 0;
                    if (side == Direction.EAST) x1 = 16;
                    if (side == Direction.NORTH) z0 = 0;
                    if (side == Direction.SOUTH) z1 = 16;
                    collision = Shapes.or(collision, Block.box(x0, LOW, z0, x1, 24, z1));
                }
            }
            shapes.put(state, shape.optimize());
            collisions.put(state, collision.optimize());
        }
    }

    /** the lying log from the centre to one side, at mid height */
    private static VoxelShape arm(Direction side) {
        return switch (side) {
            case NORTH -> SmallLogsBlock.log(Direction.Axis.Z, LOW, LOW, 0, 8);
            case SOUTH -> SmallLogsBlock.log(Direction.Axis.Z, LOW, LOW, 8, 16);
            case WEST -> SmallLogsBlock.log(Direction.Axis.X, LOW, LOW, 0, 8);
            default -> SmallLogsBlock.log(Direction.Axis.X, LOW, LOW, 8, 16);
        };
    }

    static BooleanProperty property(Direction side) {
        return switch (side) {
            case NORTH -> NORTH;
            case EAST -> EAST;
            case SOUTH -> SOUTH;
            default -> WEST;
        };
    }

    @Override
    public MapCodec<? extends SmallLogFenceBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(NORTH, EAST, SOUTH, WEST, UP);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.get(state);
    }

    @Override
    protected VoxelShape getOcclusionShape(BlockState state) {
        return shapes.get(state);  // neighbours hide their faces only where a log really covers them
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return collisions.get(state);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = defaultBlockState();
        for (Direction side : Direction.Plane.HORIZONTAL) {
            state = state.setValue(property(side), connects(context.getLevel(), context.getClickedPos(), side));
        }
        return withPost(state, context.getLevel().getBlockState(context.getClickedPos().above()));
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction direction, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        if (direction == Direction.UP) {
            return withPost(state, neighbor);
        } else if (direction == Direction.DOWN) {
            return state;
        }
        return withPost(state.setValue(property(direction), connects(level, pos, direction)), level.getBlockState(pos.above()));
    }

    /**
     * The upright log stands unless the fence runs straight through, and even then, as on a wall, when
     * something stands on it that needs a post: a log fence post, a fence, or what keeps a wall's post
     * (torches, lanterns, signs, ...).
     */
    private static BlockState withPost(BlockState state, BlockState above) {
        if ((above.getBlock() instanceof SmallLogFenceBlock && above.getValue(UP))
            || above.is(BlockTags.FENCES) || above.is(BlockTags.WALL_POST_OVERRIDE)) {
            return state.setValue(UP, true);
        }
        boolean ns = state.getValue(NORTH) && state.getValue(SOUTH), ew = state.getValue(EAST) && state.getValue(WEST);
        boolean straight = (ns && !state.getValue(EAST) && !state.getValue(WEST))
            || (ew && !state.getValue(NORTH) && !state.getValue(SOUTH));
        return state.setValue(UP, !straight);
    }

    private static boolean connects(BlockGetter level, BlockPos pos, Direction side) {
        BlockPos at = pos.relative(side);
        BlockState neighbor = level.getBlockState(at);
        Block block = neighbor.getBlock();
        if (block instanceof SmallLogFenceBlock || block instanceof SmallLogsBlock || neighbor.is(BlockTags.FENCES)) {
            return true;
        }
        if (block instanceof FenceGateBlock) {
            return FenceGateBlock.connectsToDirection(neighbor, side);
        }
        return !isExceptionForConnection(neighbor) && neighbor.isFaceSturdy(level, at, side.getOpposite());
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        BlockState turned = state;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            turned = turned.setValue(property(rotation.rotate(side)), state.getValue(property(side)));
        }
        return turned;
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        BlockState mirrored = state;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            mirrored = mirrored.setValue(property(mirror.mirror(side)), state.getValue(property(side)));
        }
        return mirrored;
    }
}
