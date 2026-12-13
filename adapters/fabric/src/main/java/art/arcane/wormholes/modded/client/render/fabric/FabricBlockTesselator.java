package art.arcane.wormholes.modded.client.render.fabric;

import art.arcane.wormholes.modded.client.render.PortalBlockTesselator;
import art.arcane.wormholes.modded.client.render.PortalQuad;
import net.fabricmc.fabric.api.client.renderer.v1.Renderer;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.render.AltModelBlockRenderer;
import net.fabricmc.fabric.api.client.renderer.v1.sprite.SpriteFinder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.core.BlockPos;
import net.minecraft.data.AtlasIds;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3fc;

/**
 * Tesselates through the active Fabric renderer (Indigo, or Sodium's when Sodium is installed), which emits each model's
 * level-aware quads, so models that only override {@code emitQuads} (BetterGrassify, Continuity) show as they do in the
 * world, with that renderer's lighting, tint and face culling.
 */
public final class FabricBlockTesselator implements PortalBlockTesselator {
    @Override
    public Session session(boolean ambientOcclusion, boolean cull, BlockColors colors) {
        Renderer renderer = Renderer.get();
        return new FabricSession(renderer, renderer.altModelBlockRenderer(ambientOcclusion, cull, colors));
    }

    private static final class FabricSession implements Session {
        private final AltModelBlockRenderer renderer;
        private final QuadEmitter emitter;
        private final SpriteFinder sprites = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS).spriteFinder();
        private final PortalQuad quad = new PortalQuad();
        private PortalQuad.Sink output;

        private FabricSession(Renderer renderer, AltModelBlockRenderer blocks) {
            this.renderer = blocks;
            this.emitter = renderer.quadEmitter(this::emit);
        }

        @Override
        public void tesselate(PortalQuad.Sink output, float x, float y, float z, BlockAndTintGetter level, BlockPos position, BlockState state,
                              BlockStateModel model, long seed) {
            this.output = output;
            try {
                renderer.tesselateBlock(emitter, x, y, z, level, position, state, model, seed);
            } finally {
                this.output = null;
            }
        }

        private void emit(MutableQuadView source) {
            for (int vertex = 0; vertex < 4; vertex++) {
                quad.x[vertex] = source.x(vertex);
                quad.y[vertex] = source.y(vertex);
                quad.z[vertex] = source.z(vertex);
                quad.u[vertex] = source.u(vertex);
                quad.v[vertex] = source.v(vertex);
                quad.color[vertex] = source.color(vertex);
                quad.light[vertex] = source.lightmap(vertex);
            }
            Vector3fc normal = source.faceNormal();
            quad.normalX = normal.x();
            quad.normalY = normal.y();
            quad.normalZ = normal.z();
            quad.layer = source.chunkLayer();
            quad.face = source.nominalFace();
            quad.sprite = sprites.find(source);
            output.accept(quad);
        }
    }
}
