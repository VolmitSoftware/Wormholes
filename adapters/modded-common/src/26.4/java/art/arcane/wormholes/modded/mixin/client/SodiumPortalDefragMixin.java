package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.sodium.SodiumLayers;
import art.arcane.wormholes.modded.client.render.sodium.SodiumSectionDiscovery;
import com.mojang.logging.LogUtils;
import org.lwjgl.system.Platform;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Apple GL can crash copying a segment within an arena still bound by another view. Leave optional
 * compaction to Sodium's main frame. Uploads, freeing unused regions and staging flips still run. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.gpu.arena.DefragmentingBufferArena", remap = false)
public abstract class SodiumPortalDefragMixin {
    @Unique private static boolean wormholes$reportedDeferral;

    @Inject(method = "defragmentIncremental", at = @At("HEAD"), cancellable = true)
    private void wormholes$deferPortalCompaction(CallbackInfo callback) {
        if (Platform.get() == Platform.MACOSX && (SodiumSectionDiscovery.presenting() || SodiumLayers.slot() != 0)
            && WormholesRenderers.openGl()) {
            callback.cancel();
            if (!wormholes$reportedDeferral) {
                wormholes$reportedDeferral = true;
                LogUtils.getLogger().info("Deferring Sodium portal buffer compaction on macOS OpenGL");
            }
        }
    }
}
