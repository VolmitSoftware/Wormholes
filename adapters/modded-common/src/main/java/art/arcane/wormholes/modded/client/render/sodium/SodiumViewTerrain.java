package art.arcane.wormholes.modded.client.render.sodium;

import art.arcane.wormholes.modded.client.render.stencil.PortalLayer;
import art.arcane.wormholes.modded.client.render.stencil.PortalViewRenderer;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.FallbackVisibleChunkCollector;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.Frustum;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.SimpleFrustum;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.caffeinemc.mods.sodium.client.util.GameRendererStorage;
import net.caffeinemc.mods.sodium.client.world.LevelRendererExtension;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.jetbrains.annotations.Nullable;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/** The terrain one open portal view draws, and the renderer state it puts back for the view around it. */
final class SodiumViewTerrain implements SodiumNesting.View<SodiumTerrainState> {
    private final PortalLayer layer;
    private final LevelRendererExtension renderer;
    private final SodiumPortalRenderer world;
    private final RenderSectionManager sections;

    SodiumViewTerrain(PortalLayer layer, LevelRendererExtension renderer) {
        this.layer = layer;
        this.renderer = renderer;
        world = (SodiumPortalRenderer) renderer.sodium$getWorldRenderer();
        sections = world.wormholes$sections();
        if (sections == null) {
            throw new IllegalStateException("Sodium holds no terrain for " + layer.level().dimension());
        }
    }

    PortalLayer layer() {
        return layer;
    }

    void prepare() {
        Vector3d origin = new Vector3d(layer.camera().pos.x, layer.camera().pos.y, layer.camera().pos.z);
        Viewport viewport = new Viewport(frustum(origin), origin);
        FogParameters fog = ((GameRendererStorage) Minecraft.getInstance().gameRenderer).sodium$getFogParameters();
        world.wormholes$fog(fog);
        // Sodium writes its uniforms once per frame. Without this the view would draw with the matrices of the one around it.
        ((SodiumPortalUniforms) world.wormholes$uniforms()).wormholes$written(false);
        SodiumPortalSections internals = (SodiumPortalSections) sections;
        SodiumDevice.managed(() -> {
            if (!layer.shared() && world.wormholes$claimBuild()) {
                SodiumTerrainBuild.run(world, viewport, viewport, origin, false, internals.wormholes$buildDistance());
            }
            collect(internals, viewport, internals.wormholes$searchDistance(fog));
            sections.tickVisibleRenders();
        });
    }

    private Frustum frustum(Vector3d origin) {
        CameraRenderState camera = layer.camera();
        Matrix4f visible = PortalViewRenderer.instance().currentSelection().window().crop(camera.projectionMatrix)
            .mul(camera.viewRotationMatrix);
        return HalfSpaceFrustum.of(new SimpleFrustum(new FrustumIntersection(visible)), layer.worldClipPlane(), origin.x, origin.y, origin.z);
    }

    @Override
    public SodiumTerrainState save() {
        return save(renderer);
    }

    @Override
    public void load(SodiumTerrainState saved) {
        load(renderer, saved);
    }

    static SodiumTerrainState save(LevelRendererExtension renderer) {
        SodiumPortalRenderer world = (SodiumPortalRenderer) renderer.sodium$getWorldRenderer();
        SodiumPortalSections internals = (SodiumPortalSections) world.wormholes$sections();
        SodiumPortalUniforms uniforms = (SodiumPortalUniforms) world.wormholes$uniforms();
        SodiumPortalDraws chunks = draws(world);
        return new SodiumTerrainState(internals.wormholes$renderLists(), internals.wormholes$renderTree(), world.wormholes$fog(),
            uniforms.wormholes$data(), uniforms.wormholes$written(), renderer.sodium$getMatrices(),
            chunks == null ? null : chunks.wormholes$draws());
    }

    static void load(LevelRendererExtension renderer, SodiumTerrainState state) {
        SodiumPortalRenderer world = (SodiumPortalRenderer) renderer.sodium$getWorldRenderer();
        SodiumPortalSections internals = (SodiumPortalSections) world.wormholes$sections();
        SodiumPortalUniforms uniforms = (SodiumPortalUniforms) world.wormholes$uniforms();
        internals.wormholes$renderLists(state.lists());
        internals.wormholes$renderTree(state.tree());
        world.wormholes$fog(state.fog());
        uniforms.wormholes$data(state.uniforms());
        uniforms.wormholes$written(state.uniformsWritten());
        renderer.sodium$setMatrices(state.matrices());
        SodiumPortalDraws chunks = draws(world);
        if (chunks != null) {
            chunks.wormholes$draws(state.draws());
        }
    }

    // Only Sodium for 26.3 and later remembers which passes have anything to draw.
    private static @Nullable SodiumPortalDraws draws(SodiumPortalRenderer world) {
        return world.wormholes$sections().getChunkRenderer() instanceof SodiumPortalDraws chunks ? chunks : null;
    }

    /** Shows what {@code viewport} sees right now. Sodium's asynchronous culling works for one camera only. */
    static void collect(SodiumPortalSections sections, Viewport viewport, float distance) {
        FallbackVisibleChunkCollector visible = new FallbackVisibleChunkCollector(viewport, distance, SodiumLayers.nextFrame(),
            sections.wormholes$storage(), sections.wormholes$regions(), sections.wormholes$level());
        SodiumTerrainTraversal.visible(sections.wormholes$renderable(), visible, viewport, distance);
        sections.wormholes$renderLists(visible.createRenderLists(viewport));
        visible.prepareForTraversal();
        // The tree also answers Sodium's entity visibility tests.
        sections.wormholes$renderTree(visible);
    }

    /** Vanilla reloads only the main renderer when the render distance changes. */
    static void reloadIfResized(SodiumWorldRenderer renderer) {
        int distance = Minecraft.getInstance().options.getEffectiveRenderDistance();
        if (((SodiumPortalRenderer) renderer).wormholes$renderDistance() != distance) {
            SodiumDevice.managed(renderer::reload);
        }
    }
}
