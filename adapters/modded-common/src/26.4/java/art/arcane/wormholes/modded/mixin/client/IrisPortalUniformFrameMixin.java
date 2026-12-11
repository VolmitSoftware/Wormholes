package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisLayerUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.buffer.DrawUniforms", remap = false)
public abstract class IrisPortalUniformFrameMixin {
    @ModifyVariable(method = "evaluateLocalValues", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private long wormholes$layerFrame(long frame) {
        return IrisLayerUniforms.frame((int) frame);
    }
}
