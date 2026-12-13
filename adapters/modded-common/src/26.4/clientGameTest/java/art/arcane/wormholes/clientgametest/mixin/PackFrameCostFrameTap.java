package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.PackFrameCostTap;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.irisshaders.iris.backend.IrisRenderPass;
import net.irisshaders.iris.gl.framebuffer.ViewportData;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Vector3i;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(LevelRenderer.class)
public abstract class PackFrameCostFrameTap {
    @Inject(method = "render", at = @At("HEAD"))
    private void wormholesTest$packFrameCamera(GraphicsResourceAllocator allocator, boolean outline, CameraRenderState camera, GpuBufferSlice fog,
                                               boolean consistentDepth, CallbackInfo callback) {
        if ((Object) this == Minecraft.getInstance().levelRenderer) {
            PackFrameCostTap.camera(camera);
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
    public abstract static class Finish {
        @Inject(method = "beginLevelRendering", at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/pipeline/CompositeRenderer;renderAll()V"))
        private void wormholesTest$clears(CallbackInfo callback) {
            PackFrameCostTap.stamp(1);
        }

        @Inject(method = "beginLevelRendering", at = @At("RETURN"))
        private void wormholesTest$begun(CallbackInfo callback) {
            PackFrameCostTap.stamp(2);
        }

        @Inject(method = "beginTranslucents", at = @At("HEAD"))
        private void wormholesTest$prepared(CallbackInfo callback) {
            PackFrameCostTap.stamp(3);
        }

        @Inject(method = "beginTranslucents", at = @At("RETURN"))
        private void wormholesTest$deferred(CallbackInfo callback) {
            PackFrameCostTap.stamp(4);
        }

        @Inject(method = "finalizeLevelRendering", at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/pipeline/FinalPassRenderer;renderFinalPass()V"))
        private void wormholesTest$composited(CallbackInfo callback) {
            PackFrameCostTap.stamp(5);
        }

        @Inject(method = "finalizeLevelRendering", at = @At("RETURN"))
        private void wormholesTest$packFrames(CallbackInfo callback) {
            PackFrameCostTap.finished((IrisRenderingPipeline) (Object) this);
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.pipeline.programs.CompositeProgram", remap = false)
    public abstract static class Scissor {
        @Shadow
        @Final
        private String name;

        @Inject(method = "draw", at = @At("HEAD"), cancellable = true)
        private void wormholesTest$target(List<GpuTextureView> targets, ViewportData viewport, long tick, long frame, CallbackInfo callback) {
            PackFrameCostTap.pass(name);
            if (PackFrameCostTap.skipped(name)) {
                callback.cancel();
                return;
            }
            PackFrameCostTap.target(targets.getFirst().getWidth(0), targets.getFirst().getHeight(0));
        }

        @Redirect(method = "draw", at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/backend/IrisRenderPass;setViewport(IIII)V"))
        private void wormholesTest$scissor(IrisRenderPass pass, int x, int y, int width, int height) {
            pass.setViewport(x, y, width, height);
            PackFrameCostTap.scissor(pass, x, y, width, height);
        }
    }

    @Pseudo
    @Mixin(targets = "net.irisshaders.iris.pipeline.programs.ComputeProgram", remap = false)
    public abstract static class Compute {
        @Shadow
        @Final
        private String name;

        @Inject(method = "dispatch(Lorg/joml/Vector3i;JJ)V", at = @At("HEAD"))
        private void wormholesTest$dispatch(Vector3i groups, long tick, long frame, CallbackInfo callback) {
            PackFrameCostTap.pass("compute " + name + " " + groups.x + "x" + groups.y + "x" + groups.z);
        }
    }
}
