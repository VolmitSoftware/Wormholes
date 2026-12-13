package art.arcane.wormholes.modded.client.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/**
 * Closes the cut a view's clip plane leaves in a block it passes through. For each box of the block's shape, the slice
 * of the plane inside the box is drawn a hair into the kept side, textured, tinted and lit like the block face that
 * points back at the viewer: the block is tesselated without face culling through the client's renderer, and every quad
 * of that face lends the part of the slice that lies over it, mapped by projection along the face. A fluid gets a cap
 * at its height with its side texture.
 */
final class PortalCutCap {
    private final PortalBlockTesselator.Session faces;
    private final List<PortalQuad> captured = new ArrayList<>();
    private final List<PortalQuad> spare = new ArrayList<>();
    private final double[] slice = new double[18];
    private final double[] narrowed = new double[48];
    private final double[] clipped = new double[48];
    private final double[] weights = new double[4];
    private final BlockPos.MutableBlockPos neighbour = new BlockPos.MutableBlockPos();
    private Direction face;

    PortalCutCap(PortalBlockTesselator.Session faces) {
        this.faces = faces;
    }

    interface Layers {
        VertexConsumer consumer(ChunkSectionLayer layer);
    }

    /**
     * Caps the block at {@code position} for the plane {@code n . q + w = 0} in the block's own coordinates, where the
     * block spans the unit cube and the kept side is positive. Vertices go out in those coordinates offset by
     * {@code x, y, z}.
     */
    void cap(Layers output, float x, float y, float z, BlockAndTintGetter level, CutLevel cutLevel, BlockPos position, BlockState state,
             BlockStateModel model, FluidStateModelSet fluids, double nx, double ny, double nz, double w) {
        face = Direction.getApproximateNearest((float) -nx, (float) -ny, (float) -nz);
        double plane = w - PortalCut.OFFSET;
        if (state.getRenderShape() == RenderShape.MODEL) {
            capture(cutLevel, position, state, model);
            if (!captured.isEmpty()) {
                for (AABB box : state.getShape(level, position).toAabbs()) {
                    int count = PortalCutGeometry.slice(nx, ny, nz, plane, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, slice);
                    if (count < 3) {
                        continue;
                    }
                    for (PortalQuad quad : captured) {
                        emitOver(output, x, y, z, quad, count);
                    }
                }
            }
        }
        FluidState fluid = state.getFluidState();
        if (!fluid.isEmpty()) {
            float height = fluid.getHeight(level, position);
            int count = PortalCutGeometry.slice(nx, ny, nz, plane, 0.0D, 0.0D, 0.0D, 1.0D, height, 1.0D, slice);
            if (count >= 3) {
                capFluid(output, x, y, z, cutLevel, position, state, fluid, fluids.get(fluid), count);
            }
        }
    }

    private void capture(BlockAndTintGetter level, BlockPos position, BlockState state, BlockStateModel model) {
        spare.addAll(captured);
        captured.clear();
        faces.tesselate(this::keep, 0.0F, 0.0F, 0.0F, level, position, state, model, state.getSeed(position));
    }

    /** Keeps the quads lying flat on the face that looks at the viewer; slanted quads (crossed plants) have no face to lend. */
    private void keep(PortalQuad quad) {
        if (quad.face != face || quad.normalX * face.getStepX() + quad.normalY * face.getStepY() + quad.normalZ * face.getStepZ() < 0.999F) {
            return;
        }
        PortalQuad copy = spare.isEmpty() ? new PortalQuad() : spare.removeLast();
        System.arraycopy(quad.x, 0, copy.x, 0, 4);
        System.arraycopy(quad.y, 0, copy.y, 0, 4);
        System.arraycopy(quad.z, 0, copy.z, 0, 4);
        System.arraycopy(quad.u, 0, copy.u, 0, 4);
        System.arraycopy(quad.v, 0, copy.v, 0, 4);
        System.arraycopy(quad.color, 0, copy.color, 0, 4);
        System.arraycopy(quad.light, 0, copy.light, 0, 4);
        copy.normalX = quad.normalX;
        copy.normalY = quad.normalY;
        copy.normalZ = quad.normalZ;
        copy.layer = quad.layer;
        copy.face = quad.face;
        captured.add(copy);
    }

