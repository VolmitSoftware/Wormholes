package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.StreamedBenchTap;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Holds animated textures on their current frame, and block light on its current flicker, while the streamed bench compares frames. */
@Mixin(TextureAtlas.class)
public abstract class StreamedBenchAnimationTap {
    @Inject(method = "cycleAnimationFrames", at = @At("HEAD"), cancellable = true)
    private void wormholesBench$frozen(CallbackInfo callback) {
        if (StreamedBenchTap.frozen()) {
            callback.cancel();
        }
    }

    @Mixin(LightmapRenderStateExtractor.class)
    public abstract static class Flicker {
        @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
        private void wormholesBench$frozen(CallbackInfo callback) {
            if (StreamedBenchTap.frozen()) {
                callback.cancel();
            }
        }
    }
}
