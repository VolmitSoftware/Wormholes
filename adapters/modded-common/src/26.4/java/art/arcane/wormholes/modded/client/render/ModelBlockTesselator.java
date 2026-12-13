package art.arcane.wormholes.modded.client.render;

import com.mojang.blaze3d.vertex.QuadInstance;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3fc;

/**
 * The game's block renderer as the tesselator, for loaders that patch it to read the level for model data (NeoForge's
 * level-aware part collection, Forge's model data).
 */
public final class ModelBlockTesselator implements PortalBlockTesselator {
    @Override
    public Session session(boolean ambientOcclusion, boolean cull, BlockColors colors) {
        return new ModelSession(new ModelBlockRenderer(ambientOcclusion, cull, colors));
    }

    private static final class ModelSession implements Session, BlockQuadOutput {
        private final ModelBlockRenderer renderer;
        private final PortalQuad quad = new PortalQuad();
        private PortalQuad.Sink output;

        private ModelSession(ModelBlockRenderer renderer) {
            this.renderer = renderer;
        }

        @Override
        public void tesselate(PortalQuad.Sink output, float x, float y, float z, BlockAndTintGetter level, BlockPos position, BlockState state,
                              BlockStateModel model, long seed) {
            this.output = output;
            try {
                renderer.tesselateBlock(this, x, y, z, level, position, state, model, seed);
            } finally {
                this.output = null;
            }
        }

        @Override
        public void put(float x, float y, float z, BakedQuad source, QuadInstance instance) {
            Vector3fc normal = source.direction().getUnitVec3f();
            int emission = source.materialInfo().lightEmission();
            for (int vertex = 0; vertex < 4; vertex++) {
                Vector3fc position = source.position(vertex);
                long uv = source.packedUV(vertex);
                quad.x[vertex] = position.x() + x;
                quad.y[vertex] = position.y() + y;
                quad.z[vertex] = position.z() + z;
                quad.u[vertex] = UVPair.unpackU(uv);
                quad.v[vertex] = UVPair.unpackV(uv);
                quad.color[vertex] = PortalTerrainLighting.vertexColor(instance.getColor(), vertex, instance.getBrightness(vertex));
                quad.light[vertex] = instance.getLightCoordsWithEmission(vertex, emission);
            }
            quad.normalX = normal.x();
            quad.normalY = normal.y();
            quad.normalZ = normal.z();
            quad.layer = source.materialInfo().layer();
            quad.face = source.direction();
            quad.sprite = source.materialInfo().sprite();
            output.accept(quad);
        }
    }
}
