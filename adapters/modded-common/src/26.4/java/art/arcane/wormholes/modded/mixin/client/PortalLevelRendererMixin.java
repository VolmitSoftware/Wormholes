package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalViewRenderer;
import art.arcane.wormholes.modded.client.render.stencil.ViewCutCaps;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Supplier;

@Mixin(LevelRenderer.class)
public abstract class PortalLevelRendererMixin {
    @Shadow @Final private LevelRenderState levelRenderState;
    @Shadow private GpuSampler chunkLayerSampler;

    @Inject(method = "lambda$addMainPass$0", at = @At("HEAD"))
    private void wormholes$prepare(GpuBufferSlice fog, FeatureRenderDispatcher.PreparedFrame frame, boolean improvedTransparency,
                                  ChunkSectionsToRender sections, boolean outlines, boolean panorama, CallbackInfo callback) {
        PortalViewRenderer.instance().prepareFrame((LevelRenderer) (Object) this, levelRenderState.cameraRenderState);
        if (wormholes$meshViews()) {
            ClientPortalRenderer.instance().prepare(levelRenderState.cameraRenderState, fog);
        } else if (!PortalViewRenderer.instance().nested()) {
            ClientPortalRenderer.instance().discardFrame();
        }
    }

    @Inject(method = "lambda$addMainPass$0", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/LevelRenderer;prepareTranslucents()V", shift = At.Shift.AFTER))
    private void wormholes$renderPortals(CallbackInfo callback) {
        PortalViewRenderer.instance().clearLayer(levelRenderState.cameraRenderState.fogData.color);
        PortalViewRenderer.instance().drawViews(levelRenderState.cameraRenderState);
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void wormholes$deferredViews(GraphicsResourceAllocator allocator, boolean outline, CameraRenderState camera, GpuBufferSlice fog,
                                          boolean consistentDepth, CallbackInfo callback) {
        PortalViewRenderer.instance().drawDeferredViews(camera);
        if (wormholes$meshViews()) {
            ClientPortalRenderer.instance().publishViewDepth();
        }
    }

    @Inject(method = "executeSolid", at = @At("TAIL"))
    private void wormholes$composite(ChunkSectionsToRender sections, ChunkSectionsToRender.ImprovedFogTextures fogTextures,
                                    FeatureRenderDispatcher.PreparedFrame frame, RenderPass pass, boolean improvedFog, CallbackInfo callback) {
        PortalViewRenderer.instance().reuse().draw(levelRenderState.cameraRenderState, pass);
        if (wormholes$meshViews()) {
            ClientPortalRenderer.instance().composite(pass);
        }
        ViewCutCaps.draw(pass, chunkLayerSampler, false);
    }

    @Inject(method = "executeClassicTransparency", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;executeTranslucentAfterTerrain(Lcom/mojang/renderpearl/api/commands/RenderPass;)V"))
    private void wormholes$translucentCutCaps(ChunkSectionsToRender sections, ChunkSectionsToRender.ImprovedFogTextures fogTextures,
                                     FeatureRenderDispatcher.PreparedFrame frame, RenderPass pass, boolean waterMask, CallbackInfo callback) {
        ViewCutCaps.draw(pass, chunkLayerSampler, true);
    }

    @WrapOperation(method = "lambda$addMainPass$0", at = @At(value = "INVOKE",
        target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;createRenderPass(Ljava/util/function/Supplier;Lcom/mojang/renderpearl/api/pipeline/RenderPassLayout;Lcom/mojang/renderpearl/api/textures/GpuTextureView;Ljava/util/Optional;Lcom/mojang/renderpearl/api/textures/GpuTextureView;Ljava/util/OptionalDouble;)Lcom/mojang/renderpearl/api/commands/RenderPass;"),
        allow = 1)
    private RenderPass wormholes$keepPortalLayer(CommandEncoder encoder, Supplier<String> label, RenderPassLayout layout, GpuTextureView color,
                                                Optional<Vector4fc> clearColor, GpuTextureView depth, OptionalDouble clearDepth,
                                                Operation<RenderPass> original) {
        if (PortalViewRenderer.instance().clearsLayer()) {
            return original.call(encoder, label, layout, color, Optional.<Vector4fc>empty(), depth, OptionalDouble.empty());
        }
        return original.call(encoder, label, layout, color, clearColor, depth, clearDepth);
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/LevelRenderer;repositionCamera(Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V"))
    private void wormholes$keepSharedViewArea(LevelRenderer renderer, CameraRenderState camera, Operation<Void> original) {
        if (!PortalViewRenderer.instance().sharedLayer()) {
            original.call(renderer, camera);
        }
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher;uploadTerrainBuffersToGpu()V"))
    private void wormholes$keepSharedTerrainBuffers(SectionRenderDispatcher dispatcher, Operation<Void> original) {
        if (!PortalViewRenderer.instance().sharedLayer()) {
            original.call(dispatcher);
        }
    }

    @WrapOperation(method = "compileSections", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/LevelRenderer;scheduleTranslucentSectionResort(Lnet/minecraft/world/phys/Vec3;)V"))
    private void wormholes$keepSharedSorting(LevelRenderer renderer, Vec3 camera, Operation<Void> original) {
        if (!PortalViewRenderer.instance().sharedLayer()) {
            original.call(renderer, camera);
        }
    }

    @Unique
    private static boolean wormholes$meshViews() {
        WormholesClient client = WormholesClient.instance();
        return !PortalViewRenderer.instance().nested() && (client == null
            || client.viewsAttachedTo(Minecraft.getInstance().level) && !client.seamlessTravel().view().active());
    }
}
