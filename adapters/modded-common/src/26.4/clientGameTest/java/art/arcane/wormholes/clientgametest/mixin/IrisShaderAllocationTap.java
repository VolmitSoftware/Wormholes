package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.ShaderAllocationTap;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.backend.opengl.GlPipelineRecompiler;
import com.mojang.renderpearl.backend.opengl.GlProgram;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = GlPipelineRecompiler.class, remap = false)
public abstract class IrisShaderAllocationTap {
    @WrapOperation(method = "compileShader(Ljava/lang/String;Lcom/mojang/renderpearl/api/pipeline/ShaderType;Ljava/lang/String;)Lcom/mojang/renderpearl/backend/opengl/GlShaderModule;",
        at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL33C;glCreateShader(I)I"), require = 1, allow = 1)
    private int wormholesTest$createdShader(int type, Operation<Integer> original) {
        int shader = original.call(type);
        ShaderAllocationTap.shader(shader);
        return shader;
    }

    @Mixin(value = GlProgram.class, remap = false)
    public abstract static class VanillaProgram {
        @WrapOperation(method = "link(Ljava/util/List;Ljava/lang/String;)Lcom/mojang/renderpearl/backend/opengl/GlProgram;",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL33C;glCreateProgram()I"), require = 1, allow = 1)
        private static int wormholesTest$createdProgram(Operation<Integer> original) {
            int program = original.call();
            ShaderAllocationTap.program(program);
            return program;
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.opengl.GlShaderBindings", remap = false)
    public abstract static class IrisBindings {
        @WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL20C;glCreateShader(I)I"), require = 1)
        private int wormholesTest$createdShader(int type, Operation<Integer> original) {
            int shader = original.call(type);
            ShaderAllocationTap.shader(shader);
            return shader;
        }

        @WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL20C;glCreateProgram()I"), require = 1, allow = 1)
        private int wormholesTest$createdProgram(Operation<Integer> original) {
            int program = original.call();
            ShaderAllocationTap.program(program);
            return program;
        }
    }
}
