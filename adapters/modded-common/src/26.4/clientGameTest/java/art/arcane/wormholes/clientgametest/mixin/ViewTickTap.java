package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.MetalBenchTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Times the render thread's CPU inside each client tick of the streamed views. */
@Mixin(targets = "art.arcane.wormholes.modded.client.ClientMeshViews", remap = false)
public abstract class ViewTickTap {
    @Inject(method = "tick", at = @At("HEAD"))
    private void wormholesBench$tickStarted(CallbackInfo callback) {
        MetalBenchTap.viewTickStarted();
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void wormholesBench$tickFinished(CallbackInfo callback) {
        MetalBenchTap.viewTickFinished();
    }
}
