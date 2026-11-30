package art.arcane.wormholes.network.replication;

import java.util.concurrent.atomic.AtomicLong;

public final class ViewMemoryBudget {
    private static final long HEAP_SHARE_DIVISOR = 4L;

    private final long maxBytes;
    private final AtomicLong retainedBytes = new AtomicLong();

    public ViewMemoryBudget(long maxBytes) {
        this.maxBytes = Math.max(0L, maxBytes);
    }

    public static long heapShare() {
        return Runtime.getRuntime().maxMemory() / HEAP_SHARE_DIVISOR;
    }

    public long maxBytes() {
        return maxBytes;
    }

    public long retainedBytes() {
        return retainedBytes.get();
    }

    public void add(long delta) {
        if (delta != 0L) {
            retainedBytes.addAndGet(delta);
        }
    }

    public boolean full() {
        return retainedBytes.get() >= maxBytes;
    }

    public double pressure() {
        return maxBytes == 0L ? 1.0D : (double) retainedBytes.get() / (double) maxBytes;
    }
}
