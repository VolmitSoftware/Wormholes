package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GameRenderer.class)
public abstract class IrisPortalTargetMixin {
    @ModifyReturnValue(method = "mainRenderTarget", at = @At("RETURN"))
    private RenderTarget wormholes$viewTarget(RenderTarget main) {
        RenderTarget target = PortalStencilRenderer.instance().viewTarget();
        return target == null ? main : target;
    }
}
