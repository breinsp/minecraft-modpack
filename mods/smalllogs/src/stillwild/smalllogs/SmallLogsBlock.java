package stillwild.smalllogs;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A full block made of four half-size logs, two by two, lying along the axis like a log.
 *
 * Where a horizontal wall along x meets a horizontal wall along z, the block becomes a cabin corner
 * (CORNER): its lower pair of logs runs along x and its upper pair along z, so the courses of the two
 * walls cross. At an L corner, CORNER also says which way the corner points (away from both walls):
 * there the outer log of each pair runs through and reaches past the block, as log ends do on a real
 * cabin (X_END, Z_END: shown, unless a block is in the way), and the inner logs of the two walls turn
 * the corner and join. Upright logs never join.
 *
 * The logs are rounded off (an octagon in cross-section), so there are grooves between them. Other
 * blocks would leave holes where those grooves meet them if they hid their faces against this block,
 * so the occlusion shape follows the logs exactly: a neighbour hides a face only where this block
 * really covers it. A wall block stops light like a log. A corner block lets light in, so that its
 * log ends, which lie outside the block, are lit like the blocks around them; its open sides only
 * ever face outwards, so no light gets through the walls into the house.
 */
public class SmallLogsBlock extends RotatedPillarBlock {
    /**
     * One log, 8 by 8 pixels, as five boxes {a1, a2, b1, b2}: a full-length core and two steps on
     * each side, which round off the corners. The same numbers are in tools/build_smalllogs.py.
     */
    static final int[][] LOG_PARTS = {
        {2, 6, 0, 8},
        {1, 2, 1, 7}, {6, 7, 1, 7},
        {0, 1, 2, 6}, {7, 8, 2, 6},
    };

    public enum Corner implements StringRepresentable {
        NONE("none", null, null), JUNCTION("junction", null, null),
        NORTH_EAST("north_east", Direction.NORTH, Direction.EAST), NORTH_WEST("north_west", Direction.NORTH, Direction.WEST),
        SOUTH_EAST("south_east", Direction.SOUTH, Direction.EAST), SOUTH_WEST("south_west", Direction.SOUTH, Direction.WEST);

        private final String name;
        final Direction z, x;  // the way an L corner points

        Corner(String name, Direction z, Direction x) {
            this.name = name;
            this.z = z;
            this.x = x;
        }

        @Override
        public String getSerializedName() {
            return name;
        }

        static Corner pointing(Direction z, Direction x) {
            for (Corner c : values()) {
                if (c.z == z && c.x == x) {
                    return c;
                }
            }
            throw new IllegalArgumentException(z + " " + x);
        }

        Corner rotate(Rotation rotation) {
            return z == null ? this : pointing(rotateZ(rotation), rotateX(rotation));
        }

        private Direction rotateZ(Rotation rotation) {
            // the pair (z, x) turns as a whole; pick the new north/south and east/west from both
            Direction a = rotation.rotate(z), b = rotation.rotate(x);
            return a.getAxis() == Direction.Axis.Z ? a : b;
        }

        private Direction rotateX(Rotation rotation) {
            Direction a = rotation.rotate(z), b = rotation.rotate(x);
            return a.getAxis() == Direction.Axis.X ? a : b;
        }

        Corner mirror(Mirror mirror) {
            return z == null ? this : pointing(mirror.mirror(z), mirror.mirror(x));
        }
    }

    public static final MapCodec<SmallLogsBlock> CODEC = simpleCodec(SmallLogsBlock::new);
    public static final EnumProperty<Corner> CORNER = EnumProperty.create("corner", Corner.class);
    public static final BooleanProperty X_END = BooleanProperty.create("x_end");
    public static final BooleanProperty Z_END = BooleanProperty.create("z_end");

    private static final VoxelShape SHAPE_X = straight(Direction.Axis.X);
    private static final VoxelShape SHAPE_Y = straight(Direction.Axis.Y);
    private static final VoxelShape SHAPE_Z = straight(Direction.Axis.Z);
    private static final VoxelShape SHAPE_JUNCTION = junction();
    private static final java.util.Map<Corner, VoxelShape> SHAPE_L = new java.util.EnumMap<>(Corner.class);

    static {
        for (Corner c : Corner.values()) {
            if (c.z != null) {
                SHAPE_L.put(c, lCorner(c));
            }
        }
    }

