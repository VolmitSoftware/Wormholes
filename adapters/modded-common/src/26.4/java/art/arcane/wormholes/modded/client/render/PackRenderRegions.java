package art.arcane.wormholes.modded.client.render;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.render.iris.IrisCutShading;
import art.arcane.wormholes.modded.client.render.iris.IrisMeshFrame;
import art.arcane.wormholes.modded.client.render.iris.IrisProbeFrame;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Where the active shader pack draws its scene in its own targets, measured once per loaded pack and framebuffer size
 * by drawing a known quad through the pack's terrain program and reading back the pixels it covered; and the pack's depth
 * resampled from that region to full resolution, for every depth test a full-resolution image makes against it.
 */
final class PackRenderRegions implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** The probe quad covers this half extent of normalized device coordinates on each axis, centred. */
    private static final float PROBE_EXTENT = 0.5F;
    private static final float PROBE_DISTANCE = 4.0F;
    private static final int REGION_UBO_SIZE = 16;
    private static final int UNIFORM_USAGE = GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST;

    private Object measuredPack;
    private int measuredWidth;
    private int measuredHeight;
    private PackRenderRegion measured = PackRenderRegion.IDENTITY;
    private boolean probing;
    private TextureTarget saved;
    private TextureTarget scratch;
    private GpuBuffer regionBuffer;
    private PackRenderRegion written;
    private ProjectionMatrixBuffer projection;
    private final PortalDepthCopy depthCopy = new PortalDepthCopy();

    /** The region of the pack rendering now at the main target's size; the identity until it has been measured. */
    PackRenderRegion region() {
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        if (measuredPack == null || measuredPack != IrisProbeFrame.pack()
            || (measuredWidth != main.width || measuredHeight != main.height)
            && PortalStencilRenderer.instance().viewTarget() == null) {
            return PackRenderRegion.IDENTITY;
        }
        return measured;
    }

    /** True while the probe's own pack frame runs, whose final pass must not composite views. */
    boolean probing() {
        return probing;
    }

    /**
     * Measures the active pack once for its pipeline and the main target's size, keeping the main target's colour and depth
     * as they were. The measured region applies from the next frame on.
     */
    void measure(PortalPipelines pipelines, Matrix4fc frameProjection) {
        if (probing || !IrisMeshFrame.available()) {
            return;
        }
        Object pack = IrisProbeFrame.pack();
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        if (pack == null || pack == measuredPack && main.width == measuredWidth && main.height == measuredHeight || !IrisProbeFrame.ready()) {
            return;
        }
        measuredPack = pack;
        measuredWidth = main.width;
        measuredHeight = main.height;
        measured = PackRenderRegion.IDENTITY;
        probing = true;
        try {
            if (!probe(pipelines, main, frameProjection)) {
                measuredPack = null;
            }
        } catch (RuntimeException failure) {
            LOGGER.error("Could not measure where the shader pack draws its scene; portal views keep its depth unscaled", failure);
        } finally {
            probing = false;
        }
    }

    /** Writes {@code source}, a depth texture the pack drew, resampled to full resolution into the depth of {@code destination}. */
    void resample(PortalPipelines pipelines, PackRenderRegion region, GpuTextureView source, RenderTarget destination) {
        draw(pipelines, region, source, destination, false);
    }

    /** The main target's depth resampled to full resolution, in a target the size and formats of the main target. */
    RenderTarget resampledMain(PortalPipelines pipelines, PackRenderRegion region) {
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        TextureTarget target = scratch(main);
        draw(pipelines, region, main.getDepthTextureView(), target, false);
        return target;
    }

    /** False when the pack could not run the probe frame yet; the next frame tries again. */
    private boolean probe(PortalPipelines pipelines, RenderTarget main, Matrix4fc frameProjection) {
        TextureTarget keep = saved(main);
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.copyTextureToTexture(main.getColorTexture(), keep.getColorTexture(), 0, 0, 0, 0, 0, main.width, main.height);
        depthCopy.copy(main.getDepthTexture(), keep.getDepthTexture(), main.width, main.height);
        Matrix4f probeProjection = new Matrix4f(frameProjection);
        double[] expected = new double[4];
        TextureTarget mask = scratch(main);
        try (PortalGpuMesh quad = quad(probeProjection, expected, main.width, main.height)) {
            GpuBufferSlice previousProjection = RenderSystem.getProjectionMatrixBuffer();
            ProjectionType previousType = RenderSystem.getProjectionType();
            try {
                RenderSystem.setProjectionMatrix(projection().getBuffer(probeProjection), ProjectionType.PERSPECTIVE);
                boolean ran = IrisProbeFrame.run(probeProjection, () -> drawQuad(main, quad), () -> draw(pipelines, PackRenderRegion.IDENTITY,
                    main.getDepthTextureView(), mask, true));
                if (!ran) {
                    return false;
                }
            } finally {
                RenderSystem.setProjectionMatrix(previousProjection, previousType);
                encoder.copyTextureToTexture(keep.getColorTexture(), main.getColorTexture(), 0, 0, 0, 0, 0, main.width, main.height);
                depthCopy.copy(keep.getDepthTexture(), main.getDepthTexture(), main.width, main.height);
            }
        }
        read(mask, expected);
        return true;
    }

    private static void drawQuad(RenderTarget main, PortalGpuMesh quad) {
        try (RenderPass pass = PortalPasses.open(() -> "Wormholes pack region probe", main.getColorTextureView(), Optional.empty(),
            main.getDepthTextureView(), OptionalDouble.empty())) {
            CompiledRenderPipeline pipeline = IrisCutShading.INSTANCE.begin(ChunkSectionLayer.SOLID, pass);
            try {
                if (pipeline == null) {
                    return;
                }
                pass.setPipeline(pipeline);
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("Sampler0", Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(),
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
                pass.setUniform("Sampler2", Minecraft.getInstance().gameRenderer.lightmap(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
                pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(new Matrix4f()));
                quad.draw(pass);
            } finally {
                IrisCutShading.INSTANCE.end();
            }
        }
    }

    /** Reads the probe mask back once the GPU has drawn it and fits the region from the pixels the pack covered. */
    private void read(TextureTarget mask, double[] expected) {
        GpuTexture texture = mask.getColorTexture();
        int width = mask.width;
        int height = mask.height;
        int pixel = texture.getFormat().blockSize();
        GpuBuffer buffer = RenderSystem.getDevice().createBuffer(() -> "Wormholes pack region probe readback",
            GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, (long) width * height * pixel);
        RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(texture, buffer, 0L, 0);
        Object pack = measuredPack;
        RenderSystem.queueFencedTask(() -> {
            try (GpuBufferSlice.MappedView view = buffer.map(true, false)) {
                int[] covered = covered(view.data(), width, height, pixel);
                if (pack != measuredPack || width != measuredWidth || height != measuredHeight) {
                    return;
                }
                if (covered == null) {
                    LOGGER.error("The shader pack drew none of the region probe; portal views keep its depth unscaled");
                    return;
                }
                measured = PackRenderRegion.fit(width, height, expected, covered);
                LOGGER.info("Shader pack scene region at {}x{}: {}", width, height, measured);
            } catch (RuntimeException failure) {
                LOGGER.error("Could not read where the shader pack draws its scene; portal views keep its depth unscaled", failure);
            } finally {
                buffer.close();
            }
        });
    }

    /** The first and last covered column and row (rows from the bottom), or null when the pack covered nothing. */
    private static int[] covered(ByteBuffer data, int width, int height, int pixel) {
        int left = Integer.MAX_VALUE;
        int bottom = Integer.MAX_VALUE;
        int right = -1;
        int top = -1;
        for (int row = 0; row < height; row++) {
            int rowStart = row * width * pixel;
            for (int column = 0; column < width; column++) {
                if (data.get(rowStart + column * pixel) == 0) {
                    continue;
                }
                left = Math.min(left, column);
                right = Math.max(right, column);
                bottom = Math.min(bottom, row);
                top = Math.max(top, row);
            }
        }
        return right < 0 ? null : new int[] {left, bottom, right, top};
    }

    /**
     * A quad facing the camera that covers {@link #PROBE_EXTENT} of normalized device coordinates around the centre under
     * {@code projection}, drawn with both windings; {@code expected} receives its framebuffer pixel edges.
     */
    private static PortalGpuMesh quad(Matrix4f projection, double[] expected, int width, int height) {
        Vector4f centre = projection.transform(new Vector4f(0.0F, 0.0F, -PROBE_DISTANCE, 1.0F));
        float depth = centre.z / centre.w;
        Matrix4f inverse = new Matrix4f(projection).invert();
        float[][] corners = new float[4][];
        float[][] ndc = {{-PROBE_EXTENT, -PROBE_EXTENT}, {PROBE_EXTENT, -PROBE_EXTENT}, {PROBE_EXTENT, PROBE_EXTENT}, {-PROBE_EXTENT, PROBE_EXTENT}};
        for (int index = 0; index < 4; index++) {
            Vector4f view = inverse.transform(new Vector4f(ndc[index][0], ndc[index][1], depth, 1.0F));
            corners[index] = new float[] {view.x / view.w, view.y / view.w, view.z / view.w};
        }
        expected[0] = (1.0D - PROBE_EXTENT) * 0.5D * width;
        expected[1] = (1.0D - PROBE_EXTENT) * 0.5D * height;
        expected[2] = (1.0D + PROBE_EXTENT) * 0.5D * width;
        expected[3] = (1.0D + PROBE_EXTENT) * 0.5D * height;
        TextureAtlas atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
        TextureAtlasSprite sprite = atlas.getSprite(Identifier.withDefaultNamespace("block/stone"));
        float u = (sprite.getU0() + sprite.getU1()) * 0.5F;
        float v = (sprite.getV0() + sprite.getV1()) * 0.5F;
        VertexFormat format = PortalTerrainVertices.FORMAT;
        int stride = format.getVertexSize();
        ByteBuffer vertices = MemoryUtil.memCalloc(8 * stride);
        ByteBuffer indices = MemoryUtil.memAlloc(12 * Short.BYTES);
        try {
            int[] order = {0, 1, 2, 3, 0, 3, 2, 1};
            for (int vertex = 0; vertex < 8; vertex++) {
                float[] corner = corners[order[vertex]];
                int base = vertex * stride;
                int position = base + format.getElement("Position").offset();
                vertices.putFloat(position, corner[0]).putFloat(position + 4, corner[1]).putFloat(position + 8, corner[2]);
                vertices.putInt(base + format.getElement("Color").offset(), -1);
                int uv = base + format.getElement("UV0").offset();
                vertices.putFloat(uv, u).putFloat(uv + 4, v);
                int light = base + format.getElement("UV2").offset();
                vertices.putShort(light, (short) 240).putShort(light + 2, (short) 240);
                vertices.put(base + format.getElement("Normal").offset() + 2, (byte) (vertex < 4 ? 127 : -127));
                int mid = base + format.getElement("mc_midTexCoord").offset();
                vertices.putFloat(mid, u).putFloat(mid + 4, v);
                int tangent = base + format.getElement("at_tangent").offset();
                vertices.put(tangent, (byte) 127).put(tangent + 3, (byte) 127);
            }
            for (int face = 0; face < 2; face++) {
                int first = face * 4;
                for (int index : new int[] {0, 1, 2, 2, 3, 0}) {
                    indices.putShort((short) (first + index));
                }
            }
            indices.flip();
            return new PortalGpuMesh(vertices, indices, IndexType.SHORT, 12);
        } finally {
            MemoryUtil.memFree(vertices);
            MemoryUtil.memFree(indices);
        }
    }

    private void draw(PortalPipelines pipelines, PackRenderRegion region, GpuTextureView source, RenderTarget destination, boolean probe) {
        GpuBufferSlice uniform = regionBuffer(region);
        try (RenderPass pass = PortalPasses.open(() -> probe ? "Wormholes pack region mask" : "Wormholes pack depth resample",
            destination.getColorTextureView(), probe ? Optional.of(new Vector4f(0.0F)) : Optional.empty(), destination.getDepthTextureView(),
            OptionalDouble.empty())) {
            pass.setPipeline(pipelines.packDepth(probe, pass));
            pass.setUniform("PackRegion", uniform);
            pass.setUniform("InSampler", source, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.draw(3, 1, 0, 0);
        }
    }

    private GpuBufferSlice regionBuffer(PackRenderRegion region) {
        if (regionBuffer == null) {
            regionBuffer = RenderSystem.getDevice().createBuffer(() -> "Wormholes pack region", UNIFORM_USAGE, REGION_UBO_SIZE);
        }
        if (!region.equals(written)) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                ByteBuffer data = Std140Builder.onStack(stack, REGION_UBO_SIZE).putVec4((float) region.scaleX(), (float) region.scaleY(),
                    (float) region.offsetX(), (float) region.offsetY()).get();
                RenderSystem.getDevice().createCommandEncoder().writeToBuffer(regionBuffer.slice(), data);
            }
            written = region;
        }
        return regionBuffer.slice();
    }

    private ProjectionMatrixBuffer projection() {
        if (projection == null) {
            projection = new ProjectionMatrixBuffer("Wormholes pack region probe projection");
        }
        return projection;
    }

    private TextureTarget saved(RenderTarget main) {
        saved = sized(saved, main, "Wormholes pack region kept frame");
        return saved;
    }

    private TextureTarget scratch(RenderTarget main) {
        scratch = sized(scratch, main, "Wormholes pack depth");
        return scratch;
    }

    private static TextureTarget sized(TextureTarget target, RenderTarget main, String label) {
        GpuTexture color = main.getColorTexture();
        GpuTexture depth = main.getDepthTexture();
        if (target != null && target.width == main.width && target.height == main.height && target.getColorTexture().getFormat() == color.getFormat()
            && target.getDepthTexture().getFormat() == depth.getFormat()) {
            return target;
        }
        if (target != null) {
            target.destroyBuffers();
        }
        return new TextureTarget(label, main.width, main.height, color.getFormat(), depth.getFormat());
    }

    @Override
    public void close() {
        for (TextureTarget target : new TextureTarget[] {saved, scratch}) {
            if (target != null) {
                target.destroyBuffers();
            }
        }
        saved = null;
        scratch = null;
        if (regionBuffer != null) {
            regionBuffer.close();
            regionBuffer = null;
        }
        written = null;
        if (projection != null) {
            projection.close();
            projection = null;
        }
        depthCopy.close();
        measuredPack = null;
        measured = PackRenderRegion.IDENTITY;
    }
}
