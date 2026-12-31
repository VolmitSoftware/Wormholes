package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisClipPrograms;
import art.arcane.wormholes.modded.client.render.iris.IrisClipUniforms;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = {"net.irisshaders.iris.pipeline.programs.ExtendedShader", "net.irisshaders.iris.pipeline.programs.FallbackShader"},
    remap = false)
public abstract class IrisProgramClipMixin {
    @Unique
    private IrisClipPrograms.Binding wormholes$clipping;

    @Inject(method = "iris$setupState", at = @At("RETURN"))
    private void wormholes$clip(CallbackInfo callback) {
        if (wormholes$clipping == null) {
            // Iris has put this program in use by now.
            wormholes$clipping = IrisClipPrograms.bind(GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM));
        }
        wormholes$clipping.upload();
    }

    @Inject(method = "iris$clearState", at = @At("RETURN"))
    private void wormholes$unclip(CallbackInfo callback) {
        IrisClipUniforms.release();
    }
}
