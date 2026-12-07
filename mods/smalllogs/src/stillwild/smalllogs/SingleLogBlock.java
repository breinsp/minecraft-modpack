package stillwild.smalllogs;

import com.mojang.serialization.MapCodec;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A single small log, a quarter of a small logs block, lying along AXIS (the axis of the clicked face,
 * as with logs) in the quarter of the block the player aims at. More of them go into the same block,
 * each where the player aims; the fourth makes the block a small logs block.
 *
 * LOG_0..LOG_3 say which quarters hold a log, at (a, b) = (0, 0), (8, 0), (0, 8), (8, 8) pixels across
 * the log, a and b being y and z for AXIS x, x and z for y, x and y for z: as in SmallLogsBlock.log and
 * ORIGINS in tools/build_smalllogs.py.
 */
public class SingleLogBlock extends Block {
    public static final MapCodec<SingleLogBlock> CODEC = simpleCodec(SingleLogBlock::new);
    public static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.AXIS;
    public static final BooleanProperty[] LOGS = {
        BooleanProperty.create("log_0"), BooleanProperty.create("log_1"),
        BooleanProperty.create("log_2"), BooleanProperty.create("log_3")};

    private final Map<BlockState, VoxelShape> shapes = new HashMap<>();
    private Block full;

    public SingleLogBlock(Properties properties) {
        super(properties);
        BlockState state = defaultBlockState().setValue(AXIS, Direction.Axis.Y);
        for (int i = 0; i < 4; i++) {
            state = state.setValue(LOGS[i], i == 0);
        }
        registerDefaultState(state);
        for (BlockState s : getStateDefinition().getPossibleStates()) {
            VoxelShape shape = Shapes.empty();
            for (int i = 0; i < 4; i++) {
                if (s.getValue(LOGS[i])) {
                    shape = Shapes.or(shape, SmallLogsBlock.log(s.getValue(AXIS), 8 * (i % 2), 8 * (i / 2), 0, 16));
                }
            }
            shapes.put(s, shape.optimize());
        }
    }

    @Override
    public MapCodec<? extends SingleLogBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(AXIS, LOGS[0], LOGS[1], LOGS[2], LOGS[3]);
    }

    /** the small logs block of this wood: same name, plural ("oak_small_log" -> "oak_small_logs") */
    private Block full() {
        if (full == null) {
            Identifier id = BuiltInRegistries.BLOCK.getKey(this);
            full = BuiltInRegistries.BLOCK.getValue(id.withPath(id.getPath() + "s"));
        }
        return full;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.get(state);
    }

    @Override
    protected VoxelShape getOcclusionShape(BlockState state) {
        return shapes.get(state);  // neighbours hide their faces only where a log really covers them
    }

    /**
     * The quarter the player aims at: the clicked point, moved a little off the clicked face (into
     * the block placed in, or out of a log of this block into the space next to it). -1: not in pos.
     */
    private static int aimedAt(BlockPlaceContext context, BlockPos pos, Direction.Axis axis) {
        Vec3 hit = context.getClickLocation();
        Direction face = context.getClickedFace();
        double x = hit.x - pos.getX() + face.getStepX() * 0.05;
        double y = hit.y - pos.getY() + face.getStepY() * 0.05;
        double z = hit.z - pos.getZ() + face.getStepZ() * 0.05;
        if (x < 0 || x >= 1 || y < 0 || y >= 1 || z < 0 || z >= 1) {
            return -1;
        }
        double a = axis == Direction.Axis.X ? y : x, b = axis == Direction.Axis.Z ? y : z;
        return (a >= 0.5 ? 1 : 0) + (b >= 0.5 ? 2 : 0);
    }

    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        if (!context.getItemInHand().is(asItem())) {
            return false;
        }
        int i = aimedAt(context, context.getClickedPos(), state.getValue(AXIS));
        return i >= 0 && !state.getValue(LOGS[i]);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        BlockState here = context.getLevel().getBlockState(pos);
        if (here.is(this)) {  // one more log into this block
            Direction.Axis axis = here.getValue(AXIS);
            int i = aimedAt(context, pos, axis);
            if (i < 0 || here.getValue(LOGS[i])) {
                return null;
            }
            BlockState more = here.setValue(LOGS[i], true);
            for (BooleanProperty log : LOGS) {
                if (!more.getValue(log)) {
                    return more;
                }
            }
            // all four: a small logs block, which may be the corner of a cabin wall
            return SmallLogsBlock.connect(full().defaultBlockState().setValue(SmallLogsBlock.AXIS, axis), context.getLevel(), pos);
        }
        Direction.Axis axis = context.getClickedFace().getAxis();
        int i = Math.max(aimedAt(context, pos, axis), 0);
        BlockState state = defaultBlockState().setValue(AXIS, axis);
        for (int j = 0; j < 4; j++) {
            state = state.setValue(LOGS[j], j == i);
        }
        return state;
    }

    /** where log index i lies after turning or mirroring the block: the same function on both cross axes */
    private static BlockState remapped(BlockState state, Direction.Axis axis, boolean flipA, boolean flipB, boolean swap) {
        BlockState out = state.setValue(AXIS, axis);
        for (int i = 0; i < 4; i++) {
            int a = i % 2, b = i / 2;
            if (flipA) a = 1 - a;
            if (flipB) b = 1 - b;
            if (swap) {
                int t = a;
                a = b;
                b = t;
            }
            out = out.setValue(LOGS[a + 2 * b], state.getValue(LOGS[i]));
        }
        return out;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        // turning about y: (x, z) -> clockwise 90: (1 - z, x), 180: (1 - x, 1 - z), counter-clockwise: (z, 1 - x)
        Direction.Axis axis = state.getValue(AXIS);
        return switch (rotation) {
            case NONE -> state;
            case CLOCKWISE_180 -> switch (axis) {
                case Y -> remapped(state, axis, true, true, false);   // a = x, b = z
                case X -> remapped(state, axis, false, true, false);  // a = y, b = z
                case Z -> remapped(state, axis, true, false, false);  // a = x, b = y
            };
            case CLOCKWISE_90, COUNTERCLOCKWISE_90 -> {
                boolean cw = rotation == Rotation.CLOCKWISE_90;
                yield switch (axis) {
                    // x' = 1 - z, z' = x (cw): a' = 1 - b, b' = a; swap, then flip the new a
                    case Y -> cw ? remapped(state, axis, false, true, true) : remapped(state, axis, true, false, true);
                    // a log along x becomes one along z: (a = y, b = z) -> (a' = x' = 1 - z, b' = y) (cw)
                    case X -> cw ? remapped(state, Direction.Axis.Z, false, true, true) : remapped(state, Direction.Axis.Z, false, false, true);
                    // along z becomes along x: (a = x, b = y) -> (a' = y, b' = z' = x) (cw)
                    case Z -> cw ? remapped(state, Direction.Axis.X, false, false, true) : remapped(state, Direction.Axis.X, true, false, true);
                };
            }
        };
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        Direction.Axis axis = state.getValue(AXIS);
        return switch (mirror) {
            case NONE -> state;
            // FRONT_BACK flips x, LEFT_RIGHT flips z
            case FRONT_BACK -> axis == Direction.Axis.X ? state : remapped(state, axis, true, false, false);
            case LEFT_RIGHT -> axis == Direction.Axis.Z ? state : remapped(state, axis, false, true, false);
        };
    }
}
