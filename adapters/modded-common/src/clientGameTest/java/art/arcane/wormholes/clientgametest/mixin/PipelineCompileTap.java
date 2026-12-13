package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.PipelineCompiles;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = {"com.mojang.renderpearl.backend.opengl.GlDevice", "com.mojang.renderpearl.backend.vulkan.VulkanDevice",
    "com.mojang.blaze3d.opengl.GlDevice", "com.mojang.blaze3d.vulkan.VulkanDevice", "mcopt.metal.MetalDevice"}, remap = false)
public abstract class PipelineCompileTap {
    @Inject(method = "compilePipeline", at = @At("HEAD"), require = 0)
    private void wormholesTest$compiled(CallbackInfoReturnable<Object> callback) {
        PipelineCompiles.compiled();
    }

    /** A shader pack's OpenGL programs link here rather than through the device. */
    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.opengl.GlShaderBindings", remap = false)
    public abstract static class IrisLink {
        @WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL20C;glLinkProgram(I)V"), require = 0)
        private void wormholesTest$linked(int program, Operation<Void> original) {
            PipelineCompiles.compiled();
            original.call(program);
        }
    }
}
