package art.arcane.wormholes.modded.seamless;

import org.junit.Test;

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
}
