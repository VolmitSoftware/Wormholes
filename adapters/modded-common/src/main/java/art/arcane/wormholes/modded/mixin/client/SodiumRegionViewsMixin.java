package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.sodium.RegionViewLists;
import art.arcane.wormholes.modded.client.render.sodium.SodiumDrawBatch;
import art.arcane.wormholes.modded.client.render.sodium.SodiumLayers;
import art.arcane.wormholes.modded.client.render.sodium.SodiumPortalRegion;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

/**
 * Gives every open portal view its own render list and draw batches in a region. Iris redirects Sodium's invalidations to
 * its {@code iris$} methods, so those are hooked too. They exist only once its mixin is merged, hence the default priority.
 */
@Pseudo
@Mixin(value = RenderRegion.class, remap = false)
public abstract class SodiumRegionViewsMixin implements SodiumPortalRegion {
    @Shadow @Final private ChunkRenderList renderList;
    @Shadow @Final private Map<TerrainRenderPass, ?> cachedBatches;
    @Unique private RegionViewLists wormholes$views;

    @ModifyReturnValue(method = "getRenderList", at = @At("RETURN"))
    private ChunkRenderList wormholes$viewList(ChunkRenderList base) {
        int slot = SodiumLayers.slot();
        return slot > 0 ? wormholes$views().list(slot, base) : base;
    }

    @Inject(method = "getCachedBatch", at = @At("HEAD"), cancellable = true)
    private void wormholes$viewBatch(TerrainRenderPass pass, CallbackInfoReturnable<Object> callback) {
        int slot = SodiumLayers.slot();
        if (slot > 0) {
            callback.setReturnValue(wormholes$views().batch(slot, renderList, pass));
        }
    }

    @Inject(method = {"clearAllCachedBatches", "iris$forceClearAllBatches"}, at = @At("HEAD"))
    private void wormholes$geometryChanged(CallbackInfo callback) {
        if (wormholes$views != null) {
            wormholes$views.geometryChanged();
        }
    }

    @Inject(method = {"clearCachedBatchFor", "iris$forceClearBatchFor"}, at = @At("HEAD"))
    private void wormholes$passChanged(TerrainRenderPass pass, CallbackInfo callback) {
        if (wormholes$views != null) {
            wormholes$views.passChanged(pass);
        }
    }

    @Inject(method = "delete", at = @At("TAIL"))
    private void wormholes$deleteViews(CallbackInfo callback) {
        if (wormholes$views != null) {
            wormholes$views.delete();
            wormholes$views = null;
        }
    }

    @Override
    public void wormholes$listChanged(ChunkRenderList list) {
        if (wormholes$views == null || !wormholes$views.listChanged(list)) {
            SodiumDrawBatch.clearAll(cachedBatches.values());
        }
    }

    @Unique
    private RegionViewLists wormholes$views() {
        if (wormholes$views == null) {
            wormholes$views = new RegionViewLists((RenderRegion) (Object) this);
        }
        return wormholes$views;
    }
}
