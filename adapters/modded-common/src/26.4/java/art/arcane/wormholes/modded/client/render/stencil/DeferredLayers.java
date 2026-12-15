/*
 * Derived from Immersive Portals (https://github.com/iPortalTeam/ImmersivePortalsMod),
 * Copyright 2020 qouteall, licensed under the Apache License, Version 2.0.
 * Modified for Wormholes: the per-layer deferred framebuffers of IrisPortalRenderer on the 26.x render targets, copying finished
 * layer images, marking portal openings by stencil and compositing inner layers under that stencil.
 */
package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.CoatingUniforms;
import art.arcane.wormholes.modded.client.render.PackRenderRegion;
import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewResolution;
import art.arcane.wormholes.modded.client.render.iris.IrisViewTarget;
import art.arcane.wormholes.modded.client.render.PortalDepthCopy;
import art.arcane.wormholes.modded.client.render.PortalGpuMesh;
import art.arcane.wormholes.modded.client.render.PortalPasses;
import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

final class DeferredLayers implements AutoCloseable {
    private static final int UNIFORM_USAGE = GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST;
    private static final Vector4fc NO_PLANE = new Vector4f();

    private final TextureTarget[] targets;
    private final LayerRegion[] captured;
    private final LayerRegion[] marks;
    private final int[] stencilBase;
    private TextureTarget scaled;
    private GpuBuffer projection;
    private final PortalDepthCopy depthCopy = new PortalDepthCopy();

    DeferredLayers(int maxDepth) {
        targets = new TextureTarget[maxDepth + 1];
        captured = new LayerRegion[maxDepth + 1];
        marks = new LayerRegion[maxDepth + 1];
        stencilBase = new int[maxDepth + 1];
    }

    // Siblings finish compositing before the next camera starts. Nested views inherit the same target.
    RenderTarget scaled(RenderTarget main, ViewResolution resolution) {
        int width = resolution.size(main.width, 0, true);
        int height = resolution.size(main.height, 0, true);
        if (width == main.width && height == main.height) {
            return main;
        }
        if (scaled == null || scaled.width != width || scaled.height != height
            || scaled.getColorTexture().getFormat() != main.getColorTexture().getFormat()
            || scaled.getDepthTexture().getFormat() != main.getDepthTexture().getFormat()) {
            if (scaled != null) {
                scaled.destroyBuffers();
                scaled = null;
            }
            scaled = IrisViewTarget.create(main, width, height);
        }
        return scaled;
    }

    void capture(RenderTarget main, int depth) {
        TextureTarget layer = target(main, depth);
        // The root must restore the entire screen after a world pass. Deeper images
        // can only be sampled through the stencil mark in the parent framebuffer.
        LayerRegion area = depth == 0 ? new LayerRegion(0, 0, main.width, main.height)
            : marks[depth - 1].sampled(targets[depth - 1].width, targets[depth - 1].height, main.width, main.height);
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.copyTextureToTexture(main.getColorTexture(), layer.getColorTexture(), 0,
            area.left(), area.bottom(), area.left(), area.bottom(), area.width(), area.height());
        PackRenderRegion region = ClientPortalRenderer.instance().packRegion();
        if (region.identity()) {
            depthCopy.copy(main.getDepthTexture(), layer.getDepthTexture(), area.left(), area.bottom(), area.width(), area.height());
        } else {
            // the aperture marks and depth that follow are full resolution, so a pack that drew its scene scaled is read back to full size
            ClientPortalRenderer.instance().resamplePackDepth(region, main.getDepthTextureView(), layer);
        }
        captured[depth] = area;
    }

    void forget(int depth) {
        captured[depth] = null;
    }

