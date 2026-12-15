package art.arcane.wormholes.modded.client.render;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/** Preserve stream iteration order without walking unrelated trees for each reflection. */
final class PortalChildren<T> {
    private final Int2ObjectOpenHashMap<List<T>> branches = new Int2ObjectOpenHashMap<>();
    private final Iterable<T> streams;
    private final ToIntFunction<T> parentKey;
    private boolean indexed;

    PortalChildren(Iterable<T> streams, ToIntFunction<T> parentKey) {
        this.streams = streams;
        this.parentKey = parentKey;
    }

    void invalidate() {
        if (indexed) {
            branches.clear();
            indexed = false;
        }
    }

    List<T> of(int key) {
        if (!indexed) {
            for (T stream : streams) {
                int parent = parentKey.applyAsInt(stream);
                if (parent != 0) {
                    branches.computeIfAbsent(parent, ignored -> new ArrayList<>(2)).add(stream);
                }
            }
            indexed = true;
        }
        return branches.getOrDefault(key, List.of());
    }
}
