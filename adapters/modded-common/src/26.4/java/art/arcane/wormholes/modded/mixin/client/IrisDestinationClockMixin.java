package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisDestinationWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** {@code worldTime}, {@code worldDay} and the day/night/dawnDusk factors derived from them, of a pack view frame. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.WorldTimeUniforms", remap = false)
public abstract class IrisDestinationClockMixin {
    @Inject(method = "getWorldDayTime", at = @At("HEAD"), cancellable = true)
    private static void wormholes$destinationTime(CallbackInfoReturnable<Integer> callback) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        if (destination != null) {
            callback.setReturnValue(destination.worldTime());
        }
    }

    @Inject(method = "getWorldDay", at = @At("HEAD"), cancellable = true)
    private static void wormholes$destinationDay(CallbackInfoReturnable<Integer> callback) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        if (destination != null) {
            callback.setReturnValue(destination.worldDay());
        }
    }
}
