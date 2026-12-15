package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.world.ArrivalTerrainUpdates;
import net.minecraft.client.SectionUpdateTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SectionUpdateTracker.class)
public abstract class ArrivalTerrainUpdatesMixin implements ArrivalTerrainUpdates {
    @Unique private long wormholes$terrainRevision;
    @Unique private long[] wormholes$columnRevisions;

    // Keep the most recent edit in each 32x32 slot. Coordinates that alias can only
    // cause an extra scan, never hide a newer edit. No allocation for unobserved worlds.
    @Unique
    private static int wormholes$columnSlot(int x, int z) {
        return (x & 31) | ((z & 31) << 5);
    }

    @Inject(method = "setDirty", at = @At("HEAD"))
    private void wormholes$terrainChanged(int x, int y, int z, boolean player, CallbackInfo callback) {
        wormholes$terrainRevision++;
        if (wormholes$columnRevisions != null) {
            wormholes$columnRevisions[wormholes$columnSlot(x, z)] = wormholes$terrainRevision;
        }
    }

    @Override
    public long wormholes$terrainRevision() {
        if (wormholes$columnRevisions == null) {
            wormholes$columnRevisions = new long[32 * 32];
        }
        return wormholes$terrainRevision;
    }

    @Override
    public boolean wormholes$columnUnchanged(int x, int z, long since) {
        return wormholes$columnRevisions != null && wormholes$columnRevisions[wormholes$columnSlot(x, z)] <= since;
    }
}
