package art.arcane.wormholes.modded.seamless;

import art.arcane.optics.aperture.ApertureCells;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.MinecraftTestBase;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.when;

public class StraddleDestinationTest extends MinecraftTestBase {
    private static final double EPSILON = 1.0E-7D;
    private static final Frame DOWN = Frame.canonical(Face.D);
    private static final Frame NORTH = Frame.canonical(Face.N);
    private static final Frame EAST = Frame.canonical(Face.E);
    private static final Vec3d NORTH_EYE = new Vec3d(0.5D, 65.6D, 0.2D);

    @Test
    public void destinationSupportStillStopsDownwardMovement() {
        StraddleTracker.Straddle straddle = floor(StraddleMotion.destination(Shapes.block().move(0, 99, 0)));

        assertMove(new Vec3(0, -0.2D, 0), new AABB(0.2D, 70.2D, 0.2D, 0.8D, 72.0D, 0.8D), straddle, new Vec3(0, -0.6D, 0));
    }

    @Test
    public void aDestinationBlockAcrossTheExitPlaneCountsOnlyBeyondIt() {
        StraddleTracker.Straddle straddle = floor(StraddleMotion.destination(Shapes.block().move(0, 100, 0)));

        assertMove(new Vec3(0, -0.3D, 0), new AABB(0.2D, 70.8D, 0.2D, 0.8D, 72.6D, 0.8D), straddle, new Vec3(0, -0.6D, 0));
    }

    @Test
    public void missingDestinationChunksPushTheTravellerBackToTheSource() {
        StraddleTracker.Straddle straddle = floor(StraddleMotion.destination(false));
        Vec3 falling = new Vec3(0.2D, -0.6D, 0.1D);

        assertMove(new Vec3(0.2D, 0.2D, 0.1D), new AABB(0.2D, 70.2D, 0.2D, 0.8D, 72.0D, 0.8D), straddle, falling);
        assertMove(new Vec3(0.2D, 0.05D, 0.1D), new AABB(0.2D, 70.45D, 0.2D, 0.8D, 72.25D, 0.8D), straddle, falling);
        assertMove(new Vec3(0.2D, 0.0D, 0.1D), new AABB(0.2D, 70.8D, 0.2D, 0.8D, 72.6D, 0.8D), straddle, falling);
    }

    @Test
    public void missingDestinationChunksDoNotHoldAnEntityThatStaysInTheSource() {
        StraddleTracker.Straddle straddle = floor(StraddleMotion.destination(false));
        Vec3 falling = new Vec3(0, -0.2D, 0);
        Vec3 rising = new Vec3(0, 0.4D, 0);

        assertMove(falling, new AABB(0.2D, 70.8D, 0.2D, 0.8D, 72.6D, 0.8D), straddle, falling);
        assertMove(rising, new AABB(0.2D, 70.5D, 0.2D, 0.8D, 72.3D, 0.8D), straddle, rising);
        assertMove(new Vec3(0, -0.6D, 0), new AABB(1.2D, 70.8D, 0.2D, 1.8D, 72.6D, 0.8D), straddle, new Vec3(0, -0.6D, 0));
    }

    @Test
    public void aClientWithoutTheDestinationsTerrainIsNotHeld() {
        Level terrainless = StraddleMotion.destination(false);
        when(terrainless.isClientSide()).thenReturn(true);
        Vec3 falling = new Vec3(0, -0.6D, 0);

        assertMove(falling, new AABB(0.2D, 70.2D, 0.2D, 0.8D, 72.0D, 0.8D), floor(terrainless), falling);
    }

    @Test
    public void aLargeDestinationsStepIsClimbedByItsHeightInTheSource() {
        StraddleTracker.Straddle straddle = straddle(aperture(0, 1, 2), NORTH, aperture(100, 2, 4), NORTH,
            StraddleMotion.destination(Shapes.block().move(100, 64, 101), Shapes.block().move(101, 64, 101)), 2.0D);

        assertMove(new Vec3(0, 0.5D, 0.4D), new AABB(0.2D, 64.0D, 0.0D, 0.8D, 65.8D, 0.6D), straddle, new Vec3(0, 0, 0.4D));
    }

    @Test
    public void aSmallDestinationsSlabIsAFullBlockInTheSource() {
        StraddleTracker.Straddle straddle = straddle(aperture(0, 2, 4), NORTH, aperture(100, 1, 2), NORTH,
            StraddleMotion.destination(Shapes.create(new AABB(100, 64, 101, 101, 64.5D, 102))), 0.5D);

        assertMove(new Vec3(0, 0, 0.3D), new AABB(0.7D, 64.0D, 0.6D, 1.3D, 65.8D, 1.2D), straddle, new Vec3(0, 0, 0.5D));
    }

