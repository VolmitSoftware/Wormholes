package art.arcane.wormholes.modded.seamless;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

import java.util.IdentityHashMap;
import java.util.Map;

/** Holders of each arrival ticket, so routes and handovers landing on the same column share one level ticket. */
final class ArrivalTicketCounts<L> {
    private final Map<L, Long2IntOpenHashMap> counts = new IdentityHashMap<>();

    /** Returns true for the column's first holder, which adds the level ticket. */
    boolean hold(L level, long key) {
        return counts.computeIfAbsent(level, ignored -> new Long2IntOpenHashMap()).addTo(key, 1) == 0;
    }

    /** Returns true for the column's last holder, which removes the level ticket. */
    boolean release(L level, long key) {
        Long2IntOpenHashMap held = counts.get(level);
        if (held == null || !held.containsKey(key)) {
            return false;
        }
        if (held.addTo(key, -1) > 1) {
            return false;
        }
        held.remove(key);
        if (held.isEmpty()) {
            counts.remove(level);
        }
        return true;
    }

    void clear() {
        counts.clear();
    }
}
