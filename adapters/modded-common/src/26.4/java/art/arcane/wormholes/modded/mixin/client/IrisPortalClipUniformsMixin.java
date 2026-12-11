package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisClipPrograms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.function.Predicate;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.transform.vulkan.VulkanResourceTransformer", remap = false)
public abstract class IrisPortalClipUniformsMixin {
    @ModifyVariable(method = "resolveDefaults", at = @At("HEAD"), argsOnly = true)
    private static Predicate<String> wormholes$keepClipUniforms(Predicate<String> registered) {
        return registered.or(IrisClipPrograms::owns);
    }
}
