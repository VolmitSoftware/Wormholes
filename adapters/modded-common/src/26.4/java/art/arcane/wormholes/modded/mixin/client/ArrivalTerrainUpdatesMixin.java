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

    @Inject(method = "setDirty", at = @At("HEAD"))
    private void wormholes$terrainChanged(int x, int y, int z, boolean player, CallbackInfo callback) {
        wormholes$terrainRevision++;
    }

    @Override
    public long wormholes$terrainRevision() {
        return wormholes$terrainRevision;
    }
}
