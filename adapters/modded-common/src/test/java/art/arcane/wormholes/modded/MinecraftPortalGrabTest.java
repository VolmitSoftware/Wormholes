package art.arcane.wormholes.modded;

import art.arcane.wormholes.nexus.FrameIo;
import art.arcane.optics.aperture.ApertureCells;
import art.arcane.optics.crossing.ScaleRule;
import art.arcane.optics.crossing.PlaneCrossing;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.transform.Quaternion;
import art.arcane.wormholes.modded.clientview.PortalGrabChannel;
import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import art.arcane.wormholes.network.client.PortalGrabExtension.Gesture;
import art.arcane.wormholes.portal.Portal;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class MinecraftPortalGrabTest extends MinecraftTestBase {
    private static MinecraftPortal wall() {
        ApertureCells cells = new ApertureCells();
        cells.setArea(new Box(0, 3.999, 64, 69.999, 0, 0.999));
        UUID id = UUID.randomUUID();
        Portal.State state = new Portal.State(id, cells.getApertureCenter(), "Opening", Frame.canonical(Face.S), true);
        return new MinecraftPortal(new MinecraftPortal.Definition(state, cells, "minecraft:overworld",
            Map.of("owner", id.toString(), "type", "PORTAL")));
    }

    @Test
    public void wiringKeepsItsWorldOffsetAndOnlyMovesOnRelease() {
        var portal = wall();
        FrameIo io = FrameIo.none().withOffset(1, -2, 3).withAction(FrameIo.RedstoneAction.OPEN);
        BlockPos original = MinecraftNexus.control(portal, io);
        var pose = new PortalPose(new Vec3d(-11.7, 92.3, 17.9), Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, 35), 4, 6);
        portal.placement().preview(pose, 1);
        assertEquals(original, MinecraftNexus.control(portal, io));
        portal.placement().cancel();
        assertEquals(original, MinecraftNexus.control(portal, io));
        portal.placement().preview(pose, 2);
        portal.placement().commit();
        assertEquals(new BlockPos(-11, 90, 20), MinecraftNexus.control(portal, io));
    }

    @Test
    public void aPlaneExactlyOnABlockBoundaryMatchesTheClaimedCellsInEitherDirection() {
        for (Face face : Face.values()) {
            var pose = PortalPose.of(new Vec3d(-2, 67, 3), Frame.canonical(face), 2, 2);
            var cells = PortalFootprint.cells(pose);
            assertEquals(4, cells.size());
            for (var cell : cells) {
                assertTrue(PortalFootprint.contains(pose, cell));
                assertFalse(PortalFootprint.contains(pose, cell.offset(-Math.abs(face.x()), -Math.abs(face.y()), -Math.abs(face.z()))));
            }
        }
    }

    @Test
    public void clickedPointStaysUnderTheCrosshairWhenResizedAndRotated() {
        PortalPose pose = wall().basePose();
        Vec3d eye = pose.point(0.17, 0.6).add(Vec3d.UNIT_Z.multiply(6));
        PortalPose.Hit hit = pose.pick(eye, Vec3d.UNIT_Z.negate(), 16);
        PortalGrab.Grip grip = new PortalGrab.Grip(pose, hit);
        assertSame(pose, grip.follow(eye, Vec3d.UNIT_Z.negate()));
        grip.adjust(Action.DISTANCE, 4);
        grip.adjust(Action.ROLL, -3);
        grip.adjust(Action.YAW, 2);
        grip.adjust(Action.PITCH, 1);
        grip.adjust(Action.SIZE, 8);
        PortalPose next = grip.follow(eye, Vec3d.UNIT_X);
        assertEquals(8, next.width(), 1e-9);
        assertEquals(12, next.height(), 1e-9);
        assertEquals(0, next.point(hit.u(), hit.v()).distance(eye.add(Vec3d.UNIT_X.multiply(8))), 1e-9);
        assertNotEquals(pose.rotation(), next.rotation());
    }

    @Test
    public void saveDuringPreviewKeepsTheLastCommittedPoseAndNeverChangesTheTemplate() {
        MinecraftPortal portal = wall();
        PortalPose base = portal.basePose();
        assertEquals(24, PortalFootprint.cells(base).size());
        assertFalse(portal.write().containsKey("placement"));
        var first = new PortalPose(new Vec3d(22.4, 72, -5), Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, 25), 2.5, 4.5);
        var second = new PortalPose(new Vec3d(22.5, 72, -5), first.rotation(), 2.5, 4.5);
        portal.placement().preview(first, 10);
        portal.placement().preview(second, 10);
        assertSame(base, portal.previousPose(10));
        assertSame(second, portal.previousPose(11));
        assertFalse(MinecraftPortal.read(portal.write()).hasPose());
        portal.placement().commit();
        portal.placement().preview(first, 11);
        MinecraftPortal restored = MinecraftPortal.read(portal.write());
        assertEquals(second.center(), restored.pose().center());
        assertEquals(0, second.normal().distance(restored.pose().normal()), 1e-9);
        assertEquals(second.width(), restored.pose().width(), 1e-9);
        assertEquals(base, restored.basePose());
        portal.placement().cancel();
        assertSame(second, portal.pose());
        assertSame(second, portal.previousPose());
        assertFalse(PortalFootprint.contains(portal.pose(), new BlockPos(2, 67, 0)));
    }

    @Test
    public void sweptOpeningCannotPickUpAnIdlePlayerOrLeaveATriggerAtTheOldFrame() {
        MinecraftPortal portal = wall();
        Vec3d start = portal.basePose().center();
        Vec3d end = start.add(Vec3d.UNIT_Z.multiply(8));
        portal.placement().preview(new PortalPose(end, Quaternion.IDENTITY, 4, 6), 33);
        Vec3d still = start.lerp(end, 0.5);
        assertNull(PlacedPortalTravel.crossing(portal, 33, still, still, Vec3d.ZERO, Vec3d.ZERO, Vec3d.UNIT_Z, true));
        assertNotNull(PlacedPortalTravel.crossing(portal, 33, still, still, Vec3d.ZERO, Vec3d.ZERO, Vec3d.UNIT_Z, false));
        assertNull(through(portal, start));
        assertNotNull(through(portal, end));
        assertTrue(portal.setApertureShape(ShapeDescriptor.parse("circle")));
        assertNull(through(portal, portal.pose().point(0.03, 0.03)));
        assertNotNull(through(portal, end));
    }

    private static PlaneCrossing through(MinecraftPortal portal, Vec3d point) {
        return PlacedPortalTravel.crossing(portal, 34, point.subtract(Vec3d.UNIT_Z), point.add(Vec3d.UNIT_Z), Vec3d.ZERO,
            Vec3d.UNIT_Z, Vec3d.UNIT_Z, true);
    }

    @Test
    public void posedArrivalAndMirrorAgreeWithTheProjectedPlane() {
        MinecraftPortal source = wall();
        MinecraftPortal destination = wall();
        PortalPose entry = new PortalPose(new Vec3d(10, 65, 1), Quaternion.IDENTITY, 4, 6);
        PortalPose exit = new PortalPose(new Vec3d(90, 30, 2), Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, 32), 8, 12);
        source.setPose(entry);
        destination.setPose(exit);
        source.setScaleRule(ScaleRule.motion());
        var crossing = through(source, entry.center());
        var passage = MinecraftPortalRegistry.passage(source, destination, crossing);
        assertEquals(0, passage.point(entry.point(0.75, 0.4)).distance(exit.point(0.75, 0.4)), 1e-9);
        assertEquals(0, passage.vector(entry.normal()).distance(exit.normal().multiply(2)), 1e-9);
        assertEquals(0, MinecraftPortalRegistry.affineToward(source, destination).point(entry.center()).distance(exit.center()), 1e-9);
        destination.setMirrorMode(true);
        var mirror = MinecraftPortalRegistry.affineToward(destination, null);
        assertEquals(0, mirror.point(exit.center().add(exit.normal())).distance(exit.center().subtract(exit.normal())), 1e-9);
    }

    @Test
    public void attendanceAndWandLabelsFollowTheMovedBoundsAndRevertOnCancel() {
        MinecraftPortal portal = wall();
        portal.setActivationRange(8);
        var access = new MinecraftProjectorPortalAccess(mock(WormholesModRuntime.class));
        assertTrue(access.view(portal).containsPrimitive(2, 67, 0));
        var far = new PortalPose(new Vec3d(512.5, 80, -256), Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, 90), 4, 6);
        portal.placement().preview(far, 5);
        assertFalse(access.view(portal).containsPrimitive(2, 67, 0));
        assertTrue(access.view(portal).containsPrimitive(512.5, 80, -256));
        var candidates = MinecraftPortalCandidates.capture(List.of(portal), 12);
        assertTrue(candidates.near(Level.OVERWORLD, 2, 0).isEmpty());
        assertEquals(List.of(portal), candidates.near(Level.OVERWORLD, 512.5, -256));
        var gaze = MinecraftProjectionService.gazeCandidate(portal, false, false);
        assertEquals(512.5, gaze.minX(), 1e-9);
        assertEquals(-254, gaze.maxZ(), 1e-9);
        portal.placement().cancel();
        assertTrue(access.view(portal).containsPrimitive(2, 67, 0));
        assertFalse(access.view(portal).containsPrimitive(512.5, 80, -256));
    }

    @Test
    public void onlyOneManagerCanHoldThePortalAndClaimDenialCancelsThePreview() {
        var runtime = mock(WormholesModRuntime.class);
        var registry = mock(MinecraftPortalRegistry.class);
        var access = mock(MinecraftAccessService.class);
        var level = mock(ServerLevel.class);
        var border = mock(WorldBorder.class);
        var portal = wall();
        when(runtime.portals()).thenReturn(registry);
        when(runtime.access()).thenReturn(access);
        when(registry.resolveLevel(portal)).thenReturn(level);
        when(registry.snapshot()).thenReturn(List.of(portal));
        when(registry.get(portal.getId())).thenReturn(portal);
        when(level.getWorldBorder()).thenReturn(border);
        when(border.isWithinBounds(any(BlockPos.class))).thenReturn(true);
        when(level.clip(any(ClipContext.class))).thenReturn(BlockHitResult.miss(Vec3.ZERO, Direction.NORTH, BlockPos.ZERO));
        when(access.permission(any(ServerPlayer.class), anyString())).thenReturn(true);
        ServerPlayer first = player(level);
        ServerPlayer second = player(level);
        Gesture grab = new Gesture(Action.GRAB, 0);
        PortalGrab handler = new PortalGrab(runtime);
        try (var replies = mockStatic(PortalGrabChannel.class)) {
            handler.input(first, grab);
            assertFalse(handler.holding(first));
            when(registry.canManage(any(), eq(portal))).thenReturn(true);
            handler.input(first, grab);
            handler.input(second, grab);
            assertTrue(handler.holding(first));
            assertFalse(handler.holding(second));
            handler.input(first, new Gesture(Action.DISTANCE, 1));
            handler.input(first, new Gesture(Action.RELEASE, 0));
            assertFalse(handler.holding(first));
            assertFalse(portal.hasPose());
            verify(registry, never()).save(any());
            when(access.canPlace(any())).thenReturn(true);
            handler.input(second, grab);
            handler.input(second, new Gesture(Action.ROLL, 2));
            handler.input(second, new Gesture(Action.RELEASE, 0));
            assertTrue(portal.hasPose());
            verify(registry).save(portal);
            replies.verify(() -> PortalGrabChannel.held(first, true));
            replies.verify(() -> PortalGrabChannel.held(second, true));
        }
    }

    private static ServerPlayer player(ServerLevel level) {
        ServerPlayer player = mock(ServerPlayer.class);
        when(player.getUUID()).thenReturn(UUID.randomUUID());
        when(player.level()).thenReturn(level);
        when(player.isAlive()).thenReturn(true);
        when(player.isShiftKeyDown()).thenReturn(true);
        when(player.getEyePosition()).thenReturn(new Vec3(2, 67, 5));
        when(player.getLookAngle()).thenReturn(new Vec3(0, 0, -1));
        var wand = MinecraftPortalItemsTest.english().wand();
        when(player.getMainHandItem()).thenReturn(wand);
        return player;
    }
}