    /** Draws the part of the slice that lies over {@code quad} seen along the face, with the quad's texture and shading. */
    private void emitOver(Layers output, float x, float y, float z, PortalQuad quad, int count) {
        int s = face.getAxis() == Direction.Axis.X ? 1 : 0;
        int t = face.getAxis() == Direction.Axis.Y ? 2 : face.getAxis() == Direction.Axis.Z ? 1 : 2;
        double[] qs = new double[4];
        double[] qt = new double[4];
        double lowS = Double.MAX_VALUE;
        double highS = -Double.MAX_VALUE;
        double lowT = Double.MAX_VALUE;
        double highT = -Double.MAX_VALUE;
        for (int vertex = 0; vertex < 4; vertex++) {
            qs[vertex] = coordinate(quad, vertex, s);
            qt[vertex] = coordinate(quad, vertex, t);
            lowS = Math.min(lowS, qs[vertex]);
            highS = Math.max(highS, qs[vertex]);
            lowT = Math.min(lowT, qt[vertex]);
            highT = Math.max(highT, qt[vertex]);
        }
        int narrowedCount = PortalCutGeometry.clip(slice, count, s, lowS, highS, narrowed);
        int clippedCount = narrowedCount < 3 ? 0 : PortalCutGeometry.clip(narrowed, narrowedCount, t, lowT, highT, clipped);
        if (clippedCount < 3) {
            return;
        }
        VertexConsumer consumer = output.consumer(quad.layer);
        for (int first = 1; first + 1 < clippedCount; first += 2) {
            emitVertex(consumer, x, y, z, quad, qs, qt, s, t, 0);
            emitVertex(consumer, x, y, z, quad, qs, qt, s, t, first);
            emitVertex(consumer, x, y, z, quad, qs, qt, s, t, first + 1);
            emitVertex(consumer, x, y, z, quad, qs, qt, s, t, Math.min(first + 2, clippedCount - 1));
        }
    }

    private void emitVertex(VertexConsumer consumer, float x, float y, float z, PortalQuad quad, double[] qs, double[] qt, int s, int t, int index) {
        double px = clipped[index * 3];
        double py = clipped[index * 3 + 1];
        double pz = clipped[index * 3 + 2];
        PortalCutGeometry.weights(qs, qt, clipped[index * 3 + s], clipped[index * 3 + t], weights);
        double u = 0.0D;
        double v = 0.0D;
        double block = 0.0D;
        double sky = 0.0D;
        for (int vertex = 0; vertex < 4; vertex++) {
            u += weights[vertex] * quad.u[vertex];
            v += weights[vertex] * quad.v[vertex];
            block += weights[vertex] * (quad.light[vertex] & 0xFFFF);
            sky += weights[vertex] * (quad.light[vertex] >>> 16 & 0xFFFF);
        }
        consumer.addVertex((float) px + x, (float) py + y, (float) pz + z, blend(quad.color), (float) u, (float) v, OverlayTexture.NO_OVERLAY,
            (int) Math.round(block) | (int) Math.round(sky) << 16, quad.normalX, quad.normalY, quad.normalZ);
    }

    private int blend(int[] colors) {
        double alpha = 0.0D;
        double red = 0.0D;
        double green = 0.0D;
        double blue = 0.0D;
        for (int vertex = 0; vertex < 4; vertex++) {
            alpha += weights[vertex] * ARGB.alpha(colors[vertex]);
            red += weights[vertex] * ARGB.red(colors[vertex]);
            green += weights[vertex] * ARGB.green(colors[vertex]);
            blue += weights[vertex] * ARGB.blue(colors[vertex]);
        }
        return ARGB.color((int) Math.round(alpha), (int) Math.round(red), (int) Math.round(green), (int) Math.round(blue));
    }

