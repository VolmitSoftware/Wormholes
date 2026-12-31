package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.mixin.client.SceneLevelRendererAccess;
import art.arcane.wormholes.modded.mixin.client.PortalLevelRendererAccess;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.joml.Matrix4fc;
import org.joml.Vector4fc;

/** What a level renderer works with, taken before a layer borrows the renderer and put back after it. */
final class SavedLevelState {
    private final LevelEngine engine;
    private final GpuBufferSlice projection = RenderSystem.getProjectionMatrixBuffer();
    private final ProjectionType projectionType = RenderSystem.getProjectionType();
    private final GpuBufferSlice fog = RenderSystem.getShaderFog();
    private final GpuBuffer globals = RenderSystem.getGlobalSettingsUniform();
    private final LevelRenderState state;
    private final LevelTargetBundle targets;
    private final SubmitNodeStorage submits;
    private final FeatureRenderDispatcher features;
    private final RenderBuffers buffers;
    private final ObjectArrayList<SectionRenderDispatcher.RenderSection> visible;
    private final ObjectArrayList<SectionRenderDispatcher.RenderSection> nearby;

    private SavedLevelState(LevelEngine engine) {
        this.engine = engine;
        PortalLevelRendererAccess access = (PortalLevelRendererAccess) engine.renderer();
        state = access.wormholes$portalState();
        targets = access.wormholes$targets();
        submits = access.wormholes$submits();
        features = access.wormholes$features();
        buffers = access.wormholes$renderBuffers();
        visible = access.wormholes$visibleSections();
        nearby = access.wormholes$nearbyVisibleSections();
    }

    static SavedLevelState capture(LevelEngine engine) {
        return new SavedLevelState(engine);
    }

    void lend(LayerResources resources, Matrix4fc projection, Vector4fc clipPlane, FogData fog) {
        RenderSystem.setProjectionMatrix(resources.projection(projection, clipPlane), ProjectionType.PERSPECTIVE);
        RenderSystem.setShaderFog(resources.fog(fog));
        // Making the features of a layer also makes its buffers.
        FeatureRenderDispatcher features = resources.features(Minecraft.getInstance());
        install(resources.state(), resources.targets(), resources.submits(), features, resources.buffers(), resources.visible(), resources.nearby());
    }

    void restore() {
        install(state, targets, submits, features, buffers, visible, nearby);
        RenderSystem.setGlobalSettingsUniform(globals);
        RenderSystem.setShaderFog(fog);
        RenderSystem.setProjectionMatrix(projection, projectionType);
    }

    private void install(LevelRenderState state, LevelTargetBundle targets, SubmitNodeStorage submits, FeatureRenderDispatcher features,
                         RenderBuffers buffers, ObjectArrayList<SectionRenderDispatcher.RenderSection> visible,
                         ObjectArrayList<SectionRenderDispatcher.RenderSection> nearby) {
        PortalLevelRendererAccess access = (PortalLevelRendererAccess) engine.renderer();
        ((SceneLevelRendererAccess) engine.renderer()).wormholes$levelRenderState(state);
        access.wormholes$targets(targets);
        access.wormholes$submits(submits);
        access.wormholes$features(features);
        access.wormholes$renderBuffers(buffers);
        access.wormholes$visibleSections(visible);
        access.wormholes$nearbyVisibleSections(nearby);
    }
}
