package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisDestinationWorld;
import org.joml.Vector2i;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * {@code rainStrength} and every uniform smoothed from it ({@code wetness}, {@code rainStrengthS}...), and
 * {@code eyeBrightness} with its smoothed form, of a pack view frame.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CommonUniforms", remap = false)
public abstract class IrisDestinationCommonUniformsMixin {
    @Inject(method = "getRainStrength", at = @At("HEAD"), cancellable = true)
    private static void wormholes$destinationRain(CallbackInfoReturnable<Float> callback) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        if (destination != null) {
            callback.setReturnValue(destination.rain());
        }
    }

    @Inject(method = "getEyeBrightness", at = @At("HEAD"), cancellable = true)
    private static void wormholes$destinationEyeLight(CallbackInfoReturnable<Vector2i> callback) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        if (destination != null) {
            callback.setReturnValue(new Vector2i(destination.environment().world().blockLight() * 16, destination.environment().world().skyLight() * 16));
        }
    }
}
