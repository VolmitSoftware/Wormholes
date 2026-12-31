package art.arcane.wormholes.modded.seamless;

import art.arcane.optics.aperture.ApertureCells;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.crossing.ScaleRule;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.transform.Quaternion;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.portal.DimensionalPortalKind;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class RemoteRoutesRankingTest extends MinecraftTestBase {
    @Test
    public void nearestCandidatesWinUpToTheRouteLimit() {
        ServerLevel level = mock(ServerLevel.class);
        RemoteRoutes.Candidate far = candidate(level, 40.0D);
        RemoteRoutes.Candidate near = candidate(level, 3.0D);
        RemoteRoutes.Candidate middle = candidate(level, 12.0D);

        List<RemoteRoutes.Candidate> ranked = RemoteRoutes.rank(List.of(far, near, middle), 2);

        assertEquals(List.of(near, middle), ranked);
        assertEquals(List.of(near, middle, far), RemoteRoutes.rank(List.of(far, near, middle), 4));
        assertTrue(RemoteRoutes.rank(List.of(), 2).isEmpty());
    }

    @Test
    public void rankingPreservesTheExactDestinationDoorCollisionTarget() {
        ServerLevel level = mock(ServerLevel.class);
        RemoteRoutes.Candidate portal = candidate(level, 8.0D);
        RemoteRoutes.Candidate source = candidate(level, 3.0D);
        TravelMessage.DoorCollisionTarget target = new TravelMessage.DoorCollisionTarget(-17, 70, 33, true);
        RemoteRoutes.Candidate door = new RemoteRoutes.Candidate(source.source(), source.destination(), level, 3.0D, target);

        List<RemoteRoutes.Candidate> ranked = RemoteRoutes.rank(List.of(portal, door), 2);

        assertEquals(target, ranked.getFirst().doorCollision());
        assertNull(ranked.getLast().doorCollision());
    }

    @Test
    public void levelsWithAnInlineDimensionTypeHaveNoTravelWorld() {
        ServerLevel level = mock(ServerLevel.class);
        Holder<DimensionType> inline = Holder.direct(mock(DimensionType.class));
        when(level.dimensionTypeRegistration()).thenReturn(inline);
        when(level.dimension()).thenReturn(Level.OVERWORLD);

        assertTrue(RemoteRoutes.travelWorld(level).isEmpty());
    }

    @Test
    public void distanceIsMeasuredToTheNearestPointOfThePortal() {
        Box area = new Box(10.0D, 13.0D, 64.0D, 67.0D, 5.0D, 5.0D);

        assertEquals(0.0D, RemoteRoutes.distance(area, new Vec3d(11.0D, 65.0D, 5.0D)), 1.0E-9D);
        assertEquals(4.0D, RemoteRoutes.distance(area, new Vec3d(12.0D, 64.0D, 9.0D)), 1.0E-9D);
        assertEquals(5.0D, RemoteRoutes.distance(area, new Vec3d(16.0D, 66.0D, 9.0D)), 1.0E-9D);
        assertEquals(2.0D, RemoteRoutes.distance(area, new Vec3d(11.0D, 62.0D, 5.0D)), 1.0E-9D);
    }

    @Test
    public void fullRadiusFollowsTheVanillaViewDistanceUpToTheLargestRenderDistance() {
        assertEquals(10, RemoteRoutes.fullRadius(10, 12));
        assertEquals(12, RemoteRoutes.fullRadius(32, 12));
        assertEquals(2, RemoteRoutes.fullRadius(0, 12));
        assertEquals(19, RemoteRoutes.fullRadius(19, 19));
        assertEquals(32, RemoteRoutes.fullRadius(32, 32));
        assertEquals(32, RouteWindow.MAX_RADIUS);
    }

    @Test
    public void theWindowShrinksInProportionToTheDistanceOfTheOpening() {
        assertEquals(12, RemoteRoutes.radius(12, 0.0D));
        assertEquals(12, RemoteRoutes.radius(12, 6.0D));
        assertEquals(12, RemoteRoutes.radius(12, 6.5D));
        assertEquals(11, RemoteRoutes.radius(12, 6.6D));
        assertEquals(6, RemoteRoutes.radius(12, 12.0D));
        assertEquals(4, RemoteRoutes.radius(12, 20.0D));
        assertEquals(3, RemoteRoutes.radius(12, 24.0D));
        assertEquals(3, RemoteRoutes.radius(12, 500.0D));
        assertEquals(3, RemoteRoutes.radius(9, 500.0D));
        assertEquals(2, RemoteRoutes.radius(2, 6.1D));
        assertEquals(1, RemoteRoutes.radius(2, 500.0D));
        assertEquals(1, RemoteRoutes.radius(1, 0.0D));
        assertEquals(1, RemoteRoutes.radius(1, 500.0D));
    }

    @Test
    public void theWindowGrowsAtOnceAndShrinksByTwoChunksOrMore() {
        assertEquals(7, RemoteRoutes.steadyRadius(6, 12, 11.0D));
        assertEquals(12, RemoteRoutes.steadyRadius(3, 12, 2.0D));
        assertEquals(6, RemoteRoutes.steadyRadius(6, 12, 12.0D));
        assertEquals(7, RemoteRoutes.steadyRadius(7, 12, 12.0D));
        assertEquals(6, RemoteRoutes.steadyRadius(8, 12, 12.0D));
        assertEquals("a lower view distance applies at once", 11, RemoteRoutes.steadyRadius(12, 11, 0.0D));
    }

    @Test
    public void windowCentresOnTheDestinationChunkAndUsesVanillaTrackingMembership() {
        RouteWindow window = RemoteRoutes.window(new Vec3d(-17.5D, 70.0D, 33.0D), 3);

        assertEquals(-2, window.centerX());
        assertEquals(2, window.centerZ());
        ChunkTrackingView.Positioned view = window.view();
        assertEquals(new ChunkPos(-2, 2), view.center());
        for (int x = -10; x <= 10; x++) {
            for (int z = -10; z <= 10; z++) {
                assertEquals(view.contains(x, z), window.contains(x, z));
            }
        }
        assertEquals(ChunkPos.pack(-2, 2), window.keys().getLong(0));
    }

    @Test
    public void windowCentresOnTheChunkThePlayerArrivesInRatherThanTheDestinationOrigin() {
        MinecraftPortal source = aperture(new Vec3d(1.0D, 91.5D, 0.5D), new Box(0.0D, 2.0D, 90.0D, 93.0D, 0.0D, 1.0D));
        MinecraftPortal destination = aperture(new Vec3d(0.0D, 70.5D, 32.5D), new Box(-1.0D, 1.0D, 69.0D, 72.0D, 32.0D, 33.0D));

        RouteWindow left = RemoteRoutes.window(RemoteRoutes.arrival(source, destination, new Vec3d(0.5D, 90.0D, 3.5D)), 4);
        RouteWindow right = RemoteRoutes.window(RemoteRoutes.arrival(source, destination, new Vec3d(1.5D, 90.0D, 3.5D)), 4);

        assertEquals(-1, left.centerX());
        assertEquals(2, left.centerZ());
        assertEquals(0, right.centerX());
        assertEquals(2, right.centerZ());
    }

    @Test
    public void arrivalIsTheAperturePointNearestThePlayerCarriedToTheDestination() {
        MinecraftPortal source = aperture(new Vec3d(1.0D, 91.5D, 0.5D), new Box(0.0D, 2.0D, 90.0D, 93.0D, 0.0D, 1.0D));
        MinecraftPortal destination = aperture(new Vec3d(40.0D, 70.5D, 32.5D), new Box(39.0D, 41.0D, 69.0D, 72.0D, 32.0D, 33.0D));

        Vec3d beside = RemoteRoutes.arrival(source, destination, new Vec3d(30.0D, 120.0D, 3.5D));

        assertEquals(41.0D, beside.x(), 1.0E-9D);
        assertEquals(72.0D, beside.y(), 1.0E-9D);
        assertEquals(32.5D, beside.z(), 1.0E-9D);
    }

    @Test
    public void routeIsNearOnlyWhenTheWholeWindowIsInsideTheVanillaView() {
        RouteWindow window = new RouteWindow(10, 10, 2);

        assertTrue(window.within(ChunkTrackingView.of(new ChunkPos(10, 10), 8)));
        assertTrue(window.within(ChunkTrackingView.of(new ChunkPos(8, 10), 8)));
        assertFalse(window.within(ChunkTrackingView.of(new ChunkPos(2, 10), 8)));
        assertFalse(window.within(ChunkTrackingView.EMPTY));
    }

    @Test
    public void movingEitherEndpointMovesTheRouteWithoutOpeningTheTemplateFloor() {
        var candidate = floor(mock(ServerLevel.class), DimensionalPortalKind.NONE);
        Box standing = new Box(11.2D, 11.8D, 64.0D, 65.8D, 11.2D, 11.8D);
        PortalPose entry = new PortalPose(new Vec3d(5, 64, 3), Quaternion.IDENTITY, 2, 3);
        PortalPose exit = new PortalPose(new Vec3d(300, 80, -40), Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, 90), 2, 3);
        when(candidate.source().pose()).thenReturn(entry);
        when(candidate.source().getScaleRule()).thenReturn(ScaleRule.OFF);
        when(candidate.destination().pose()).thenReturn(exit);
        when(candidate.destination().hasPose()).thenReturn(true);
        assertNull(RemoteRoutes.straddled(standing, List.of(candidate)));
        Vec3d nearest = RemoteRoutes.arrival(candidate.source(), candidate.destination(), new Vec3d(20, 64, 7));
        assertEquals(0, nearest.distance(exit.point(0, 0.5)), 1e-9);
        when(candidate.destination().hasPose()).thenReturn(false);
        when(candidate.source().hasPose()).thenReturn(true);
        assertNull(RemoteRoutes.straddled(standing, List.of(candidate)));
    }

    @Test
    public void managedEndPortalsNeverOpenTheFloorUnderTheirAperture() {
        ServerLevel level = mock(ServerLevel.class);
        Box standing = new Box(11.2D, 11.8D, 64.0D, 65.8D, 11.2D, 11.8D);
        RemoteRoutes.Candidate frame = floor(level, DimensionalPortalKind.NONE);

        for (DimensionalPortalKind kind : new DimensionalPortalKind[] {DimensionalPortalKind.END_SOURCE, DimensionalPortalKind.END_EXIT,
            DimensionalPortalKind.END_ARRIVAL}) {
            RemoteRoutes.Candidate end = floor(level, kind);
            assertNull(RemoteRoutes.straddled(standing, List.of(end)));
            assertSame(frame, RemoteRoutes.straddled(standing, List.of(end, frame)));
        }
        assertSame(frame, RemoteRoutes.straddled(standing, List.of(frame)));
        assertNull(RemoteRoutes.straddled(new Box(31.2D, 31.8D, 64.0D, 65.8D, 11.2D, 11.8D), List.of(frame)));
    }

    private static RemoteRoutes.Candidate floor(ServerLevel level, DimensionalPortalKind kind) {
        List<Vec3d> cells = new ArrayList<>(9);
        for (int x = 10; x <= 12; x++) {
            for (int z = 10; z <= 12; z++) {
                cells.add(new Vec3d(x, 64, z));
            }
        }
        ApertureCells geometry = new ApertureCells();
        geometry.setBlocks(cells);
        RemoteRoutes.Candidate candidate = candidate(level, 1.0D);
        when(candidate.source().getGeometry()).thenReturn(geometry);
        when(candidate.source().getDimensionalKind()).thenReturn(kind);
        return candidate;
    }

    private static MinecraftPortal aperture(Vec3d origin, Box area) {
        MinecraftPortal portal = mock(MinecraftPortal.class);
        ApertureCells geometry = mock(ApertureCells.class);
        when(geometry.getArea()).thenReturn(area);
        when(portal.getGeometry()).thenReturn(geometry);
        when(portal.getOrigin()).thenReturn(origin);
        when(portal.getFrame()).thenReturn(Frame.canonical(Face.S));
        return portal;
    }

    private static RemoteRoutes.Candidate candidate(ServerLevel level, double distance) {
        MinecraftPortal source = mock(MinecraftPortal.class);
        MinecraftPortal destination = mock(MinecraftPortal.class);
        when(source.getId()).thenReturn(UUID.randomUUID());
        when(destination.getId()).thenReturn(UUID.randomUUID());
        return new RemoteRoutes.Candidate(source, destination, level, distance, null);
    }
}
