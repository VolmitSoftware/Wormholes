package art.arcane.wormholes.modded.seamless;

import org.junit.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LightSettleTest {
    @Test
    public void unchangedColumnIsSettledWithoutWaitingForLight() {
        LightSettle settle = new LightSettle();
        AtomicInteger requests = new AtomicInteger();

        assertTrue(settle.settled(() -> {
            requests.incrementAndGet();
            return new CompletableFuture<Void>();
        }));
        assertEquals(0, requests.get());
    }

    @Test
    public void changedColumnWaitsOnceForThePendingLight() {
        LightSettle settle = new LightSettle();
        CompletableFuture<Void> pending = new CompletableFuture<>();
        AtomicInteger requests = new AtomicInteger();
        Supplier<CompletableFuture<?>> light = () -> {
            requests.incrementAndGet();
            return pending;
        };
        settle.changed();

        assertFalse(settle.settled(light));
        assertFalse(settle.settled(light));
        pending.complete(null);
        assertTrue(settle.settled(light));
        assertTrue(settle.settled(light));
        assertEquals(1, requests.get());
    }

    @Test
    public void changeWhileWaitingWaitsForTheLaterLight() {
        LightSettle settle = new LightSettle();
        CompletableFuture<Void> first = new CompletableFuture<>();
        CompletableFuture<Void> second = new CompletableFuture<>();
        AtomicInteger requests = new AtomicInteger();
        Supplier<CompletableFuture<?>> light = () -> requests.incrementAndGet() == 1 ? first : second;
        settle.changed();
        assertFalse(settle.settled(light));

        settle.changed();
        first.complete(null);

        assertFalse(settle.settled(light));
        second.complete(null);
        assertTrue(settle.settled(light));
        assertEquals(2, requests.get());
    }
}
