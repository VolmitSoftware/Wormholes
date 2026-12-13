package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SkyRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 26.3 captures the sky target at construction. Metal selects its TAA target after the level swap. */
@Mixin(LevelRenderer.class)
abstract class MetalSkyTargetMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private void wormholes$bindSkyTarget(CallbackInfo ci) {
        SkyRenderer sky = ((LevelRenderer) (Object) this).skyRenderer();
        if (sky != null) {
            ClientWorldSkyAccess access = (ClientWorldSkyAccess) sky;
            RenderTarget target = ClientRenderAccess.mainTarget(Minecraft.getInstance());
            if (access.wormholes$renderTarget() != target) {
                access.wormholes$renderTarget(target);
            }
        }
    }
}
