package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.world.level.material.FogType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SkyRenderer.class)
public abstract class PortalSkyRendererMixin {
    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void wormholes$destinationHorizon(ClientLevel level, float partialTicks, Camera camera, SkyRenderState state, CallbackInfo callback) {
        if (!PortalStencilRenderer.instance().nested() || !state.hasSkyOccluder) {
            return;
        }
        if (camera.position().y < level.getMinY()) {
            state.occluderStartAngle = 15.0F;
            state.occluderEndAngle = 10.0F;
        } else if (camera.getFogType() == FogType.WATER) {
            state.occluderStartAngle = 40.0F;
            state.occluderEndAngle = 20.0F;
        } else {
            state.occluderStartAngle = -1.0F;
            state.occluderEndAngle = -8.0F;
        }
    }
}
