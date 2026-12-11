package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.DistantHorizonsTap;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainRenderPass;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.objects.IDhApiTerrainBufferContainer;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.util.IDhApiReadOnlyList;
import com.seibel.distanthorizons.common.render.blaze.BlazeDhMetaRenderer;
import com.seibel.distanthorizons.common.render.blaze.wrappers.RenderPassWrapper;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer;
import com.seibel.distanthorizons.core.render.RenderParam;
import com.seibel.distanthorizons.core.util.math.DhVec3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.common.render.blaze.BlazeDhTerrainRenderer", remap = false)
public abstract class DistantHorizonsBlazeDrawTap {
    @Shadow
    @Final
    private static DhVec3f MODEL_POS;

    @Unique
    private boolean wormholesTest$loggedPipeline;

    @Redirect(method = "render", at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/common/render/blaze/wrappers/RenderPassWrapper;setPipeline(Lcom/mojang/blaze3d/pipeline/RenderPipeline;)V"))
    private void wormholesTest$pipeline(RenderPassWrapper pass, RenderPipeline pipeline) {
        if (!wormholesTest$loggedPipeline) {
            System.out.println("DH Blaze pipeline shaders=" + pipeline.getShaders() + " device=" + WormholesRenderers.device().name());
            wormholesTest$loggedPipeline = true;
        }
        pass.setPipeline(pipeline);
    }

    @WrapMethod(method = "render(Lcom/seibel/distanthorizons/api/methods/events/sharedParameterObjects/DhApiRenderParam;Lcom/seibel/distanthorizons/api/enums/rendering/EDhApiTerrainRenderPass;Lcom/seibel/distanthorizons/api/objects/util/IDhApiReadOnlyList;)V")
    private void wormholesTest$terrain(DhApiRenderParam params, EDhApiTerrainRenderPass pass,
                                       IDhApiReadOnlyList<? extends IDhApiTerrainBufferContainer> buffers, Operation<Void> original) {
        int distances = DistantHorizonsTap.beginBlazeTerrain((RenderParam) params);
        try {
            original.call(params, pass, buffers);
            DistantHorizonsTap.stageImage("dh-child-terrain", BlazeDhMetaRenderer.INSTANCE.dhColorTextureWrapper.getTextureView());
        } finally {
            DistantHorizonsTap.endBlazeTerrain(distances);
        }
    }

    @Redirect(method = "render", at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/api/objects/util/IDhApiReadOnlyList;get(I)Ljava/lang/Object;"))
    private Object wormholesTest$buffer(IDhApiReadOnlyList<?> buffers, int index) {
        Object container = buffers.get(index);
        if (container instanceof LodBufferContainer lod) {
            DistantHorizonsTap.buffer(lod);
        }
        return container;
    }

    @Redirect(method = "render", at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/common/render/blaze/wrappers/RenderPassWrapper;drawIndexed(I)V"))
    private void wormholesTest$draw(RenderPassWrapper pass, int count) {
        DistantHorizonsTap.modelOffset(MODEL_POS);
        int query = DistantHorizonsTap.beforeBlazeDraw(count);
        try {
            pass.drawIndexed(count);
            DistantHorizonsTap.verifyBlazeDraw(count);
        } finally {
            DistantHorizonsTap.afterDraw(query);
        }
    }

    @Pseudo
    @Mixin(targets = "com.seibel.distanthorizons.common.render.blaze.wrappers.RenderPassWrapper", remap = false, priority = 1100)
    public abstract static class Fullscreen {
        @Unique
        private int wormholesTest$distances = -1;

        @WrapMethod(method = "setPipeline")
        private void wormholesTest$fullscreen(RenderPipeline pipeline, Operation<Void> original) {
            if (wormholesTest$distances < 0) {
                wormholesTest$distances = DistantHorizonsTap.blazeClipDistances();
            }
            original.call(pipeline);
            DistantHorizonsTap.verifyBlazeFullscreen(pipeline);
        }

        @WrapMethod(method = "close")
        private void wormholesTest$restore(Operation<Void> original) {
            try {
                original.call();
            } finally {
                if (wormholesTest$distances >= 0) {
                    DistantHorizonsTap.verifyBlazeClipRestoration(wormholesTest$distances);
                }
            }
        }
    }
}
