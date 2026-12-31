package art.arcane.wormholes.modded.client.render.sodium;

import art.arcane.wormholes.modded.client.render.stencil.FrameCamera;
import art.arcane.wormholes.modded.client.render.stencil.PortalLayer;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import me.jellysquid.mods.sodium.client.render.viewport.Viewport;
import me.jellysquid.mods.sodium.client.render.viewport.frustum.SimpleFrustum;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/** The terrain one open portal view draws, and the renderer state it puts back for the view around it. */
final class SodiumViewTerrain implements SodiumNesting.View<SodiumTerrainState> {
    private final PortalLayer layer;
    private final SodiumPortalRenderer world;
    private final RenderSectionManager sections;
    private final SodiumPortalSections internals;

    SodiumViewTerrain(PortalLayer layer, @Nullable SodiumWorldRenderer renderer) {
        this.layer = layer;
        world = (SodiumPortalRenderer) renderer;
        sections = world == null ? null : world.wormholes$sections();
        if (sections == null) {
            throw new IllegalStateException("Sodium holds no terrain for " + layer.level().dimension());
        }
        internals = (SodiumPortalSections) sections;
    }

    PortalLayer layer() {
        return layer;
    }

    /** Runs inside {@link SodiumDevice#managed}. */
    void prepare() {
        if (!layer.shared() && world.wormholes$claimBuild(SodiumLayers.epoch())) {
            world.wormholes$processChunkEvents();
            sections.uploadChunks();
            sections.updateChunks(false);
        }
        FrameCamera camera = layer.camera();
        Matrix4f visible = new Matrix4f(camera.projection()).mul(camera.viewRotation());
        Viewport viewport = new Viewport(new SimpleFrustum(new FrustumIntersection(visible)),
            new Vector3d(camera.pos().x, camera.pos().y, camera.pos().z));
        int frame = SodiumLayers.nextFrame();
        SodiumVisibleSections.Visible found = SodiumVisibleSections.view(internals, viewport, layer.worldClipPlane(),
            internals.wormholes$buildDistance(), frame);
        internals.wormholes$renderLists(found.lists());
        internals.wormholes$updatedFrame(frame);
        if (!layer.shared()) {
            internals.wormholes$rebuildLists(found.rebuilds());
        }
        sections.tickVisibleRenders();
    }

    @Override
    public SodiumTerrainState save() {
        return new SodiumTerrainState(internals.wormholes$renderLists(), internals.wormholes$updatedFrame());
    }

    @Override
    public void load(SodiumTerrainState saved) {
        internals.wormholes$renderLists(saved.lists());
        internals.wormholes$updatedFrame(saved.updatedFrame());
        if (layer.shared()) {
            // The sections still carry this view's frame, which the main view's entity culling reads next frame.
            sections.markGraphDirty();
        }
    }

    /** Vanilla reloads only the main renderer when the render distance changes. Runs inside {@link SodiumDevice#managed}. */
    static void reloadIfResized(@Nullable SodiumWorldRenderer renderer) {
        int distance = Minecraft.getInstance().options.getEffectiveRenderDistance();
        if (renderer != null && ((SodiumPortalRenderer) renderer).wormholes$renderDistance() != distance) {
            renderer.reload();
        }
    }
}
