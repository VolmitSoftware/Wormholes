package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisApertureClip;
import art.arcane.wormholes.modded.client.render.iris.IrisApertureMarked;
import art.arcane.wormholes.modded.client.render.iris.IrisClipTransformation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.Map;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.programs.ExtendedShader", remap = false)
public abstract class IrisPortalApertureProgramMixin {
    @Unique
    private boolean wormholes$aperture;

    @Unique
    private boolean wormholes$apertureCaster;

    @WrapOperation(method = "<init>", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/pipeline/transform/WorldShaderTransformer;patchMatrices(Ljava/util/Map;Z)Ljava/util/Map;"))
    private Map<PatchShaderType, String> wormholes$clipAperture(Map<PatchShaderType, String> sources, boolean intensity,
                                                                Operation<Map<PatchShaderType, String>> original,
                                                                @Local(argsOnly = true) IrisRenderingPipeline parent,
                                                                @Local(argsOnly = true) String name,
                                                                @Local(argsOnly = true) ShaderKey key) {
        Map<PatchShaderType, String> patched = original.call(sources, intensity);
        if (!((IrisApertureMarked) parent).wormholes$apertureClipped()) {
            return patched;
        }
        Map<PatchShaderType, String> clipped = IrisApertureClip.transform(name, key, patched);
        if (clipped == null) {
            return patched;
        }
        wormholes$aperture = true;
        wormholes$apertureCaster = key.isShadow();
        return clipped;
    }

    @ModifyVariable(method = "apply", at = @At("HEAD"), argsOnly = true)
    private Map<String, Object> wormholes$bindAperture(Map<String, Object> resources) {
        if (wormholes$aperture) {
            resources.put(wormholes$apertureCaster ? IrisClipTransformation.APERTURE_CASTER_BLOCK : IrisClipTransformation.APERTURE_BLOCK,
                IrisApertureClip.binding(wormholes$apertureCaster));
        }
        return resources;
    }
}
