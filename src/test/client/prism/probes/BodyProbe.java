package prism.probes;

import art.arcane.wormholes.modded.client.ClientEntityIds;
import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import prism.PortalWalk;

@Mixin(EntityRenderDispatcher.class)
abstract class BodyProbe {
    @Inject(method = "submit", at = @At("HEAD"))
    private void player(EntityRenderState state, CameraRenderState camera, double x, double y, double z,
                        PoseStack pose, SubmitNodeCollector collector, CallbackInfo ci) {
        if (!(state instanceof AvatarRenderState avatar) || Minecraft.getInstance().player == null) return;
        if (!camera.isFirstPerson || (avatar.id != Minecraft.getInstance().player.getId()
            && !ClientEntityIds.isReflection(avatar.id))) return;
        // Iris submits the player to the shadow map even in first person.
        if (PortalShaderScope.shadowPass()) {
            PortalWalk.shadowBodies++;
            return;
        }
        PortalWalk.bodies++;
        double distanceSquared = camera.pos.distanceToSqr(state.x, state.y + state.eyeHeight, state.z);
        if (distanceSquared < 0.8 * 0.8 && ++PortalWalk.closeBodies <= 4) {
            System.out.println("PRISMCHECK avatar=" + avatar.id + " local=" + Minecraft.getInstance().player.getId()
                + " distance=" + Math.sqrt(distanceSquared) + " camera=" + camera.pos
                + " frame=" + PortalWalk.frameCount + " nested=" + PortalStencilRenderer.instance().nested());
        }
    }
}
