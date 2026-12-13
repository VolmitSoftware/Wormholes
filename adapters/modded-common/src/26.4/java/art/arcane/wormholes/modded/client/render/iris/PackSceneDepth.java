package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.wormholes.modded.client.render.PortalPasses;
import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import art.arcane.wormholes.modded.mixin.client.IrisPortalCompositePassAccess;
import art.arcane.wormholes.modded.mixin.client.IrisPortalRenderingAccess;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.CompositeProgram;
import net.irisshaders.iris.targets.RenderTargets;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Hands a pack's temporal pass the true depth of the views placed in its scene. A placed view stands on its aperture plane
 * in depthtex0, so translucent geometry, particles and the hand sort against the portal surface; the temporal pass would
 * reproject the view's pixels by that plane and smear what lies far behind it. Right before that pass draws, every texel a
 * view was placed at and nothing has drawn over since gets the view's own depth. Render thread only.
 */
public final class PackSceneDepth {
    private static final RenderPipeline PIPELINE = RenderPipeline.builder()
        .withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_pack_scene_depth"))
        .withVertexShader("core/screentriangle")
        .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_pack_scene_depth"))
        .withBindGroupLayout(BindGroupLayout.builder().withUniform("PackSceneDepth", UniformType.UNIFORM_BUFFER)
            .withUniform("Placed", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("After", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("Now", UniformType.COMBINED_IMAGE_SAMPLER).build())
        .withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, true))
        .withColorTargetState(new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_NONE))
        .withCull(false).withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();
    private static final int UBO_SIZE = 16;
    private static final List<Pending> PENDING = new ArrayList<>(2);

    private static GpuTexture now;
    private static GpuTextureView nowView;
    private static GpuBuffer uniform;
    private static int written = -1;

    private PackSceneDepth() {
    }

    /**
     * Writes {@code placed} into the depthtex0 of {@code pipeline} right before its temporal pass draws this frame.
     * {@code placed} is RG32_FLOAT: R holds, in the main projection's depth, what a view shows where its aperture plane was
     * written into depthtex0 and stood, -1 where that texel was revealed this frame and keeps the plane, and -2 where no view
     * was placed; G holds how far apart, in render texels, the plane and the view's depth put the texel in the previous
     * frame, the width over which the view's depth eases in from the plane. {@code after} is depthtex0 as it was right
     * after that placement, in the same texel layout. Texel (x, y) of both is depthtex0's texel (x + originX, y + originY).
     * A texel is written only while depthtex0 still holds exactly its value from {@code after}, so whatever drew there since
     * (translucent geometry, particles, the hand) keeps its depth. Calls stack; all are dropped when the pipeline's
     * composite stage ends without reaching a temporal pass, which a pack without one never has. The caller keeps both
     * textures alive until the frame's composite stage has run.
     */
    public static void queue(IrisRenderingPipeline pipeline, GpuTextureView placed, GpuTextureView after, int originX, int originY) {
        int frame = SystemTimeUniforms.COUNTER.getAsInt();
        PENDING.removeIf(pending -> pending.frame != frame);
        PENDING.add(new Pending(pipeline, placed, after, originX, originY, frame));
    }

    /** Whether {@code pipeline} has views waiting for its temporal pass. */
    public static boolean pending(IrisRenderingPipeline pipeline) {
        for (Pending pending : PENDING) {
            if (pending.pipeline == pipeline) {
                return true;
            }
        }
        return false;
    }

    /**
     * Called before each pass of {@code pipeline}'s composite stage draws {@code program}, while views wait for it; writes
     * their depth when {@code program} is the pack's temporal pass.
     */
    public static void beforePass(IrisRenderingPipeline pipeline, List<?> passes, CompositeProgram program) {
        PackScenes.Scene scene = PackScenes.of(pipeline);
        if (scene == null || scene.temporal() == null || !scene.temporal().equals(name(passes, program))) {
            return;
        }
        RenderTargets targets = ((IrisPortalRenderingAccess) (Object) pipeline).wormholes$renderTargets();
        GpuTextureView depth = targets.getDepthTextureView(0);
        GpuTextureView color = PackScenes.target(pipeline, scene).getTextureView(false, false);
        snapshot(depth.texture());
        try (PortalShaderScope scope = PortalShaderScope.rendering()) {
            for (Iterator<Pending> iterator = PENDING.iterator(); iterator.hasNext();) {
                Pending pending = iterator.next();
                if (pending.pipeline != pipeline) {
                    continue;
                }
                iterator.remove();
                write(pending, color, depth);
                written = SystemTimeUniforms.COUNTER.getAsInt();
            }
        }
    }

    /**
     * Called as {@code pipeline}'s composite stage ends: views it did not reach go without their depth this frame. Once a
     * whole frame has passed without a write, the copy and uniform are released until views are placed again.
     */
    public static void end(IrisRenderingPipeline pipeline) {
        PENDING.removeIf(pending -> pending.pipeline == pipeline);
        if (now == null || SystemTimeUniforms.COUNTER.getAsInt() - written <= 1) {
            return;
        }
        release();
    }

    /** Drops waiting views, whose textures their owner is closing, and releases the copy and uniform. */
    public static void close() {
        PENDING.clear();
        release();
        written = -1;
    }

    private static void release() {
        closeSnapshot();
        if (uniform != null) {
            uniform.close();
            uniform = null;
        }
    }

    private static String name(List<?> passes, CompositeProgram program) {
        for (Object pass : passes) {
            IrisPortalCompositePassAccess access = (IrisPortalCompositePassAccess) pass;
            if (access.wormholes$program() == program) {
                return access.wormholes$name();
            }
        }
        return null;
    }

    private static void write(Pending pending, GpuTextureView color, GpuTextureView depth) {
        if (uniform == null) {
            uniform = RenderSystem.getDevice().createBuffer(() -> "Wormholes pack scene depth", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, UBO_SIZE);
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer data = Std140Builder.onStack(stack, UBO_SIZE).putVec4(pending.originX, pending.originY, 0.0F, 0.0F).get();
            RenderSystem.getDevice().createCommandEncoder().writeToBuffer(uniform.slice(), data);
        }
        try (RenderPass pass = PortalPasses.open(() -> "Wormholes view depth for the temporal pass", color, Optional.empty(), depth, OptionalDouble.empty())) {
            pass.setPipeline(PortalPasses.compiled(PIPELINE, pass));
            pass.setUniform("PackSceneDepth", uniform.slice());
            pass.setUniform("Placed", pending.placed, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.setUniform("After", pending.after, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.setUniform("Now", nowView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.draw(3, 1, 0, 0);
        }
    }

    /** Copies depthtex0 aside, since the pass that writes it cannot read it. */
    private static void snapshot(GpuTexture depth) {
        int width = depth.getWidth(0);
        int height = depth.getHeight(0);
        if (now == null || now.getWidth(0) != width || now.getHeight(0) != height || now.getFormat() != depth.getFormat()) {
            closeSnapshot();
            now = RenderSystem.getDevice().createTexture("Wormholes pack depth before the temporal pass",
                GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, depth.getFormat(), width, height, 1, 1);
            nowView = RenderSystem.getDevice().createTextureView(now);
        }
        RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(depth, now, 0, 0, 0, 0, 0, width, height);
    }

    private static void closeSnapshot() {
        if (nowView != null) {
            nowView.close();
            nowView = null;
        }
        if (now != null) {
            now.close();
            now = null;
        }
    }

    private record Pending(IrisRenderingPipeline pipeline, GpuTextureView placed, GpuTextureView after, int originX, int originY, int frame) {
    }
}
