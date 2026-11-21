package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.sodium.SodiumLayers;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.viewport.Viewport;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Embeddium culls block entities against the viewport setupTerrain stores. Portal layers skip setupTerrain, so a
// destination renderer that never drew a main view would have none.
@Pseudo
@Mixin(value = SodiumWorldRenderer.class, remap = false, priority = 900)
public abstract class EmbeddiumPortalViewportMixin {
    @Shadow private Viewport currentViewport;

    @Inject(method = "setupTerrain", at = @At("HEAD"))
    private void wormholes$keepLayerViewport(Camera camera, Viewport viewport, int frame, boolean spectator, boolean immediate,
                                             CallbackInfo callback) {
        if (SodiumLayers.slot() > 0) {
            currentViewport = viewport;
        }
    }
}
