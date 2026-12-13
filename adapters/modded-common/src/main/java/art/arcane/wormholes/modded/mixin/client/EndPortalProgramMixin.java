package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.AbstractEndPortalRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * With a shader pack loaded, Iris submits end portal and end gateway faces as a dim solid entity quad that the pack's
 * programs turn into the portal effect. A view drawn with Iris bypassed draws that quad with the game's programs, so
 * it shows black; while the game's programs draw, the outermost wrapper submits the game's own end portal geometry.
 */
@Mixin(value = AbstractEndPortalRenderer.class, priority = 1100)
public abstract class EndPortalProgramMixin {
    @WrapOperation(method = "submitCube*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitCustomGeometry(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;Lnet/minecraft/client/renderer/SubmitNodeCollector$CustomGeometryRenderer;)V"))
    private static void wormholesGameProgramFaces(SubmitNodeCollector collector, PoseStack pose, RenderType type,
                                                  SubmitNodeCollector.CustomGeometryRenderer faces, Operation<Void> original) {
        if (PortalShaderScope.gamePrograms()) {
            collector.submitCustomGeometry(pose, type, faces);
            return;
        }
        original.call(collector, pose, type, faces);
    }
}
