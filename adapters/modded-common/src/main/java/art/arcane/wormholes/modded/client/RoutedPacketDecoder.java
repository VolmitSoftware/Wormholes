package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.network.client.TravelMessage;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectSortedMap;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

final class RoutedPacketDecoder {
    static final long MAX_PENDING_BYTES = 16L << 20;

    private final Int2ObjectOpenHashMap<Handle> handles = new Int2ObjectOpenHashMap<>();
    private long pendingBytes;

    List<byte[]> accept(TravelMessage.RoutedPacket fragment) {
        Handle handle = handles.computeIfAbsent(fragment.levelHandle(), ignored -> new Handle());
        if (fragment.sequence() <= handle.lastSequence) {
            return List.of();
        }
        Assembly assembly = handle.assemblies.get(fragment.sequence());
        if (assembly == null) {
            if (pendingBytes + fragment.totalBytes() > MAX_PENDING_BYTES) {
                throw new IllegalArgumentException("Routed packets for level " + fragment.levelHandle() + " exceed "
                    + MAX_PENDING_BYTES + " pending bytes");
            }
            if (fragment.fragmentCount() == 1 && handle.assemblies.isEmpty()) {
                handle.lastSequence = fragment.sequence();
                return List.of(fragment.payload());
            }
            assembly = new Assembly(fragment);
            handle.assemblies.put(fragment.sequence(), assembly);
            pendingBytes += fragment.totalBytes();
        }
        assembly.add(fragment);
        return release(handle);
    }

    int lastSequence(int levelHandle) {
        Handle handle = handles.get(levelHandle);
        return handle == null ? -1 : handle.lastSequence;
    }

    void forget(int levelHandle) {
        Handle handle = handles.remove(levelHandle);
        if (handle != null) {
            for (Assembly assembly : handle.assemblies.values()) {
                pendingBytes -= assembly.payload.length;
            }
        }
    }

    void clear() {
        handles.clear();
        pendingBytes = 0L;
    }

    long pendingBytes() {
        return pendingBytes;
    }

    private List<byte[]> release(Handle handle) {
        List<byte[]> released = List.of();
        while (!handle.assemblies.isEmpty()) {
            int sequence = handle.assemblies.firstIntKey();
            Assembly first = handle.assemblies.get(sequence);
            if (first.remaining != 0) {
                break;
            }
            handle.assemblies.remove(sequence);
            pendingBytes -= first.payload.length;
            handle.lastSequence = sequence;
            if (released.isEmpty()) {
                released = new ArrayList<>(2);
            }
            released.add(first.payload);
        }
        return released;
    }

    private static final class Handle {
        private final Int2ObjectSortedMap<Assembly> assemblies = new Int2ObjectRBTreeMap<>();
        private int lastSequence = -1;
    }

    private static final class Assembly {
        private final byte[] payload;
        private final BitSet received;
        private int remaining;

        private Assembly(TravelMessage.RoutedPacket first) {
            payload = new byte[first.totalBytes()];
            remaining = first.fragmentCount();
            received = new BitSet(remaining);
        }

        private void add(TravelMessage.RoutedPacket fragment) {
            // Fragment count and offsets are fixed by the validated total byte length.
            if (fragment.totalBytes() != payload.length) {
                throw new IllegalArgumentException("Routed packet " + fragment.sequence() + " changed its fragment layout");
            }
            int index = fragment.fragmentIndex();
            if (!received.get(index)) {
                fragment.copyPayloadTo(payload);
                received.set(index);
                remaining--;
            }
        }
    }
}
