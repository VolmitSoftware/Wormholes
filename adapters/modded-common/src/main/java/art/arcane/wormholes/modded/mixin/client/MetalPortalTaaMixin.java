package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.metal.MetalPortalTaa;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "mcopt.metal.shade.taa.ShadeTaa", remap = false)
public abstract class MetalPortalTaaMixin {
    @ModifyExpressionValue(method = "get", at = @At(value = "INVOKE",
        target = "Lmcopt/metal/shade/taa/TaaConfig;source()Ljava/lang/String;"), require = 0)
    private static String wormholes$portalMotion(String source) {
        return MetalPortalTaa.adapt(source);
    }
}
