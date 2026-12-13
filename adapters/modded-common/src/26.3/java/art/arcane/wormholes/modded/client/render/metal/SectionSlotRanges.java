package art.arcane.wormholes.modded.client.render.metal;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Disjoint, packed ranges of section slots, one per owner. Metal Shaders keys its one terrain store by
 * {@code RenderSection.index}, so every world renderer's sections are numbered from their own range: the first renderer
 * keeps vanilla's indices from 0, and each further one starts in the first gap that holds it. Not thread safe.
 */
final class SectionSlotRanges<K> {
    private final TreeMap<Integer, Range<K>> byBase = new TreeMap<Integer, Range<K>>();
    private final Map<K, Range<K>> byOwner = new IdentityHashMap<K, Range<K>>();

    /** Gives {@code owner} the first free run of {@code size} slots and returns its first slot. */
    int allocate(K owner, int size) {
        if (size <= 0) {
            throw new IllegalArgumentException("a section slot range needs at least one slot, not " + size);
        }
        if (byOwner.containsKey(owner)) {
            throw new IllegalStateException("this renderer already holds slots " + byOwner.get(owner));
        }
        int base = 0;
        for (Range<K> range : byBase.values()) {
            if (range.base - base >= size) {
                break;
            }
            base = range.base + range.size;
        }
        Range<K> range = new Range<K>(owner, base, size);
        byBase.put(base, range);
        byOwner.put(owner, range);
        return base;
    }

    void release(K owner) {
        Range<K> range = byOwner.remove(owner);
        if (range != null) {
            byBase.remove(range.base);
        }
    }

    /** The owner of the range holding {@code slot}, or null when no live range holds it. */
    K owner(int slot) {
        Map.Entry<Integer, Range<K>> entry = byBase.floorEntry(slot);
        if (entry == null) {
            return null;
        }
        Range<K> range = entry.getValue();
        return slot < range.base + range.size ? range.owner : null;
    }

    int base(K owner) {
        return held(owner).base;
    }

    int size(K owner) {
        return held(owner).size;
    }

    List<K> owners() {
        List<K> owners = new ArrayList<K>(byBase.size());
        for (Range<K> range : byBase.values()) {
            owners.add(range.owner);
        }
        return owners;
    }

    /** Whether no live range belongs to anyone but {@code owner}; with a null owner, whether no range is live at all. */
    boolean onlyHeldBy(K owner) {
        for (Range<K> range : byBase.values()) {
            if (range.owner != owner) {
                return false;
            }
        }
        return true;
    }

    private Range<K> held(K owner) {
        Range<K> range = byOwner.get(owner);
        if (range == null) {
            throw new IllegalStateException("this renderer holds no section slots");
        }
        return range;
    }

    private record Range<K>(K owner, int base, int size) {
        @Override
        public String toString() {
            return base + ".." + (base + size - 1);
        }
    }
}
