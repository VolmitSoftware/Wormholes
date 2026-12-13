package art.arcane.wormholes.modded.clientview;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.optics.plate.ChunkLease;
import art.arcane.optics.plate.ChunkLeaseRegistry;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.math.Face;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.frame.AxisPermutation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class MinecraftEnvironmentCaptureTest extends MinecraftTestBase {
    @Test
    public void waitsForSavedEyeChunkOutsideMeshAndSamplesOnlyOnServerThread() {
        Fixture fixture = fixture();
        MinecraftEnvironmentCapture.Request request = request(fixture, new Vec3d(-32.5D, 92, 128));
        EnvironmentState environment = mock(EnvironmentState.class);
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            sampler.when(() -> MinecraftPortalEnvironment.capture(fixture.world(), request.eye(), request.transform(), fixture.world().isFlat())).thenReturn(environment);
            assertNull(fixture.capture().capture(request));
            assertNull(fixture.capture().capture(request));
            assertFalse(fixture.capture().unavailable(request.observer(), null, request.portal(), 1L));
            verify(fixture.leases(), times(1)).retain(eq(fixture.world()), any(UUID.class), eq(-3), eq(8));
            fixture.ready().complete(true);
            sampler.verifyNoInteractions();
            verify(fixture.lease(), never()).close();
            fixture.ownerTasks().remove().run();
            sampler.verify(() -> MinecraftPortalEnvironment.capture(fixture.world(), request.eye(), request.transform(), fixture.world().isFlat()), times(1));
            verify(fixture.lease(), times(1)).close();
            assertSame(environment, fixture.capture().capture(request));
            fixture.capture().close();
        }
    }

    @Test
    public void unavailableLeaseRefusesOnlyItsViewWithoutSamplingGeneratorBiomes() {
        Fixture fixture = fixture();
        MinecraftEnvironmentCapture.Request request = request(fixture, new Vec3d(0, 80, 0));
        when(fixture.world().getChunkSource().getChunkNow(0, 0)).thenReturn(null);
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            assertNull(fixture.capture().capture(request));
            fixture.ready().complete(false);
            assertTrue(fixture.capture().unavailable(request.observer(), null, request.portal(), 1L));
            assertFalse(fixture.capture().unavailable(request.observer(), UUID.randomUUID(), request.portal(), 1L));
            assertNull(fixture.capture().capture(request));
            verify(fixture.leases(), times(1)).retain(any(), any(), anyInt(), anyInt());
            verify(fixture.lease()).close();
            sampler.verifyNoInteractions();
        }
    }

    @Test
    public void missingChunkAfterReadinessReleasesLeaseWithoutGeneratorSampling() {
        Fixture fixture = fixture();
        MinecraftEnvironmentCapture.Request request = request(fixture, new Vec3d(0, 80, 0));
        when(fixture.world().getChunkSource().getChunkNow(0, 0)).thenReturn(null);
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            fixture.capture().capture(request);
            fixture.ready().complete(true);
            fixture.ownerTasks().remove().run();
            assertTrue(fixture.capture().unavailable(request.observer(), null, request.portal(), 1L));
            verify(fixture.lease(), times(1)).close();
            sampler.verifyNoInteractions();
        }
    }

    @Test
    public void observerRemovalReleasesLeaseAndDiscardsQueuedCapture() {
        Fixture fixture = fixture();
        MinecraftEnvironmentCapture.Request request = request(fixture, new Vec3d(0, 80, 0));
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            fixture.capture().capture(request);
            fixture.ready().complete(true);
            fixture.capture().removeObserver(request.observer());
            fixture.ownerTasks().remove().run();
            verify(fixture.lease(), times(1)).close();
            assertFalse(fixture.capture().unavailable(request.observer(), null, request.portal(), 1L));
            sampler.verifyNoInteractions();
        }
    }

    @Test
    public void shutdownReleasesPendingLeaseAndIgnoresLateReadiness() {
        Fixture fixture = fixture();
        MinecraftEnvironmentCapture.Request request = request(fixture, new Vec3d(0, 80, 0));
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            fixture.capture().capture(request);
            fixture.capture().close();
            fixture.ready().complete(true);
            while (!fixture.ownerTasks().isEmpty()) {
                fixture.ownerTasks().remove().run();
            }
            verify(fixture.lease(), times(1)).close();
            sampler.verifyNoInteractions();
        }
    }

    @Test
    public void movingToAnotherChunkCancelsOldSampleAndWaitsForNewLease() {
        Fixture fixture = fixture();
        MinecraftEnvironmentCapture.Request first = request(fixture, new Vec3d(0, 80, 0));
        MinecraftEnvironmentCapture.Request second = new MinecraftEnvironmentCapture.Request(first.observer(), null, first.portal(),
            first.world(), new Vec3d(32, 80, 0), first.transform(), 2L);
        ChunkLease secondLease = mock(ChunkLease.class);
        CompletableFuture<Boolean> secondReady = new CompletableFuture<>();
        when(secondLease.ready()).thenReturn(secondReady);
        when(fixture.leases().retain(eq(fixture.world()), any(UUID.class), eq(2), eq(0))).thenReturn(secondLease);
        EnvironmentState environment = mock(EnvironmentState.class);
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            sampler.when(() -> MinecraftPortalEnvironment.capture(fixture.world(), second.eye(), second.transform(), fixture.world().isFlat())).thenReturn(environment);
            fixture.capture().capture(first);
            fixture.ready().complete(true);
            assertNull(fixture.capture().capture(second));
            verify(fixture.lease()).close();
            fixture.ownerTasks().remove().run();
            sampler.verifyNoInteractions();
            secondReady.complete(true);
            fixture.ownerTasks().remove().run();
            assertSame(environment, fixture.capture().capture(second));
            fixture.capture().close();
        }
    }

    @Test
    public void leaseFailingWithTheWorldUnloadedResolvesTheCaptureAndReleasesTheLease() {
        Fixture fixture = fixture();
        MinecraftEnvironmentCapture.Request request = request(fixture, new Vec3d(0, 80, 0));
        when(fixture.world().getChunkSource().getChunkNow(0, 0)).thenReturn(null);
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            fixture.capture().capture(request);
            fixture.ready().completeExceptionally(new IllegalStateException("World unloaded before chunk 0, 0 loaded"));
            verify(fixture.lease(), times(1)).close();
            assertTrue(fixture.capture().unavailable(request.observer(), null, request.portal(), 2L));
            sampler.verifyNoInteractions();
            fixture.capture().close();
        }
    }

    @Test
    public void releasedLeaseResolvesTheCaptureWithoutRefusingTheViewAndTheNextCaptureStartsAgain() {
        Fixture fixture = fixture();
        MinecraftEnvironmentCapture.Request request = request(fixture, new Vec3d(0, 80, 0));
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            fixture.capture().capture(request);
            fixture.ready().completeExceptionally(new CancellationException("Portal view chunk request released: 0, 0"));
            verify(fixture.lease(), times(1)).close();
            assertFalse(fixture.capture().unavailable(request.observer(), null, request.portal(), 2L));
            fixture.capture().capture(request);
            verify(fixture.leases(), times(2)).retain(any(), any(), anyInt(), anyInt());
            sampler.verifyNoInteractions();
            fixture.capture().close();
        }
    }

    @Test
    public void eyeMovingWhileTheLeaseIsStillLoadingCancelsItReleasesItAndStartsTheNewCapture() {
        Fixture fixture = fixture();
        MinecraftEnvironmentCapture.Request first = request(fixture, new Vec3d(0, 80, 0));
        MinecraftEnvironmentCapture.Request moved = new MinecraftEnvironmentCapture.Request(first.observer(), null, first.portal(),
            first.world(), new Vec3d(32, 80, 0), first.transform(), 2L);
        ChunkLease movedLease = mock(ChunkLease.class);
        when(movedLease.ready()).thenReturn(CompletableFuture.completedFuture(true));
        when(fixture.leases().retain(eq(fixture.world()), any(UUID.class), eq(2), eq(0))).thenReturn(movedLease);
        EnvironmentState environment = mock(EnvironmentState.class);
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            sampler.when(() -> MinecraftPortalEnvironment.capture(fixture.world(), moved.eye(), moved.transform(), fixture.world().isFlat())).thenReturn(environment);
            fixture.capture().capture(first);
            assertNull(fixture.capture().capture(moved));
            verify(fixture.lease(), times(1)).close();
            verify(fixture.leases(), times(1)).retain(eq(fixture.world()), any(UUID.class), eq(2), eq(0));
            fixture.ready().complete(true);
            assertEquals(1, fixture.ownerTasks().size());
            fixture.ownerTasks().remove().run();
            verify(movedLease, times(1)).close();
            assertSame(environment, fixture.capture().capture(moved));
            fixture.capture().close();
        }
    }

    @Test
    public void queuedSampleIsKeptHoweverLongTheServerTakesAndLands() {
        Fixture fixture = fixture();
        MinecraftEnvironmentCapture.Request request = request(fixture, new Vec3d(0, 80, 0));
        EnvironmentState environment = mock(EnvironmentState.class);
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            sampler.when(() -> MinecraftPortalEnvironment.capture(fixture.world(), request.eye(), request.transform(), fixture.world().isFlat())).thenReturn(environment);
            fixture.capture().capture(request);
            fixture.ready().complete(true);
            for (long tick = 2L; tick < 6000L; tick++) {
                assertFalse(fixture.capture().unavailable(request.observer(), null, request.portal(), tick));
            }
            verify(fixture.lease(), never()).close();
            verify(fixture.leases(), times(1)).retain(any(), any(), anyInt(), anyInt());
            fixture.ownerTasks().remove().run();
            verify(fixture.lease(), times(1)).close();
            assertSame(environment, fixture.capture().capture(request));
            fixture.capture().close();
        }
    }

    @Test
    public void failedRecaptureKeepsServingTheLastEnvironmentWhileItRetries() {
        Fixture fixture = fixture();
        MinecraftEnvironmentCapture.Request request = request(fixture, new Vec3d(0, 80, 0));
        EnvironmentState environment = mock(EnvironmentState.class);
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            sampler.when(() -> MinecraftPortalEnvironment.capture(fixture.world(), request.eye(), request.transform(), fixture.world().isFlat())).thenReturn(environment);
            fixture.capture().capture(request);
            fixture.ready().complete(true);
            fixture.ownerTasks().remove().run();
            when(fixture.leases().retain(any(), any(), anyInt(), anyInt())).thenThrow(new IllegalStateException("leases closed"));
            assertSame(environment, fixture.capture().capture(request));
            assertFalse(fixture.capture().unavailable(request.observer(), null, request.portal(), 2L));
            assertSame(environment, fixture.capture().capture(request));
            fixture.capture().close();
        }
    }

    @Test
    public void movingToAnotherChunkOfTheSameDestinationKeepsTheLastEnvironmentUntilTheNewOneLands() {
        Fixture fixture = fixture();
        MinecraftEnvironmentCapture.Request first = request(fixture, new Vec3d(0, 80, 0));
        MinecraftEnvironmentCapture.Request moved = new MinecraftEnvironmentCapture.Request(first.observer(), null, first.portal(),
            first.world(), new Vec3d(32, 80, 0), first.transform(), 2L);
        EnvironmentState environment = mock(EnvironmentState.class);
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            sampler.when(() -> MinecraftPortalEnvironment.capture(fixture.world(), first.eye(), first.transform(), fixture.world().isFlat())).thenReturn(environment);
            fixture.capture().capture(first);
            fixture.ready().complete(true);
            fixture.ownerTasks().remove().run();
            assertSame(environment, fixture.capture().capture(moved));
            fixture.capture().close();
        }
    }

    @Test
    public void unloadedDestinationIsRetriedOnTheFirstPollThatFindsItLoaded() {
        Fixture fixture = fixture();
        ChunkLease unloaded = mock(ChunkLease.class);
        when(unloaded.ready()).thenReturn(CompletableFuture.completedFuture(false));
        long available = 6000L;
        long[] now = new long[1];
        int[] retains = new int[1];
        when(fixture.leases().retain(any(), any(), anyInt(), anyInt())).thenAnswer(invocation -> {
            retains[0]++;
            return unloaded;
        });
        when(fixture.world().getChunkSource().getChunkNow(anyInt(), anyInt()))
            .thenAnswer(invocation -> now[0] >= available ? mock(LevelChunk.class) : null);
        MinecraftEnvironmentCapture.Request first = request(fixture, new Vec3d(0, 80, 0));
        EnvironmentState environment = mock(EnvironmentState.class);
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            sampler.when(() -> MinecraftPortalEnvironment.capture(fixture.world(), first.eye(), first.transform(), fixture.world().isFlat())).thenReturn(environment);
            long recovered = poll(fixture, first, environment, now, 1L, available + 1200L, 20L);
            assertTrue("view returned " + (recovered - available) + " ticks after the destination loaded",
                recovered >= available && recovered - available <= 20L);
            assertTrue("retried " + retains[0] + " times in " + available + " ticks without the chunk",
                retains[0] <= available / MinecraftEnvironmentCapture.RETRY_MAX_TICKS + 6);
            fixture.capture().close();
        }
    }

    @Test
    public void failureWithTheChunkLoadedBacksOffAndReturnsOnceSamplingSucceeds() {
        Fixture fixture = fixture();
        when(fixture.leases().retain(any(), any(), anyInt(), anyInt())).thenThrow(new IllegalStateException("leases closed"));
        long available = 6000L;
        long[] now = new long[1];
        int[] samples = new int[1];
        MinecraftEnvironmentCapture.Request first = request(fixture, new Vec3d(0, 80, 0));
        EnvironmentState environment = mock(EnvironmentState.class);
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            sampler.when(() -> MinecraftPortalEnvironment.capture(fixture.world(), first.eye(), first.transform(), fixture.world().isFlat())).thenAnswer(invocation -> {
                samples[0]++;
                if (now[0] < available) {
                    throw new IllegalStateException("sampler failed");
                }
                return environment;
            });
            long recovered = poll(fixture, first, environment, now, 1L, available + 1200L, 20L);
            assertTrue("view returned " + (recovered - available) + " ticks after sampling recovered",
                recovered >= available && recovered - available <= MinecraftEnvironmentCapture.RETRY_MAX_TICKS + 20L);
            assertTrue("sampled " + samples[0] + " times in " + available + " failing ticks",
                samples[0] <= available / MinecraftEnvironmentCapture.RETRY_MAX_TICKS + 6);
            fixture.capture().close();
        }
    }

    @Test
    public void viewReturningToInterestRetriesAtOnce() {
        Fixture fixture = fixture();
        when(fixture.leases().retain(any(), any(), anyInt(), anyInt())).thenThrow(new IllegalStateException("leases closed"));
        long[] now = new long[1];
        boolean[] failing = {true};
        MinecraftEnvironmentCapture.Request first = request(fixture, new Vec3d(0, 80, 0));
        EnvironmentState environment = mock(EnvironmentState.class);
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            sampler.when(() -> MinecraftPortalEnvironment.capture(fixture.world(), first.eye(), first.transform(), fixture.world().isFlat())).thenAnswer(invocation -> {
                if (failing[0]) {
                    throw new IllegalStateException("sampler failed");
                }
                return environment;
            });
            // Polling every tick to 146 fails at 1, 22, 63 and 144, so the timed retry is not due before 305.
            assertTrue(poll(fixture, first, environment, now, 1L, 146L, 1L) < 0L);
            failing[0] = false;
            long back = 146L + MinecraftEnvironmentCapture.IDLE_TICKS + 1L;
            assertEquals(back, poll(fixture, first, environment, now, back, back, 1L));
            fixture.capture().close();
        }
    }

    @Test
    public void onlyOneCaptureIsInFlightWhileTheLeaseIsPending() {
        Fixture fixture = fixture();
        when(fixture.world().getChunkSource().getChunkNow(anyInt(), anyInt())).thenReturn(null);
        MinecraftEnvironmentCapture.Request first = request(fixture, new Vec3d(0, 80, 0));
        try (MockedStatic<MinecraftPortalEnvironment> sampler = mockStatic(MinecraftPortalEnvironment.class)) {
            fixture.capture().capture(first);
            for (long tick = 2L; tick < 6000L; tick++) {
                fixture.capture().unavailable(first.observer(), null, first.portal(), tick);
                fixture.capture().capture(new MinecraftEnvironmentCapture.Request(first.observer(), null, first.portal(), first.world(),
                    first.eye(), first.transform(), tick));
            }
            verify(fixture.leases(), times(1)).retain(any(), any(), anyInt(), anyInt());
            sampler.verifyNoInteractions();
            fixture.capture().close();
        }
    }

    /**
     * Drives the capture the way a view stream session does: a refused view asks again every {@code cadence} ticks and
     * an attached one captures each tick. Returns the first tick the capture hands back {@code environment}, or -1.
     */
    private static long poll(Fixture fixture, MinecraftEnvironmentCapture.Request first, EnvironmentState environment, long[] now,
                             long from, long to, long cadence) {
        long nextAttempt = from;
        for (long tick = from; tick <= to; tick++) {
            now[0] = tick;
            while (!fixture.ownerTasks().isEmpty()) {
                fixture.ownerTasks().remove().run();
            }
            if (tick < nextAttempt) {
                continue;
            }
            if (fixture.capture().unavailable(first.observer(), null, first.portal(), tick)) {
                nextAttempt = tick + cadence;
                continue;
            }
            MinecraftEnvironmentCapture.Request request = new MinecraftEnvironmentCapture.Request(first.observer(), null, first.portal(),
                first.world(), first.eye(), first.transform(), tick);
            if (fixture.capture().capture(request) == environment) {
                return tick;
            }
        }
        return -1L;
    }

    private static MinecraftEnvironmentCapture.Request request(Fixture fixture, Vec3d eye) {
        return new MinecraftEnvironmentCapture.Request(UUID.randomUUID(), null, UUID.randomUUID(), fixture.world(), eye,
            OpticTransform.of(AxisPermutation.of(Face.E, Face.U, Face.S), -128, 0, 0), 1L);
    }

    @SuppressWarnings("unchecked")
    private static Fixture fixture() {
        WormholesModRuntime runtime = mock(WormholesModRuntime.class);
        MinecraftServer server = mock(MinecraftServer.class);
        ServerLevel world = mock(ServerLevel.class);
        ServerChunkCache chunks = mock(ServerChunkCache.class);
        ChunkLeaseRegistry<ServerLevel> leases = mock(ChunkLeaseRegistry.class);
        ChunkLease lease = mock(ChunkLease.class);
        CompletableFuture<Boolean> ready = new CompletableFuture<>();
        Queue<Runnable> tasks = new ArrayDeque<>();
        when(runtime.server()).thenReturn(server);
        when(runtime.leases()).thenReturn(leases);
        when(world.dimension()).thenReturn(Level.OVERWORLD);
        when(world.getChunkSource()).thenReturn(chunks);
        when(chunks.getChunkNow(anyInt(), anyInt())).thenReturn(mock(LevelChunk.class));
        when(leases.retain(any(), any(), anyInt(), anyInt())).thenReturn(lease);
        when(lease.ready()).thenReturn(ready);
        doAnswer(invocation -> {
            tasks.add(invocation.getArgument(0));
            return null;
        }).when(server).execute(any(Runnable.class));
        return new Fixture(new MinecraftEnvironmentCapture(runtime), world, leases, lease, ready, tasks);
    }

    private record Fixture(MinecraftEnvironmentCapture capture, ServerLevel world, ChunkLeaseRegistry<ServerLevel> leases,
                           ChunkLease lease, CompletableFuture<Boolean> ready, Queue<Runnable> ownerTasks) {
    }
}
