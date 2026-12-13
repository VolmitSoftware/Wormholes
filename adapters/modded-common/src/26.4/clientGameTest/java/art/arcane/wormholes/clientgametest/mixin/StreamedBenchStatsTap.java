package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.optics.render.counters.FramePhase;
import art.arcane.optics.render.counters.FrameSnapshot;
import art.arcane.wormholes.clientgametest.MetalBenchTap;
import art.arcane.wormholes.clientgametest.StreamedBenchTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "art.arcane.wormholes.modded.client.render.PortalFrameStats", remap = false)
public abstract class StreamedBenchStatsTap {
    @Inject(method = "overlayShown", at = @At("HEAD"), cancellable = true)
    private static void wormholesBench$forced(CallbackInfoReturnable<Boolean> callback) {
        if (StreamedBenchTap.forced()) {
            callback.setReturnValue(true);
        }
    }

    @Inject(method = "finished", at = @At("HEAD"))
    private void wormholesBench$finished(FrameSnapshot frame, CallbackInfo callback) {
        StreamedBenchTap.finished(frame);
        MetalBenchTap.frameFinished(frame);
    }

    @Inject(method = "phase", at = @At("HEAD"), cancellable = true)
    private void wormholesBench$phase(FramePhase phase, CallbackInfo callback) {
        if (StreamedBenchTap.skipped(phase)) {
            callback.cancel();
        }
    }

    @Inject(method = "endPhase", at = @At("HEAD"), cancellable = true)
    private void wormholesBench$endPhase(FramePhase phase, CallbackInfo callback) {
        if (StreamedBenchTap.skipped(phase)) {
            callback.cancel();
        }
    }
}