    /** The fluid's side texture over the cap as the game draws the side of a fluid of that height, lit from the viewer's side. */
    private void capFluid(Layers output, float x, float y, float z, BlockAndTintGetter level, BlockPos position, BlockState state, FluidState fluid,
                          FluidModel model, int count) {
        boolean vertical = face.getAxis() == Direction.Axis.Y;
        TextureAtlasSprite sprite = vertical ? model.stillMaterial().sprite() : model.flowingMaterial().sprite();
        int tint = model.tintSource() == null ? -1 : model.tintSource().colorInWorld(state, level, position);
        CardinalLighting lighting = level.cardinalLighting();
        float shade = vertical ? (face == Direction.UP ? lighting.up() : lighting.down())
            : lighting.up() * (face.getAxis() == Direction.Axis.Z ? lighting.north() : lighting.west());
        int color = ARGB.scaleRGB(tint, Math.round(shade * 255.0F) & 0xFF);
        neighbour.setWithOffset(position, face);
        int light = level.getBrightness(LightLayer.BLOCK, neighbour) << 4 | level.getBrightness(LightLayer.SKY, neighbour) << 20;
        VertexConsumer consumer = output.consumer(model.layer());
        int s = face.getAxis() == Direction.Axis.X ? 2 : 0;
        for (int first = 1; first + 1 < count; first += 2) {
            int[] order = {0, first, first + 1, Math.min(first + 2, count - 1)};
            for (int index : order) {
                double px = slice[index * 3];
                double py = slice[index * 3 + 1];
                double pz = slice[index * 3 + 2];
                float u = vertical ? sprite.getU((float) px) : sprite.getU((float) (0.5D * (s == 0 ? px : pz)));
                float v = vertical ? sprite.getV((float) pz) : sprite.getV((float) ((1.0D - py) * 0.5D));
                consumer.addVertex((float) px + x, (float) py + y, (float) pz + z, color, u, v, OverlayTexture.NO_OVERLAY, light,
                    face.getStepX(), face.getStepY(), face.getStepZ());
            }
        }
    }

    /**
     * The level as the cap sees it: cells wholly on the clipped side are gone from the view, so they read as air, and a
     * dark clipped cell takes the brightest light of its neighbours, since a block filling it kept the light out and a
     * view snapshot may already report it as air. The face
     * that lends the cap its look is then shaded as an open face, which is what the cut shows.
     */
    record CutLevel(BlockAndTintGetter level, double nx, double ny, double nz, double w) implements BlockAndTintGetter {
        private boolean clipped(BlockPos position) {
            double centre = nx * (position.getX() + 0.5D) + ny * (position.getY() + 0.5D) + nz * (position.getZ() + 0.5D) + w;
            return centre < -0.5D * (Math.abs(nx) + Math.abs(ny) + Math.abs(nz));
        }

        @Override
        public BlockState getBlockState(BlockPos position) {
            return clipped(position) ? Blocks.AIR.defaultBlockState() : level.getBlockState(position);
        }

        @Override
        public FluidState getFluidState(BlockPos position) {
            return clipped(position) ? Fluids.EMPTY.defaultFluidState() : level.getFluidState(position);
        }

        @Override
        public int getBrightness(LightLayer layer, BlockPos position) {
            int brightness = level.getBrightness(layer, position);
            if (brightness > 0 || !clipped(position)) {
                return brightness;
            }
            BlockPos.MutableBlockPos around = new BlockPos.MutableBlockPos();
            for (Direction direction : Direction.values()) {
                brightness = Math.max(brightness, level.getBrightness(layer, around.setWithOffset(position, direction)));
            }
            return brightness;
        }

        @Override
        public int getRawBrightness(BlockPos position, int skyDarken) {
            return Math.max(getBrightness(LightLayer.BLOCK, position), getBrightness(LightLayer.SKY, position) - skyDarken);
        }

        @Override
        public CardinalLighting cardinalLighting() {
            return level.cardinalLighting();
        }

        @Override
        public int getBlockTint(BlockPos position, ColorResolver resolver) {
            return level.getBlockTint(position, resolver);
        }

        @Override
        public LevelLightEngine getLightEngine() {
            return level.getLightEngine();
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos position) {
            return clipped(position) ? null : level.getBlockEntity(position);
        }

        @Override
        public int getHeight() {
            return level.getHeight();
        }

        @Override
        public int getMinY() {
            return level.getMinY();
        }
    }

    private static double coordinate(PortalQuad quad, int vertex, int axis) {
        return axis == 0 ? quad.x[vertex] : axis == 1 ? quad.y[vertex] : quad.z[vertex];
    }
}
