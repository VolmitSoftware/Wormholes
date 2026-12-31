package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.gpu.device.batch.MultiDrawBatch;

import java.util.Collection;

/** Keeps the version-specific type of Sodium's draw batches out of the shared classes. */
public record SodiumDrawBatch(MultiDrawBatch batch) {
    static SodiumDrawBatch create(int capacity) {
        return new SodiumDrawBatch(MultiDrawBatch.newBatch(capacity));
    }

    public static void clearAll(Collection<?> cached) {
        for (Object batch : cached) {
            ((MultiDrawBatch) batch).clear();
        }
    }

    void clear() {
        batch.clear();
    }

    void delete() {
        batch.delete();
    }
}
