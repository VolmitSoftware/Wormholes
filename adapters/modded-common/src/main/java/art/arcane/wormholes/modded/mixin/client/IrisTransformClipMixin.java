package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.iris.IrisClipPrograms;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Map;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.transform.TransformPatcher", remap = false)
public abstract class IrisTransformClipMixin {
    // The callers of transformInternal cache its result, so the clipped source is cached as well.
    @ModifyReturnValue(method = "transformInternal", at = @At("RETURN"))
    private static Map<PatchShaderType, String> wormholes$clip(Map<PatchShaderType, String> transformed, String name,
                                                               Map<PatchShaderType, String> inputs, Parameters parameters) {
        if (!WormholesRenderers.device().shaderClipPlanes()) {
            return transformed;
        }
        Map<PatchShaderType, String> clipped = IrisClipPrograms.transform(name, parameters, transformed);
        return clipped == null ? transformed : clipped;
    }
}
