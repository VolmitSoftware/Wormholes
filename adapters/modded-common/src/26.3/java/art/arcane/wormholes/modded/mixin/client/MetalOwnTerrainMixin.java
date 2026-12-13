package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.metal.MetalOwnTerrain;
import art.arcane.wormholes.modded.client.render.metal.MetalTerrainStore;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Metal Shaders' one terrain store, shared by every world renderer through {@link MetalTerrainStore}: a publish into a
 * slot of a renderer that is not rendering is cleared in the same call, and the store wipes itself only when the renderer
 * being torn down is the last one with slots.
 */
@Pseudo
@Mixin(targets = "mcopt.metal.own.OwnTerrain", remap = false)
public abstract class MetalOwnTerrainMixin implements MetalOwnTerrain {
    @Shadow
    public abstract void published(int slot, Object mesh, int x, int y, int z, long uploadedMs);

    @Shadow
    public abstract void cleared(int slot);

    @Inject(method = "published", at = @At("HEAD"))
    private void wormholes$enterPublish(int slot, Object mesh, int x, int y, int z, long uploadedMs, CallbackInfo ci) {
        MetalTerrainStore.publishing(this);
    }

    @Inject(method = "published", at = @At("RETURN"))
    private void wormholes$clearHidden(int slot, Object mesh, int x, int y, int z, long uploadedMs, CallbackInfo ci) {
        MetalTerrainStore.published(slot);
    }

    @Inject(method = "disposeAll", at = @At("HEAD"), cancellable = true)
    private void wormholes$keepOtherWorlds(CallbackInfo ci) {
        if (!MetalTerrainStore.wipes()) {
            ci.cancel();
        }
    }

    @Override
    public void wormholes$publish(int slot, Object mesh, int x, int y, int z, long uploadedMs) {
        published(slot, mesh, x, y, z, uploadedMs);
    }

    @Override
    public void wormholes$clear(int slot) {
        cleared(slot);
    }
}
