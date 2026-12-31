package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.sodium.RegionViewLists;
import art.arcane.wormholes.modded.client.render.sodium.SodiumLayers;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import me.jellysquid.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Gives every open portal view its own render list in a region. */
@Pseudo
@Mixin(value = RenderRegion.class, remap = false)
public abstract class SodiumRegionViewsMixin {
    @Unique private RegionViewLists wormholes$views;

    @ModifyReturnValue(method = "getRenderList", at = @At("RETURN"))
    private ChunkRenderList wormholes$viewList(ChunkRenderList base) {
        int slot = SodiumLayers.slot();
        if (slot == 0) {
            return base;
        }
        if (wormholes$views == null) {
            wormholes$views = new RegionViewLists((RenderRegion) (Object) this);
        }
        return wormholes$views.list(slot);
    }
}
