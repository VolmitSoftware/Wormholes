package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.dh.DhClipTransformation;
import art.arcane.wormholes.modded.client.render.dh.DhPortalRendering;
import net.irisshaders.iris.compat.dh.IrisLodRenderProgram;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A shader pack's Distant Horizons programs get the portal clip plane, uploaded whenever Iris binds one. */
@Mixin(value = IrisLodRenderProgram.class, remap = false)
public abstract class IrisPortalDhProgramMixin {
    @ModifyVariable(method = "createProgram", at = @At("STORE"), ordinal = 1, require = 0)
    private static String wormholes$clipVertex(String vertex) {
        return DhClipTransformation.vertex(vertex);
    }

    @Inject(method = "bind()V", at = @At("RETURN"), require = 0)
    private void wormholes$clipPlane(CallbackInfo callback) {
        DhPortalRendering.packProgramBound();
    }
}