    public SmallLogsBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(CORNER, Corner.NONE).setValue(X_END, false).setValue(Z_END, false));
    }

    @Override
    public MapCodec<? extends SmallLogsBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(CORNER, X_END, Z_END);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return connect(super.getStateForPlacement(context), context.getLevel(), context.getClickedPos());
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction direction, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        return direction.getAxis().isHorizontal() ? connect(state, level, pos) : state;
    }

    /** Works out from the four side neighbours whether this block is a cabin corner, which way it points, and whether its log ends have room. */
    static BlockState connect(BlockState state, LevelReader level, BlockPos pos) {
        boolean xWest = lying(level.getBlockState(pos.west()), Direction.Axis.X);
        boolean xEast = lying(level.getBlockState(pos.east()), Direction.Axis.X);
        boolean zNorth = lying(level.getBlockState(pos.north()), Direction.Axis.Z);
        boolean zSouth = lying(level.getBlockState(pos.south()), Direction.Axis.Z);
        Corner corner = Corner.NONE;
        boolean xEnd = false, zEnd = false;
        if (state.getValue(AXIS).isHorizontal() && (xWest || xEast) && (zNorth || zSouth)) {
            if (xWest != xEast && zNorth != zSouth) {  // an L: it points away from both walls
                Direction x = xWest ? Direction.EAST : Direction.WEST, z = zSouth ? Direction.NORTH : Direction.SOUTH;
                corner = Corner.pointing(z, x);
                xEnd = open(level.getBlockState(pos.relative(x)));
                zEnd = open(level.getBlockState(pos.relative(z)));
            } else {
                corner = Corner.JUNCTION;  // a T or a crossing: the logs cross, nothing reaches out
            }
        }
        return state.setValue(CORNER, corner).setValue(X_END, xEnd).setValue(Z_END, zEnd);
    }

    /** small logs lying along the given horizontal axis (for a corner, only walls of lying logs count) */
    private static boolean lying(BlockState state, Direction.Axis axis) {
        return state.getBlock() instanceof SmallLogsBlock && state.getValue(AXIS) == axis;
    }

    /** room for the log ends to stick out into */
    private static boolean open(BlockState state) {
        return state.isAir() || state.canBeReplaced();
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        BlockState s = super.rotate(state, rotation).setValue(CORNER, state.getValue(CORNER).rotate(rotation));
        if (rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90) {
            s = s.setValue(X_END, state.getValue(Z_END)).setValue(Z_END, state.getValue(X_END));
        }
        return s;
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(CORNER, state.getValue(CORNER).mirror(mirror));
    }

    @Override
    protected VoxelShape getOcclusionShape(BlockState state) {
        Corner corner = state.getValue(CORNER);
        if (corner == Corner.JUNCTION) {
            return SHAPE_JUNCTION;
        } else if (corner != Corner.NONE) {
            return SHAPE_L.get(corner);
        }
        return switch (state.getValue(AXIS)) {
            case X -> SHAPE_X;
            case Y -> SHAPE_Y;
            case Z -> SHAPE_Z;
        };
    }

    @Override
    protected int getLightDampening(BlockState state) {
        return state.getValue(CORNER) != Corner.NONE ? 1 : 15;
    }

    /** One log along the axis through the whole block, its cross-section at (oa, ob) in the other two axes. */
    private static VoxelShape log(Direction.Axis axis, int oa, int ob) {
        return log(axis, oa, ob, 0, 16);
    }

    /** One log along the axis from start to end. */
    static VoxelShape log(Direction.Axis axis, int oa, int ob, int start, int end) {
        VoxelShape shape = Shapes.empty();
        for (int[] p : LOG_PARTS) {
            double a1 = oa + p[0], a2 = oa + p[1], b1 = ob + p[2], b2 = ob + p[3];
            VoxelShape part = switch (axis) {
                case Y -> Block.box(a1, start, b1, a2, end, b2);  // a = x, b = z
                case X -> Block.box(start, a1, b1, end, a2, b2);  // a = y, b = z
                case Z -> Block.box(a1, b1, start, a2, b2, end);  // a = x, b = y
            };
            shape = Shapes.or(shape, part);
        }
        return shape;
    }

    private static VoxelShape straight(Direction.Axis axis) {
        return Shapes.or(log(axis, 0, 0), log(axis, 8, 0), log(axis, 0, 8), log(axis, 8, 8)).optimize();
    }

    /** a T or a crossing: the lower pair along x, the upper pair along z */
    private static VoxelShape junction() {
        return Shapes.or(log(Direction.Axis.X, 0, 0), log(Direction.Axis.X, 0, 8),
            log(Direction.Axis.Z, 0, 8), log(Direction.Axis.Z, 8, 8)).optimize();
    }

    /**
     * An L corner: in each course the outer log runs through, and the inner log of each wall turns the
     * corner (two half-length logs meeting in the inner quarter). Same as corner_boxes in
     * tools/build_smalllogs.py.
     */
    private static VoxelShape lCorner(Corner c) {
        int zOut = c.z == Direction.NORTH ? 0 : 8, xOut = c.x == Direction.EAST ? 8 : 0;
        int zIn = 8 - zOut, xIn = 8 - xOut;
        Direction.Axis x = Direction.Axis.X, z = Direction.Axis.Z;
        return Shapes.or(
            log(x, 0, zOut), log(x, 0, zIn, xIn, xIn + 8), log(z, xOut, 0, zIn, zIn + 8),  // lower course
            log(z, xOut, 8), log(z, xIn, 8, zIn, zIn + 8), log(x, 8, zOut, xIn, xIn + 8)   // upper course
        ).optimize();
    }
}
