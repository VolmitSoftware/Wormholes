package art.arcane.wormholes.modded.client.render;

import art.arcane.wormholes.modded.client.render.iris.PackSceneDepth;
import art.arcane.wormholes.modded.client.render.iris.PackScenes;
import art.arcane.wormholes.modded.mixin.client.IrisPortalRenderingAccess;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.targets.RenderTargets;
import net.minecraft.resources.Identifier;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Writes the aperture layer into a shader pack's opaque scene after its deferred passes and before its translucent
 * geometry, so the pack draws and shades everything translucent in front of an aperture over the view, and every later
 * pass (fog up to the aperture, bloom, exposure, temporal upscaling, tone mapping) treats the view as part of its scene.
 * The aperture plane goes into the pack's depth and its pre-translucent copy, so translucent geometry behind an aperture
 * stays hidden and what is in front of it draws over the view. The view's own depth replaces the plane right before the
 * pack's temporal pass ({@link PackSceneDepth}); a pack without one keeps its views after the final pass.
 */
final class PackScenePlacement implements AutoCloseable {
    private static final RenderPipeline PIPELINE = RenderPipeline.builder()
        .withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_pack_scene"))
        .withVertexShader("core/screentriangle")
        .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_pack_scene"))
        .withBindGroupLayout(BindGroupLayout.builder().withUniform("PackScene", UniformType.UNIFORM_BUFFER)
            .withUniform("LayerColor", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("LayerDepth", UniformType.COMBINED_IMAGE_SAMPLER).build())
        .withDepthStencilState(DepthStencilState.DEFAULT).withColorTargetState(ColorTargetState.DEFAULT)
        .withCull(false).withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();
    /**
     * The placement's own draw, testing the same depth with the same fragment depth, so it passes at exactly the texels the
     * placement writes; instead of colour it records there the view's depth to hand the temporal pass and that the texel
     * holds a view. A texel whose view point lay outside every view in the previous frame (revealed past an aperture's rim
     * as the camera moves) has no view in the pack's history to reproject from; it keeps the plane's depth, which carries
     * it to where the aperture was, and so to view pixels, instead of to the camera's world beside the aperture. Every
     * texel also records its gap, how far apart in render texels the plane and its own depth put it in the previous frame,
     * which sets how wide the depth write eases from a revealed texel's plane depth into the true depth beside it.
     */
    private static final RenderPipeline PLACED = RenderPipeline.builder()
        .withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_pack_scene_placed"))
        .withVertexShader("core/screentriangle")
        .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_pack_scene"))
        .withShaderDefine("PLACED")
        .withBindGroupLayout(BindGroupLayout.builder().withUniform("PackScene", UniformType.UNIFORM_BUFFER)
            .withUniform("LayerDepth", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("ViewDepth", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("PreviousPlaced", UniformType.COMBINED_IMAGE_SAMPLER).build())
        .withDepthStencilState(new DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false)).withColorTargetState(ColorTargetState.DEFAULT)
        .withCull(false).withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();
    private static final Vector4f NOT_PLACED = new Vector4f(-2.0F, 0.0F, 0.0F, 0.0F);
    private static final int UBO_SIZE = 112;

    private GpuBuffer uniform;
    private final GpuTexture[] placed = new GpuTexture[2];
    private final GpuTextureView[] placedViews = new GpuTextureView[2];
    private int current;
    private long placedFrame = Long.MIN_VALUE;
    private final Matrix4f previousClip = new Matrix4f();
    private final Vector3d previousEye = new Vector3d();
    private String mode = "none";

    /**
     * Draws a full-resolution display-referred colour and its depth (0 where nothing is drawn) into the scene of the camera's
     * pack, and queues {@code viewDepth}, what the views show in the main projection's depth, for the pack's temporal pass;
     * false when the pack has no scene or no temporal pass, which leaves the frame untouched.
     */
    boolean place(GpuTextureView layerColor, GpuTextureView layerDepth, GpuTextureView viewDepth, PackRenderRegion region, Matrix4f rootClip,
                  Vec3 eye, long frame) {
        if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline)) {
            mode = "none";
            return false;
        }
        PackScenes.Scene scene = PackScenes.of(pipeline);
        if (scene == null || scene.temporal() == null) {
            mode = scene == null ? "post-final (no lit scene)" : "post-final (no temporal pass)";
            return false;
        }
        RenderTargets targets = ((IrisPortalRenderingAccess) (Object) pipeline).wormholes$renderTargets();
        GpuTextureView color = PackScenes.target(pipeline, scene)
            .getTextureView(pipeline.getFlippedAfterTranslucent().contains(scene.target()), false);
        GpuTextureView depth = targets.getDepthTextureView(0);
        boolean continued = fit(depth.texture()) && placedFrame == frame - 1L;
        current ^= 1;
        GpuTextureView placedDepth = placedViews[current];
        GpuTextureView previous = placedViews[current ^ 1];
        if (!continued) {
            try (RenderPass clear = PortalPasses.open(() -> "Wormholes views placed in pack scene clear", previous, Optional.of(NOT_PLACED), null,
                OptionalDouble.empty())) {
            }
        }
        write(region, scene, rootClip, eye);
        previousClip.set(rootClip);
        previousEye.set(eye.x, eye.y, eye.z);
        placedFrame = frame;
        try (PortalShaderScope scope = PortalShaderScope.rendering()) {
            try (RenderPass pass = PortalPasses.open(() -> "Wormholes views placed in pack scene", placedDepth, Optional.of(NOT_PLACED), depth,
                OptionalDouble.empty())) {
                pass.setPipeline(PortalPasses.compiled(PLACED, pass));
                pass.setUniform("PackScene", uniform.slice());
                pass.setUniform("LayerDepth", layerDepth, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
                pass.setUniform("ViewDepth", viewDepth, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
                pass.setUniform("PreviousPlaced", previous, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
                pass.draw(3, 1, 0, 0);
            }
            try (RenderPass pass = PortalPasses.open(() -> "Wormholes views in pack scene", color, Optional.empty(), depth, OptionalDouble.empty())) {
                pass.setPipeline(PortalPasses.compiled(PIPELINE, pass));
                pass.setUniform("PackScene", uniform.slice());
                pass.setUniform("LayerColor", layerColor, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
                pass.setUniform("LayerDepth", layerDepth, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
                pass.draw(3, 1, 0, 0);
            }
        }
        targets.copyPreTranslucentDepth();
        // depthtex1 is now depthtex0 as the placement left it
        PackSceneDepth.queue(pipeline, placedDepth, targets.getDepthTextureView(1), 0, 0);
        mode = "scene (view depth before " + scene.temporal() + ", scene primaries: " + (scene.rec2020() ? "rec2020 (source match)" : "srgb (default)") + ")";
        return true;
    }

    /** Where the last frame put its plain views, for the debug line. */
    String mode() {
        return mode;
    }

    /** Sizes both placement records like {@code like}; false when they had to be created, so neither holds a frame. */
    private boolean fit(GpuTexture like) {
        int width = like.getWidth(0);
        int height = like.getHeight(0);
        if (placed[0] != null && placed[0].getWidth(0) == width && placed[0].getHeight(0) == height) {
            return true;
        }
        closePlaced();
        for (int index = 0; index < placed.length; index++) {
            placed[index] = RenderSystem.getDevice().createTexture("Wormholes views placed in pack scene",
                GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RG32_FLOAT, width, height, 1, 1);
            placedViews[index] = RenderSystem.getDevice().createTextureView(placed[index]);
        }
        return false;
    }

    private void closePlaced() {
        for (int index = 0; index < placed.length; index++) {
            if (placedViews[index] != null) {
                placedViews[index].close();
                placedViews[index] = null;
            }
            if (placed[index] != null) {
                placed[index].close();
                placed[index] = null;
            }
        }
        placedFrame = Long.MIN_VALUE;
    }

    /**
     * Region, scene, the map from this frame's normalized device coordinates to the previous frame's clip space (the pack
     * reprojects with the camera's motion, so a point of the view keeps its place in the world between frames), and whether
     * device depth runs from zero to one.
     */
    private void write(PackRenderRegion region, PackScenes.Scene scene, Matrix4f rootClip, Vec3 eye) {
        if (uniform == null) {
            uniform = RenderSystem.getDevice().createBuffer(() -> "Wormholes pack scene", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, UBO_SIZE);
        }
        Matrix4f reproject = new Matrix4f(previousClip)
            .translate((float) (eye.x - previousEye.x), (float) (eye.y - previousEye.y), (float) (eye.z - previousEye.z))
            .mul(new Matrix4f(rootClip).invert());
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer data = Std140Builder.onStack(stack, UBO_SIZE)
                .putVec4((float) region.scaleX(), (float) region.scaleY(), (float) region.offsetX(), (float) region.offsetY())
                .putVec4(scene.rec2020() ? 1.0F : 0.0F, 0.0F, 0.0F, 0.0F)
                .putMat4f(reproject)
                .putVec4(ClientRenderAccess.zeroToOneDepth() ? 1.0F : 0.0F, 0.0F, 0.0F, 0.0F).get();
            RenderSystem.getDevice().createCommandEncoder().writeToBuffer(uniform.slice(), data);
        }
    }

    @Override
    public void close() {
        PackSceneDepth.close();
        closePlaced();
        if (uniform != null) {
            uniform.close();
            uniform = null;
        }
    }
}
