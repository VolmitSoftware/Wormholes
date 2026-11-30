package art.arcane.wormholes.network;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Platform threads for CPU-bound link work (frame decode, terrain apply, terrain pre-encode). Kept off the
 * virtual-thread scheduler so busy terrain cannot starve the link readers and writers that carry control
 * frames. Idle threads exit, so the pool needs no lifecycle of its own.
 */
final class NetworkWorkers {
    static final int PARALLELISM = Math.max(1, Runtime.getRuntime().availableProcessors());
    static final int QUEUE_CAPACITY = Math.max(4096, PARALLELISM * 512);
    private static final long IDLE_MILLIS = 30_000L;
    private static final ThreadPoolExecutor POOL = createPool();

    private NetworkWorkers() {
    }

    private static ThreadPoolExecutor createPool() {
        AtomicInteger counter = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "Wormholes-Net-Work-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        ThreadPoolExecutor pool = new ThreadPoolExecutor(PARALLELISM, PARALLELISM, IDLE_MILLIS, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(QUEUE_CAPACITY), factory, new ThreadPoolExecutor.AbortPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    /** False when the pool queue is full; the caller then does the work itself or skips optional work. */
    static boolean tryExecute(Runnable task) {
        try {
            POOL.execute(task);
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }
}
