package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.world.LevelScenes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class SceneExtractorMixin {
    @Inject(method = "allChanged", at = @At("RETURN"))
    private void wormholes$reloadScenes(CallbackInfo callback) {
        if ((Object) this == Minecraft.getInstance().levelRenderer) {
            LevelScenes.reloaded();
        }
    }

    @Inject(method = "onResourceManagerReload", at = @At("RETURN"))
    private void wormholes$reloadPostChains(ResourceManager resources, CallbackInfo callback) {
        LevelScenes.resourcesReloaded((LevelRenderer) (Object) this);
    }
}
