package art.arcane.wormholes.chunk.arrival;

import art.arcane.optics.math.CellKeys;
import art.arcane.optics.plate.ChunkLease;
import art.arcane.optics.plate.ChunkLeaseRegistry;
import art.arcane.optics.view.WorldChangeTracker;
import art.arcane.volmlib.nativelib.NativeAdapters;
import art.arcane.volmlib.nativelib.chunk.ChunkPacketAccess;
import art.arcane.volmlib.nativelib.chunk.ChunkPacketSnapshot;
import art.arcane.volmlib.nativelib.chunk.ChunkPosition;
import art.arcane.volmlib.nativelib.chunk.ChunkWorldContext;
import art.arcane.volmlib.util.scheduling.FoliaScheduler;
import art.arcane.wormholes.Wormholes;
import art.arcane.wormholes.chunk.BukkitChunkLeaseProvider;
import art.arcane.wormholes.chunk.presend.ChunkPreSendSettings;
import art.arcane.wormholes.chunk.presend.ChunkPreSendOptions;
import art.arcane.wormholes.network.client.ArrivalMessage;
import art.arcane.wormholes.render.clientview.BukkitClientView;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

final class BukkitArrivalPreparationTest {
    @Test
    void completeTerrainRequiresRenderReadinessBeforeCommitAndReleasesEveryLease() {
        try (Fixture fixture = new Fixture()) {
            fixture.prepareAll();
            ArrivalMessage.Prepare prepare = fixture.preparation();
            assertEquals(25, fixture.sent.stream().filter(ArrivalMessage.Chunk.class::isInstance).count());
            BukkitArrivalPreparation.receive(fixture.player, new ArrivalMessage.Ready(prepare.token(), prepare.revision(), ArrivalMessage.Readiness.RENDER));
            BukkitArrivalPreparation.Attempt attempt = BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target);
            attempt.beforeTeleport();
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Commit);
            attempt.complete();
            for (ChunkLease lease : fixture.leases) {
                verify(lease).close();
            }
        }
    }

    @Test
    void dataReadinessCannotCommitAndDirtyTerrainCannotBeAdopted() {
        for (boolean dirty : new boolean[]{false, true}) {
            try (Fixture fixture = new Fixture()) {
                fixture.prepareAll();
                ArrivalMessage.Prepare prepare = fixture.preparation();
                BukkitArrivalPreparation.receive(fixture.player, new ArrivalMessage.Ready(prepare.token(), prepare.revision(),
                    dirty ? ArrivalMessage.Readiness.RENDER : ArrivalMessage.Readiness.DATA));
                if (dirty) {
                    Wormholes.projectionChangeTracker.markChanged(fixture.world.getUID(), fixture.target.getBlockX(), fixture.target.getBlockZ());
                }
                BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target).beforeTeleport();
                assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Cancel);
                assertFalse(fixture.sent.stream().anyMatch(ArrivalMessage.Commit.class::isInstance));
            }
        }
    }

    @Test
    void retirementOfOldPreparationDoesNotRemoveItsReplacement() {
        try (Fixture fixture = new Fixture()) {
            fixture.prepareAll();
            UUID first = fixture.preparation().token();
            Runnable oldRetired = fixture.retired.getFirst();
            fixture.target.add(64, 0, 0);
            fixture.prepareAll();
            ArrivalMessage.Prepare replacement = fixture.preparation();
            assertFalse(first.equals(replacement.token()));
            oldRetired.run();
            BukkitArrivalPreparation.receive(fixture.player, new ArrivalMessage.Ready(replacement.token(), replacement.revision(), ArrivalMessage.Readiness.RENDER));
            BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target).beforeTeleport();
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Commit commit && commit.token().equals(replacement.token()));
        }
    }

    @Test
    void oldTeleportCompletionAndCancellationPreserveAReplacement() {
        for (boolean completed : new boolean[]{false, true}) {
            try (Fixture fixture = new Fixture()) {
                fixture.prepareAll();
                fixture.ready();
                BukkitArrivalPreparation.Attempt old = BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target);
                BukkitArrivalPreparation.disconnected(fixture.player.getUniqueId());
                fixture.target.add(64, 0, 0);
                fixture.prepareAll();
                ArrivalMessage.Prepare replacement = fixture.preparation();
                if (completed) {
                    old.complete();
                } else {
                    old.cancel();
                }
                BukkitArrivalPreparation.receive(fixture.player, new ArrivalMessage.Ready(replacement.token(),
                    replacement.revision(), ArrivalMessage.Readiness.RENDER));
                BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target).beforeTeleport();
                assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Commit commit
                    && commit.token().equals(replacement.token()));
            }
        }
    }

    @Test
    void rejectedCancellationSchedulingStillReleasesTheAttempt() {
        try (Fixture fixture = new Fixture()) {
            fixture.prepareAll();
            fixture.ready();
            BukkitArrivalPreparation.Attempt attempt = BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target);
            fixture.scheduler.when(() -> FoliaScheduler.isOwnedByCurrentRegion(fixture.player)).thenReturn(false);
            fixture.scheduler.when(() -> FoliaScheduler.runEntity(eq(fixture.plugin), eq(fixture.player),
                any(Runnable.class), anyLong(), any(Runnable.class))).thenReturn(false);
            attempt.cancel();
            for (ChunkLease lease : fixture.leases) {
                verify(lease).close();
            }
        }
    }

    @Test
    void readyTerrainCommitsWithoutSchedulingOrRecapturing() {
        try (Fixture fixture = new Fixture()) {
            fixture.prepareAll();
            fixture.ready();
            int retained = fixture.leases.size();
            BukkitArrivalPreparation.Attempt attempt = BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target);
            assertTrue(BukkitArrivalPreparation.claimed(fixture.player));
            assertEquals(retained, fixture.leases.size());
            assertTrue(fixture.players.isEmpty());
            attempt.beforeTeleport();
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Commit);
            attempt.complete();
            assertFalse(BukkitArrivalPreparation.claimed(fixture.player));
        }
    }

    @Test
    void nearbyApproachCannotReplaceTheDestinationClaimedForTeleport() {
        try (Fixture fixture = new Fixture()) {
            fixture.prepareAll();
            fixture.ready();
            ArrivalMessage.Prepare prepare = fixture.preparation();
            BukkitArrivalPreparation.Attempt attempt = BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target);
            assertTrue(BukkitArrivalPreparation.claimed(fixture.player));
            BukkitArrivalPreparation.prepare(fixture.player, fixture.target.clone().add(64, 0, 0));
            fixture.runRegions();
            assertEquals(prepare.token(), fixture.preparation().token());
            attempt.beforeTeleport();
            attempt.complete();
            assertFalse(BukkitArrivalPreparation.claimed(fixture.player));
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Commit commit && commit.token().equals(prepare.token()));
        }
    }

    @Test
    void incompleteTerrainFallsBackImmediatelyWithoutNewCaptureOrClientWait() {
        try (Fixture fixture = new Fixture()) {
            BukkitArrivalPreparation.prepare(fixture.player, fixture.target);
            assertEquals(1, fixture.leases.size());
            BukkitArrivalPreparation.Attempt attempt = BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target);
            attempt.beforeTeleport();
            attempt.complete();
            assertFalse(BukkitArrivalPreparation.claimed(fixture.player));
            assertTrue(fixture.players.isEmpty());
            fixture.runRegions();
            assertEquals(1, fixture.leases.size());
            verify(fixture.leases.getFirst()).close();
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Cancel);
            assertFalse(fixture.sent.stream().anyMatch(ArrivalMessage.Prepare.class::isInstance));
            assertFalse(fixture.sent.stream().anyMatch(ArrivalMessage.Commit.class::isInstance));
        }
    }

    @Test
    void missingPreparationFallsBackWithoutStartingCapture() {
        try (Fixture fixture = new Fixture()) {
            BukkitArrivalPreparation.Attempt attempt = BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target);
            attempt.beforeTeleport();
            attempt.complete();
            assertTrue(fixture.leases.isEmpty());
            assertTrue(fixture.players.isEmpty());
            assertTrue(fixture.sent.isEmpty());
        }
    }

    @Test
    void dataOnlyPreparationAndLateReadinessCannotDelayOrCommitTeleport() {
        try (Fixture fixture = new Fixture()) {
            fixture.prepareAll();
            ArrivalMessage.Prepare prepare = fixture.preparation();
            BukkitArrivalPreparation.receive(fixture.player, new ArrivalMessage.Ready(prepare.token(), 1, ArrivalMessage.Readiness.DATA));
            BukkitArrivalPreparation.Attempt attempt = BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target);
            BukkitArrivalPreparation.receive(fixture.player, new ArrivalMessage.Ready(prepare.token(), 1, ArrivalMessage.Readiness.RENDER));
            attempt.beforeTeleport();
            attempt.complete();
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Cancel);
            assertFalse(fixture.sent.stream().anyMatch(ArrivalMessage.Commit.class::isInstance));
            assertTrue(fixture.players.isEmpty());
        }
    }

    @Test
    void staleMismatchedOrUnavailablePreparationCannotBeClaimed() {
        for (int reason = 0; reason < 5; reason++) {
            try (Fixture fixture = new Fixture()) {
                fixture.prepareAll();
                fixture.ready();
                if (reason == 0) {
                    when(fixture.player.isOnline()).thenReturn(false);
                } else if (reason == 1) {
                    when(fixture.views.arrivalReceiver(fixture.player)).thenReturn(false);
                } else if (reason == 2) {
                    fixture.target.add(64, 0, 0);
                } else if (reason == 3) {
                    Wormholes.projectionChangeTracker.markChanged(fixture.worldId, fixture.target.getBlockX(), fixture.target.getBlockZ());
                } else {
                    ChunkPreSendSettings.apply(false, 3, 32, 2000);
                }
                BukkitArrivalPreparation.Attempt attempt = BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target);
                attempt.beforeTeleport();
                attempt.complete();
                assertFalse(BukkitArrivalPreparation.claimed(fixture.player));
                assertFalse(fixture.sent.stream().anyMatch(ArrivalMessage.Commit.class::isInstance));
                assertTrue(fixture.players.isEmpty());
                for (ChunkLease lease : fixture.leases) {
                    verify(lease).close();
                }
            }
        }
    }

    @Test
    void terrainChangedAfterClaimCannotBeCommitted() {
        try (Fixture fixture = new Fixture()) {
            fixture.prepareAll();
            fixture.ready();
            BukkitArrivalPreparation.Attempt attempt = BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target);
            Wormholes.projectionChangeTracker.markChanged(fixture.worldId, fixture.target.getBlockX(), fixture.target.getBlockZ());
            attempt.beforeTeleport();
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Cancel);
            assertFalse(fixture.sent.stream().anyMatch(ArrivalMessage.Commit.class::isInstance));
        }
    }

    @Test
    void stagedTransitionWaitsForRenderAcknowledgement() {
        try (Fixture fixture = new Fixture()) {
            fixture.prepareAll();
            AtomicInteger continued = new AtomicInteger();
            AtomicInteger retired = new AtomicInteger();
            BukkitArrivalPreparation.prepareForTeleport(fixture.player, fixture.target,
                attempt -> { attempt.beforeTeleport(); continued.incrementAndGet(); }, retired::incrementAndGet);
            assertEquals(0, continued.get());
            fixture.ready();
            fixture.players.removeFirst().run();
            assertEquals(1, continued.get());
            assertEquals(0, retired.get());
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Commit);
        }
    }

    @Test
    void stagedTransitionTimeoutFallsBackWithoutCommittingUnreadyTerrain() {
        try (Fixture fixture = new Fixture()) {
            fixture.prepareAll();
            AtomicInteger continued = new AtomicInteger();
            AtomicInteger retired = new AtomicInteger();
            BukkitArrivalPreparation.prepareForTeleport(fixture.player, fixture.target,
                attempt -> { attempt.beforeTeleport(); continued.incrementAndGet(); }, retired::incrementAndGet);
            for (int tick = 0; tick < 10; tick++) {
                fixture.players.removeFirst().run();
            }
            assertEquals(1, continued.get());
            assertEquals(0, retired.get());
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Cancel);
            assertFalse(fixture.sent.stream().anyMatch(ArrivalMessage.Commit.class::isInstance));
            assertTrue(fixture.players.isEmpty());
        }
    }

    @Test
    void stagedTransitionRetiresAfterDisconnectWorldChangeOrReplacement() {
        for (int reason = 0; reason < 3; reason++) {
            try (Fixture fixture = new Fixture()) {
                fixture.prepareAll();
                AtomicInteger continued = new AtomicInteger();
                AtomicInteger retired = new AtomicInteger();
                BukkitArrivalPreparation.prepareForTeleport(fixture.player, fixture.target,
                    attempt -> continued.incrementAndGet(), retired::incrementAndGet);
                if (reason == 0) {
                    when(fixture.player.isOnline()).thenReturn(false);
                } else if (reason == 1) {
                    when(fixture.player.getWorld()).thenReturn(mock(World.class));
                } else {
                    fixture.target.add(64, 0, 0);
                    BukkitArrivalPreparation.prepareForTeleport(fixture.player, fixture.target, ignored -> { }, () -> { });
                }
                fixture.players.removeFirst().run();
                assertEquals(0, continued.get());
                assertEquals(1, retired.get());
            }
        }
    }

    @Test
    void shutdownDuringStageConstructionCannotPublishOrRetainPreparation() {
        try (Fixture fixture = new Fixture()) {
            when(fixture.world.getUID()).thenAnswer(call -> {
                BukkitArrivalPreparation.shutdown();
                return fixture.worldId;
            });
            BukkitArrivalPreparation.prepare(fixture.player, fixture.target);
            assertTrue(fixture.retired.isEmpty());
            assertTrue(fixture.leases.isEmpty());
            assertTrue(fixture.sent.isEmpty());
        }
    }

    @Test
    void disablingChunkPreparationCancelsAnExistingStageAndSkipsNewStages() {
        try (Fixture fixture = new Fixture()) {
            fixture.prepareAll();
            fixture.ready();
            BukkitArrivalPreparation.Attempt attempt = BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target);
            ChunkPreSendSettings.apply(false, 3, 32, 2000);
            attempt.beforeTeleport();
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Cancel);
            int retained = fixture.leases.size();
            BukkitArrivalPreparation.prepare(fixture.player, fixture.target);
            assertEquals(retained, fixture.leases.size());
        }
    }

    @Test
    void unsupportedSnapshotCancelsWithoutPublishingPartialTerrain() {
        try (Fixture fixture = new Fixture()) {
            when(fixture.packets.snapshot(eq(fixture.world), any())).thenReturn(Optional.empty());
            BukkitArrivalPreparation.prepare(fixture.player, fixture.target);
            fixture.runRegions();
            assertFalse(fixture.sent.stream().anyMatch(ArrivalMessage.Prepare.class::isInstance));
            verify(fixture.leases.getFirst()).close();
        }
    }

    @Test
    void aCrowdSharesOneCaptureAndKeepsIndependentTokensAndPoses() {
        try (Fixture fixture = new Fixture()) {
            List<Player> crowd = new ArrayList<>();
            List<Location> targets = new ArrayList<>();
            for (int i = 0; i < 128; i++) {
                Player player = fixture.viewer();
                Location target = fixture.target.clone().add(i % 8, i % 12, i % 7);
                target.setYaw(i);
                crowd.add(player);
                targets.add(target);
                BukkitArrivalPreparation.prepare(player, target);
            }
            assertEquals(1, fixture.leases.size());
            fixture.runRegions();
            assertEquals(25, fixture.leases.size());
            verify(fixture.packets, times(25)).snapshot(eq(fixture.world), any());
            verify(fixture.packets).context(fixture.world);
            verify(fixture.packets).registryFingerprint(fixture.world);
            var tokens = new HashSet<UUID>();
            for (int i = 0; i < crowd.size(); i++) {
                Player player = crowd.get(i);
                List<ArrivalMessage> messages = fixture.messages.get(player);
                assertEquals(26, messages.size());
                var prepare = (ArrivalMessage.Prepare) messages.getFirst();
                assertTrue(tokens.add(prepare.token()));
                assertEquals(targets.get(i).getY(), prepare.arrival().y());
                assertEquals(targets.get(i).getYaw(), prepare.arrival().yaw());
                var coordinates = new HashSet<ChunkPosition>();
                for (ArrivalMessage packet : messages.subList(1, messages.size())) {
                    var chunk = (ArrivalMessage.Chunk) packet;
                    assertEquals(prepare.token(), chunk.token());
                    assertTrue(coordinates.add(new ChunkPosition(chunk.x(), chunk.z())));
                }
                if (i == 0) {
                    // A renderer acknowledgement belongs only to its sender.
                    BukkitArrivalPreparation.receive(crowd.get(1), new ArrivalMessage.Ready(prepare.token(), 1, ArrivalMessage.Readiness.RENDER));
                }
                if (i != 1) {
                    BukkitArrivalPreparation.receive(player, new ArrivalMessage.Ready(prepare.token(), 1, ArrivalMessage.Readiness.RENDER));
                }
                var attempt = BukkitArrivalPreparation.claimForTeleport(player, targets.get(i));
                attempt.beforeTeleport();
                assertEquals(i == 1 ? ArrivalMessage.Cancel.class : ArrivalMessage.Commit.class, messages.getLast().getClass());
                attempt.complete();
                if (i == 126) {
                    for (ChunkLease lease : fixture.leases) verify(lease, never()).close();
                }
            }
            for (ChunkLease lease : fixture.leases) verify(lease).close();
        }
    }

    @Test
    void aDepartingReaderAndAFailedSendDoNotAbortOtherReaders() {
        try (Fixture fixture = new Fixture()) {
            Player leaving = fixture.viewer();
            Player failed = fixture.viewer();
            doReturn(false).when(fixture.views).sendArrival(eq(failed), any(ArrivalMessage.Chunk.class));
            BukkitArrivalPreparation.prepare(leaving, fixture.target);
            BukkitArrivalPreparation.prepare(failed, fixture.target);
            BukkitArrivalPreparation.prepare(fixture.player, fixture.target);
            BukkitArrivalPreparation.disconnected(leaving.getUniqueId());
            fixture.runRegions();
            assertTrue(fixture.messages.get(leaving).isEmpty());
            assertTrue(fixture.messages.get(failed).getLast() instanceof ArrivalMessage.Cancel);
            assertEquals(26, fixture.sent.size());
            assertEquals(25, fixture.leases.size());
            for (ChunkLease lease : fixture.leases) verify(lease, never()).close();
            fixture.ready();
            var attempt = BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target);
            attempt.beforeTeleport();
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Commit);
            attempt.complete();
            for (ChunkLease lease : fixture.leases) verify(lease).close();
        }
    }

    @Test
    void lateJoinReusesAnUnchangedSnapshotAndInvalidatesItOnChangesOrUnload() {
        for (int change = 0; change < 4; change++) {
            try (Fixture fixture = new Fixture()) {
                fixture.prepareAll();
                fixture.ready();
                Wormholes.projectionChangeTracker.markChanged(fixture.worldId, -600, 2048);
                Player same = fixture.viewer();
                BukkitArrivalPreparation.prepare(same, fixture.target);
                fixture.runRegions();
                assertEquals(26, fixture.messages.get(same).size());
                assertEquals(25, fixture.leases.size());
                switch (change) {
                    case 0 -> Wormholes.projectionChangeTracker.markChanged(fixture.worldId, 1024, 80, 1024);
                    case 1 -> Wormholes.projectionChangeTracker.markSectionChanged(fixture.worldId, 66, 19, 62);
                    case 2 -> Wormholes.projectionChangeTracker.clearWorld(fixture.worldId);
                    case 3 -> Wormholes.projectionChangeTracker = new WorldChangeTracker();
                }
                Player after = fixture.viewer();
                BukkitArrivalPreparation.prepare(after, fixture.target);
                fixture.runRegions();
                assertEquals(50, fixture.leases.size());
                assertEquals(26, fixture.messages.get(after).size());
                BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target).beforeTeleport();
                assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Cancel);
                BukkitArrivalPreparation.disconnected(same.getUniqueId());
                for (ChunkLease lease : fixture.leases.subList(0, 25)) verify(lease).close();
                for (ChunkLease lease : fixture.leases.subList(25, 50)) verify(lease, never()).close();
                BukkitArrivalPreparation.shutdown();
                for (ChunkLease lease : fixture.leases) verify(lease).close();
            }
        }
    }

    @Test
    void aCrowdCanFinishLargeFragmentedSnapshotsBeforeExpiryWithIndependentProgress() {
        try (Fixture fixture = new Fixture()) {
            int bytes = 2 * ArrivalMessage.FRAGMENT_BYTES + 17;
            fixture.chunkSize(bytes);
            Map<Player, Integer> received = new IdentityHashMap<>();
            Map<Player, Integer> perTick = new IdentityHashMap<>();
            var fragments = new ArrivalMessage.Chunk.Fragment[25 * 3];
            doAnswer(call -> {
                Player viewer = call.getArgument(0);
                ArrivalMessage.Chunk chunk = call.getArgument(1);
                int index = received.merge(viewer, 1, Integer::sum) - 1;
                if (fragments[index] == null) fragments[index] = chunk.fragment();
                assertSame(fragments[index], chunk.fragment());
                assertEquals(index % 3, chunk.fragmentIndex());
                assertEquals(3, chunk.fragmentCount());
                assertEquals(bytes, chunk.totalBytes());
                byte[] data = chunk.payload();
                assertEquals(chunk.fragmentIndex(), data[0]);
                assertEquals(chunk.fragmentIndex(), data[data.length - 1]);
                perTick.merge(viewer, data.length, Integer::sum);
                return true;
            }).when(fixture.views).sendArrival(any(Player.class), any(ArrivalMessage.Chunk.class));
            for (int i = 0; i < 128; i++) {
                BukkitArrivalPreparation.prepare(fixture.viewer(), fixture.target);
            }
            fixture.runRegions();
            int ticks = 1;
            while (!fixture.players.isEmpty() && ticks < 100) {
                assertTrue(perTick.values().stream().allMatch(value -> value <= 192 * 1024));
                assertTrue(perTick.values().stream().mapToInt(Integer::intValue).sum() <= 8 * 1024 * 1024);
                perTick.clear();
                clearInvocations(fixture.views);
                fixture.advanceTick();
                ticks++;
            }
            assertTrue(ticks < 100, "128 deliveries did not finish before the snapshot expired");
            assertEquals(25, fixture.leases.size());
            assertEquals(128, received.size());
            for (var entry : received.entrySet()) {
                assertEquals(75, entry.getValue());
                Player player = entry.getKey();
                var prepare = (ArrivalMessage.Prepare) fixture.messages.get(player).getFirst();
                BukkitArrivalPreparation.receive(player, new ArrivalMessage.Ready(prepare.token(), 1, ArrivalMessage.Readiness.RENDER));
                var attempt = BukkitArrivalPreparation.claimForTeleport(player, fixture.target);
                attempt.beforeTeleport();
                assertTrue(fixture.messages.get(player).getLast() instanceof ArrivalMessage.Commit);
                attempt.complete();
            }
            for (ChunkLease lease : fixture.leases) verify(lease).close();
        }
    }

    @Test
    void aFragmentResumeAfterAnEditOrTransformerActivationCannotLeakStaleTerrain() {
        for (boolean edit : new boolean[]{false, true}) {
            try (Fixture fixture = new Fixture()) {
                fixture.chunkSize(9 * ArrivalMessage.FRAGMENT_BYTES);
                BukkitArrivalPreparation.prepare(fixture.player, fixture.target);
                fixture.runRegions();
                assertEquals(8, fixture.sent.stream().filter(ArrivalMessage.Chunk.class::isInstance).count());
                if (edit) {
                    Wormholes.projectionChangeTracker.markChanged(fixture.worldId, 1024, 80, 1024);
                } else {
                    Plugin transformer = mock(Plugin.class);
                    when(transformer.isEnabled()).thenReturn(true);
                    when(transformer.getName()).thenReturn("ProtocolLib");
                    when(fixture.manager.getPlugins()).thenReturn(new Plugin[]{fixture.plugin, transformer});
                }
                fixture.advanceTick();
                assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Cancel);
                assertEquals(8, fixture.sent.stream().filter(ArrivalMessage.Chunk.class::isInstance).count());
                assertTrue(fixture.players.isEmpty());
                verify(fixture.leases.getFirst()).close();
            }
        }
    }

    @Test
    void capacityCountsDistinctSnapshotsAndRecoversAfterTheLastReaderLeaves() {
        try (Fixture fixture = new Fixture()) {
            List<Player> owners = new ArrayList<>();
            for (int index = 0; index < 32; index++) {
                Player reader = fixture.viewer();
                owners.add(reader);
                BukkitArrivalPreparation.prepare(reader, fixture.target.clone().add(16 * index, 0, 0));
            }
            assertEquals(32, fixture.leases.size());
            Player shared = fixture.viewer();
            BukkitArrivalPreparation.prepare(shared, fixture.target);
            Location extra = fixture.target.clone().add(16 * 32, 0, 0);
            BukkitArrivalPreparation.prepare(fixture.player, extra);
            BukkitArrivalPreparation.disconnected(owners.getFirst().getUniqueId());
            BukkitArrivalPreparation.prepare(fixture.player, extra);
            assertEquals(32, fixture.leases.size());
            verify(fixture.leases.getFirst(), never()).close();
            BukkitArrivalPreparation.disconnected(shared.getUniqueId());
            verify(fixture.leases.getFirst()).close();
            BukkitArrivalPreparation.prepare(fixture.player, extra);
            assertEquals(33, fixture.leases.size());
            BukkitArrivalPreparation.shutdown();
            fixture.runRegions();
            assertTrue(fixture.sent.isEmpty());
            for (ChunkLease lease : fixture.leases) verify(lease).close();
        }
    }

    @Test
    void invalidPosesAndNeighborhoodsOutsideTheWireBoundsCannotStartOrClaimSnapshots() {
        try (Fixture fixture = new Fixture()) {
            var invalid = List.of(fixture.target.clone().add(Double.NaN, 0, 0),
                new Location(fixture.world, 0, Double.POSITIVE_INFINITY, 0),
                new Location(fixture.world, 29_999_999, 0, -29_999_999),
                new Location(fixture.world, 1024.5, 80, 1024.5, Float.NaN, 0));
            for (Location target : invalid) BukkitArrivalPreparation.prepare(fixture.player, target);
            assertTrue(fixture.leases.isEmpty());
            BukkitArrivalPreparation.prepare(fixture.player, fixture.target);
            fixture.runRegions();
            fixture.ready();
            BukkitArrivalPreparation.claimForTeleport(fixture.player, invalid.getLast()).beforeTeleport();
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Cancel);
        }
    }

    @Test
    void cancellationDuringLeaseAcquisitionAndARejectedSchedulerCannotStrandReaders() {
        try (Fixture fixture = new Fixture()) {
            var lease = mock(ChunkLease.class);
            when(fixture.registry.retain(eq(fixture.world), eq(fixture.worldId), anyInt(), anyInt())).thenAnswer(call -> {
                BukkitArrivalPreparation.shutdown();
                return lease;
            });
            BukkitArrivalPreparation.prepare(fixture.player, fixture.target);
            verify(lease).close();
            assertTrue(fixture.sent.isEmpty());
        }
        try (Fixture fixture = new Fixture()) {
            fixture.scheduler.when(() -> FoliaScheduler.runRegion(eq(fixture.plugin), eq(fixture.world),
                anyInt(), anyInt(), any(Runnable.class), anyLong())).thenReturn(false);
            BukkitArrivalPreparation.prepare(fixture.player, fixture.target);
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Cancel);
            verify(fixture.leases.getFirst()).close();
        }
    }

    @Test
    void slowSendersYieldAtTheConfiguredBudgetAndResumeAtTheNextFragment() {
        try (Fixture fixture = new Fixture()) {
            fixture.chunkSize(3 * ArrivalMessage.FRAGMENT_BYTES);
            var fragments = new ArrayList<Integer>();
            doAnswer(call -> {
                ArrivalMessage.Chunk chunk = call.getArgument(1);
                fragments.add(chunk.fragmentIndex());
                fixture.nanos.addAndGet(1_000_000L);
                return true;
            }).when(fixture.views).sendArrival(eq(fixture.player), any(ArrivalMessage.Chunk.class));
            BukkitArrivalPreparation.prepare(fixture.player, fixture.target);
            fixture.runRegions();
            assertEquals(List.of(0, 1), fragments);
            fixture.advanceTick();
            assertEquals(List.of(0, 1, 2, 0), fragments);
            BukkitArrivalPreparation.disconnected(fixture.player.getUniqueId());
            fixture.advanceTick();
            assertTrue(fixture.players.isEmpty());
            for (ChunkLease lease : fixture.leases) verify(lease).close();
        }
    }

    @Test
    void malformedSnapshotMetadataAndMismatchedCoordinatesAbortEveryReaderBeforePublication() {
        for (boolean metadata : new boolean[]{true, false}) {
            try (Fixture fixture = new Fixture()) {
                if (metadata) {
                    when(fixture.packets.registryFingerprint(fixture.world)).thenReturn(Optional.of("unexpected"));
                } else {
                    doReturn(Optional.of(new ChunkPacketSnapshot(new ChunkPosition(0, 1), new byte[]{1})))
                        .when(fixture.packets).snapshot(eq(fixture.world), any());
                }
                Player other = fixture.viewer();
                BukkitArrivalPreparation.prepare(fixture.player, fixture.target);
                BukkitArrivalPreparation.prepare(other, fixture.target);
                fixture.runRegions();
                for (Player viewer : List.of(fixture.player, other)) {
                    assertEquals(1, fixture.messages.get(viewer).size());
                    assertTrue(fixture.messages.get(viewer).getFirst() instanceof ArrivalMessage.Cancel);
                }
                verify(fixture.leases.getFirst()).close();
            }
        }
    }

    @Test
    void anExpiredReaderReleasesOnlyItsShareAndLateLeaseCompletionCannotResurrectIt() {
        try (Fixture fixture = new Fixture()) {
            CompletableFuture<Boolean> pending = new CompletableFuture<>();
            ChunkLease lease = mock(ChunkLease.class);
            when(lease.ready()).thenReturn(pending);
            doReturn(lease).when(fixture.registry).retain(eq(fixture.world), eq(fixture.worldId), anyInt(), anyInt());
            Player other = fixture.viewer();
            BukkitArrivalPreparation.prepare(fixture.player, fixture.target);
            BukkitArrivalPreparation.prepare(other, fixture.target);
            fixture.expirations.removeFirst().run();
            verify(lease, never()).close();
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Cancel);
            assertTrue(fixture.messages.get(other).isEmpty());
            fixture.expirations.removeFirst().run();
            pending.complete(true);
            verify(lease).close();
            verify(fixture.packets, never()).snapshot(any(), any());
            assertTrue(fixture.regions.isEmpty());
        }
    }

    @Test
    void aPreviousLoginCannotClaimOrCancelItsReplacementsSnapshot() {
        try (Fixture fixture = new Fixture()) {
            Player old = fixture.viewer();
            UUID id = fixture.player.getUniqueId();
            when(old.getUniqueId()).thenReturn(id);
            BukkitArrivalPreparation.prepare(old, fixture.target);
            when(old.isOnline()).thenReturn(false);
            fixture.prepareAll();
            fixture.ready();
            BukkitArrivalPreparation.disconnected(old);
            BukkitArrivalPreparation.prepare(old, fixture.target);
            BukkitArrivalPreparation.claimForTeleport(old, fixture.target).beforeTeleport();
            fixture.expirations.removeFirst().run();
            var attempt = BukkitArrivalPreparation.claimForTeleport(fixture.player, fixture.target);
            assertTrue(BukkitArrivalPreparation.claimed(fixture.player));
            assertFalse(BukkitArrivalPreparation.claimed(old));
            attempt.beforeTeleport();
            assertTrue(fixture.sent.getLast() instanceof ArrivalMessage.Commit);
            attempt.complete();
            for (ChunkLease lease : fixture.leases) verify(lease).close();
        }
    }

    @Test
    void captureRequestsOneRingAtATimeAndPublishesInOrderEvenIfAnOuterLeaseFinishesFirst() {
        try (Fixture fixture = new Fixture()) {
            List<CompletableFuture<Boolean>> pending = new ArrayList<>();
            doAnswer(call -> {
                ChunkLease lease = mock(ChunkLease.class);
                var future = new CompletableFuture<Boolean>();
                pending.add(future);
                when(lease.ready()).thenReturn(future);
                fixture.leases.add(lease);
                return lease;
            }).when(fixture.registry).retain(eq(fixture.world), eq(fixture.worldId), anyInt(), anyInt());
            Location target = new Location(fixture.world, -18.5, 65, 145.0);
            BukkitArrivalPreparation.prepare(fixture.player, target);
            assertEquals(1, pending.size());
            pending.getFirst().complete(true);
            fixture.runRegions();
            assertEquals(9, pending.size());
            for (int i = 8; i > 1; i--) pending.get(i).complete(true);
            fixture.runRegions();
            assertEquals(2, fixture.sent.size());
            pending.get(1).complete(true);
            fixture.runRegions();
            assertEquals(25, pending.size());
            assertEquals(10, fixture.sent.size());
            for (var packet : fixture.sent.subList(1, 10)) {
                var chunk = (ArrivalMessage.Chunk) packet;
                assertTrue(Math.abs(chunk.x() + 2) <= 1 && Math.abs(chunk.z() - 9) <= 1);
            }
            BukkitArrivalPreparation.disconnected(fixture.player);
            for (int i = 9; i < 25; i++) pending.get(i).complete(true);
            fixture.runRegions();
            assertEquals(10, fixture.sent.size());
            for (ChunkLease lease : fixture.leases) verify(lease).close();
        }
    }

    @Test
    void aFailedLeaseReleasesTheWholeRingAndNoReaderReceivesLaterColumns() {
        try (Fixture fixture = new Fixture()) {
            Player other = fixture.viewer();
            BukkitArrivalPreparation.prepare(fixture.player, fixture.target);
            BukkitArrivalPreparation.prepare(other, fixture.target);
            doAnswer(call -> {
                ChunkLease lease = mock(ChunkLease.class);
                when(lease.ready()).thenReturn(CompletableFuture.completedFuture(false));
                fixture.leases.add(lease);
                return lease;
            }).when(fixture.registry).retain(eq(fixture.world), eq(fixture.worldId), anyInt(), anyInt());
            fixture.runRegions();
            assertEquals(9, fixture.leases.size());
            for (Player reader : List.of(fixture.player, other)) {
                assertTrue(fixture.messages.get(reader).getLast() instanceof ArrivalMessage.Cancel);
            }
            for (ChunkLease lease : fixture.leases) verify(lease).close();
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final AtomicLong nanos = new AtomicLong();
        private final PluginManager manager = mock(PluginManager.class);
        private final ChunkLeaseRegistry<World> registry = mock(ChunkLeaseRegistry.class);
        private final Plugin plugin = mock(Plugin.class);
        private final BukkitClientView views = mock(BukkitClientView.class);
        private final ChunkPacketAccess packets = mock(ChunkPacketAccess.class);
        private final World world = mock(World.class);
        private final UUID worldId = UUID.randomUUID();
        private final Player player = mock(Player.class);
        private final Location target = new Location(world, 1024.5, 80, 1024.5);
        private final List<ArrivalMessage> sent = new ArrayList<>();
        private final Map<Player, List<ArrivalMessage>> messages = new IdentityHashMap<>();
        private final List<ChunkLease> leases = new ArrayList<>();
        private final List<Runnable> retired = new ArrayList<>();
        private final ArrayDeque<Runnable> expirations = new ArrayDeque<>();
        private final ArrayDeque<Runnable> regions = new ArrayDeque<>();
        private final ArrayDeque<Runnable> players = new ArrayDeque<>();
        private final MockedStatic<NativeAdapters> natives = mockStatic(NativeAdapters.class);
        private final MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
        private final MockedStatic<FoliaScheduler> scheduler = mockStatic(FoliaScheduler.class);
        private final WorldChangeTracker previousTracker = Wormholes.projectionChangeTracker;
        private final ChunkPreSendOptions previousOptions = ChunkPreSendSettings.active();

        private Fixture() {
            Server server = mock(Server.class);
            when(plugin.getServer()).thenReturn(server);
            when(plugin.getLogger()).thenReturn(Logger.getLogger("arrival-test"));
            when(server.getPluginManager()).thenReturn(manager);
            when(manager.getPlugins()).thenReturn(new Plugin[]{plugin});
            when(world.getUID()).thenReturn(worldId);
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            when(player.isOnline()).thenReturn(true);
            when(player.getWorld()).thenReturn(world);
            messages.put(player, sent);
            when(views.arrivalReceiver(any(Player.class))).thenReturn(true);
            when(views.sendArrival(any(Player.class), any())).thenAnswer(call -> {
                messages.get(call.<Player>getArgument(0)).add(call.getArgument(1));
                return true;
            });
            when(packets.snapshotSupported()).thenReturn(true);
            when(packets.context(world)).thenReturn(Optional.of(new ChunkWorldContext("minecraft:overworld", "minecraft:overworld",
                0L, false, false, 63, -64, 384, 0L, 0L, 0F, 0F)));
            when(packets.registryFingerprint(world)).thenReturn(Optional.of("a".repeat(64)));
            when(packets.snapshot(eq(world), any())).thenAnswer(call -> {
                ChunkPosition position = call.getArgument(1);
                return Optional.of(new ChunkPacketSnapshot(position, new byte[]{1, 2, 3}));
            });
            natives.when(() -> NativeAdapters.find(ChunkPacketAccess.class)).thenReturn(Optional.of(packets));
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(registry);
            when(registry.retain(eq(world), eq(worldId), anyInt(), anyInt())).thenAnswer(call -> {
                ChunkLease lease = mock(ChunkLease.class);
                when(lease.ready()).thenReturn(CompletableFuture.completedFuture(true));
                leases.add(lease);
                return lease;
            });
            when(registry.retain(eq(world), eq(worldId), any(long[].class))).thenAnswer(call -> {
                long[] keys = call.getArgument(2);
                ChunkLease[] batch = new ChunkLease[keys.length];
                for (int i = 0; i < batch.length; i++) {
                    batch[i] = registry.retain(world, worldId, CellKeys.chunkX(keys[i]), CellKeys.chunkZ(keys[i]));
                }
                return batch;
            });
            scheduler.when(() -> FoliaScheduler.isOwnedByCurrentRegion(any(Player.class))).thenReturn(true);
            scheduler.when(() -> FoliaScheduler.runRegion(eq(plugin), eq(world), anyInt(), anyInt(), any(Runnable.class), anyLong()))
                .thenAnswer(call -> {
                    regions.add(call.getArgument(4));
                    return true;
                });
            scheduler.when(() -> FoliaScheduler.runEntity(eq(plugin), any(Player.class), any(Runnable.class), anyLong(), any(Runnable.class)))
                .thenAnswer(call -> {
                    retired.add(call.getArgument(4));
                    if ((long) call.getArgument(3) == 1L) {
                        players.add(call.getArgument(2));
                    } else if ((long) call.getArgument(3) > 1L) {
                        expirations.add(call.getArgument(2));
                    }
                    return true;
                });
            Wormholes.projectionChangeTracker = new WorldChangeTracker();
            ChunkPreSendSettings.apply(true, 3, 32, 2000);
            BukkitArrivalPreparation.install(plugin, views, nanos::get);
        }

        private Player viewer() {
            Player reader = mock(Player.class);
            when(reader.getUniqueId()).thenReturn(UUID.randomUUID());
            when(reader.isOnline()).thenReturn(true);
            when(reader.getWorld()).thenReturn(world);
            messages.put(reader, new ArrayList<>());
            return reader;
        }

        private void prepareAll() {
            BukkitArrivalPreparation.prepare(player, target);
            runRegions();
        }

        private void runRegions() {
            int attempts = 0;
            while (!regions.isEmpty() && attempts++ < 100) {
                regions.removeFirst().run();
            }
            assertTrue(regions.isEmpty(), "capture scheduler did not finish");
        }

        private void advanceTick() {
            nanos.addAndGet(50_000_000L);
            int count = players.size();
            while (count-- > 0) players.removeFirst().run();
            runRegions();
        }

        private void chunkSize(int bytes) {
            byte[] payload = new byte[bytes];
            for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i / ArrivalMessage.FRAGMENT_BYTES);
            when(packets.snapshot(eq(world), any())).thenAnswer(call ->
                Optional.of(new ChunkPacketSnapshot(call.getArgument(1), payload)));
        }

        private void ready() {
            ArrivalMessage.Prepare prepare = preparation();
            BukkitArrivalPreparation.receive(player, new ArrivalMessage.Ready(prepare.token(), prepare.revision(), ArrivalMessage.Readiness.RENDER));
        }

        private ArrivalMessage.Prepare preparation() {
            return (ArrivalMessage.Prepare) sent.stream().filter(ArrivalMessage.Prepare.class::isInstance).toList().getLast();
        }

        @Override
        public void close() {
            BukkitArrivalPreparation.shutdown();
            ChunkPreSendSettings.apply(previousOptions.enabled(), previousOptions.radiusChunks(), previousOptions.maxChunks(),
                (int) (previousOptions.budgetNanos() / 1000L));
            Wormholes.projectionChangeTracker = previousTracker;
            scheduler.close();
            provider.close();
            natives.close();
        }
    }
}
