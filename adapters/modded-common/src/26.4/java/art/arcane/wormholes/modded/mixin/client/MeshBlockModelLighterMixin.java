package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.PortalTerrainLighting;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.QuadInstance;
import net.minecraft.client.renderer.block.BlockModelLighter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockModelLighter.class)
public abstract class MeshBlockModelLighterMixin {
    @WrapOperation(method = "prepareQuadAmbientOcclusion", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/QuadInstance;setBrightness(IS)V"))
    private void wormholes$separateAmbientOcclusion(QuadInstance quad, int vertex, short brightness, Operation<Void> original) {
        original.call(quad, vertex, PortalTerrainLighting.ambientBrightness(vertex, brightness));
    }

    @Inject(method = "getDirectionalBrightness", at = @At("RETURN"), cancellable = true)
    private static void wormholes$workerDirectionalShading(CallbackInfoReturnable<Float> callback) {
        if (PortalTerrainLighting.current() != null) {
            callback.setReturnValue(PortalTerrainLighting.directionalBrightness(callback.getReturnValue()));
        }
    }
}
