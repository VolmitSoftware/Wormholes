package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.FrameHitchTap;
import art.arcane.wormholes.clientgametest.IrisPipelineCostTap;
import net.irisshaders.iris.pipeline.transform.PatchedShader;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

public abstract class IrisConstructionPhaseTap {
    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.pipeline.programs.ShaderMap", remap = false)
    public abstract static class Shaders {
        @Inject(method = "<init>", at = @At(value = "CTOR_HEAD", args = "enforce=POST_DELEGATE", unsafe = true), require = 0)
        private void wormholesHitch$started(CallbackInfo callback) {
            FrameHitchTap.phaseStarted("shaderMap");
        }

        @Inject(method = "<init>", at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfo callback) {
            FrameHitchTap.phaseEnded("shaderMap");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.pipeline.CompositeRenderer", remap = false)
    public abstract static class Composite {
        @Inject(method = "<init>", at = @At(value = "CTOR_HEAD", args = "enforce=POST_DELEGATE", unsafe = true), require = 0)
        private void wormholesHitch$started(CallbackInfo callback) {
            FrameHitchTap.phaseStarted("composite");
        }

        @Inject(method = "<init>", at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfo callback) {
            FrameHitchTap.phaseEnded("composite");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.pipeline.FinalPassRenderer", remap = false)
    public abstract static class FinalPass {
        @Inject(method = "<init>", at = @At(value = "CTOR_HEAD", args = "enforce=POST_DELEGATE", unsafe = true), require = 0)
        private void wormholesHitch$started(CallbackInfo callback) {
            FrameHitchTap.phaseStarted("finalPass");
        }

        @Inject(method = "<init>", at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfo callback) {
            FrameHitchTap.phaseEnded("finalPass");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.pipeline.CustomTextureManager", remap = false)
    public abstract static class CustomTextures {
        @Inject(method = "<init>", at = @At(value = "CTOR_HEAD", args = "enforce=POST_DELEGATE", unsafe = true), require = 0)
        private void wormholesHitch$started(CallbackInfo callback) {
            FrameHitchTap.phaseStarted("customTextures");
        }

        @Inject(method = "<init>", at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfo callback) {
            FrameHitchTap.phaseEnded("customTextures");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.targets.RenderTargets", remap = false)
    public abstract static class Targets {
        @Inject(method = "<init>", at = @At(value = "CTOR_HEAD", args = "enforce=POST_DELEGATE", unsafe = true), require = 0)
        private void wormholesHitch$started(CallbackInfo callback) {
            FrameHitchTap.phaseStarted("renderTargets");
        }

        @Inject(method = "<init>", at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfo callback) {
            FrameHitchTap.phaseEnded("renderTargets");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.shadows.ShadowRenderTargets", remap = false)
    public abstract static class ShadowTargets {
        @Inject(method = "<init>(ZILnet/irisshaders/iris/shaderpack/properties/PackShadowDirectives;)V", at = @At(value = "CTOR_HEAD", args = "enforce=POST_DELEGATE", unsafe = true), require = 0)
        private void wormholesHitch$started(CallbackInfo callback) {
            FrameHitchTap.phaseStarted("shadowTargets");
        }

        @Inject(method = "<init>(ZILnet/irisshaders/iris/shaderpack/properties/PackShadowDirectives;)V", at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfo callback) {
            FrameHitchTap.phaseEnded("shadowTargets");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.shadows.ShadowRenderer", remap = false)
    public abstract static class Shadow {
        @Inject(method = "<init>", at = @At(value = "CTOR_HEAD", args = "enforce=POST_DELEGATE", unsafe = true), require = 0)
        private void wormholesHitch$started(CallbackInfo callback) {
            FrameHitchTap.phaseStarted("shadowRenderer");
        }

        @Inject(method = "<init>", at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfo callback) {
            FrameHitchTap.phaseEnded("shadowRenderer");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.shadows.ShadowCompositeRenderer", remap = false)
    public abstract static class ShadowComposite {
        @Inject(method = "<init>", at = @At(value = "CTOR_HEAD", args = "enforce=POST_DELEGATE", unsafe = true), require = 0)
        private void wormholesHitch$started(CallbackInfo callback) {
            FrameHitchTap.phaseStarted("shadowComposite");
        }

        @Inject(method = "<init>", at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfo callback) {
            FrameHitchTap.phaseEnded("shadowComposite");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.uniforms.custom.CustomUniforms$Builder", remap = false)
    public abstract static class Uniforms {
        @Inject(method = "build([Ljava/util/function/Consumer;)Lnet/irisshaders/iris/uniforms/custom/CustomUniforms;", at = @At("HEAD"), require = 0)
        private void wormholesHitch$started(CallbackInfoReturnable<?> callback) {
            FrameHitchTap.phaseStarted("customUniforms");
        }

        @Inject(method = "build([Ljava/util/function/Consumer;)Lnet/irisshaders/iris/uniforms/custom/CustomUniforms;", at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfoReturnable<?> callback) {
            FrameHitchTap.phaseEnded("customUniforms");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.opengl.GlImage", remap = false)
    public abstract static class Images {
        @Inject(method = "<init>", at = @At(value = "CTOR_HEAD", args = "enforce=POST_DELEGATE", unsafe = true), require = 0)
        private void wormholesHitch$started(CallbackInfo callback) {
            FrameHitchTap.phaseStarted("customImages");
        }

        @Inject(method = "<init>", at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfo callback) {
            FrameHitchTap.phaseEnded("customImages");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.gl.buffer.ShaderStorageBufferHolder", remap = false)
    public abstract static class Storage {
        @Inject(method = "<init>", at = @At(value = "CTOR_HEAD", args = "enforce=POST_DELEGATE", unsafe = true), require = 0)
        private void wormholesHitch$started(CallbackInfo callback) {
            FrameHitchTap.phaseStarted("storageBuffers");
        }

        @Inject(method = "<init>", at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfo callback) {
            FrameHitchTap.phaseEnded("storageBuffers");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.compat.dh.DHCompat", remap = false)
    public abstract static class DistantHorizons {
        @Inject(method = "<init>", at = @At(value = "CTOR_HEAD", args = "enforce=POST_DELEGATE", unsafe = true), require = 0)
        private void wormholesHitch$started(CallbackInfo callback) {
            FrameHitchTap.phaseStarted("dhCompat");
        }

        @Inject(method = "<init>", at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfo callback) {
            FrameHitchTap.phaseEnded("dhCompat");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.uniforms.buffer.DrawUniforms", remap = false)
    public abstract static class ProgramUniforms {
        @Inject(method = "<init>(Lnet/irisshaders/iris/pipeline/transform/ShaderResourceLayout;Lnet/irisshaders/iris/pipeline/transform/UniformPlan$Profile;)V",
            at = @At(value = "CTOR_HEAD", args = "enforce=POST_DELEGATE", unsafe = true), require = 0)
        private void wormholesHitch$started(CallbackInfo callback) {
            FrameHitchTap.phaseStarted("programUniforms");
        }

        @Inject(method = "<init>(Lnet/irisshaders/iris/pipeline/transform/ShaderResourceLayout;Lnet/irisshaders/iris/pipeline/transform/UniformPlan$Profile;)V",
            at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfo callback) {
            FrameHitchTap.phaseEnded("programUniforms");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.samplers.ProgramSamplers", remap = false)
    public abstract static class ProgramSamplers {
        @Inject(method = "finish", at = @At("HEAD"), require = 0)
        private void wormholesHitch$started(CallbackInfo callback) {
            FrameHitchTap.phaseStarted("programSamplers");
        }

        @Inject(method = "finish", at = @At("RETURN"), require = 0)
        private void wormholesHitch$ended(CallbackInfo callback) {
            FrameHitchTap.phaseEnded("programSamplers");
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.opengl.GlRenderBackend", remap = false)
    public abstract static class SharedPrograms {
        @org.spongepowered.asm.mixin.Shadow
        @Final
        private Map<PatchedShader, ?> shaders;

        @Inject(method = "getShader", at = @At("HEAD"), require = 0)
        private void wormholesHitch$shared(String name, PatchedShader source, CallbackInfoReturnable<?> callback) {
            if (shaders.containsKey(source)) {
                IrisPipelineCostTap.sharedProgram();
            }
        }
    }
}
