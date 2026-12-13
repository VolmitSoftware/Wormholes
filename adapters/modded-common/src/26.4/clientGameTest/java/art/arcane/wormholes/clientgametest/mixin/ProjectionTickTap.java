package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.MetalBenchTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Times the server thread's CPU inside each projection service tick. */
@Mixin(targets = "art.arcane.wormholes.modded.MinecraftProjectionService", remap = false)
public abstract class ProjectionTickTap {
    @Inject(method = "tick", at = @At("HEAD"))
    private void wormholesBench$tickStarted(CallbackInfo callback) {
        MetalBenchTap.projectionTickStarted();
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void wormholesBench$tickFinished(CallbackInfo callback) {
        MetalBenchTap.projectionTickFinished();
    }
}
