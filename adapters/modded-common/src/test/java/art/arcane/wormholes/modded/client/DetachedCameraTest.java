package art.arcane.wormholes.modded.client;

import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.frame.Similarity;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.render.stencil.PortalSurface;
import art.arcane.wormholes.modded.client.render.stencil.PortalViews;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

public class DetachedCameraTest extends MinecraftTestBase {
    private static final Vec3 EYE = new Vec3(0.5D, 1.62D, 0.3D);
    private static final Vec3 BEHIND = new Vec3(0.5D, 1.62D, 0.7D);
    private static final double OPENING = 0.5D;

    private final ClientLevel destination = mock(ClientLevel.class);
    private final Camera camera = mock(Camera.class);
    private final LocalPlayer player = mock(LocalPlayer.class);
    private final List<Vec3> starts = new ArrayList<>();
    private double wall = Double.POSITIVE_INFINITY;
    private MockedStatic<CrossingCamera> cameras;

    @Before
    public void openDestination() {
        cameras = mockStatic(CrossingCamera.class);
        cameras.when(() -> CrossingCamera.spread(camera)).thenReturn(0.1D);
        cameras.when(() -> CrossingCamera.reach(player)).thenReturn(4.0D);
        when(destination.clip(any(ClipContext.class))).thenAnswer(call -> {
            ClipContext line = call.getArgument(0);
            Vec3 from = line.getFrom();
            Vec3 to = line.getTo();
            starts.add(from);
            if (to.z <= wall) {
                return BlockHitResult.miss(to, Direction.NORTH, BlockPos.containing(to));
            }
            Vec3 hit = from.z >= wall ? from : from.lerp(to, (wall - from.z) / (to.z - from.z));
            return new BlockHitResult(hit, Direction.NORTH, BlockPos.containing(hit), false);
        });
    }

    @After
    public void closeCameras() {
        cameras.close();
    }

    @Test
    public void openSpaceLeavesTheCameraAtItsFullDistance() {
        assertPlaced(4.3D, Similarity.IDENTITY);
    }

    @Test
    public void theScaleOfThePortalCountsBehindTheOpening() {
        Similarity doubled = Similarity.of(OpticTransform.IDENTITY, 2.0D);
        Vec3 start = ClientTravelMotion.point(doubled, new Vec3(EYE.x, EYE.y, OPENING));
        assertEquals(start.z + 7.6D, place(doubled).z, 1.0E-6D);
    }

    @Test
    public void aWallKeepsTheWholeSpreadOfTheCameraInFrontOfIt() {
        wall = 2.0D;
        assertPlaced(1.9D, Similarity.IDENTITY);
    }

    @Test
    public void aBlockRightBehindTheOpeningHoldsTheCameraOnIt() {
        wall = OPENING;
        assertPlaced(OPENING, Similarity.IDENTITY);
    }

    @Test
    public void theWallAroundTheOpeningIsNotSearched() {
        place(Similarity.IDENTITY);
        assertEquals(8, starts.size());
        assertTrue(starts.stream().allMatch(start -> start.z >= OPENING - 1.0E-6D));
    }

    private void assertPlaced(double z, Similarity toward) {
        Vec3 placed = place(toward);
        assertEquals(EYE.x, placed.x, 1.0E-6D);
        assertEquals(EYE.y, placed.y, 1.0E-6D);
        assertEquals(z, placed.z, 1.0E-6D);
    }

    private Vec3 place(Similarity toward) {
        PortalViews.Crossing through = new PortalViews.Crossing("opening", destination, PortalSurface.of(ClientTravelTestFixtures.geometry()), toward);
        return DetachedCamera.place(through, camera, player, EYE, BEHIND);
    }
}
