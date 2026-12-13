package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.PortalTerrainLighting;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caffeinemc.mods.sodium.client.render.frapi.render.NonTerrainBlockRenderContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Sodium's Fabric renderer bakes smooth lighting into the colour of the quads it hands a view's mesher; under a pack that
 * reads AO from the vertex alpha, the view's quads carry it there instead, as Sodium's own chunk meshes do.
 */
@Pseudo
@Mixin(value = NonTerrainBlockRenderContext.class, remap = false)
public abstract class SodiumMeshAmbientOcclusionMixin {
    @WrapOperation(method = "shadeQuad", at = @At(value = "INVOKE",
        target = "Lnet/caffeinemc/mods/sodium/api/util/ColorARGB;mulRGB(IF)I"))
    private int wormholes$separateAmbientOcclusion(int color, float brightness, Operation<Integer> original) {
        return PortalTerrainLighting.separateAo() ? PortalTerrainLighting.ambientAlpha(color, brightness) : original.call(color, brightness);
    }
}
