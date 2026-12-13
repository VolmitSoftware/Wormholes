package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.blockentity.TheEndGatewayRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * With a shader pack loaded, Iris swaps the end gateway's render type for a solid entity type its programs draw; while
 * the game's programs draw (see {@link EndPortalProgramMixin}), the outermost wrapper keeps the game's end gateway type.
 */
@Mixin(value = TheEndGatewayRenderer.class, priority = 1100)
public abstract class EndGatewayProgramMixin {
    @WrapOperation(method = "submit(Lnet/minecraft/client/renderer/blockentity/state/EndGatewayRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/rendertype/RenderTypes;endGateway()Lnet/minecraft/client/renderer/rendertype/RenderType;"))
    private RenderType wormholesGameProgramType(Operation<RenderType> original) {
        return PortalShaderScope.gamePrograms() ? RenderTypes.endGateway() : original.call();
    }
}
