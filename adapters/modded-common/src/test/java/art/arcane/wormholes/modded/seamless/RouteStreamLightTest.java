package art.arcane.wormholes.modded.seamless;

import it.unimi.dsi.fastutil.longs.LongList;
import net.minecraft.world.level.ChunkPos;
import org.junit.Test;

import java.util.BitSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongFunction;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RouteStreamLightTest {
    private static final long KEY = 7L;

    @Test
    public void lightSettledHoldsChunkUntilPendingLightWorkFinishes() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 2));
        CompletableFuture<Void> pending = new CompletableFuture<>();
        AtomicInteger requests = new AtomicInteger();
        LongFunction<CompletableFuture<?>> light = key -> {
            requests.incrementAndGet();
            return pending;
        };

        assertFalse(stream.lightSettled(KEY, light));
        assertFalse(stream.lightSettled(KEY, light));
        assertEquals(1, requests.get());

        pending.complete(null);

        assertTrue(stream.lightSettled(KEY, light));
        assertEquals(1, requests.get());
    }

    @Test
    public void lightSettledRequestsAFreshWaitForTheNextSend() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 2));
        AtomicInteger requests = new AtomicInteger();
        LongFunction<CompletableFuture<?>> light = key -> {
            requests.incrementAndGet();
            return CompletableFuture.completedFuture(null);
        };

        assertTrue(stream.lightSettled(KEY, light));
        assertTrue(stream.lightSettled(KEY, light));
        assertEquals(2, requests.get());
    }

    @Test
    public void promotionToPlayerReadyHonoursAnyExistingBarrierButDoesNotScheduleAnother() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 2));
        CompletableFuture<Void> pending = new CompletableFuture<>();
        LongFunction<CompletableFuture<?>> unexpected = key -> {
            throw new AssertionError("Duplicate lighting work for " + key);
        };
        assertTrue(stream.lightSettled(KEY, true, unexpected));
        assertFalse(stream.lightSettled(KEY, key -> pending));
        assertFalse(stream.lightSettled(KEY, true, unexpected));
        pending.complete(null);
        assertTrue(stream.lightSettled(KEY, true, unexpected));
        assertTrue(stream.lightSettled(KEY, true, unexpected));
        assertFalse(stream.lightSettled(KEY, key -> new CompletableFuture<>()));
    }

    @Test
    public void lightChangedInADeliveredRestingColumnRelaysOnlyItsChangedSections() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 2));
        long key = ChunkPos.pack(1, 0);
        stream.markDelivered(key);

        stream.lightChanged(key, false, true, 3);
        stream.lightChanged(key, false, false, 5);
        stream.lightChanged(key, false, true, 4);

        assertTrue(stream.delivered(key));
        assertFalse(stream.needs(key));
        assertFalse(stream.plan(64, column -> true).contains(key));
        LongList lights = stream.lightPlan(64, column -> true);
        assertEquals(1, lights.size());
        assertEquals(key, lights.getLong(0));
        RouteStream.LightSections sections = stream.takeLight(key);
        assertEquals(BitSet.valueOf(new long[] {0b11000L}), sections.sky());
        assertEquals(BitSet.valueOf(new long[] {0b100000L}), sections.block());
        assertTrue(stream.lightPlan(64, column -> true).isEmpty());
        assertEquals(1, stream.revision(key));
    }

    @Test
    public void lightIsNotRelayedForTickingOrUndeliveredColumns() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 2));
        long ticking = ChunkPos.pack(0, 0);
        long pending = ChunkPos.pack(1, 1);
        long dirty = ChunkPos.pack(0, 1);
        stream.markDelivered(ticking);
        stream.markDelivered(dirty);
        stream.changed(dirty);

        stream.lightChanged(ticking, true, true, 2);
        stream.lightChanged(pending, false, true, 2);
        stream.lightChanged(dirty, false, true, 2);

        assertTrue(stream.lightPlan(64, column -> true).isEmpty());
        assertTrue(stream.delivered(ticking));
        assertFalse(stream.present(pending));
    }

    @Test
    public void aColumnResendReplacesItsPendingLight() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 2));
        long changed = ChunkPos.pack(0, 0);
        long resent = ChunkPos.pack(1, 0);
        stream.markDelivered(changed);
        stream.markDelivered(resent);
        stream.lightChanged(changed, false, true, 1);
        stream.lightChanged(resent, false, true, 1);

        stream.changed(changed);
        stream.markDelivered(resent);

        assertTrue(stream.lightPlan(64, column -> true).isEmpty());
        assertTrue(stream.needs(changed));
    }

    @Test
    public void lightPlanPassesOverColumnsWhoseLightIsStillSettling() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 2));
        long settling = ChunkPos.pack(0, 0);
        long settled = ChunkPos.pack(2, 0);
        stream.markDelivered(settling);
        stream.markDelivered(settled);
        stream.lightChanged(settling, false, false, 0);
        stream.lightChanged(settled, false, false, 0);

        LongList lights = stream.lightPlan(1, column -> column != settling);

        assertEquals(1, lights.size());
        assertEquals(settled, lights.getLong(0));
    }

    @Test
    public void forgottenAndClearedColumnsDropTheirPendingLight() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 4));
        long leaving = ChunkPos.pack(4, 0);
        long kept = ChunkPos.pack(0, 0);
        stream.markDelivered(leaving);
        stream.markDelivered(kept);
        stream.lightChanged(leaving, false, true, 0);
        stream.lightChanged(kept, false, true, 0);

        stream.window(new RouteWindow(0, 0, 1), new RouteWindow(0, 0, 1), 0L);
        stream.forgets(RouteStream.FORGET_HYSTERESIS_TICKS);

        LongList lights = stream.lightPlan(64, column -> true);
        assertEquals(1, lights.size());
        assertEquals(kept, lights.getLong(0));
        stream.clear();
        assertTrue(stream.lightPlan(64, column -> true).isEmpty());
    }

    @Test
    public void clearDropsPendingLightWaits() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 2));
        CompletableFuture<Void> stale = new CompletableFuture<>();
        AtomicInteger requests = new AtomicInteger();

        assertFalse(stream.lightSettled(KEY, key -> {
            requests.incrementAndGet();
            return stale;
        }));
        stream.clear();

        assertTrue(stream.lightSettled(KEY, key -> {
            requests.incrementAndGet();
            return CompletableFuture.completedFuture(null);
        }));
        assertEquals(2, requests.get());
    }

    @Test
    public void lightSectionsOutsideTheLevelsLightRangeAreNotRelayed() {
        assertFalse(RemoteRoutes.lightSectionInRange(-1, 18));
        assertTrue(RemoteRoutes.lightSectionInRange(0, 18));
        assertTrue(RemoteRoutes.lightSectionInRange(17, 18));
        assertFalse(RemoteRoutes.lightSectionInRange(18, 18));
    }
}
