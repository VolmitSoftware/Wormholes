package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.modded.client.WormholesClientConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Path;

/** Lets a test run pick the streamed view path with {@code -Dwormholes.test.streamedViewPath=per-projection|projection-table|merged}. */
@Mixin(value = WormholesClientConfig.class, remap = false)
public abstract class StreamedViewPathTap {
    @Inject(method = "load", at = @At("RETURN"))
    private static void wormholesTest$path(Path configDirectory, CallbackInfoReturnable<WormholesClientConfig> callback) {
        String path = System.getProperty("wormholes.test.streamedViewPath");
        if (path != null) {
            WormholesClientConfig config = callback.getReturnValue();
            config.streamedViewPath = WormholesClientConfig.StreamedViewPath.parse(path).key();
        }
    }
}
