package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.PackSceneDepth;
import com.google.common.collect.ImmutableList;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.irisshaders.iris.gl.framebuffer.ViewportData;
import net.irisshaders.iris.pipeline.CompositePass;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.CompositeProgram;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.CompositeRenderer", remap = false)
public abstract class IrisPortalTemporalDepthMixin {
    @Shadow
    @Final
    private IrisRenderingPipeline pipeline;

    @Shadow
    @Final
    private CompositePass compositePass;

    @Shadow
    @Final
    private ImmutableList<?> passes;

    @WrapOperation(method = "renderAll", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/pipeline/programs/CompositeProgram;draw(Ljava/util/List;Lnet/irisshaders/iris/gl/framebuffer/ViewportData;JJ)V"))
    private void wormholes$viewDepthBeforeTemporalPass(CompositeProgram program, List<GpuTextureView> views, ViewportData viewport, long gameTime,
                                                       long frame, Operation<Void> original) {
        if (compositePass == CompositePass.COMPOSITE && PackSceneDepth.pending(pipeline)) {
            PackSceneDepth.beforePass(pipeline, passes, program);
        }
        original.call(program, views, viewport, gameTime, frame);
    }

    @Inject(method = "renderAll", at = @At("RETURN"))
    private void wormholes$dropUnreachedViewDepth(CallbackInfo callback) {
        if (compositePass == CompositePass.COMPOSITE) {
            PackSceneDepth.end(pipeline);
        }
    }
}
