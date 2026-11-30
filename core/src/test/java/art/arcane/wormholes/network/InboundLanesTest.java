package art.arcane.wormholes.network;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(30)
class InboundLanesTest {
    @Test
    void stripeCountScalesWithProcessors() {
        assertEquals(NetworkWorkers.PARALLELISM * 4, new InboundLanes().stripes());
    }

    @Test
    void tasksForOneViewRunInSubmissionOrderWhileViewsInterleave() throws InterruptedException {
        InboundLanes lanes = new InboundLanes();
        int views = 64;
        int perView = 500;
        List<UUID> keys = new ArrayList<>(views);
        Map<UUID, List<Integer>> observed = new ConcurrentHashMap<>();
        for (int i = 0; i < views; i++) {
            UUID key = UUID.randomUUID();
            keys.add(key);
            observed.put(key, Collections.synchronizedList(new ArrayList<>()));
        }
        CountDownLatch done = new CountDownLatch(views * perView);
        for (int sequence = 0; sequence < perView; sequence++) {
            for (UUID key : keys) {
                int value = sequence;
                lanes.execute("peer", key, () -> {
                    observed.get(key).add(value);
                    done.countDown();
                });
            }
        }

        assertTrue(done.await(20L, TimeUnit.SECONDS));
        for (UUID key : keys) {
            List<Integer> values = observed.get(key);
            assertEquals(perView, values.size());
            for (int i = 0; i < perView; i++) {
                assertEquals(i, values.get(i), "view " + key + " ran out of order");
            }
        }
    }

    @Test
    void differentStripesRunConcurrently() throws InterruptedException {
        Assumptions.assumeTrue(NetworkWorkers.PARALLELISM >= 2, "needs two worker threads");
        InboundLanes lanes = new InboundLanes(Math.max(2, NetworkWorkers.PARALLELISM * 4));
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        while (lanes.stripeOf("peer", first) == lanes.stripeOf("peer", second)) {
            second = UUID.randomUUID();
        }
        CountDownLatch secondRan = new CountDownLatch(1);
        AtomicInteger firstSawSecond = new AtomicInteger(-1);
        CountDownLatch firstDone = new CountDownLatch(1);
        lanes.execute("peer", first, () -> {
            try {
                firstSawSecond.set(secondRan.await(10L, TimeUnit.SECONDS) ? 1 : 0);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            firstDone.countDown();
        });
        lanes.execute("peer", second, secondRan::countDown);

        assertTrue(firstDone.await(15L, TimeUnit.SECONDS));
        assertEquals(1, firstSawSecond.get(), "a blocked view must not hold up another stripe");
    }
}
