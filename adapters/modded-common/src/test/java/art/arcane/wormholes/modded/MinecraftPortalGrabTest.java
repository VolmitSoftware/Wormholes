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
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.item.ItemStack;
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
import java.util.function.Consumer;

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
    public void movedExitSelectsTerrainOnThePlacedSideAndMovesEffectsWithIt() {
        MinecraftPortal portal = wall();
        var base = portal.basePose();
        for (int yaw = 0; yaw < 360; yaw += 5) {
            for (int pitch = -90; pitch <= 90; pitch += 5) {
                var rotation = Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, yaw)
                    .multiply(Quaternion.axisAngleDegrees(Vec3d.UNIT_X, pitch));
                var moved = new PortalPose(new Vec3d(102, 65, -427), rotation, 4, 6);
                portal.setPose(moved);
                assertTrue(portal.meshFrame().getNormal().toVector().dot(moved.normal()) >= 1 / Math.sqrt(3) - 1e-9);
                assertEquals(0, portal.placedPoint(base.point(.2, .85)).distance(moved.point(.2, .85)), 1e-8);
            }
        }
    }

    @Test
    public void draggingKeepsBothSidesOfTheTiltedOpeningInsideTheStream() {
        var portal = wall();
        var base = portal.basePose();
        var particle = base.point(.14, .92);
        for (int step = 1; step <= 180; step++) {
            var center = new Vec3d(-100 + step * .2, 80 + step * .3, 43 - step * .7);
            var rotation = Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, 3 * step)
                .multiply(Quaternion.axisAngleDegrees(Vec3d.UNIT_X, step - 90));
            var moved = new PortalPose(center, rotation, 8, 3);
            portal.placement().preview(moved, step);
            assertEquals(base.center(), portal.placedAnchor());
            assertEquals(0, portal.placedPoint(particle).distance(moved.point(.14, .92)), 1e-8);
            for (boolean front : new boolean[]{true, false}) {
                Vec3d origin = portal.meshOrigin(front);
                Vec3d axis = portal.meshFrame().getNormal().toVector().multiply(front ? -1 : 1);
                assertTrue(origin.distance(center) < 14);
                for (int corner = 0; corner < 4; corner++) {
                    Vec3d point = moved.point(corner & 1, corner >> 1);
                    assertTrue(point.subtract(origin).dot(axis) >= -1e-8);
                }
            }
        }
        portal.placement().cancel();
        assertEquals(base.center(), portal.meshOrigin(true));
        assertEquals(particle, portal.placedPoint(particle));
    }

    @Test
    public void draggingAcrossAngleAndPaddingThresholdsKeepsOneGridUntilTheExitReallyTurns() {
        for (int seam : new int[]{30, 45, 135, 225, 315}) {
            var portal = wall();
            var center = new Vec3d(201.5, -17, -4.25);
            var placement = portal.placement();
            for (int i = 0; i < 64; i++) {
                var rotation = Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, seam + (i % 2 == 0 ? .3 : -.3));
                var pose = new PortalPose(center, rotation, 4, 6);
                var previousOrigin = portal.meshOrigin(true);
                var previousFrame = portal.meshFrame();
                placement.preview(pose, i);
                assertEquals(pose, portal.pose());
                if (i > 0) {
                    assertEquals(previousOrigin, portal.meshOrigin(true));
                    assertEquals(previousFrame, portal.meshFrame());
                }
            }
            var turned = new PortalPose(center, Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, seam + 90), 4, 6);
            placement.preview(turned, 64);
            assertTrue(portal.meshFrame().getNormal().toVector().dot(turned.normal()) > .7);
            placement.commit();
            var placed = wall();
            placed.setPose(turned);
            assertEquals(placed.meshFrame(), portal.meshFrame());
            assertEquals(placed.meshOrigin(true), portal.meshOrigin(true));
            assertEquals(placed.meshOrigin(false), portal.meshOrigin(false));
        }
    }

    @Test
    public void aSmallDragReusesTheMeshUntilRelease() {
        var portal = wall();
        Vec3d first = new Vec3d(301, 61, -10);
        portal.placement().preview(new PortalPose(first, Quaternion.IDENTITY, 4, 6), 1);
        Vec3d origin = portal.meshOrigin(true);
        Vec3d end = first.add(new Vec3d(1, 0, .5));
        portal.placement().preview(new PortalPose(end, Quaternion.IDENTITY, 4, 6), 2);
        assertEquals(origin, portal.meshOrigin(true));
        portal.placement().commit();
        assertEquals(end, portal.meshOrigin(true));
        assertEquals(end, portal.meshOrigin(false));
        assertEquals(end, portal.placedAnchor());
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
        assertSame(pose, grip.follow(eye, Vec3d.UNIT_Z.negate(), 180, false));
        grip.adjust(Action.DISTANCE, 4);
        grip.adjust(Action.ROLL, -3);
        grip.adjust(Action.YAW, 2);
        grip.adjust(Action.PITCH, 1);
        grip.adjust(Action.SIZE, 8);
        PortalPose next = grip.follow(eye, Vec3d.UNIT_X, -90, false);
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

    private static final class Wand {
        final WormholesModRuntime runtime = mock(WormholesModRuntime.class);
        final MinecraftPortalRegistry registry = mock(MinecraftPortalRegistry.class);
        final MinecraftAccessService access = mock(MinecraftAccessService.class);
        final ServerLevel level = mock(ServerLevel.class);
        final WorldBorder border = mock(WorldBorder.class);
        final PlayerList players = mock(PlayerList.class);
        final MinecraftPortal portal = wall();
        final ServerPlayer owner = player(level);
        final PortalGrab handler = new PortalGrab(runtime);

        Wand() {
            var server = mock(MinecraftServer.class);
            when(runtime.server()).thenReturn(server);
            when(server.getPlayerList()).thenReturn(players);
            when(players.getPlayer(owner.getUUID())).thenReturn(owner);
            when(runtime.portals()).thenReturn(registry);
            when(runtime.access()).thenReturn(access);
            when(registry.resolveLevel(portal)).thenReturn(level);
            when(registry.nearby(eq(level), anyDouble(), anyDouble())).thenReturn(List.of(portal));
            when(registry.get(portal.getId())).thenReturn(portal);
            when(registry.canManage(any(), eq(portal))).thenReturn(true);
            when(level.getWorldBorder()).thenReturn(border);
            when(border.isWithinBounds(any(BlockPos.class))).thenReturn(true);
            when(level.clip(any(ClipContext.class))).thenReturn(BlockHitResult.miss(Vec3.ZERO, Direction.NORTH, BlockPos.ZERO));
            when(access.permission(any(ServerPlayer.class), anyString())).thenReturn(true);
            when(access.canPlace(any())).thenReturn(true);
        }

        void send(Action action) {
            handler.input(owner, new Gesture(action, 0));
        }

        void preview() {
            send(Action.GRAB);
            assertTrue(handler.holding(owner));
            handler.input(owner, new Gesture(Action.DISTANCE, 2));
            handler.tick();
            assertTrue(portal.hasPose());
        }

        void assertRolledBack() {
            assertFalse(handler.holding(owner));
            assertFalse(portal.hasPose());
            assertSame(portal.basePose(), portal.pose());
            assertSame(portal.pose(), portal.previousPose());
            verify(registry, never()).save(any());
        }
    }

    @Test
    public void tapThenFineRollBeforeTheNextTickSavesBothInputs() {
        var wand = new Wand();
        try (var replies = mockStatic(PortalGrabChannel.class)) {
            wand.send(Action.GRAB_FREE);
            wand.handler.input(wand.owner, new Gesture(Action.YAW, 8));
            wand.handler.input(wand.owner, new Gesture(Action.YAW, 3));
            wand.send(Action.SNAP);
            wand.handler.input(wand.owner, new Gesture(Action.ROLL, 1));
            wand.send(Action.RELEASE_FREE);
            assertEquals(1, wand.portal.pose().normal().x(), 1e-10);
            assertEquals(Math.cos(Math.toRadians(5)), wand.portal.pose().up().y(), 1e-10);
            verify(wand.registry).save(wand.portal);
        }
    }

    @Test
    public void unlockingInTheSameTickAsATiltKeepsTheLastQuarterTurn() {
        var wand = new Wand();
        try (var replies = mockStatic(PortalGrabChannel.class)) {
            wand.send(Action.GRAB_FREE);
            wand.send(Action.LOCK_SNAP);
            wand.handler.tick();
            wand.handler.input(wand.owner, new Gesture(Action.PITCH, 1));
            wand.send(Action.UNLOCK_SNAP);
            wand.handler.input(wand.owner, new Gesture(Action.ROLL, -1));
            wand.send(Action.RELEASE_FREE);
            assertEquals(1, wand.portal.pose().normal().y(), 1e-10);
            assertEquals(-Math.cos(Math.toRadians(5)), wand.portal.pose().up().z(), 1e-10);
            verify(wand.registry).save(wand.portal);
        }
    }

    @Test
    public void releasingShiftAfterASnappedClickCannotUnsnapTheSavedPortal() {
        var wand = new Wand();
        try (var replies = mockStatic(PortalGrabChannel.class)) {
            wand.preview();
            when(wand.owner.getLookAngle()).thenReturn(new Vec3(.23, .17, -.95).normalize());
            wand.handler.tick();
            var snapped = wand.portal.pose();
            assertEquals(1, snapped.normal().z(), 1e-10);
            when(wand.owner.isShiftKeyDown()).thenReturn(false);
            wand.send(Action.RELEASE_SNAPPED);
            assertEquals(snapped, wand.portal.pose());
            verify(wand.registry).save(wand.portal);
        }
    }

    @Test
    public void onlyOneManagerCanHoldThePortalAndClaimDenialCancelsThePreview() {
        var wand = new Wand();
        var second = player(wand.level);
        try (var replies = mockStatic(PortalGrabChannel.class)) {
            when(wand.registry.canManage(wand.owner, wand.portal)).thenReturn(false);
            wand.send(Action.GRAB);
            assertFalse(wand.handler.holding(wand.owner));
            when(wand.registry.canManage(wand.owner, wand.portal)).thenReturn(true);
            wand.preview();
            wand.handler.input(second, new Gesture(Action.GRAB, 0));
            assertFalse(wand.handler.holding(second));
            when(wand.access.canPlace(any())).thenReturn(false);
            wand.send(Action.RELEASE);
            wand.assertRolledBack();
            when(wand.access.canPlace(any())).thenReturn(true);
            wand.handler.input(second, new Gesture(Action.GRAB, 0));
            when(second.isShiftKeyDown()).thenReturn(false);
            wand.handler.input(second, new Gesture(Action.ROLL, 2));
            wand.handler.input(second, new Gesture(Action.RELEASE, 0));
            assertTrue(wand.portal.hasPose());
            verify(wand.registry).save(wand.portal);
            replies.verify(() -> PortalGrabChannel.held(wand.owner, true));
            replies.verify(() -> PortalGrabChannel.held(second, true));
        }
    }

    @Test
    public void authorityAndLifecycleChangesRollbackBeforeTheNextPreview() {
        List<Consumer<Wand>> invalidations = List.of(
            w -> when(w.registry.canManage(w.owner, w.portal)).thenReturn(false),
            w -> when(w.access.permission(w.owner, w.portal.getType().permission())).thenReturn(false),
            w -> when(w.registry.get(w.portal.getId())).thenReturn(MinecraftPortal.read(w.portal.write())),
            w -> when(w.owner.isAlive()).thenReturn(false),
            w -> when(w.owner.hasDisconnected()).thenReturn(true),
            w -> when(w.owner.isSpectator()).thenReturn(true),
            w -> when(w.owner.getMainHandItem()).thenReturn(ItemStack.EMPTY),
            w -> when(w.owner.level()).thenReturn(mock(ServerLevel.class)),
            w -> when(w.players.getPlayer(w.owner.getUUID())).thenReturn(null)
        );
        try (var replies = mockStatic(PortalGrabChannel.class)) {
            for (var invalidate : invalidations) {
                var wand = new Wand();
                wand.preview();
                invalidate.accept(wand);
                wand.handler.tick();
                wand.send(Action.RELEASE);
                wand.assertRolledBack();
            }
        }
    }

    @Test
    public void aReconnectedPlayerCannotInheritTheOldSessionOrBeCancelledByLateInput() {
        var wand = new Wand();
        var replacement = player(wand.level);
        UUID playerId = wand.owner.getUUID();
        when(replacement.getUUID()).thenReturn(playerId);
        try (var replies = mockStatic(PortalGrabChannel.class)) {
            wand.preview();
            when(wand.players.getPlayer(wand.owner.getUUID())).thenReturn(replacement);
            assertFalse(wand.handler.holding(replacement));
            wand.handler.tick();
            wand.assertRolledBack();
            wand.handler.input(replacement, new Gesture(Action.GRAB, 0));
            wand.send(Action.CANCEL);
            wand.handler.finish(wand.owner, false);
            assertTrue(wand.handler.holding(replacement));
            when(replacement.isShiftKeyDown()).thenReturn(false);
            wand.handler.input(replacement, new Gesture(Action.YAW, 2));
            wand.handler.input(replacement, new Gesture(Action.RELEASE, 0));
            verify(wand.registry).save(wand.portal);
        }
    }

    @Test
    public void cancelledPreviewIgnoresLateWheelAndReleaseAndAllowsASecondManager() {
        var wand = new Wand();
        try (var replies = mockStatic(PortalGrabChannel.class)) {
            wand.preview();
            wand.send(Action.GRAB);
            wand.send(Action.CANCEL);
            wand.handler.input(wand.owner, new Gesture(Action.ROLL, 1));
            wand.send(Action.RELEASE);
            wand.assertRolledBack();
            var next = player(wand.level);
            wand.handler.input(next, new Gesture(Action.GRAB, 0));
            wand.handler.input(next, new Gesture(Action.SIZE, 8));
            wand.handler.input(next, new Gesture(Action.RELEASE, 0));
            wand.handler.input(next, new Gesture(Action.RELEASE, 0));
            assertEquals(8, wand.portal.pose().width(), 1e-9);
            verify(wand.registry).save(wand.portal);
        }
    }

    @Test
    public void shutdownRestoresLastReleaseAndNeverWritesThePreview() {
        var wand = new Wand();
        try (var replies = mockStatic(PortalGrabChannel.class)) {
            wand.preview();
            wand.send(Action.RELEASE);
            var committed = wand.portal.pose();
            wand.preview();
            assertNotEquals(committed, wand.portal.pose());
            wand.handler.close();
            wand.handler.close();
            assertFalse(wand.handler.holding(wand.owner));
            assertSame(committed, wand.portal.pose());
            assertSame(committed, wand.portal.previousPose());
            assertEquals(committed, MinecraftPortal.read(wand.portal.write()).pose());
            verify(wand.registry).save(wand.portal);
        }
    }

    @Test
    public void releaseRechecksBorderAndBuildHeightAcrossTheEntireRotatedOpening() {
        try (var replies = mockStatic(PortalGrabChannel.class)) {
            for (boolean border : List.of(true, false)) {
                var wand = new Wand();
                wand.preview();
                wand.handler.input(wand.owner, new Gesture(Action.ROLL, 8));
                wand.handler.tick();
                var cells = PortalFootprint.cells(wand.portal.pose());
                BlockPos denied = cells.getLast();
                if (border) {
                    when(wand.border.isWithinBounds(denied)).thenReturn(false);
                } else {
                    when(wand.level.isOutsideBuildHeight(denied.getY())).thenReturn(true);
                }
                wand.send(Action.RELEASE);
                wand.assertRolledBack();
            }
        }
    }

    @Test
    public void serverRayCannotGrabThroughABlockOrAnUnauthorizedNearerPortal() {
        var wand = new Wand();
        var near = wall();
        near.setPose(new PortalPose(new Vec3d(2, 67, 3), Quaternion.IDENTITY, 4, 6));
        when(wand.registry.resolveLevel(near)).thenReturn(wand.level);
        when(wand.registry.nearby(eq(wand.level), anyDouble(), anyDouble())).thenReturn(List.of(wand.portal, near));
        try (var replies = mockStatic(PortalGrabChannel.class)) {
            assertSame(near, PortalGrab.pick(wand.runtime, wand.owner).portal());
            wand.send(Action.GRAB);
            assertFalse(wand.handler.holding(wand.owner));
            when(wand.level.clip(any(ClipContext.class))).thenReturn(new BlockHitResult(
                new Vec3(2, 67, 4), Direction.SOUTH, new BlockPos(2, 67, 4), false));
            assertNull(PortalGrab.pick(wand.runtime, wand.owner));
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
