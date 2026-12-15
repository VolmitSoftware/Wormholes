package art.arcane.wormholes.modded.seamless;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;

public final class HeldChunks {
    private LongOpenHashSet delivered = new LongOpenHashSet();
    private final Long2LongOpenHashMap heldAt = new Long2LongOpenHashMap();
    private final LongOpenHashSet stale = new LongOpenHashSet();

    public void sent(long key) {
        delivered.add(key);
        heldAt.remove(key);
        stale.remove(key);
    }

    public boolean delivered(long key) {
        return delivered.contains(key);
    }

    public void hold(long key, long nanos) {
        heldAt.put(key, nanos);
        delivered.add(key);
        stale.remove(key);
    }

    public void holdStale(long key, long nanos) {
        heldAt.put(key, nanos);
        delivered.add(key);
        stale.add(key);
    }

    public void release(long key) {
        delivered.remove(key);
        heldAt.remove(key);
        stale.remove(key);
    }

    public void clear() {
        delivered.clear();
        heldAt.clear();
        stale.clear();
    }

    /**
     * The pending queue only contains chunks that are ready to send. Transfer positive evidence of
     * prior sends to the return route, including inherited columns that never went through that queue.
     */
    public Departure depart(LongSet pending) {
        if (!pending.isEmpty() && !delivered.isEmpty()) {
            boolean fewerPending = pending.size() <= delivered.size();
            LongSet lookup = fewerPending ? delivered : pending;
            LongIterator keys = (fewerPending ? pending : delivered).iterator();
            while (keys.hasNext()) {
                long key = keys.nextLong();
                if (lookup.contains(key)) {
                    stale.add(key);
                }
            }
        }
        LongSet sent = delivered;
        delivered = new LongOpenHashSet(sent.size());
        LongSet refresh = stale.isEmpty() ? LongSets.EMPTY_SET : stale.clone();
        heldAt.clear();
        stale.clear();
        return new Departure(LongSets.unmodifiable(sent), LongSets.unmodifiable(refresh));
    }

    public record Departure(LongSet sent, LongSet refresh) {
    }

    public Ready ready(long key, boolean changed, long changedAt) {
        if (!heldAt.containsKey(key)) {
            return Ready.SEND;
        }
        long held = heldAt.remove(key);
        boolean refresh = stale.remove(key) || changed && changedAt - held >= 0L;
        return refresh ? Ready.REFRESH : Ready.SKIP;
    }

    public enum Ready {
        SEND,
        SKIP,
        REFRESH
    }
}
