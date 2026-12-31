package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.wormholes.modded.mixin.client.IrisPortalRenderingAccess;
import art.arcane.wormholes.modded.mixin.client.IrisPortalShadowCallbacksAccess;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.textures.GpuSampler;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisShadowRenderCallback;
import net.irisshaders.iris.helpers.MatrixUtils;
import net.irisshaders.iris.mixin.LevelRendererAccessor;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPhase;
import net.irisshaders.iris.samplers.IrisSamplers;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.vertices.ImmediateState;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;

import java.util.List;

public final class IrisMeshFrame implements AutoCloseable {
    private final IrisRenderingPipeline pipeline;
    private final IrisViewPipelines.Scope ownership;
    private final boolean skipExtension;
    private final boolean bypass;
    private final boolean renderingLevel;
    private final boolean extendedFormat;
    private boolean modelView;
    private IrisClipUniforms.Scope clipping;

    private IrisMeshFrame(IrisViewPipelines.Scope ownership) {
        this.ownership = ownership;
        pipeline = ownership.rendering();
        skipExtension = ImmediateState.skipExtension.get();
        bypass = ImmediateState.bypass;
        renderingLevel = ImmediateState.isRenderingLevel;
        extendedFormat = ImmediateState.renderWithExtendedVertexFormat;
    }

    public static boolean available() {
        return Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline;
    }

    public static IrisMeshFrame open(View view) {
        return begin(new IrisMeshFrame(IrisViewPipelines.openMesh(view.camera())), view, null);
    }

    /**
     * A frame through the view's destination dimension pipeline ({@link IrisDimensionPipelines#prepare}), whose shadow pass
     * draws what {@code shadows} hands it from the destination's sun before the prepare passes.
     */
    public static IrisMeshFrame openDimension(View view, Shadows shadows) {
        return begin(new IrisMeshFrame(IrisDimensionPipelines.open(view.camera())), view, shadows);
    }

    private static IrisMeshFrame begin(IrisMeshFrame frame, View view, Shadows shadows) {
        try {
            frame.begin(view, shadows);
        } catch (RuntimeException | Error failure) {
            try {
                frame.restore();
            } catch (RuntimeException | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
        return frame;
    }

    public static void warm() {
        IrisMeshTerrain.warm();
    }

    public static GpuSampler terrainSampler(int anisotropy) {
        return IrisSamplers.getTerrainCache(anisotropy);
    }

    public void sky(Runnable sky) {
        pipeline.setPhase(WorldRenderingPhase.CUSTOM_SKY);
        try {
            sky.run();
        } finally {
            pipeline.setPhase(WorldRenderingPhase.NONE);
        }
    }

    public void content(Matrix4fc view) {
        RenderSystem.getModelViewStack().set(view);
    }

    public CompiledRenderPipeline terrain(ChunkSectionLayer layer, boolean reflected) {
        pipeline.setPhase(IrisMeshTerrain.phase(layer));
        return IrisMeshTerrain.compiled(layer, reflected);
    }

    /**
     * What the view's cut leaves out of the shadow casters drawn next ({@link IrisApertureClip#caster}): the cut-away part of
     * the blocks it caps casts nothing, every other block casts as in the destination.
     */
    public void casterCut(Matrix4fc cells, Vector4fc keep, Vector4fc cut, Vector3fc min, Vector3fc max, float reach) {
        IrisApertureClip.caster(cells, keep, cut, min, max, reach);
    }

    public void endTerrain() {
        pipeline.setPhase(WorldRenderingPhase.NONE);
    }

    public void translucents() {
        pipeline.beginHand();
        pipeline.beginTranslucents();
    }

    @Override
    public void close() {
        try {
            pipeline.finalizeLevelRendering();
        } finally {
            restore();
        }
    }

    private void begin(View view, Shadows shadows) {
        IrisLayerUniforms.transition();
        ImmediateState.skipExtension.set(false);
        ImmediateState.bypass = false;
        ImmediateState.isRenderingLevel = true;
        ImmediateState.renderWithExtendedVertexFormat = true;
        CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        state.setGbufferModelView(view.shaderView());
        state.setGbufferProjection(MatrixUtils.undoRevZ(new Matrix4f(view.projection())));
        state.setFogColor(view.fogColor().x(), view.fogColor().y(), view.fogColor().z());
        state.setTickDelta(view.partialTicks());
        Matrix4fStack stack = RenderSystem.getModelViewStack();
        stack.pushMatrix();
        modelView = true;
        stack.set(view.shaderView());
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(main.getColorTexture(),
            new Vector4f(view.fogColor().x(), view.fogColor().y(), view.fogColor().z(), 0.0F), main.getDepthTexture(), 0.0D);
        pipeline.beginLevelRendering();
        pipeline.setPhase(WorldRenderingPhase.NONE);
        if (shadows == null) {
            ((IrisPortalRenderingAccess) pipeline).wormholes$prepareRenderer().renderAll();
        } else {
            renderShadows(shadows);
        }
        pipeline.onBeginClear();
        pipeline.setPhase(WorldRenderingPhase.NONE);
        Vector4f viewPlane = new Matrix4f(view.projection()).transpose().transform(new Vector4f(view.clipPlane()));
        clipping = IrisClipUniforms.open(viewPlane, view.clipPlane(), null);
        IrisApertureClip.plane(viewPlane);
    }

    private void renderShadows(Shadows shadows) {
        IrisShadowRenderCallback casters = (modelView, projection, x, y, z, partialTicks) -> shadows.draw(this, modelView, projection, x, y, z);
        List<IrisShadowRenderCallback> callbacks = IrisPortalShadowCallbacksAccess.wormholes$callbacks();
        callbacks.add(casters);
        try {
            pipeline.renderShadows((LevelRendererAccessor) Minecraft.getInstance().levelRenderer, shadows.camera(), shadows.state());
        } finally {
            callbacks.remove(casters);
        }
    }

    private void restore() {
        try {
            IrisApertureClip.clear();
            if (clipping != null) {
                clipping.close();
                clipping = null;
            }
            if (modelView) {
                modelView = false;
                RenderSystem.getModelViewStack().popMatrix();
            }
        } finally {
            ImmediateState.skipExtension.set(skipExtension);
            ImmediateState.bypass = bypass;
            ImmediateState.isRenderingLevel = renderingLevel;
            ImmediateState.renderWithExtendedVertexFormat = extendedFormat;
            try {
                ownership.close();
            } finally {
                IrisLayerUniforms.transition();
            }
        }
    }

    /**
     * The shadow casters of a frame: {@link #draw} runs inside the pack's shadow pass with its view and projection and the
     * camera position its offsets are taken from, drawing through {@link #terrain}; camera and state are the level camera
     * the pass culls the level with.
     */
    public interface Shadows {
        Camera camera();

        CameraRenderState state();

        void draw(IrisMeshFrame frame, Matrix4fc modelView, Matrix4fc projection, double cameraX, double cameraY, double cameraZ);
    }

    public record View(IrisMeshCamera camera, Matrix4fc shaderView, Matrix4fc projection, Vector4fc fogColor, Vector4fc clipPlane,
                       float partialTicks) {
    }
}
