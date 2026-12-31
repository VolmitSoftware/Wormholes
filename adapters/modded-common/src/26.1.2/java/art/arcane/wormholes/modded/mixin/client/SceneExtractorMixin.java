package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.world.LevelScenes;
import art.arcane.wormholes.modded.client.world.SceneDiscovery;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class SceneExtractorMixin {
    @Inject(method = "update", at = @At("HEAD"))
    private void wormholes$discoverArrival(Camera camera, CallbackInfo callback) {
        SceneDiscovery.beforeUpdate((LevelRenderer) (Object) this, camera);
    }

    @Inject(method = "allChanged", at = @At("RETURN"))
    private void wormholes$reloadScenes(CallbackInfo callback) {
        if ((Object) this == Minecraft.getInstance().levelRenderer) {
            LevelScenes.reloaded();
        }
    }
}
