package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.world.LevelScenes;
import art.arcane.wormholes.modded.client.world.SceneDiscovery;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelExtractor.class)
public abstract class SceneExtractorMixin {
    @Inject(method = "extract", at = @At("HEAD"))
    private void wormholes$discoverArrival(DeltaTracker deltaTracker, Camera camera, float worldPartialTicks, CallbackInfo callback) {
        SceneDiscovery.beforeExtract((LevelExtractor) (Object) this);
    }

    @Inject(method = "allChanged", at = @At("RETURN"))
    private void wormholes$reloadScenes(CallbackInfo callback) {
        if ((Object) this == Minecraft.getInstance().levelExtractor) {
            LevelScenes.reloaded();
        }
    }
}
