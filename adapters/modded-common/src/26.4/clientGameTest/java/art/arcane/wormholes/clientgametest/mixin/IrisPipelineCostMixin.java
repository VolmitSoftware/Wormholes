package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.FrameHitchTap;
import art.arcane.wormholes.clientgametest.IrisPipelineCostTap;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.backend.opengl.GlProgram;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
public abstract class IrisPipelineCostMixin {
    @Unique
    private long wormholesTest$constructionStarted;
    @Unique
    private boolean wormholesTest$constructionDraw;

    @Inject(method = "<init>", at = @At(value = "CTOR_HEAD", args = "enforce=POST_DELEGATE", unsafe = true))
    private void wormholesTest$constructionBegin(CallbackInfo callback) {
        IrisPipelineCostTap.constructionStarted();
        wormholesTest$constructionStarted = System.nanoTime();
        wormholesTest$constructionDraw = IrisPipelineCostTap.drawing();
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void wormholesTest$constructionEnd(CallbackInfo callback) {
        IrisPipelineCostTap.created(System.nanoTime() - wormholesTest$constructionStarted, wormholesTest$constructionDraw);
    }

    @Inject(method = "destroy", at = @At("RETURN"))
    private void wormholesTest$destroyed(CallbackInfo callback) {
        IrisPipelineCostTap.destroyedPipeline((IrisRenderingPipeline) (Object) this);
    }

    @Inject(method = "beginLevelRendering", at = @At("HEAD"))
    private void wormholesTest$rendered(CallbackInfo callback) {
        IrisPipelineCostTap.rendered((IrisRenderingPipeline) (Object) this);
    }

    @Mixin(targets = "art.arcane.wormholes.modded.client.render.iris.IrisViewPipelines", remap = false)
    public abstract static class PortalPath {
        @Inject(method = "create", at = @At("HEAD"))
        private static void wormholesTest$constructionPath(@Coerce Object path, CallbackInfoReturnable<?> callback) {
            FrameHitchTap.portalPath(path);
            if (Boolean.getBoolean("wormholes.test.dhShaders")) {
                System.out.println("Iris portal construction path=" + path);
            }
        }
    }

    @Mixin(value = GlProgram.class, remap = false)
    public abstract static class IrisProgramLink {
        @WrapOperation(method = "link(Ljava/util/List;Ljava/lang/String;)Lcom/mojang/renderpearl/backend/opengl/GlProgram;",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL33C;glLinkProgram(I)V"), require = 1, allow = 1)
        private static void wormholesTest$link(int program, Operation<Void> original) {
            long started = System.nanoTime();
            boolean draw = IrisPipelineCostTap.drawing();
            try {
                original.call(program);
            } finally {
                IrisPipelineCostTap.linked(System.nanoTime() - started, draw);
            }
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.opengl.GlShaderBindings", remap = false)
    public abstract static class IrisProgramLinkBindings {
        @WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL20C;glLinkProgram(I)V"), require = 1, allow = 1)
        private void wormholesTest$link(int program, Operation<Void> original) {
            long started = System.nanoTime();
            boolean draw = IrisPipelineCostTap.drawing();
            try {
                original.call(program);
            } finally {
                IrisPipelineCostTap.linked(System.nanoTime() - started, draw);
            }
        }
    }
}
