package art.arcane.wormholes.network;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Striped serial executors for inbound terrain. A task's stripe is a stable hash of (peer, view), so all
 * work for one view of one peer runs in submission order on one stripe while different views run in
 * parallel. Stripe queues are bounded by each connection's terrain admission budget, not here.
 */
final class InboundLanes {
    private static final Logger LOG = Logger.getLogger("Wormholes");
    private static final int DRAIN_BATCH = 64;

    private final Lane[] lanes;

    InboundLanes() {
        this(NetworkWorkers.PARALLELISM * 4);
    }

    InboundLanes(int stripes) {
        if (stripes <= 0) {
            throw new IllegalArgumentException("stripes must be positive");
        }
        lanes = new Lane[stripes];
        for (int i = 0; i < stripes; i++) {
            lanes[i] = new Lane();
        }
    }

    int stripes() {
        return lanes.length;
    }

    int stripeOf(String peerName, UUID viewKey) {
        int hash = Objects.hashCode(peerName) * 31 + Objects.hashCode(viewKey);
        hash ^= hash >>> 16;
        hash *= 0x45d9f3b;
        hash ^= hash >>> 16;
        return Math.floorMod(hash, lanes.length);
    }

    void execute(String peerName, UUID viewKey, Runnable task) {
        lanes[stripeOf(peerName, viewKey)].submit(task);
    }

    private static final class Lane implements Runnable {
        private final ConcurrentLinkedQueue<Runnable> tasks = new ConcurrentLinkedQueue<>();
        private final AtomicBoolean scheduled = new AtomicBoolean();

        void submit(Runnable task) {
            tasks.add(task);
            schedule();
        }

        private void schedule() {
            while (!tasks.isEmpty() && scheduled.compareAndSet(false, true)) {
                if (NetworkWorkers.tryExecute(this)) {
                    return;
                }
                drainBatch();
            }
        }

        @Override
        public void run() {
            try {
                drainBatch();
            } finally {
                schedule();
            }
        }

        private void drainBatch() {
            try {
                for (int i = 0; i < DRAIN_BATCH; i++) {
                    Runnable task = tasks.poll();
                    if (task == null) {
                        return;
                    }
                    try {
                        task.run();
                    } catch (RuntimeException e) {
                        LOG.log(Level.SEVERE, "net: inbound terrain task failed", e);
                    }
                }
            } finally {
                scheduled.set(false);
            }
        }
    }
}