    void mark(int depth, PortalGpuMesh mesh, boolean shaped, Matrix4f aperture, Matrix4fc projectionMatrix, Vector4fc clipPlane,
              PortalViewSelection.Window window) {
        TextureTarget layer = targets[depth];
        marks[depth] = captured[depth].mark(window, layer.width, layer.height);
        stencilBase[depth] = depth == 0 ? resetStencil(layer, null, 0)
            : resetStencil(layer, targets[depth - 1], stencilBase[depth - 1]);
        GpuBufferSlice previousProjection = RenderSystem.getProjectionMatrixBuffer();
        ProjectionType previousType = RenderSystem.getProjectionType();
        RenderSystem.setProjectionMatrix(projection(projectionMatrix, clipPlane == null ? NO_PLANE : clipPlane), ProjectionType.PERSPECTIVE);
        PortalStencil.clipping(clipPlane != null);
        try (PortalShaderScope scope = PortalShaderScope.rendering();
             RenderPass pass = open(layer, "Wormholes deferred portal mark")) {
            restrict(pass, depth);
            PortalStencil.mark(stencilBase[depth]);
            pass.setPipeline(PortalPasses.compiled(StencilPipelines.mark(shaped), pass));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(aperture));
            mesh.draw(pass);
        } finally {
            PortalStencil.clipping(false);
            PortalStencil.restore(0);
            RenderSystem.setProjectionMatrix(previousProjection, previousType);
        }
    }

    void composite(RenderTarget main, int inner, int outer) {
        GpuTextureView source = captured[inner] != null ? targets[inner].getColorTextureView() : main.getColorTextureView();
        try (PortalShaderScope scope = PortalShaderScope.rendering();
             RenderPass pass = open(targets[outer], "Wormholes deferred portal composite")) {
            restrict(pass, outer);
            PortalStencil.limit(stencilBase[outer] + 1);
            pass.setPipeline(PortalPasses.compiled(RenderPipelines.TRACY_BLIT, pass));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("InSampler", source, RenderSystem.getSamplerCache().getClampToEdge(sampling(main, targets[outer])));
            pass.draw(3, 1, 0, 0);
        } finally {
            PortalStencil.restore(0);
            captured[inner] = null;
        }
    }

    void coat(int outer, ApertureCoating coating, boolean mirror, PortalGpuMesh mesh, boolean shaped, Matrix4f aperture, Matrix4fc projectionMatrix,
              Vector4fc clipPlane) {
        if (coating.isNone(mirror)) {
            return;
        }
        GpuBufferSlice previousProjection = RenderSystem.getProjectionMatrixBuffer();
        ProjectionType previousType = RenderSystem.getProjectionType();
        RenderSystem.setProjectionMatrix(projection(projectionMatrix, clipPlane == null ? NO_PLANE : clipPlane), ProjectionType.PERSPECTIVE);
        PortalStencil.clipping(clipPlane != null);
        try (PortalShaderScope scope = PortalShaderScope.rendering();
             RenderPass pass = open(targets[outer], "Wormholes deferred aperture coating")) {
            restrict(pass, outer);
            PortalStencil.limit(stencilBase[outer] + 1);
            pass.setPipeline(PortalPasses.compiled(StencilPipelines.coating(shaped), pass));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(aperture));
            pass.setUniform("Coating", CoatingUniforms.buffer(coating, mirror));
            mesh.draw(pass);
        } finally {
            PortalStencil.clipping(false);
            PortalStencil.restore(0);
            RenderSystem.setProjectionMatrix(previousProjection, previousType);
        }
    }

    void finish(RenderTarget main) {
        TextureTarget layer = targets[0];
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.copyTextureToTexture(layer.getColorTexture(), main.getColorTexture(), 0, 0, 0, 0, 0, main.width, main.height);
        depthCopy.copy(layer.getDepthTexture(), main.getDepthTexture(), main.width, main.height);
        captured[0] = null;
    }

    @Override
    public void close() {
        for (int depth = 0; depth < targets.length; depth++) {
            if (targets[depth] != null) {
                targets[depth].destroyBuffers();
                targets[depth] = null;
            }
            captured[depth] = null;
        }
        if (projection != null) {
            projection.close();
            projection = null;
        }
        if (scaled != null) {
            scaled.destroyBuffers();
            scaled = null;
        }
        depthCopy.close();
    }

    private TextureTarget target(RenderTarget main, int depth) {
        TextureTarget layer = targets[depth];
        GpuTexture color = main.getColorTexture();
        GpuTexture depthTexture = main.getDepthTexture();
        if (layer != null && layer.width == main.width && layer.height == main.height
            && layer.getColorTexture().getFormat() == color.getFormat() && layer.getDepthTexture().getFormat() == depthTexture.getFormat()) {
            return layer;
        }
        if (layer != null) {
            layer.destroyBuffers();
        }
        layer = new TextureTarget("Wormholes portal layer " + depth, main.width, main.height, color.getFormat(), depthTexture.getFormat());
        targets[depth] = layer;
        return layer;
    }

    private void restrict(RenderPass pass, int depth) {
        LayerRegion area = marks[depth];
        pass.enableScissor(area.left(), area.bottom(), area.width(), area.height());
    }

    private static FilterMode sampling(RenderTarget source, RenderTarget destination) {
        return source.width == destination.width && source.height == destination.height ? FilterMode.NEAREST : FilterMode.LINEAR;
    }

    int resetStencil(RenderTarget layer, RenderTarget parent, int parentBase) {
        if (parent == null || sampling(layer, parent) == FilterMode.NEAREST) {
            // With nearest sampling the parent already masks this exact pixel when compositing.
            RenderSystem.getDevice().createCommandEncoder().clearStencilTexture(layer.getDepthTexture(), (byte) 0);
            return 0;
        }
        // Linear filtering can read across the parent's edge. Keep its mask
        // on this transition, with the backend's full nearest texel mapping.
        depthCopy.copyStencil(parent.getDepthTexture(), layer.getDepthTexture(), layer.width, layer.height);
        return parentBase + 1;
    }

    private GpuBufferSlice projection(Matrix4fc matrix, Vector4fc clipPlane) {
        if (projection == null) {
            projection = RenderSystem.getDevice().createBuffer(() -> "Wormholes deferred portal projection", UNIFORM_USAGE,
                PortalClipShaders.PROJECTION_UBO_SIZE);
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer data = Std140Builder.onStack(stack, PortalClipShaders.PROJECTION_UBO_SIZE).putMat4f(matrix).putVec4(clipPlane).get();
            RenderSystem.getDevice().createCommandEncoder().writeToBuffer(projection.slice(), data);
        }
        return projection.slice();
    }

    private static RenderPass open(TextureTarget target, String label) {
        return PortalPasses.open(() -> label, target);
    }
}
