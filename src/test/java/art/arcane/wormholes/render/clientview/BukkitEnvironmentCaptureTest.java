package art.arcane.wormholes.render.clientview;

import art.arcane.wormholes.chunk.BukkitChunkLeaseProvider;
import art.arcane.optics.plate.ChunkLease;
import art.arcane.optics.plate.ChunkLeaseRegistry;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.wormholes.platform.BukkitRegionTaskProvider;
import art.arcane.wormholes.platform.WormholesPlatform;
import art.arcane.optics.math.Face;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.frame.AxisPermutation;
import org.bukkit.World;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BukkitEnvironmentCaptureTest {
    @Test
    void virtualEyeWaitsForOneLeaseAndReleasesAfterOwnerThreadCapture() throws Exception {
        World world = mock(World.class);
        UUID worldId = UUID.randomUUID();
        when(world.getUID()).thenReturn(worldId);
        when(world.isChunkLoaded(-3, 8)).thenReturn(true);
        ChunkLeaseRegistry<World> registry = mock(ChunkLeaseRegistry.class);
        ChunkLease lease = mock(ChunkLease.class);
        CompletableFuture<Boolean> ready = new CompletableFuture<Boolean>();
        when(lease.ready()).thenReturn(ready);
        when(registry.retain(eq(world), eq(worldId), anyInt(), anyInt())).thenReturn(lease);
        OpticTransform transform = OpticTransform.of(AxisPermutation.of(Face.E, Face.U, Face.S), -128, 0, 0);
        EnvironmentState environment = mock(EnvironmentState.class);
        when(environment.transform()).thenReturn(transform);
        BukkitEnvironmentCapture.Request request = new BukkitEnvironmentCapture.Request(UUID.randomUUID(), null, UUID.randomUUID(), world,
            new Vec3d(-32.5D, 92, 128), transform, 1);
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<WormholesPlatform> ownership = mockStatic(WormholesPlatform.class);
             MockedStatic<BukkitPortalEnvironment> nativeCapture = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(registry);
            ownership.when(() -> WormholesPlatform.isOwnedByCurrentRegion(world, -3, 8)).thenReturn(true);
            nativeCapture.when(() -> BukkitPortalEnvironment.capture(world, request.eye(), transform)).thenReturn(environment);
            BukkitEnvironmentCapture capture = new BukkitEnvironmentCapture();
            assertNull(capture.capture(request));
            assertNull(capture.capture(request));
            verify(registry, times(1)).retain(world, worldId, -3, 8);
            verify(lease, never()).close();
            ready.complete(true);
            verify(lease, times(1)).close();
            assertFalse(capture.unavailable(request.observer(), null, request.portal(), 1L));
            assertSame(environment, capture.capture(request));
        }
    }

    @Test
    void failedLeaseMakesOnlyThatPortalUnavailableWithoutSampling() {
        World world = mock(World.class);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        ChunkLeaseRegistry<World> registry = mock(ChunkLeaseRegistry.class);
        ChunkLease lease = mock(ChunkLease.class);
        when(lease.ready()).thenReturn(CompletableFuture.completedFuture(false));
        when(registry.retain(any(), any(), anyInt(), anyInt())).thenReturn(lease);
        OpticTransform transform = OpticTransform.of(AxisPermutation.of(Face.E, Face.U, Face.S), 0, 0, 0);
        BukkitEnvironmentCapture.Request request = new BukkitEnvironmentCapture.Request(UUID.randomUUID(), null, UUID.randomUUID(), world,
            new Vec3d(0, 0, 0), transform, 1);
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<BukkitPortalEnvironment> nativeCapture = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(registry);
            BukkitEnvironmentCapture capture = new BukkitEnvironmentCapture();
            assertNull(capture.capture(request));
            assertTrue(capture.unavailable(request.observer(), null, request.portal(), 1L));
            assertFalse(capture.unavailable(request.observer(), null, UUID.randomUUID(), 1L));
            nativeCapture.verifyNoInteractions();
            verify(lease).close();
        }
    }

    @Test
    void observerRemovalCancelsQueuedRegionCaptureAndReleasesLease() {
        Fixture fixture = fixture();
        AtomicReference<Runnable> queued = new AtomicReference<>();
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<WormholesPlatform> ownership = mockStatic(WormholesPlatform.class);
             MockedStatic<BukkitRegionTaskProvider> tasks = mockStatic(BukkitRegionTaskProvider.class);
             MockedStatic<BukkitPortalEnvironment> sampler = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(fixture.registry());
            tasks.when(() -> BukkitRegionTaskProvider.run(eq(fixture.request().world()), eq(0), eq(0), any(), any(), eq(0L)))
                .thenAnswer(invocation -> {
                    queued.set(invocation.getArgument(3));
                    return true;
                });
            fixture.capture().capture(fixture.request());
            fixture.ready().complete(true);
            verify(fixture.lease(), never()).close();
            fixture.capture().removeObserver(fixture.request().observer());
            queued.get().run();
            verify(fixture.lease(), times(1)).close();
            sampler.verifyNoInteractions();
        }
    }

    @Test
    void shutdownCancelsLoadingAndRejectsLateCapture() {
        Fixture fixture = fixture();
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<BukkitPortalEnvironment> sampler = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(fixture.registry());
            fixture.capture().capture(fixture.request());
            fixture.capture().close();
            fixture.ready().complete(true);
            assertNull(fixture.capture().capture(fixture.request()));
            verify(fixture.registry(), times(1)).retain(any(), any(), anyInt(), anyInt());
            verify(fixture.lease(), times(1)).close();
            sampler.verifyNoInteractions();
        }
    }

    @Test
    void movingEyeToAnotherChunkKeepsCachedEnvironmentUntilTheNewLeaseLands() {
        Fixture fixture = fixture();
        ChunkLease secondLease = mock(ChunkLease.class);
        CompletableFuture<Boolean> secondReady = new CompletableFuture<>();
        when(secondLease.ready()).thenReturn(secondReady);
        when(fixture.registry().retain(any(), any(), eq(2), eq(0))).thenReturn(secondLease);
        EnvironmentState environment = mock(EnvironmentState.class);
        BukkitEnvironmentCapture.Request first = fixture.request();
        BukkitEnvironmentCapture.Request second = new BukkitEnvironmentCapture.Request(first.observer(), null, first.portal(), first.world(),
            new Vec3d(32, 80, 0), first.transform(), 2L);
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<WormholesPlatform> ownership = mockStatic(WormholesPlatform.class);
             MockedStatic<BukkitPortalEnvironment> sampler = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(fixture.registry());
            ownership.when(() -> WormholesPlatform.isOwnedByCurrentRegion(first.world(), 0, 0)).thenReturn(true);
            sampler.when(() -> BukkitPortalEnvironment.capture(first.world(), first.eye(), first.transform())).thenReturn(environment);
            fixture.capture().capture(first);
            fixture.ready().complete(true);
            assertSame(environment, fixture.capture().capture(first));
            assertSame(environment, fixture.capture().capture(second));
            assertFalse(fixture.capture().unavailable(first.observer(), null, first.portal(), 1L));
            verify(secondLease, never()).close();
            fixture.capture().close();
            verify(secondLease).close();
        }
    }

    @Test
    void retiredRegionTaskReleasesLeaseAndOnlyRefusesThatView() {
        Fixture fixture = fixture();
        AtomicReference<Runnable> retired = new AtomicReference<>();
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<WormholesPlatform> ownership = mockStatic(WormholesPlatform.class);
             MockedStatic<BukkitRegionTaskProvider> tasks = mockStatic(BukkitRegionTaskProvider.class);
             MockedStatic<BukkitPortalEnvironment> sampler = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(fixture.registry());
            tasks.when(() -> BukkitRegionTaskProvider.run(eq(fixture.request().world()), eq(0), eq(0), any(), any(), eq(0L)))
                .thenAnswer(invocation -> {
                    retired.set(invocation.getArgument(4));
                    return true;
                });
            fixture.capture().capture(fixture.request());
            fixture.ready().complete(true);
            retired.get().run();
            verify(fixture.lease(), times(1)).close();
            assertTrue(fixture.capture().unavailable(fixture.request().observer(), null, fixture.request().portal(), 1L));
            assertFalse(fixture.capture().unavailable(fixture.request().observer(), UUID.randomUUID(), fixture.request().portal(), 1L));
            sampler.verifyNoInteractions();
        }
    }

    @Test
    void leaseFailingWithTheWorldUnloadedResolvesTheCaptureAndReleasesTheLease() {
        Fixture fixture = fixture();
        BukkitEnvironmentCapture.Request request = fixture.request();
        when(request.world().isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<BukkitPortalEnvironment> sampler = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(fixture.registry());
            fixture.capture().capture(request);
            fixture.ready().completeExceptionally(new IllegalStateException("World unloaded before chunk 0, 0 loaded"));
            verify(fixture.lease(), times(1)).close();
            assertTrue(fixture.capture().unavailable(request.observer(), null, request.portal(), 2L));
            sampler.verifyNoInteractions();
            fixture.capture().close();
        }
    }

    @Test
    void releasedLeaseResolvesTheCaptureWithoutRefusingTheViewAndTheNextCaptureStartsAgain() {
        Fixture fixture = fixture();
        BukkitEnvironmentCapture.Request request = fixture.request();
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<BukkitPortalEnvironment> sampler = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(fixture.registry());
            fixture.capture().capture(request);
            fixture.ready().completeExceptionally(new CancellationException("Portal view chunk request released: 0, 0"));
            verify(fixture.lease(), times(1)).close();
            assertFalse(fixture.capture().unavailable(request.observer(), null, request.portal(), 2L));
            fixture.capture().capture(request);
            verify(fixture.registry(), times(2)).retain(any(), any(), anyInt(), anyInt());
            sampler.verifyNoInteractions();
            fixture.capture().close();
        }
    }

    @Test
    void eyeMovingWhileTheLeaseIsStillLoadingCancelsItReleasesItAndStartsTheNewCapture() {
        Fixture fixture = fixture();
        BukkitEnvironmentCapture.Request first = fixture.request();
        BukkitEnvironmentCapture.Request moved = new BukkitEnvironmentCapture.Request(first.observer(), null, first.portal(), first.world(),
            new Vec3d(32, 80, 0), first.transform(), 2L);
        ChunkLease movedLease = mock(ChunkLease.class);
        when(movedLease.ready()).thenReturn(CompletableFuture.completedFuture(true));
        when(fixture.registry().retain(any(), any(), eq(2), eq(0))).thenReturn(movedLease);
        EnvironmentState environment = mock(EnvironmentState.class);
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<WormholesPlatform> ownership = mockStatic(WormholesPlatform.class);
             MockedStatic<BukkitPortalEnvironment> sampler = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(fixture.registry());
            ownership.when(() -> WormholesPlatform.isOwnedByCurrentRegion(first.world(), 2, 0)).thenReturn(true);
            sampler.when(() -> BukkitPortalEnvironment.capture(first.world(), moved.eye(), moved.transform())).thenReturn(environment);
            fixture.capture().capture(first);
            assertSame(environment, fixture.capture().capture(moved));
            verify(fixture.lease(), times(1)).close();
            verify(movedLease, times(1)).close();
            fixture.ready().complete(true);
            sampler.verify(() -> BukkitPortalEnvironment.capture(any(), any(), any()), times(1));
            fixture.capture().close();
        }
    }

    @Test
    void queuedRegionSampleIsKeptHoweverLongTheRegionTakesAndLands() {
        Fixture fixture = fixture();
        AtomicReference<Runnable> queued = new AtomicReference<>();
        EnvironmentState environment = mock(EnvironmentState.class);
        BukkitEnvironmentCapture.Request request = fixture.request();
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<WormholesPlatform> ownership = mockStatic(WormholesPlatform.class);
             MockedStatic<BukkitRegionTaskProvider> tasks = mockStatic(BukkitRegionTaskProvider.class);
             MockedStatic<BukkitPortalEnvironment> sampler = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(fixture.registry());
            tasks.when(() -> BukkitRegionTaskProvider.run(eq(request.world()), eq(0), eq(0), any(), any(), eq(0L)))
                .thenAnswer(invocation -> {
                    queued.set(invocation.getArgument(3));
                    return true;
                });
            sampler.when(() -> BukkitPortalEnvironment.capture(request.world(), request.eye(), request.transform())).thenReturn(environment);
            fixture.capture().capture(request);
            fixture.ready().complete(true);
            for (long tick = 2L; tick < 6000L; tick++) {
                assertFalse(fixture.capture().unavailable(request.observer(), null, request.portal(), tick));
            }
            verify(fixture.lease(), never()).close();
            ownership.when(() -> WormholesPlatform.isOwnedByCurrentRegion(request.world(), 0, 0)).thenReturn(true);
            queued.get().run();
            verify(fixture.lease(), times(1)).close();
            assertSame(environment, fixture.capture().capture(request));
            fixture.capture().close();
        }
    }

    @Test
    void failedRecaptureKeepsServingTheLastEnvironmentWhileItRetries() {
        Fixture fixture = fixture();
        EnvironmentState environment = mock(EnvironmentState.class);
        BukkitEnvironmentCapture.Request request = fixture.request();
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<WormholesPlatform> ownership = mockStatic(WormholesPlatform.class);
             MockedStatic<BukkitPortalEnvironment> sampler = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(fixture.registry());
            ownership.when(() -> WormholesPlatform.isOwnedByCurrentRegion(request.world(), 0, 0)).thenReturn(true);
            sampler.when(() -> BukkitPortalEnvironment.capture(request.world(), request.eye(), request.transform())).thenReturn(environment);
            fixture.capture().capture(request);
            fixture.ready().complete(true);
            when(fixture.registry().retain(any(), any(), anyInt(), anyInt())).thenThrow(new IllegalStateException("leases closed"));
            assertSame(environment, fixture.capture().capture(request));
            assertFalse(fixture.capture().unavailable(request.observer(), null, request.portal(), 2L));
            assertSame(environment, fixture.capture().capture(request));
            fixture.capture().close();
        }
    }

    @Test
    void unloadedDestinationIsRetriedOnTheFirstPollThatFindsItLoaded() {
        Fixture fixture = fixture();
        ChunkLease unloaded = mock(ChunkLease.class);
        when(unloaded.ready()).thenReturn(CompletableFuture.completedFuture(false));
        long available = 6000L;
        long[] now = new long[1];
        int[] retains = new int[1];
        when(fixture.registry().retain(any(), any(), anyInt(), anyInt())).thenAnswer(invocation -> {
            retains[0]++;
            return unloaded;
        });
        BukkitEnvironmentCapture.Request first = fixture.request();
        when(first.world().isChunkLoaded(anyInt(), anyInt())).thenAnswer(invocation -> now[0] >= available);
        EnvironmentState environment = mock(EnvironmentState.class);
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<WormholesPlatform> ownership = mockStatic(WormholesPlatform.class);
             MockedStatic<BukkitPortalEnvironment> sampler = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(fixture.registry());
            ownership.when(() -> WormholesPlatform.isOwnedByCurrentRegion(first.world(), 0, 0)).thenReturn(true);
            sampler.when(() -> BukkitPortalEnvironment.capture(first.world(), first.eye(), first.transform())).thenReturn(environment);
            long recovered = poll(fixture.capture(), first, environment, now, 1L, available + 1200L, 20L);
            assertTrue(recovered >= available && recovered - available <= 20L,
                "view returned " + (recovered - available) + " ticks after the destination loaded");
            assertTrue(retains[0] <= available / BukkitEnvironmentCapture.RETRY_MAX_TICKS + 6,
                "retried " + retains[0] + " times in " + available + " ticks without the chunk");
            fixture.capture().close();
        }
    }

    @Test
    void failureWithTheChunkLoadedBacksOffAndReturnsOnceSamplingSucceeds() {
        Fixture fixture = fixture();
        when(fixture.registry().retain(any(), any(), anyInt(), anyInt())).thenThrow(new IllegalStateException("leases closed"));
        long available = 6000L;
        long[] now = new long[1];
        int[] samples = new int[1];
        BukkitEnvironmentCapture.Request first = fixture.request();
        EnvironmentState environment = mock(EnvironmentState.class);
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<WormholesPlatform> ownership = mockStatic(WormholesPlatform.class);
             MockedStatic<BukkitPortalEnvironment> sampler = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(fixture.registry());
            ownership.when(() -> WormholesPlatform.isOwnedByCurrentRegion(first.world(), 0, 0)).thenReturn(true);
            sampler.when(() -> BukkitPortalEnvironment.capture(first.world(), first.eye(), first.transform())).thenAnswer(invocation -> {
                samples[0]++;
                if (now[0] < available) {
                    throw new IllegalStateException("sampler failed");
                }
                return environment;
            });
            long recovered = poll(fixture.capture(), first, environment, now, 1L, available + 1200L, 20L);
            assertTrue(recovered >= available && recovered - available <= BukkitEnvironmentCapture.RETRY_MAX_TICKS + 20L,
                "view returned " + (recovered - available) + " ticks after sampling recovered");
            assertTrue(samples[0] <= available / BukkitEnvironmentCapture.RETRY_MAX_TICKS + 6,
                "sampled " + samples[0] + " times in " + available + " failing ticks");
            fixture.capture().close();
        }
    }

    @Test
    void viewReturningToInterestRetriesAtOnce() {
        Fixture fixture = fixture();
        when(fixture.registry().retain(any(), any(), anyInt(), anyInt())).thenThrow(new IllegalStateException("leases closed"));
        long[] now = new long[1];
        boolean[] failing = {true};
        BukkitEnvironmentCapture.Request first = fixture.request();
        EnvironmentState environment = mock(EnvironmentState.class);
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<WormholesPlatform> ownership = mockStatic(WormholesPlatform.class);
             MockedStatic<BukkitPortalEnvironment> sampler = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(fixture.registry());
            ownership.when(() -> WormholesPlatform.isOwnedByCurrentRegion(first.world(), 0, 0)).thenReturn(true);
            sampler.when(() -> BukkitPortalEnvironment.capture(first.world(), first.eye(), first.transform())).thenAnswer(invocation -> {
                if (failing[0]) {
                    throw new IllegalStateException("sampler failed");
                }
                return environment;
            });
            // Polling every tick to 146 fails at 1, 22, 63 and 144, so the timed retry is not due before 305.
            assertTrue(poll(fixture.capture(), first, environment, now, 1L, 146L, 1L) < 0L);
            failing[0] = false;
            long back = 146L + BukkitEnvironmentCapture.IDLE_TICKS + 1L;
            assertEquals(back, poll(fixture.capture(), first, environment, now, back, back, 1L));
            fixture.capture().close();
        }
    }

    @Test
    void onlyOneCaptureIsInFlightWhileTheLeaseIsPending() {
        Fixture fixture = fixture();
        BukkitEnvironmentCapture.Request first = fixture.request();
        when(first.world().isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        try (MockedStatic<BukkitChunkLeaseProvider> provider = mockStatic(BukkitChunkLeaseProvider.class);
             MockedStatic<BukkitPortalEnvironment> sampler = mockStatic(BukkitPortalEnvironment.class)) {
            provider.when(BukkitChunkLeaseProvider::registry).thenReturn(fixture.registry());
            fixture.capture().capture(first);
            for (long tick = 2L; tick < 6000L; tick++) {
                fixture.capture().unavailable(first.observer(), null, first.portal(), tick);
                fixture.capture().capture(new BukkitEnvironmentCapture.Request(first.observer(), null, first.portal(), first.world(),
                    first.eye(), first.transform(), tick));
            }
            verify(fixture.registry(), times(1)).retain(any(), any(), anyInt(), anyInt());
            sampler.verifyNoInteractions();
            fixture.capture().close();
        }
    }

    /**
     * Drives the capture the way a view stream session does: a refused view asks again every {@code cadence} ticks and
     * an attached one captures each tick. Returns the first tick the capture hands back {@code environment}, or -1.
     */
    private static long poll(BukkitEnvironmentCapture capture, BukkitEnvironmentCapture.Request first, EnvironmentState environment,
                             long[] now, long from, long to, long cadence) {
        long nextAttempt = from;
        for (long tick = from; tick <= to; tick++) {
            now[0] = tick;
            if (tick < nextAttempt) {
                continue;
            }
            if (capture.unavailable(first.observer(), null, first.portal(), tick)) {
                nextAttempt = tick + cadence;
                continue;
            }
            BukkitEnvironmentCapture.Request request = new BukkitEnvironmentCapture.Request(first.observer(), null, first.portal(),
                first.world(), first.eye(), first.transform(), tick);
            if (capture.capture(request) == environment) {
                return tick;
            }
        }
        return -1L;
    }

    @SuppressWarnings("unchecked")
    private static Fixture fixture() {
        World world = mock(World.class);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        ChunkLeaseRegistry<World> registry = mock(ChunkLeaseRegistry.class);
        ChunkLease lease = mock(ChunkLease.class);
        CompletableFuture<Boolean> ready = new CompletableFuture<>();
        when(lease.ready()).thenReturn(ready);
        when(registry.retain(any(), any(), anyInt(), anyInt())).thenReturn(lease);
        OpticTransform transform = OpticTransform.of(AxisPermutation.of(Face.E, Face.U, Face.S), 0, 0, 0);
        BukkitEnvironmentCapture.Request request = new BukkitEnvironmentCapture.Request(UUID.randomUUID(), null, UUID.randomUUID(), world,
            new Vec3d(0, 80, 0), transform, 1L);
        return new Fixture(new BukkitEnvironmentCapture(), request, registry, lease, ready);
    }

    private record Fixture(BukkitEnvironmentCapture capture, BukkitEnvironmentCapture.Request request, ChunkLeaseRegistry<World> registry,
                           ChunkLease lease, CompletableFuture<Boolean> ready) {
    }
}
