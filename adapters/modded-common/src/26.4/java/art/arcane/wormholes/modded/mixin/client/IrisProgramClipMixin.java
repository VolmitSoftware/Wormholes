package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisClipPrograms;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Iris has no call that ends a program here. The end of the world pass or of the distant pass turns the clip distance off. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.opengl.GlShaderBindings", remap = false)
public abstract class IrisProgramClipMixin {
    @Shadow
    @Final
    public int program;

    @Unique
    private IrisClipPrograms.DistantBinding wormholes$clipping;

    @Inject(method = "bind", at = @At("RETURN"))
    private void wormholes$clip(CallbackInfo callback) {
        if (wormholes$clipping == null) {
            wormholes$clipping = IrisClipPrograms.bindDistant(program);
        }
        IrisClipPrograms.apply(wormholes$clipping);
    }
}
