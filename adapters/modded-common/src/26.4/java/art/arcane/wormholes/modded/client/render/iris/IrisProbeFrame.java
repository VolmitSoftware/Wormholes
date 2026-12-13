package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.helpers.MatrixUtils;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPhase;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.vertices.ImmediateState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

/**
 * One level frame of the active pack pipeline with an identity view, for drawing a known shape through the pack's own
 * gbuffer programs and reading back where the pack put it. The frame clears and then overwrites the main target.
 */
public final class IrisProbeFrame {
    private IrisProbeFrame() {
    }

    /**
     * The loaded shader pack, compared by identity: every pipeline it builds, for any dimension or view, draws its scene in the
     * same region, and a reload or option change loads a new one. Null when no pack renders.
     */
    public static Object pack() {
        return Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline ? Iris.getCurrentPack().orElse(null) : null;
    }

    /**
     * True once a probe frame can draw through the pack: its pipelines for every dimension are built and its solid terrain
     * program has compiled.
     */
    public static boolean ready() {
        return IrisPipelines.settled() && IrisMeshTerrain.compiled(ChunkSectionLayer.SOLID, false) != null;
    }

    /**
     * Runs {@code gbuffer} as the pack's gbuffer pass of a frame drawn through {@code projection} from an identity view,
     * then {@code read} before the pack's composite and final passes run. False when no pack pipeline renders.
     */
    public static boolean run(Matrix4fc projection, Runnable gbuffer, Runnable read) {
        if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline)) {
            return false;
        }
        boolean skipExtension = ImmediateState.skipExtension.get();
        boolean bypass = ImmediateState.bypass;
        boolean renderingLevel = ImmediateState.isRenderingLevel;
        boolean extendedFormat = ImmediateState.renderWithExtendedVertexFormat;
        CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        Matrix4f previousModelView = new Matrix4f(state.getGbufferModelView());
        Matrix4f previousProjection = new Matrix4f(state.getGbufferProjection());
        WorldRenderingPhase previousPhase = pipeline.getPhase();
        Matrix4fStack stack = RenderSystem.getModelViewStack();
        stack.pushMatrix();
        IrisLayerUniforms.transition();
        try {
            ImmediateState.skipExtension.set(false);
            ImmediateState.bypass = false;
            ImmediateState.isRenderingLevel = true;
            ImmediateState.renderWithExtendedVertexFormat = true;
            state.setGbufferModelView(new Matrix4f());
            state.setGbufferProjection(MatrixUtils.undoRevZ(new Matrix4f(projection)));
            stack.identity();
            RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
            RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(main.getColorTexture(), new Vector4f(0.0F),
                main.getDepthTexture(), 0.0D);
            pipeline.beginLevelRendering();
            try {
                pipeline.setPhase(WorldRenderingPhase.NONE);
                pipeline.onBeginClear();
                pipeline.setPhase(WorldRenderingPhase.NONE);
                gbuffer.run();
                pipeline.setPhase(WorldRenderingPhase.NONE);
                read.run();
            } finally {
                pipeline.finalizeLevelRendering();
            }
            return true;
        } finally {
            pipeline.setPhase(previousPhase);
            state.setGbufferModelView(previousModelView);
            state.setGbufferProjection(previousProjection);
            stack.popMatrix();
            ImmediateState.skipExtension.set(skipExtension);
            ImmediateState.bypass = bypass;
            ImmediateState.isRenderingLevel = renderingLevel;
            ImmediateState.renderWithExtendedVertexFormat = extendedFormat;
            IrisLayerUniforms.transition();
        }
    }
}
