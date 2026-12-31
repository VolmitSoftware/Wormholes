package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.gl.device.MultiDrawBatch;

import java.util.Collection;

/** Keeps the version-specific type of Sodium's draw batches out of the shared classes. */
public record SodiumDrawBatch(MultiDrawBatch batch) {
    static SodiumDrawBatch create(int capacity) {
        return new SodiumDrawBatch(new MultiDrawBatch(capacity));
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
