package art.arcane.wormholes.network;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Inbound terrain for one link. The reader hands raw terrain frames here and goes straight back to the
 * socket; frames decode in parallel on {@link NetworkWorkers}, a router takes them back in arrival order
 * and splits each by view onto {@link InboundLanes}. Admission is bounded by bytes and frames: past the
 * bound the reader waits (backpressure on terrain only, since control never enters this path). Consumed
 * bytes are returned to the sender as terrain credit when the link negotiated it.
 */
final class TerrainInbound {
    static final int WINDOW_BYTES = 8 * 1024 * 1024;
    static final int MAX_OUTSTANDING_BYTES = WINDOW_BYTES + WireCodec.MAX_FRAME_BYTES;
    static final int MAX_OUTSTANDING_FRAMES = 4096;
    static final int CREDIT_RETURN_BYTES = WINDOW_BYTES / 4;
    static final int DECODE_AHEAD = Math.max(16, NetworkWorkers.PARALLELISM * 4);

    private static final Logger LOG = Logger.getLogger("Wormholes");
    private static final long POLL_MILLIS = 250L;
    private static final ThreadLocal<TerrainInbound> RUNNING = new ThreadLocal<>();

    interface Sink {
        void deliver(WireMessage message);

        void fail(String reason);
    }

    private final String peerName;
    private final InboundLanes lanes;
    private final WireCompression compression;
    private final WireCodec.PayloadSampler sampler;
    private final Sink sink;
    private final LongConsumer creditSink;
    private final ArrayBlockingQueue<Pending> ordered = new ArrayBlockingQueue<>(DECODE_AHEAD);
    private final ReentrantLock budgetLock = new ReentrantLock();
    private final Condition budgetFreed = budgetLock.newCondition();
    private final AtomicInteger executing = new AtomicInteger();
    private final Object quiescence = new Object();
    private long outstandingBytes;
    private int outstandingFrames;
    private long pendingCredit;
    private volatile boolean closed;
    private volatile Thread router;

    TerrainInbound(String peerName, InboundLanes lanes, WireCompression compression, WireCodec.PayloadSampler sampler,
                   Sink sink, LongConsumer creditSink) {
        this.peerName = peerName;
        this.lanes = lanes;
        this.compression = compression;
        this.sampler = sampler;
        this.sink = sink;
        this.creditSink = creditSink;
    }

    void start(String remote) {
        Thread thread = Thread.ofVirtual().name("Wormholes-Net-Terrain-" + remote).unstarted(this::route);
        router = thread;
        thread.start();
    }

    /** Called by the link reader; blocks while the admission budget is spent. False once the link closed. */
    boolean submit(WireCodec.RawFrame frame) throws InterruptedException {
        int bytes = frame.wireBytes();
        if (!acquire(bytes)) {
            return false;
        }
        Pending pending = new Pending(bytes, decodeAsync(frame));
        while (!ordered.offer(pending, POLL_MILLIS, TimeUnit.MILLISECONDS)) {
            if (closed) {
                return false;
            }
        }
        return !closed;
    }

    void close() {
        closed = true;
        budgetLock.lock();
        try {
            budgetFreed.signalAll();
        } finally {
            budgetLock.unlock();
        }
        ordered.clear();
    }

    /** Waits until no terrain task of this link is running, ignoring the calling thread's own task. */
    boolean awaitQuiescent(long millis) {
        int self = RUNNING.get() == this ? 1 : 0;
        long deadline = System.currentTimeMillis() + Math.max(0L, millis);
        synchronized (quiescence) {
            while (executing.get() > self) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0L) {
                    return false;
                }
                try {
                    quiescence.wait(remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return true;
    }

    Thread routerThread() {
        return router;
    }

    long outstandingBytes() {
        budgetLock.lock();
        try {
            return outstandingBytes;
        } finally {
            budgetLock.unlock();
        }
    }

    int outstandingFrames() {
        budgetLock.lock();
        try {
            return outstandingFrames;
        } finally {
            budgetLock.unlock();
        }
    }

    private boolean acquire(int bytes) throws InterruptedException {
        budgetLock.lock();
        try {
            while (!closed && outstandingFrames > 0
                && (outstandingBytes + bytes > MAX_OUTSTANDING_BYTES || outstandingFrames >= MAX_OUTSTANDING_FRAMES)) {
                budgetFreed.await(POLL_MILLIS, TimeUnit.MILLISECONDS);
            }
            if (closed) {
                return false;
            }
            outstandingBytes += bytes;
            outstandingFrames++;
            return true;
        } finally {
            budgetLock.unlock();
        }
    }

    private void release(int bytes) {
        long grant = 0L;
        budgetLock.lock();
        try {
            outstandingBytes -= bytes;
            outstandingFrames--;
            pendingCredit += bytes;
            if (pendingCredit >= CREDIT_RETURN_BYTES || outstandingFrames == 0) {
                grant = pendingCredit;
                pendingCredit = 0L;
            }
            budgetFreed.signalAll();
        } finally {
            budgetLock.unlock();
        }
        if (grant > 0L && !closed) {
            creditSink.accept(grant);
        }
    }

    private CompletableFuture<WireMessage> decodeAsync(WireCodec.RawFrame frame) {
        CompletableFuture<WireMessage> future = new CompletableFuture<>();
        Runnable decode = () -> {
            try {
                future.complete(WireCodec.decodeBody(frame.type(), frame.body(), compression, sampler));
            } catch (IOException | RuntimeException e) {
                future.completeExceptionally(e);
            }
        };
        if (!NetworkWorkers.tryExecute(decode)) {
            decode.run();
        }
        return future;
    }

    private void route() {
        try {
            while (!closed) {
                Pending pending = ordered.poll(POLL_MILLIS, TimeUnit.MILLISECONDS);
                if (pending == null || closed) {
                    continue;
                }
                WireMessage message;
                try {
                    message = pending.decoded.get();
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    sink.fail(cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage());
                    return;
                }
                List<TerrainTraffic.Part> parts = TerrainTraffic.partition(message);
                Ticket ticket = new Ticket(pending.bytes, parts.size());
                for (TerrainTraffic.Part part : parts) {
                    WireMessage piece = part.message();
                    lanes.execute(peerName, part.viewKey(), () -> run(piece, ticket));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void run(WireMessage message, Ticket ticket) {
        executing.incrementAndGet();
        RUNNING.set(this);
        try {
            if (!closed) {
                sink.deliver(message);
            }
        } catch (RuntimeException e) {
            LOG.log(Level.SEVERE, "net: terrain handler failed for " + peerName, e);
            sink.fail(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        } finally {
            RUNNING.remove();
            executing.decrementAndGet();
            if (closed) {
                synchronized (quiescence) {
                    quiescence.notifyAll();
                }
            }
            if (ticket.partDone()) {
                release(ticket.bytes);
            }
        }
    }

    private record Pending(int bytes, CompletableFuture<WireMessage> decoded) {
    }

    private static final class Ticket {
        private final int bytes;
        private final AtomicInteger remaining;

        private Ticket(int bytes, int parts) {
            this.bytes = bytes;
            this.remaining = new AtomicInteger(parts);
        }

        private boolean partDone() {
            return remaining.decrementAndGet() == 0;
        }
    }
}
