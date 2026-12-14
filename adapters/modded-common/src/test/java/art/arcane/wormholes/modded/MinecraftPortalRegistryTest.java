package art.arcane.wormholes.modded;

import art.arcane.wormholes.menu.MenuService;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.ScaleRule;

import art.arcane.wormholes.rules.RuleDocument;
import art.arcane.wormholes.nexus.FrameIo;
import art.arcane.wormholes.nexus.NetworkMember;
import art.arcane.optics.plate.ChunkLease;
import art.arcane.optics.plate.ChunkLeaseRegistry;
import art.arcane.optics.crossing.PlaneCrossing;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.transform.Quaternion;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.portal.rtp.MinecraftRtpRuntime;
import art.arcane.wormholes.network.MinecraftPlayerHandoffs;
import art.arcane.wormholes.network.MinecraftEntityTransfers;
import art.arcane.wormholes.modded.clientview.MinecraftClientViewService;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.InOrder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class MinecraftPortalRegistryTest extends MinecraftTestBase {
    @Rule
    public TemporaryFolder directory = new TemporaryFolder();

    @Test
    public void nearbyBucketsTrackPreviewCommitCancelAndDirectPlacementWithoutChangingOrder() {
        var f = fixture();
        try (var registry = f.registry()) {
            var first = create(registry, f.level(), 0);
            var initial = registry.snapshot();
            var second = create(registry, f.level(), 512);
            var all = registry.snapshot();
            assertEquals(List.of(first), initial);
            assertEquals(List.of(first, second), all);
            var original = registry.nearby(f.level(), 512, 0);
            assertEquals(List.of(second), original);
            var moved = new PortalPose(second.pose().center(), second.pose().rotation(), 1, 3);
            first.placement().preview(moved, 1);
            assertTrue(registry.nearby(f.level(), 0, 0).isEmpty());
            assertEquals(List.of(first, second), registry.nearby(f.level(), 512, 0));
            assertEquals(first, registry.at(f.level(), new BlockPos(512, 64, 0)));
            first.placement().cancel();
            assertEquals(second, registry.at(f.level(), new BlockPos(512, 64, 0)));
            assertEquals(first, registry.at(f.level(), new BlockPos(0, 64, 0)));
            first.placement().preview(moved, 2);
            first.placement().commit();
            first.placement().preview(new PortalPose(new Vec3d(-513, 64, -385), Quaternion.IDENTITY, 1, 3), 3);
            assertEquals(List.of(first), registry.nearby(f.level(), -513, -385));
            first.placement().cancel();
            assertTrue(registry.nearby(f.level(), -513, -385).isEmpty());
            assertEquals(List.of(first, second), registry.nearby(f.level(), 512, 0));
            first.setPose(null);
            assertEquals(first, registry.at(f.level(), new BlockPos(0, 64, 0)));
            assertEquals(List.of(second), original);
            assertSame(all, registry.snapshot());
        }
    }

    @Test
    public void movementDoesNotRebuildUnchangedRegionsOrInspectFarAwayPortals() {
        var f = fixture();
        try (var registry = f.registry()) {
            var moving = create(registry, f.level(), 0);
            for (int i = 1; i < 64; i++) {
                create(registry, f.level(), 256 * i);
            }
            var local = registry.nearby(f.level(), 0, 0);
            var far = registry.nearby(f.level(), 256, 0);
            var snapshot = registry.snapshot();
            int tested = 0;
            for (int tick = 0; tick < 100; tick++) {
                moving.placement().preview(new PortalPose(new Vec3d(0.5 + tick * 0.1, 65.5, 0.5),
                    Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, tick), 1, 3), tick);
                registry.placementChanged();
                assertSame(snapshot, registry.snapshot());
                var candidates = registry.nearby(f.level(), 0, 0);
                tested += candidates.size();
                assertSame(local, candidates);
            }
            assertEquals(100, tested);
            assertEquals(6400, snapshot.size() * 100);
            moving.placement().cancel();
            moving.setPose(new PortalPose(new Vec3d(-256, 65.5, 0), Quaternion.IDENTITY, 1, 3));
            assertSame(far, registry.nearby(f.level(), 256, 0));
            assertEquals(List.of(moving), registry.nearby(f.level(), -256, 0));
            verify(f.runtime().server(), never()).getAllLevels();
        }
    }

    @Test
    public void aTiltedCornerFarFromTheCenterRemainsPickableAtTheReachLimit() {
        var f = fixture();
        try (var registry = f.registry()) {
            var portal = create(registry, f.level(), 0);
            var player = f.actor();
            when(player.level()).thenReturn(f.level());
            when(f.level().clip(any(ClipContext.class))).thenReturn(BlockHitResult.miss(Vec3.ZERO, Direction.NORTH, BlockPos.ZERO));
            for (int yaw : List.of(-135, -45, 35, 125)) {
                var rotation = Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, yaw)
                    .multiply(Quaternion.axisAngleDegrees(Vec3d.UNIT_X, 30));
                var pose = new PortalPose(new Vec3d(-256, 64, 384), rotation, 1024, 3);
                portal.setPose(pose);
                Vec3d point = pose.point(0.999, 0.15);
                Vec3d normal = pose.normal();
                when(player.getLookAngle()).thenReturn(new Vec3(-normal.x(), -normal.y(), -normal.z()));
                for (double distance : List.of(15.999999, 16.000001)) {
                    Vec3d eye = point.add(normal.multiply(distance));
                    when(player.getEyePosition()).thenReturn(new Vec3(eye.x(), eye.y(), eye.z()));
                    assertTrue(registry.nearby(f.level(), eye.x(), eye.z()).contains(portal));
                    var target = PortalGrab.pick(f.runtime(), player);
                    if (distance < 16) {
                        assertSame(portal, target.portal());
                        assertEquals(distance, target.hit().distance(), 1e-8);
                    } else {
                        assertNull(target);
                    }
                }
            }
        }
    }

    @Test
    public void levelResolutionTracksUnloadAndReplacementWithoutRescanningDimensions() {
        var f = fixture();
        try (var registry = f.registry()) {
            var portal = create(registry, f.level(), 0);
            var server = f.runtime().server();
            var replacement = mock(ServerLevel.class);
            when(replacement.dimension()).thenReturn(Level.OVERWORLD);
            when(server.getLevel(Level.OVERWORLD)).thenReturn(f.level(), null, replacement);
            assertSame(f.level(), registry.resolveLevel(portal));
            assertNull(registry.resolveLevel(portal));
            assertSame(replacement, registry.resolveLevel(portal));
            assertEquals(List.of(portal), registry.nearby(replacement, 0, 0));
            verify(server, never()).getAllLevels();
        }
    }

    @Test
    public void nativeGravityAndScalePairsRequireSyncAtBothEnds() throws Exception {
        Fixture fixture = fixture();
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            registry.link(fixture.actor(), source.getId(), destination.getId());
            registry.link(fixture.actor(), destination.getId(), source.getId());
            source.setSettingsSyncEnabled(false);
            destination.setSettingsSyncEnabled(false);
            registry.update(fixture.actor(), source.getId(), portal -> portal.setGravityRotationEnabled(true));
            assertTrue(source.isSettingsSyncEnabled());
            assertTrue(destination.isSettingsSyncEnabled());
            registry.update(fixture.actor(), destination.getId(), portal -> portal.setSettingsSyncEnabled(false));
            assertTrue(destination.isSettingsSyncEnabled());

            source.setGravityRotationEnabled(false);
            source.setSettingsSyncEnabled(false);
            destination.setSettingsSyncEnabled(false);
            registry.update(fixture.actor(), source.getId(), portal -> portal.setScaleRule(ScaleRule.motion()));
            assertTrue(source.isSettingsSyncEnabled());
            assertTrue(destination.isSettingsSyncEnabled());
            registry.update(fixture.actor(), source.getId(), portal -> portal.setSettingsSyncEnabled(false));
            assertTrue(source.isSettingsSyncEnabled());

            source.setScaleRule(ScaleRule.OFF);
            registry.update(fixture.actor(), source.getId(), portal -> portal.setSettingsSyncEnabled(false));
            registry.update(fixture.actor(), destination.getId(), portal -> portal.setSettingsSyncEnabled(false));
            assertFalse(source.isSettingsSyncEnabled());
            assertFalse(destination.isSettingsSyncEnabled());
        }
    }

    @Test
    public void reloadPreservesLinksSparseCellsAndStablePermissionIdentity() throws Exception {
        Fixture fixture = fixture();
        UUID first;
        UUID second;
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            first = source.getId();
            second = destination.getId();
            assertTrue(registry.link(fixture.actor(), first, second));
            String permissionKey = (String) source.setting("access.permissionKey");
            assertTrue(registry.update(fixture.actor(), first, portal -> portal.setName("Renamed")));
            assertEquals(permissionKey, source.setting("access.permissionKey"));
        }
        try (MinecraftPortalRegistry loaded = new MinecraftPortalRegistry(fixture.runtime(), options())) {
            loaded.load();
            assertEquals(2, loaded.snapshot().size());
            MinecraftPortal source = loaded.get(first);
            assertEquals("Renamed", source.getName());
            assertEquals(second, source.getDestinationId());
            assertFalse(source.getGeometry().containsBlock(0, 65, 0));
            assertEquals(2, source.getGeometry().getBlockPositions().size());
        }
    }

    @Test
    public void unlinkWhileDestinationChunkLoadsCancelsTheCrossing() throws Exception {
        Fixture fixture = fixture();
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            registry.link(fixture.actor(), source.getId(), destination.getId());
            registry.tick();
            registry.link(fixture.actor(), source.getId(), null);
            fixture.ready().complete(true);
            fixture.tasks().removeFirst().run();
            verify(fixture.entity(), never()).teleport(any(TeleportTransition.class));
            verify(fixture.lease()).close();
        }
    }

    @Test
    public void leavingTheCapturedPositionWhileLoadingCancelsTheCrossing() throws Exception {
        Fixture fixture = fixture();
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            registry.link(fixture.actor(), source.getId(), destination.getId());
            registry.tick();
            when(fixture.entity().position()).thenReturn(new Vec3(100, 64.2, 0.2));
            fixture.ready().complete(true);
            fixture.tasks().removeFirst().run();
            verify(fixture.entity(), never()).teleport(any(TeleportTransition.class));
            verify(fixture.lease()).close();
        }
    }

    @Test
    public void readyChunkCommitsFrameTransformedNativeTeleport() throws Exception {
        Fixture fixture = fixture();
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            registry.link(fixture.actor(), source.getId(), destination.getId());
            when(fixture.entity().teleport(any(TeleportTransition.class))).thenAnswer(invocation -> {
                TeleportTransition transition = invocation.getArgument(0);
                assertEquals(10.1D, transition.position().x, 1e-9D);
                assertEquals(-0.4D, transition.deltaMovement().x, 1e-9D);
                assertEquals(fixture.level(), transition.newLevel());
                return fixture.entity();
            });
            registry.tick();
            verify(fixture.entity(), never()).teleport(any(TeleportTransition.class));
            fixture.ready().complete(true);
            fixture.tasks().removeFirst().run();
            InOrder order = inOrder(fixture.runtime().clientViews(), fixture.entity());
            order.verify(fixture.runtime().clientViews()).entityCrossed(eq(fixture.entity()), any(PlaneCrossing.class), any(OpticTransform.class),
                eq(new Vec3d(-0.4D, 0.0D, 0.0D)), eq(GravityFrame.WORLD));
            order.verify(fixture.entity()).teleport(any(TeleportTransition.class));
            verify(fixture.lease()).close();
        }
    }

    @Test
    public void placedEntryAndExitDriveTheActualTeleportAndMomentum() throws Exception {
        Fixture fixture = fixture();
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            registry.link(fixture.actor(), source.getId(), destination.getId());
            source.setPose(new PortalPose(new Vec3d(5.5, 65.5, 0.5), source.basePose().rotation(), 1, 3));
            Quaternion quarterTurn = Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, 90);
            destination.setPose(new PortalPose(new Vec3d(30.5, 65.5, 3.5),
                quarterTurn.multiply(source.pose().rotation()), 1, 3));
            when(fixture.level().noCollision(eq(fixture.entity()), any(AABB.class))).thenReturn(true);
            registry.tick();
            verify(fixture.lease(), never()).ready();

            fixture.entity().xo = 6;
            when(fixture.entity().position()).thenReturn(new Vec3(5.1, 64.2, 0.2));
            when(fixture.entity().teleport(any(TeleportTransition.class))).thenReturn(fixture.entity());
            registry.tick();
            verify(fixture.lease()).ready();
            fixture.ready().complete(true);
            fixture.tasks().removeFirst().run();
            verify(fixture.entity()).teleport(argThat((TeleportTransition transition) ->
                transition.position().distanceTo(new Vec3(30.2, 64.2, 3.9)) < 1e-8
                    && transition.deltaMovement().distanceTo(new Vec3(0, 0, 0.4)) < 1e-8));
        }
    }

    @Test
    public void diskReloadRestoresCommittedLocationLinksAndSparseTravelMaskWithoutSavingPreviews() throws Exception {
        Fixture f = fixture();
        UUID first, second;
        PortalPose committed;
        try (var registry = f.registry()) {
            var source = create(registry, f.level(), 0);
            var destination = create(registry, f.level(), 10);
            first = source.getId();
            second = destination.getId();
            registry.link(f.actor(), first, second);
            committed = new PortalPose(new Vec3d(-24.5, 80.5, 15.5), Quaternion.IDENTITY, 2, 6);
            source.placement().preview(committed, 3);
            source.placement().commit();
            registry.save(source);
            source.placement().preview(new PortalPose(new Vec3d(32, 90, 10), Quaternion.IDENTITY, 4, 12), 4);
            registry.save(source);
            registry.flushWrites().join();
        }
        try (var registry = new MinecraftPortalRegistry(f.runtime(), options())) {
            registry.load();
            var restored = registry.get(first);
            assertEquals(second, restored.getDestinationId());
            assertEquals(committed, restored.pose());
            assertEquals(committed, restored.previousPose(4));
            assertEquals(null, registry.at(f.level(), new BlockPos(0, 64, 0)));
            assertEquals(restored, registry.at(f.level(), new BlockPos(-25, 78, 15)));
            assertTrue(restored.containsPose(0.5, 0.1));
            assertFalse(restored.containsPose(0.5, 0.5));
            assertTrue(restored.containsPose(0.5, 0.9));
        }
    }

    @Test
    public void movingEitherEndpointDuringChunkPreparationCancelsTheFlightAndReturnsTheLease() {
        for (boolean moveSource : List.of(true, false)) {
            Fixture f = fixture();
            try (var registry = f.registry()) {
                var source = create(registry, f.level(), 0);
                var destination = create(registry, f.level(), 10);
                registry.link(f.actor(), source.getId(), destination.getId());
                destination.setPose(new PortalPose(new Vec3d(75, 80, -35), Quaternion.IDENTITY, 1, 3));
                when(f.level().noCollision(eq(f.entity()), any(AABB.class))).thenReturn(true);
                registry.tick();
                verify(f.lease()).ready();
                var changed = moveSource ? source : destination;
                changed.placement().preview(new PortalPose(new Vec3d(76, 79, -35), Quaternion.IDENTITY, 1, 3), 17);
                f.ready().complete(true);
                f.tasks().removeFirst().run();
                verify(f.entity(), never()).teleport(any(TeleportTransition.class));
                verify(f.lease()).close();
                assertFalse(registry.travelling(f.entity().getUUID()));
            }
        }
    }

    @Test
    public void blockedExitChecksTheMappedBodyAtTheNewDestinationBeforeTeleporting() {
        Fixture f = fixture();
        try (var registry = f.registry()) {
            var source = create(registry, f.level(), 0);
            var destination = create(registry, f.level(), 10);
            registry.link(f.actor(), source.getId(), destination.getId());
            destination.setPose(new PortalPose(new Vec3d(-32.5, 80.5, 32.5), source.pose().rotation(), 1, 3));
            when(f.level().noCollision(eq(f.entity()), any(AABB.class))).thenReturn(false);
            registry.tick();
            verify(f.runtime().leases()).retain(eq(f.level()), any(), eq(-3), eq(2));
            f.ready().complete(true);
            f.tasks().removeFirst().run();
            verify(f.level()).noCollision(eq(f.entity()), argThat((AABB bounds) -> bounds.contains(-32.9, 79.5, 32.2)));
            verify(f.entity(), never()).teleport(any(TeleportTransition.class));
            verify(f.lease()).close();
            assertFalse(registry.travelling(f.entity().getUUID()));
        }
    }

    @Test
    public void movingFramesTransferOnlyThisTicksRelativeVelocity() {
        Fixture f = fixture();
        try (var registry = f.registry()) {
            var source = create(registry, f.level(), 0);
            var destination = create(registry, f.level(), 10);
            registry.link(f.actor(), source.getId(), destination.getId());
            when(f.level().getGameTime()).thenReturn(19L);
            source.placement().preview(new PortalPose(new Vec3d(0.7, 65.5, 0.5), source.pose().rotation(), 1, 3), 19);
            destination.placement().preview(new PortalPose(new Vec3d(10.5, 65.5, 0.8), destination.pose().rotation(), 1, 3), 19);
            when(f.level().noCollision(eq(f.entity()), any(AABB.class))).thenReturn(true);
            when(f.entity().teleport(any(TeleportTransition.class))).thenReturn(f.entity());
            registry.tick();
            when(f.level().getGameTime()).thenReturn(20L);
            f.ready().complete(true);
            f.tasks().removeFirst().run();
            verify(f.entity()).teleport(argThat((TeleportTransition transition) ->
                transition.position().distanceTo(new Vec3(9.9, 64.2, 0.5)) < 1e-8
                    && transition.deltaMovement().distanceTo(new Vec3(-0.6, 0, 0.3)) < 1e-8));
            verify(f.lease()).close();
        }
    }

    @Test
    public void deferredCardinalCrossingCannotReplayAfterDestinationMoves() {
        Fixture f = fixture();
        var player = traveler(f);
        var views = f.runtime().clientViews();
        try (var registry = f.registry()) {
            var source = create(registry, f.level(), 0);
            var destination = create(registry, f.level(), 10);
            registry.link(f.actor(), source.getId(), destination.getId());
            when(views.deferTravel(player.getUUID(), source.getId())).thenReturn(true);
            registry.tick();
            verify(f.lease(), never()).ready();
            destination.setPose(new PortalPose(new Vec3d(32, 80, 0), Quaternion.IDENTITY, 1, 3));
            when(player.position()).thenReturn(new Vec3(-12, 64.2, 0.2));
            registry.tick();
            verify(f.lease(), never()).ready();
        }
    }

    @Test
    public void lateClientPredictionIsRejectedButWalkingThroughTheMovedPlaneStillLoadsTheExit() {
        for (boolean entry : List.of(true, false)) {
            Fixture f = fixture();
            var player = traveler(f);
            try (var registry = f.registry()) {
                var source = create(registry, f.level(), 0);
                var destination = create(registry, f.level(), 10);
                registry.link(f.actor(), source.getId(), destination.getId());
                var stale = new PlaneCrossing(source.getFrame(), source.getOrigin(), new Vec3d(0.1, 64.2, 0.2),
                    new Vec3d(-0.4, 0, 0), Vec3d.UNIT_X.negate(), true);
                var moved = entry ? source : destination;
                moved.setPose(new PortalPose(new Vec3d(20.5, 65.5, 0.5), moved.pose().rotation(), 1, 3));
                when(f.level().noCollision(eq(player), any(AABB.class))).thenReturn(true);
                assertFalse(registry.crossSeamless(player, source.getId(), destination, stale));
                verify(f.lease(), never()).ready();
                when(f.runtime().clientViews().deferTravel(player.getUUID(), source.getId())).thenReturn(true);
                if (entry) {
                    player.xo = 21;
                    when(player.position()).thenReturn(new Vec3(20.1, 64.2, 0.2));
                }
                registry.tick();
                verify(f.lease()).ready();
                f.ready().complete(false);
                f.tasks().removeFirst().run();
                verify(f.lease()).close();
                verify(player, never()).teleport(any(TeleportTransition.class));
            }
        }
    }

    @Test
    public void sweepingAPortalAcrossAStationaryPlayerOrTheirVehicleCannotTakeThemAlong() {
        for (boolean riding : List.of(false, true)) {
            Fixture f = fixture();
            var player = traveler(f);
            try (var registry = f.registry()) {
                var source = create(registry, f.level(), 0);
                var destination = create(registry, f.level(), 10);
                registry.link(f.actor(), source.getId(), destination.getId());
                when(f.level().getGameTime()).thenReturn(5L);
                source.placement().preview(new PortalPose(new Vec3d(-2, 65.5, 0.5), source.pose().rotation(), 1, 3), 5);
                Entity root = riding ? f.entity() : player;
                root.xo = 0.1;
                when(root.getDeltaMovement()).thenReturn(Vec3.ZERO);
                if (riding) {
                    when(player.getRootVehicle()).thenReturn(root);
                    when(root.getPassengers()).thenReturn(List.of(player));
                    when(root.getSelfAndPassengers()).thenAnswer(ignored -> Stream.of(root, player));
                }
                registry.tick();
                verify(f.lease(), never()).ready();
                verify(f.runtime().rules(), never()).depart(any(), any(), any());
            }
        }
    }

    @Test
    public void rotatedBounceAndBackFaceMembranePushAlongThePlacedNormal() {
        for (boolean bounce : List.of(true, false)) {
            Fixture f = fixture();
            try (var registry = f.registry()) {
                var source = create(registry, f.level(), 0);
                var destination = create(registry, f.level(), 10);
                registry.link(f.actor(), source.getId(), destination.getId());
                source.setPose(new PortalPose(new Vec3d(0.5, 65.5, 0.5), Quaternion.IDENTITY, 1, 3));
                source.setBounce(bounce);
                source.setMembrane(!bounce);
                f.entity().xo = 0.5;
                f.entity().zo = 0.1;
                when(f.entity().position()).thenReturn(new Vec3(0.5, 64.2, 0.9));
                when(f.entity().getDeltaMovement()).thenReturn(new Vec3(0, 0, 0.4));
                registry.tick();
                verify(f.entity()).setDeltaMovement(argThat(velocity ->
                    Math.abs(velocity.x) < 1e-9 && Math.abs(velocity.y) < 1e-9 && velocity.z < 0));
                verify(f.lease(), never()).ready();
            }
        }
    }

    @Test
    public void aPoweredControlCanTriggerAtItsNewPositionAndQueuedOldSignalsAreIgnored() {
        Fixture f = fixture();
        var nexus = new MinecraftNexus(f.runtime());
        when(f.runtime().nexus()).thenReturn(nexus);
        when(f.runtime().stores()).thenReturn(MinecraftStorePaths.dedicated(directory.getRoot().toPath()));
        when(f.level().hasNeighborSignal(any())).thenReturn(true);
        when(f.runtime().schedule(any(), eq(1L))).thenAnswer(invocation -> {
            f.tasks().add(invocation.getArgument(0));
            return true;
        });
        try (var registry = f.registry(); nexus) {
            nexus.start();
            var source = create(registry, f.level(), 0);
            var io = FrameIo.none().withOffset(-2, 0, 3).withAction(FrameIo.RedstoneAction.CLOSE);
            source.setNexusValue("frameIo", io.toMap());
            registry.save(source);
            var old = MinecraftNexus.control(source, io);
            nexus.blockChanged(f.level(), old);
            assertEquals(1, f.tasks().size());
            source.setPose(new PortalPose(new Vec3d(48.5, 80, 0.5), Quaternion.IDENTITY, 1, 3));
            registry.save(source);
            f.tasks().removeFirst().run();
            assertTrue(source.isOutgoingTraversalsEnabled());
            nexus.blockChanged(f.level(), old);
            assertTrue(f.tasks().isEmpty());
            var current = MinecraftNexus.control(source, io);
            nexus.blockChanged(f.level(), current);
            assertEquals(1, f.tasks().size());
            f.tasks().removeFirst().run();
            assertFalse(source.isOutgoingTraversalsEnabled());
            assertFalse(source.isIncomingTraversalsEnabled());
            nexus.blockChanged(f.level(), current);
            assertTrue(f.tasks().isEmpty());
        }
    }

    @Test
    public void declinedPreparedCrossingOutsideCaptureZoneStillUsesItsOwnReceiver() throws Exception {
        Fixture fixture = fixture();
        ServerPlayer player = traveler(fixture);
        MinecraftClientViewService views = mock(MinecraftClientViewService.class);
        when(fixture.runtime().clientViews()).thenReturn(views);
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            registry.link(fixture.actor(), source.getId(), destination.getId());
            when(views.deferTravel(player.getUUID(), source.getId())).thenReturn(true);
            registry.tick();
            verify(fixture.lease(), never()).ready();
            when(player.position()).thenReturn(new Vec3(-12, 64.2D, 0.2D));
            when(fixture.level().getEntities((Entity) isNull(), any(AABB.class), any(Predicate.class))).thenReturn(List.of());
            when(views.deferTravel(player.getUUID(), source.getId())).thenReturn(false);
            registry.tick();
            verify(fixture.lease()).ready();
        }
    }

    @Test
    public void sameWorldDoorArrivalCannotSweepOrReplayIntoNearbyPortalReceiver() throws Exception {
        Fixture fixture = fixture();
        ServerPlayer player = traveler(fixture);
        MinecraftClientViewService views = mock(MinecraftClientViewService.class);
        when(fixture.runtime().clientViews()).thenReturn(views);
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            registry.link(fixture.actor(), source.getId(), destination.getId());
            when(views.deferTravel(player.getUUID(), source.getId())).thenReturn(true);
            registry.tick();
            when(player.position()).thenReturn(new Vec3(-5, 64.2D, 0.2D));
            fixture.runtime().travelArrived(player);
            when(views.deferTravel(player.getUUID(), source.getId())).thenReturn(false);
            registry.tick();
            verify(fixture.lease(), never()).ready();
            verify(fixture.runtime().doors()).recordTeleport(player);
        }
    }

    @Test
    public void authoritativeSameWorldWarpAcrossAPlaneCannotCreateANewPhysicalCrossing() throws Exception {
        Fixture fixture = fixture();
        ServerPlayer player = traveler(fixture);
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            registry.link(fixture.actor(), source.getId(), destination.getId());
            when(player.position()).thenReturn(new Vec3(2, 64.2D, 0.2D));
            when(fixture.level().getEntities((Entity) isNull(), any(AABB.class), any(Predicate.class))).thenReturn(List.of());
            registry.tick();
            when(player.position()).thenReturn(new Vec3(-2, 64.2D, 0.2D));
            fixture.runtime().travelArrived(player);
            when(fixture.level().getEntities((Entity) isNull(), any(AABB.class), any(Predicate.class))).thenReturn(List.of(player));
            registry.tick();
            verify(fixture.lease(), never()).ready();
        }
    }

    @Test
    public void retargetedDeferredEntranceCannotReplayIntoTheNewReceiver() throws Exception {
        Fixture fixture = fixture();
        ServerPlayer player = traveler(fixture);
        MinecraftClientViewService views = mock(MinecraftClientViewService.class);
        when(fixture.runtime().clientViews()).thenReturn(views);
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            MinecraftPortal replacement = create(registry, fixture.level(), 20);
            registry.link(fixture.actor(), source.getId(), destination.getId());
            when(views.deferTravel(player.getUUID(), source.getId())).thenReturn(true);
            registry.tick();
            registry.link(fixture.actor(), source.getId(), replacement.getId());
            when(player.position()).thenReturn(new Vec3(-12, 64.2D, 0.2D));
            when(fixture.level().getEntities((Entity) isNull(), any(AABB.class), any(Predicate.class))).thenReturn(List.of());
            when(views.deferTravel(player.getUUID(), source.getId())).thenReturn(false);
            registry.tick();
            verify(fixture.lease(), never()).ready();
        }
    }

    @Test
    public void authoritativeDoorArrivalInvalidatesAnAlreadyLoadingPortalDeparture() throws Exception {
        Fixture fixture = fixture();
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            registry.link(fixture.actor(), source.getId(), destination.getId());
            registry.tick();
            fixture.runtime().travelArrived(fixture.entity());
            fixture.ready().complete(true);
            fixture.tasks().removeFirst().run();
            verify(fixture.entity(), never()).teleport(any(TeleportTransition.class));
            verify(fixture.lease()).close();
        }
    }

    private ServerPlayer traveler(Fixture fixture) {
        ServerPlayer player = worldGravity(mock(ServerPlayer.class));
        when(player.getUUID()).thenReturn(UUID.randomUUID());
        when(player.getRootVehicle()).thenReturn(player);
        when(player.level()).thenReturn(fixture.level());
        when(player.position()).thenReturn(new Vec3(0.1D, 64.2D, 0.2D));
        when(player.getDeltaMovement()).thenReturn(new Vec3(-0.4D, 0, 0));
        when(player.getLookAngle()).thenReturn(new Vec3(-1, 0, 0));
        when(player.isAlive()).thenReturn(true);
        when(player.getPassengers()).thenReturn(List.of());
        when(player.getSelfAndPassengers()).thenAnswer(ignored -> Stream.of(player));
        when(player.getInterpolation()).thenReturn(MinecraftTestAccess.idleInterpolation());
        when(player.getBoundingBox()).thenReturn(new AABB(0, 64, 0, 0.5D, 65, 0.5D));
        when(player.getDimensions(any())).thenReturn(EntityDimensions.scalable(0.6F, 1.8F));
        player.xo = 1;
        player.yo = 64.2D;
        player.zo = 0.2D;
        when(fixture.runtime().server().getPlayerList().getPlayers()).thenReturn(List.of(player));
        when(fixture.level().getEntities((Entity) isNull(), any(AABB.class), any(Predicate.class))).thenReturn(List.of(player));
        return player;
    }

    @Test
    public void apiResolverDestinationSurvivesChunkPreparationWithoutStoredLink() throws Exception {
        Fixture fixture = fixture();
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            MinecraftWormholesApi api = mock(MinecraftWormholesApi.class);
            when(fixture.runtime().api()).thenReturn(api);
            when(api.hasResolvers()).thenReturn(true);
            when(api.resolve(source, fixture.entity().getUUID())).thenReturn(new NetworkMember(destination.getId(), "", "", 0, null));
            when(fixture.entity().teleport(any(TeleportTransition.class))).thenReturn(fixture.entity());
            registry.tick();
            fixture.ready().complete(true);
            fixture.tasks().removeFirst().run();
            verify(fixture.entity()).teleport(any(TeleportTransition.class));
            assertEquals(null, source.getDestinationId());
            verify(fixture.lease()).close();
        }
    }

    @Test
    public void bouncingPortalReflectsMotionWithoutLoadingDestination() throws Exception {
        Fixture fixture = fixture();
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            registry.link(fixture.actor(), source.getId(), destination.getId());
            source.setBounce(true);
            registry.tick();
            verify(fixture.entity()).setDeltaMovement(argThat(velocity ->
                Math.abs(velocity.x - 0.4D) < 1e-9D && velocity.y == 0 && velocity.z == 0));
            verify(fixture.lease(), never()).ready();
            verify(fixture.entity(), never()).teleport(any(TeleportTransition.class));
        }
    }

    @Test
    public void membraneRefusesBackFaceBeforeLoadingDestination() throws Exception {
        Fixture fixture = fixture();
        try (MinecraftPortalRegistry registry = fixture.registry()) {
            MinecraftPortal source = create(registry, fixture.level(), 0);
            MinecraftPortal destination = create(registry, fixture.level(), 10);
            registry.link(fixture.actor(), source.getId(), destination.getId());
            source.setMembrane(true);
            fixture.entity().xo = 0.1D;
            when(fixture.entity().position()).thenReturn(new Vec3(1, 64.2D, 0.2D));
            when(fixture.entity().getDeltaMovement()).thenReturn(new Vec3(0.4D, 0, 0));
            registry.tick();
            verify(fixture.lease(), never()).ready();
            verify(fixture.entity(), never()).teleport(any(TeleportTransition.class));
        }
    }

    @Test
    public void atomicWriterReplacesDocumentAndLeavesNoTemporaryFile() throws Exception {
        Path file = directory.getRoot().toPath().resolve("bucket/portal.json");
        MinecraftPortalRegistry.write(file, "first");
        MinecraftPortalRegistry.write(file, "second");
        assertEquals("second", Files.readString(file));
        try (Stream<Path> files = Files.list(file.getParent())) {
            assertEquals(List.of(file), files.toList());
        }
    }

    private MinecraftPortal create(MinecraftPortalRegistry registry, ServerLevel level, int x) {
        return registry.create(UUID.randomUUID(), level, List.of(new BlockPos(x, 64, 0), new BlockPos(x, 66, 0)),
            PortalType.PORTAL, new Vec3(1, 0, 0));
    }

    private MinecraftPortalRegistry.Options options() {
        return new MinecraftPortalRegistry.Options(directory.getRoot().toPath(), new MinecraftPortalRegistry.Access() {
            @Override
            public boolean administrator(ServerPlayer player) {
                return true;
            }

            @Override
            public boolean permission(ServerPlayer player, String node) {
                return false;
            }

            @Override
            public boolean nameAlias() {
                return true;
            }
        });
    }

    @SuppressWarnings("unchecked")
    private Fixture fixture() {
        WormholesModRuntime runtime = mock(WormholesModRuntime.class);
        when(runtime.nexus()).thenReturn(mock(MinecraftNexus.class));
        when(runtime.menus()).thenReturn(mock(MenuService.class));
        when(runtime.doors()).thenReturn(mock(MinecraftDoorService.class));
        doCallRealMethod().when(runtime).travelArrived(any(Entity.class));
        MinecraftNetworkService network = mock(MinecraftNetworkService.class);
        when(runtime.network()).thenReturn(network);
        when(runtime.rtp()).thenReturn(mock(MinecraftRtpRuntime.class));
        when(runtime.clientViews()).thenReturn(mock(MinecraftClientViewService.class));
        when(network.handoffs()).thenReturn(mock(MinecraftPlayerHandoffs.class));
        when(network.entityTransfers()).thenReturn(mock(MinecraftEntityTransfers.class));
        MinecraftRules rules = mock(MinecraftRules.class);
        when(runtime.rules()).thenReturn(rules);
        when(rules.document(any())).thenReturn(RuleDocument.EMPTY);
        when(rules.screeningAllowed(any(), any())).thenReturn(true);
        when(rules.depart(any(), any(), any())).thenReturn(true);
        when(rules.arrivalAllowed(any(), any(), anyBoolean())).thenReturn(true);
        when(rules.reserve(any(), any())).thenReturn(true);
        MinecraftServer server = mock(MinecraftServer.class);
        ServerLevel level = mock(ServerLevel.class);
        ServerPlayer actor = worldGravity(mock(ServerPlayer.class));
        Entity entity = worldGravity(mock(Entity.class));
        PlayerList players = mock(PlayerList.class);
        WormholesModConfiguration configuration = mock(WormholesModConfiguration.class);
        ChunkLeaseRegistry<ServerLevel> leases = mock(ChunkLeaseRegistry.class);
        ChunkLease lease = mock(ChunkLease.class);
        CompletableFuture<Boolean> ready = new CompletableFuture<>();
        List<Runnable> tasks = new ArrayList<>();
        when(runtime.server()).thenReturn(server);
        when(runtime.configuration()).thenReturn(configuration);
        when(configuration.settings()).thenReturn(MinecraftTestSettings.defaults());
        when(server.getAllLevels()).thenReturn(List.of(level));
        when(server.getLevel(Level.OVERWORLD)).thenReturn(level);
        when(server.getPlayerList()).thenReturn(players);
        when(players.getPlayers()).thenReturn(List.of());
        when(level.dimension()).thenReturn(Level.OVERWORLD);
        when(level.getMinY()).thenReturn(-64);
        when(level.getMaxY()).thenReturn(320);
        when(level.getEntities((Entity) isNull(), any(AABB.class), any(Predicate.class))).thenReturn(List.of(entity));
        when(actor.getUUID()).thenReturn(UUID.randomUUID());
        when(entity.getUUID()).thenReturn(UUID.randomUUID());
        when(entity.getRootVehicle()).thenReturn(entity);
        when(entity.level()).thenReturn(level);
        when(entity.position()).thenReturn(new Vec3(0.1, 64.2, 0.2));
        when(entity.getDeltaMovement()).thenReturn(new Vec3(-0.4, 0, 0));
        when(entity.getLookAngle()).thenReturn(new Vec3(-1, 0, 0));
        when(entity.isAlive()).thenReturn(true);
        when(entity.getPassengers()).thenReturn(List.of());
        when(entity.getSelfAndPassengers()).thenAnswer(ignored -> Stream.of(entity));
        when(entity.getInterpolation()).thenReturn(MinecraftTestAccess.idleInterpolation());
        when(entity.getBoundingBox()).thenReturn(new AABB(0, 64, 0, 0.5, 65, 0.5));
        when(entity.getDimensions(any())).thenReturn(EntityDimensions.scalable(0.6F, 1.8F));
        entity.xo = 1;
        entity.yo = 64.2;
        entity.zo = 0.2;
        when(runtime.leases()).thenReturn(leases);
        when(leases.retain(any(), any(), anyInt(), anyInt())).thenReturn(lease);
        when(lease.ready()).thenReturn(ready);
        doAnswer(invocation -> {
            tasks.add(invocation.getArgument(0));
            return null;
        }).when(server).execute(any(Runnable.class));
        MinecraftPortalRegistry registry = new MinecraftPortalRegistry(runtime, options());
        when(runtime.portals()).thenReturn(registry);
        return new Fixture(runtime, registry, level, actor, entity, lease, ready, tasks);
    }

    private record Fixture(WormholesModRuntime runtime, MinecraftPortalRegistry registry, ServerLevel level,
                           ServerPlayer actor, Entity entity, ChunkLease lease, CompletableFuture<Boolean> ready,
                           List<Runnable> tasks) {
    }
}