    @Test
    public void aRotatedDestinationBlocksAlongTheMappedAxes() {
        StraddleTracker.Straddle ahead = straddle(aperture(0, 1, 2), NORTH, aperture(100, 1, 2), EAST,
            StraddleMotion.destination(column(99, 100)), 1.0D);
        StraddleTracker.Straddle beside = straddle(aperture(0, 1, 2), NORTH, aperture(100, 1, 2), EAST,
            StraddleMotion.destination(column(99, 101)), 1.0D);

        assertMove(new Vec3(0, 0, 0.4D), new AABB(0.2D, 64.0D, 0.0D, 0.8D, 65.8D, 0.6D), ahead, new Vec3(0, 0, 1.0D));
        assertMove(new Vec3(0.2D, 0, 0), new AABB(0.2D, 64.0D, 0.5D, 0.8D, 65.8D, 1.1D), beside, new Vec3(0.5D, 0, 0));
        assertMove(new Vec3(-0.5D, 0, 0), new AABB(0.2D, 64.0D, 0.5D, 0.8D, 65.8D, 1.1D), beside, new Vec3(-0.5D, 0, 0));
    }

    @Test
    public void destinationShapesJoinTheEntityShapesOnlyWhenTheMoveReachesThroughTheOpening() {
        List<VoxelShape> shapes = List.of(Shapes.block());
        StraddleTracker.Straddle straddle = floor(StraddleMotion.destination(Shapes.block().move(0, 99, 0)));
        AABB through = new AABB(0.2D, 70.2D, 0.2D, 0.8D, 72.0D, 0.8D);
        Vec3 falling = new Vec3(0, -0.6D, 0);

        List<VoxelShape> joined = StraddleDestination.colliders(shapes, StraddleMotion.body(through), straddle, falling);
        assertEquals(2, joined.size());
        assertTrue(joined.contains(Shapes.block()));
        assertSame(shapes, StraddleDestination.colliders(shapes, StraddleMotion.body(through), straddle, Vec3.ZERO));
        assertSame(shapes, StraddleDestination.colliders(shapes, StraddleMotion.body(through), floor(null), falling));
        assertSame(shapes, StraddleDestination.colliders(shapes, StraddleMotion.body(through.move(0, 1, 0)), straddle, falling));
        assertSame(shapes, StraddleDestination.colliders(shapes, StraddleMotion.body(through.move(1, 0, 0)), straddle, falling));
    }

    private static void assertMove(Vec3 expected, AABB body, StraddleTracker.Straddle straddle, Vec3 movement) {
        Vec3 actual = StraddleMotion.collide(worldGravity(StraddleMotion.body(body)), straddle, movement);
        assertEquals(expected.x, actual.x, EPSILON);
        assertEquals(expected.y, actual.y, EPSILON);
        assertEquals(expected.z, actual.z, EPSILON);
    }

    private static VoxelShape column(int x, int z) {
        return Shapes.create(new AABB(x, 64, z, x + 1, 66, z + 1));
    }

    private static StraddleTracker.Straddle floor(Level destination) {
        ApertureCells source = new ApertureCells();
        source.setBlocks(List.of(new Vec3d(0, 70, 0)));
        ApertureCells exit = new ApertureCells();
        exit.setBlocks(List.of(new Vec3d(0, 100, 0)));
        return StraddleTracker.create(new StraddleTracker.Endpoint(source, DOWN, source.getApertureCenter(), null),
            new StraddleTracker.Endpoint(exit, DOWN, exit.getApertureCenter(), null), destination, new Vec3d(0.5D, 72.0D, 0.5D), 1.0D);
    }

    private static StraddleTracker.Straddle straddle(ApertureCells source, Frame entry, ApertureCells target, Frame exit, Level destination, double scale) {
        return StraddleTracker.create(new StraddleTracker.Endpoint(source, entry, source.getApertureCenter(), null),
            new StraddleTracker.Endpoint(target, exit, target.getApertureCenter(), null), destination, NORTH_EYE, scale);
    }

    private static ApertureCells aperture(int corner, int width, int height) {
        List<Vec3d> cells = new ArrayList<>(width * height);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                cells.add(new Vec3d(corner + x, 64 + y, corner));
            }
        }
        ApertureCells aperture = new ApertureCells();
        aperture.setBlocks(cells);
        return aperture;
    }
}
