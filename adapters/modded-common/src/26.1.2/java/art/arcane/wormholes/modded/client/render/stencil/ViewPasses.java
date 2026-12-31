package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.wormholes.modded.client.render.CoatingUniforms;
import art.arcane.wormholes.modded.client.render.PortalPasses;
import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.logging.LogUtils;
import net.minecraft.client.renderer.RenderPipelines;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;

/**
 * Every pass, pipeline and buffer of the views. The caller sets the stencil test; opening a pass keeps it. Transforms are
 * written before a pass opens, because this version refuses buffer writes inside one.
 */
final class ViewPasses {
    /** The game clears the target before the hook that draws the views. */
    static final boolean OWNS_ROOT_CLEAR = false;
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Vector4fc NO_PLANE = new Vector4f(0.0F, 0.0F, 0.0F, 1.0F);
    private static GpuBuffer lens;

    private ViewPasses() {
    }

    /** Compiles every pipeline of the views; false when one failed. */
    static boolean ready(RenderTarget main) {
        boolean ready = true;
        try (PortalShaderScope scope = PortalShaderScope.rendering()) {
            for (RenderPipeline pipeline : StencilPipelines.ALL) {
                if (!RenderSystem.getDevice().precompilePipeline(pipeline).isValid()) {
                    ready = false;
                    LOGGER.warn("Portal views fall back to streamed meshes: pipeline {} did not compile", pipeline.getLocation());
                }
            }
        }
        return ready;
    }

    static void clearStencil(RenderTarget target) {
        // Opening a pass keeps the scissor of the last one, which would limit the clear.
        GlStateManager._disableScissorTest();
        try (RenderPass pass = open("Wormholes portal stencil clear", target)) {
            ApertureStencil.clear();
        }
    }

    static void clearRoot(RenderTarget target, Vector4fc color) {
        throw new UnsupportedOperationException("The game clears its own target");
    }

    /** Clears color and depth of the pixels the stencil test lets through. */
    static void clearView(RenderTarget target, Vector4fc color, LayerRegion region) {
        GpuBufferSlice transform = PortalPasses.transform(new Matrix4f(), new Vector4f(color.x(), color.y(), color.z(), 0.0F));
        try (PortalShaderScope scope = PortalShaderScope.rendering();
             RenderPass pass = open("Wormholes portal layer clear", target)) {
            restrict(pass, region);
            pass.setPipeline(StencilPipelines.CLEAR);
            pass.setUniform("DynamicTransforms", transform);
            pass.draw(0, 3);
        }
    }

    static void mask(RenderTarget target, Aperture aperture, boolean writeDepth, LayerRegion region) {
        aperture("Wormholes portal aperture mask", target,
            writeDepth ? StencilPipelines.mark(aperture.shaped()) : StencilPipelines.mask(aperture.shaped()), aperture, null, region);
    }

    static void depth(RenderTarget target, Aperture aperture) {
        aperture("Wormholes portal aperture depth", target, StencilPipelines.depth(aperture.shaped()), aperture, null, null);
    }

    static void coating(RenderTarget target, Aperture aperture, ApertureCoating coating, boolean mirror, LayerRegion region) {
        if (!coating.isNone(mirror)) {
            aperture("Wormholes aperture coating", target, StencilPipelines.coating(aperture.shaped()), aperture,
                CoatingUniforms.buffer(coating, mirror), region);
        }
    }

    /** Covers the whole target without touching color or depth. */
    static void stencilOnly(RenderTarget target) {
        GpuBufferSlice transform = PortalPasses.transform(new Matrix4f());
        try (PortalShaderScope scope = PortalShaderScope.rendering();
             RenderPass pass = open("Wormholes portal stencil reset", target)) {
            pass.setPipeline(StencilPipelines.RESET);
            pass.setUniform("DynamicTransforms", transform);
            pass.draw(0, 3);
        }
    }

    static void copyColor(RenderTarget source, RenderTarget target, boolean filtered, LayerRegion region) {
        try (PortalShaderScope scope = PortalShaderScope.rendering();
             RenderPass pass = open("Wormholes portal layer composite", target)) {
            restrict(pass, region);
            pass.setPipeline(RenderPipelines.TRACY_BLIT);
            RenderSystem.bindDefaultUniforms(pass);
            pass.bindTexture("InSampler", source.getColorTextureView(),
                RenderSystem.getSamplerCache().getClampToEdge(filtered ? FilterMode.LINEAR : FilterMode.NEAREST));
            pass.draw(0, 3);
        }
    }

    static void copyImage(RenderTarget source, RenderTarget target, LayerRegion region) {
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.copyTextureToTexture(source.getColorTexture(), target.getColorTexture(), 0, region.left(), region.bottom(), region.left(),
            region.bottom(), region.width(), region.height());
        encoder.copyTextureToTexture(source.getDepthTexture(), target.getDepthTexture(), 0, region.left(), region.bottom(), region.left(),
            region.bottom(), region.width(), region.height());
    }

    static TextureTarget layerTarget(int depth, RenderTarget like) {
        return new TextureTarget(StencilTargets.LAYER_LABEL + depth, like.width, like.height, true);
    }

    /** Projects with {@code projection}, cut at {@code clipPlane} when there is one, until the lens is closed. */
    static Lens lens(Matrix4fc projection, Vector4fc clipPlane) {
        return new Lens(projection, clipPlane);
    }

    static void close() {
        if (lens != null) {
            lens.close();
            lens = null;
        }
    }

    private static void aperture(String label, RenderTarget target, RenderPipeline pipeline, Aperture aperture, GpuBuffer coating,
                                 LayerRegion region) {
        GpuBufferSlice transform = PortalPasses.transform(aperture.view());
        try (PortalShaderScope scope = PortalShaderScope.rendering(); RenderPass pass = open(label, target)) {
            if (region != null) {
                restrict(pass, region);
            }
            pass.setPipeline(pipeline);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transform);
            if (coating != null) {
                pass.setUniform("Coating", coating);
            }
            aperture.mesh().draw(pass);
        }
    }

    private static RenderPass open(String label, RenderTarget target) {
        return PortalPasses.open(label, target.getColorTextureView(), target.getDepthTextureView());
    }

    private static void restrict(RenderPass pass, LayerRegion region) {
        pass.enableScissor(region.left(), region.bottom(), region.width(), region.height());
    }

    static final class Lens implements AutoCloseable {
        private final GpuBufferSlice previousProjection = RenderSystem.getProjectionMatrixBuffer();
        private final ProjectionType previousType = RenderSystem.getProjectionType();

        private Lens(Matrix4fc projection, Vector4fc clipPlane) {
            if (lens == null) {
                lens = RenderSystem.getDevice().createBuffer(() -> "Wormholes portal lens", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST,
                    PortalClipShaders.PROJECTION_UBO_SIZE);
            }
            try (MemoryStack stack = MemoryStack.stackPush()) {
                RenderSystem.getDevice().createCommandEncoder().writeToBuffer(lens.slice(),
                    Std140Builder.onStack(stack, PortalClipShaders.PROJECTION_UBO_SIZE).putMat4f(projection)
                        .putVec4(clipPlane == null ? NO_PLANE : clipPlane).get());
            }
            RenderSystem.setProjectionMatrix(lens.slice(), ProjectionType.PERSPECTIVE);
            ApertureStencil.clipping(clipPlane != null);
        }

        @Override
        public void close() {
            ApertureStencil.clipping(false);
            RenderSystem.setProjectionMatrix(previousProjection, previousType);
        }
    }
}
