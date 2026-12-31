package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.wormholes.modded.client.render.CoatingUniforms;
import art.arcane.wormholes.modded.client.render.PortalCutPipelines;
import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.renderer.RenderPipelines;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/** Every pass, pipeline and buffer of the views. The caller sets the stencil test; opening a pass keeps it. */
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
        List<RenderPipeline> pipelines = new ArrayList<>(StencilPipelines.ALL);
        pipelines.addAll(PortalCutPipelines.all());
        pipelines.add(RenderPipelines.TRACY_BLIT);
        boolean ready = true;
        try (PortalShaderScope scope = PortalShaderScope.rendering()) {
            for (RenderPipeline pipeline : pipelines) {
                if (RenderSystem.getCompiledPipelineNullable(pipeline) == null) {
                    ready = false;
                    LOGGER.warn("Portal views fall back to streamed meshes: pipeline {} did not compile", pipeline.getLocation());
                }
            }
        }
        return ready;
    }

    static void clearStencil(RenderTarget target) {
        try (RenderPass pass = open("Wormholes portal stencil clear", target)) {
            ApertureStencil.clear();
        }
    }

    static void clearRoot(RenderTarget target, Vector4fc color) {
        throw new UnsupportedOperationException("The game clears its own target");
    }

    /** Clears color and depth of the pixels the stencil test lets through. */
    static void clearView(RenderTarget target, Vector4fc color, LayerRegion region) {
        try (PortalShaderScope scope = PortalShaderScope.rendering();
             RenderPass pass = open("Wormholes portal layer clear", target)) {
            restrict(pass, region);
            pass.setPipeline(RenderSystem.getCompiledPipeline(StencilPipelines.CLEAR));
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(new Matrix4f(),
                new Vector4f(color.x(), color.y(), color.z(), 0.0F)));
            pass.draw(3, 1, 0, 0);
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
        try (PortalShaderScope scope = PortalShaderScope.rendering();
             RenderPass pass = open("Wormholes portal stencil reset", target)) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(StencilPipelines.RESET));
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(new Matrix4f()));
            pass.draw(3, 1, 0, 0);
        }
    }

    static void copyColor(RenderTarget source, RenderTarget target, boolean filtered, LayerRegion region) {
        try (PortalShaderScope scope = PortalShaderScope.rendering();
             RenderPass pass = open("Wormholes portal layer composite", target)) {
            restrict(pass, region);
            pass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.TRACY_BLIT));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("InSampler", source.getColorTextureView(),
                RenderSystem.getSamplerCache().getClampToEdge(filtered ? FilterMode.LINEAR : FilterMode.NEAREST));
            pass.draw(3, 1, 0, 0);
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
        return new TextureTarget("Wormholes portal layer " + depth, like.width, like.height, like.getColorTexture().getFormat(),
            like.getDepthTexture().getFormat());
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
        try (PortalShaderScope scope = PortalShaderScope.rendering(); RenderPass pass = open(label, target)) {
            if (region != null) {
                restrict(pass, region);
            }
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(aperture.view()));
            if (coating != null) {
                pass.setUniform("Coating", coating);
            }
            aperture.mesh().draw(pass);
        }
    }

    private static RenderPass open(String label, RenderTarget target) {
        return RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> label, target.getColorTextureView(), Optional.empty(),
            target.getDepthTextureView(), OptionalDouble.empty());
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
