package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.WormholesClient;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Damps the view bobbing of the level near an opening. The hand bobs through the same method and keeps its full movement. */
@Mixin(GameRenderer.class)
public abstract class LevelBobMixin {
    @Unique private boolean wormholes$bobsLevel;

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/GameRenderer;bobView(Lcom/mojang/blaze3d/vertex/PoseStack;F)V"))
    private void wormholes$bobLevel(GameRenderer renderer, PoseStack pose, float partialTick, Operation<Void> original) {
        wormholes$bobsLevel = true;
        try {
            original.call(renderer, pose, partialTick);
        } finally {
            wormholes$bobsLevel = false;
        }
    }

    @WrapOperation(method = "bobView", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V"))
    private void wormholes$dampBobbing(PoseStack pose, float x, float y, float z, Operation<Void> original) {
        WormholesClient client = wormholes$bobsLevel ? WormholesClient.instance() : null;
        float share = client == null ? 1.0F : (float) client.seamlessTravel().view().bobFactor();
        original.call(pose, x * share, y * share, z);
    }
}
