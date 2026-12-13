package art.arcane.wormholes.modded.seamless;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.function.Consumer;

/**
 * Keeps the arrival route's chunk leases after a crossing until the player's own tickets have covered the same chunks, so
 * the arrival level's ticket levels do not change at the crossing tick.
 */
final class HandoverLeases<T> {
    private final ArrayDeque<Batch<T>> batches = new ArrayDeque<>();
    private final Consumer<T> release;

    HandoverLeases(Consumer<T> release) {
        this.release = release;
    }

    void hold(Collection<T> leases, long until) {
        if (!leases.isEmpty()) {
            batches.addLast(new Batch<>(leases, until));
        }
    }

    void expire(long tick) {
        while (!batches.isEmpty() && batches.peekFirst().until() <= tick) {
            release(batches.pollFirst());
        }
    }

    void close() {
        while (!batches.isEmpty()) {
            release(batches.pollFirst());
        }
    }

    private void release(Batch<T> batch) {
        for (T lease : batch.leases()) {
            release.accept(lease);
        }
    }

    private record Batch<T>(Collection<T> leases, long until) {
    }
}
