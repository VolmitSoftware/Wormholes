package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.sodium.SodiumTerrainBackend;
import com.mojang.logging.LogUtils;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Apple's OpenGL driver can crash when Sodium copies a segment inside a buffer previously
 * bound by another view. Iris can use slot zero for both views. The arena can also outlive
 * a crossing or shader reload. Skip just the optional in-place moves for this connection.
 * Uploads, frees, cross-arena transfers and staging flips are independent of this method.
 */
@Pseudo
@Mixin(targets = {"net.caffeinemc.mods.sodium.client.gpu.arena.DefragmentingBufferArena",
    "net.caffeinemc.mods.sodium.client.gl.arena.DefragmentingBufferArena"}, remap = false)
public abstract class SodiumPortalDefragMixin {
    @Unique private static boolean wormholes$reportedDeferral;

    @Inject(method = "defragmentIncremental", at = @At("HEAD"), cancellable = true)
    private void wormholes$skipInPlaceCompaction(CallbackInfo callback) {
        if (SodiumTerrainBackend.INSTANCE.skipInPlaceCompaction()) {
            callback.cancel();
            if (!wormholes$reportedDeferral) {
                wormholes$reportedDeferral = true;
                LogUtils.getLogger().info("Skipping Sodium in-place terrain compaction on macOS OpenGL after portal use");
            }
        }
    }
}
