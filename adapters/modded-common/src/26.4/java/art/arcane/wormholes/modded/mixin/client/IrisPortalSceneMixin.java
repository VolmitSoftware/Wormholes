package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import net.irisshaders.iris.Iris;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
public abstract class IrisPortalSceneMixin {
    @Inject(method = "beginTranslucents", at = @At("RETURN"))
    private void wormholes$placeViewsInScene(CallbackInfo callback) {
        if (Iris.getPipelineManager().getPipelineNullable() == (Object) this) {
            ClientPortalRenderer.instance().placeInPackScene();
        }
    }
}
