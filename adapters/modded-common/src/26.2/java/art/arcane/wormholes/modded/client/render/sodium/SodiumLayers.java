package art.arcane.wormholes.modded.client.render.sodium;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.render.stencil.PortalLayer;
import art.arcane.wormholes.modded.client.render.stencil.ViewTransforms;
import com.mojang.blaze3d.systems.RenderSystem;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.caffeinemc.mods.sodium.client.world.LevelRendererExtension;
import net.minecraft.client.renderer.DynamicUniformStorage;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector4f;

public final class SodiumLayers {
    private static final SodiumNesting<SodiumTerrainState> NESTING = new SodiumNesting<>();
    private static final Vector4f NO_PLANE = new Vector4f();
    private static int frame = Integer.MIN_VALUE;

    private SodiumLayers() {
    }

    public static int slot() {
        return NESTING.slot();
    }

    public static DynamicUniformStorage.DynamicUniform clipped(DynamicUniformStorage.DynamicUniform globals, ChunkRenderMatrices matrices) {
        int offset = SodiumClipBlock.planeOffset();
        if (offset < 0 || SodiumTerrainBackend.shaderTerrain()) {
            return globals;
        }
        return new SodiumClipUniforms(globals, offset, plane(matrices));
    }

    static void begin(PortalLayer layer) {
        RenderSystem.assertOnRenderThread();
        LevelRendererExtension renderer = (LevelRendererExtension) layer.renderer();
        if (!layer.shared()) {
            SodiumViewTerrain.reloadIfResized(renderer.sodium$getWorldRenderer());
        }
        SodiumViewTerrain terrain = new SodiumViewTerrain(layer, renderer);
        NESTING.open(layer.depth(), terrain);
        try {
            terrain.prepare();
        } catch (RuntimeException | Error failure) {
            try {
                NESTING.close(terrain);
            } catch (RuntimeException | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    static void end(PortalLayer layer) {
        if (!(NESTING.innermost() instanceof SodiumViewTerrain terrain) || terrain.layer() != layer) {
            throw new IllegalStateException("Sodium portal layer " + layer.depth() + " closed out of order");
        }
        NESTING.close(terrain);
    }

    static int nextFrame() {
        return frame++;
    }

    private static Vector4f plane(ChunkRenderMatrices matrices) {
        if (!(NESTING.innermost() instanceof SodiumViewTerrain terrain)) {
            return NO_PLANE;
        }
        PortalLayer layer = terrain.layer();
        Vec3 camera = layer.camera().pos;
        Vector4f view = ViewTransforms.toView(layer.worldClipPlane(), new Vec3d(camera.x, camera.y, camera.z), matrices.modelView());
        return ViewTransforms.toClip(view, matrices.projection());
    }
}
