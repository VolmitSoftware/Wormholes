package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.EnvironmentCaptureStall;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** The sample a capture hands the server may be held back, as a busy server holds it. */
@Mixin(targets = "art.arcane.wormholes.modded.clientview.MinecraftEnvironmentCapture", remap = false)
public abstract class EnvironmentCaptureStallTap {
    @ModifyArg(method = "dispatch", at = @At(value = "INVOKE", target = "execute(Ljava/lang/Runnable;)V"), require = 1)
    private Runnable wormholesTest$holdSample(Runnable sample) {
        return EnvironmentCaptureStall.hold(sample);
    }
}
