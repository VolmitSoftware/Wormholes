package art.arcane.wormholes.network;

import art.arcane.wormholes.network.replication.ChunkHashProbe;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Terrain-class traffic: per-view stream data that may queue behind other terrain but never in front of
 * control frames. Each message is keyed by the view (portal) it feeds, so every ordering the receivers
 * rely on (stream sequence, bulk before its VIEW_BULK_COMPLETE, entity deltas, hash probes after the
 * diffs they check) holds within one key.
 */
final class TerrainTraffic {
    private TerrainTraffic() {
    }

    record Part(UUID viewKey, WireMessage message) {
    }

    static boolean isTerrain(WireMessageType type) {
        return switch (type) {
            case VIEW_ENTITIES, VIEW_ENTITY_ANIMATION, CHUNK_HASH_PROBE, CHUNK_BULK, CHUNK_DIFF, VIEW_BULK_COMPLETE -> true;
            default -> false;
        };
    }

    /** Splits a terrain message into one message per view, keeping each view's items in arrival order. */
    static List<Part> partition(WireMessage message) {
        return switch (message) {
            case WireMessage.ChunkBulkBatch bulk -> split(bulk.chunks(), chunk -> chunk.stream().portalId(),
                WireMessage.ChunkBulkBatch::new, message);
            case WireMessage.ChunkDiff diff -> split(diff.batches(), batch -> batch.stream().portalId(),
                WireMessage.ChunkDiff::new, message);
            case WireMessage.ChunkHashProbeMessage probe -> split(probe.probe().entries(), entry -> entry.stream().portalId(),
                entries -> new WireMessage.ChunkHashProbeMessage(new ChunkHashProbe(entries)), message);
            case WireMessage.ViewEntities entities -> List.of(new Part(entities.portalId(), message));
            case WireMessage.ViewEntityAnimation animation -> List.of(new Part(animation.portalId(), message));
            case WireMessage.ViewBulkComplete complete -> List.of(new Part(complete.portalId(), message));
            default -> List.of(new Part(null, message));
        };
    }

    private static <T> List<Part> split(List<T> items, Function<T, UUID> keyOf, Function<List<T>, WireMessage> rebuild,
                                        WireMessage original) {
        if (items.isEmpty()) {
            return List.of(new Part(null, original));
        }
        UUID first = keyOf.apply(items.getFirst());
        boolean uniform = true;
        for (T item : items) {
            if (!first.equals(keyOf.apply(item))) {
                uniform = false;
                break;
            }
        }
        if (uniform) {
            return List.of(new Part(first, original));
        }
        Map<UUID, List<T>> groups = new LinkedHashMap<>();
        for (T item : items) {
            groups.computeIfAbsent(keyOf.apply(item), ignored -> new ArrayList<>()).add(item);
        }
        List<Part> parts = new ArrayList<>(groups.size());
        for (Map.Entry<UUID, List<T>> group : groups.entrySet()) {
            parts.add(new Part(group.getKey(), rebuild.apply(List.copyOf(group.getValue()))));
        }
        return parts;
    }
}
