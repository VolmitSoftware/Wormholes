package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.mixin.client.SceneExtractorAccess;
import art.arcane.wormholes.modded.mixin.client.SceneLevelRendererAccess;
import art.arcane.wormholes.modded.mixin.client.PortalLevelExtractorAccess;
import art.arcane.wormholes.modded.mixin.client.PortalLevelRendererAccess;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LevelTargetBundle;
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
    private final boolean renderingLevel = RenderSystem.isRenderingLevel;
    private final LevelRenderState rendererState;
    private final LevelRenderState extractorState;
    private final LevelTargetBundle targets;
    private final SubmitNodeStorage submits;
    private final FeatureRenderDispatcher features;
    private final ObjectArrayList<SectionRenderDispatcher.RenderSection> visible;
    private final ObjectArrayList<SectionRenderDispatcher.RenderSection> nearby;
    private final boolean entityOutline;

    private SavedLevelState(LevelEngine engine) {
        this.engine = engine;
        LevelRenderer renderer = engine.renderer();
        PortalLevelRendererAccess access = (PortalLevelRendererAccess) renderer;
        rendererState = access.wormholes$portalState();
        extractorState = ((PortalLevelExtractorAccess) engine.extractor()).wormholes$portalState();
        targets = access.wormholes$targets();
        submits = access.wormholes$submits();
        features = access.wormholes$features();
        visible = renderer.visibleSections();
        nearby = renderer.nearbyVisibleSections();
        entityOutline = access.wormholes$entityOutline();
    }

    static SavedLevelState capture(LevelEngine engine) {
        return new SavedLevelState(engine);
    }

    void lend(LayerResources resources, Matrix4fc projection, Vector4fc clipPlane, FogData fog) {
        RenderSystem.setProjectionMatrix(resources.projection(projection, clipPlane), ProjectionType.PERSPECTIVE);
        RenderSystem.setShaderFog(resources.fog(fog));
        install(resources.state(), resources.state(), resources.targets(), resources.submits(), resources.features(Minecraft.getInstance()),
            resources.visible(), resources.nearby());
    }

    void restore() {
        ((PortalLevelRendererAccess) engine.renderer()).wormholes$entityOutline(entityOutline);
        install(rendererState, extractorState, targets, submits, features, visible, nearby);
        RenderSystem.isRenderingLevel = renderingLevel;
        RenderSystem.setGlobalSettingsUniform(globals);
        RenderSystem.setShaderFog(fog);
        RenderSystem.setProjectionMatrix(projection, projectionType);
    }

    private void install(LevelRenderState rendererState, LevelRenderState extractorState, LevelTargetBundle targets, SubmitNodeStorage submits,
                         FeatureRenderDispatcher features, ObjectArrayList<SectionRenderDispatcher.RenderSection> visible,
                         ObjectArrayList<SectionRenderDispatcher.RenderSection> nearby) {
        PortalLevelRendererAccess access = (PortalLevelRendererAccess) engine.renderer();
        ((SceneLevelRendererAccess) engine.renderer()).wormholes$levelRenderState(rendererState);
        ((SceneExtractorAccess) engine.extractor()).wormholes$levelRenderState(extractorState);
        access.wormholes$targets(targets);
        access.wormholes$submits(submits);
        access.wormholes$features(features);
        access.wormholes$visibleSections(visible);
        access.wormholes$nearbyVisibleSections(nearby);
    }
}
