package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.frame.OpticTransform;
import art.arcane.wormholes.modded.client.ClientMeshWorld;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.CompactVectorArray;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Objects;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockModelLighter;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.joml.Vector3fc;

import java.util.EnumMap;
import java.util.Map;

final class PortalSectionMesh implements AutoCloseable {
    private final EnumMap<ChunkSectionLayer, ByteBufferBuilder> allocations = new EnumMap<>(ChunkSectionLayer.class);
    private final EnumMap<ChunkSectionLayer, BufferBuilder> builders = new EnumMap<>(ChunkSectionLayer.class);
    private final EnumMap<ChunkSectionLayer, MeshData> meshes = new EnumMap<>(ChunkSectionLayer.class);
    private final EnumMap<ChunkSectionLayer, PortalTerrainVertices> terrain = new EnumMap<>(ChunkSectionLayer.class);
    private final PortalTerrainMaterials materials;
    /** Whether this mesh holds a cut's caps, whose quads carry the normal of the face they continue. */
    private final boolean caps;
    private BlockState materialState;
    private boolean materialFluid;
    private boolean opaque;
    private int materialEmission;
    private float centerX;
    private float centerY;
    private float centerZ;
    private MeshData.SortState translucentSort;
    private final PortalSpriteActivity.Collector animated = PortalSpriteActivity.collector();

    private PortalSectionMesh(PortalTerrainMaterials materials, boolean caps) {
        this.materials = Objects.requireNonNull(materials, "materials");
        this.caps = caps;
    }

    static PortalSectionMesh compile(long sectionKey, BlockAndTintGetter world, BlockStateModelSet models, FluidStateModelSet fluids,
                                     BlockColors colors, boolean ambientOcclusion, boolean cutoutLeaves, PortalTerrainMaterials materials) {
        PortalSectionMesh result = new PortalSectionMesh(materials, false);
        ClientMeshWorld source = world instanceof ClientMeshWorld snapshot ? snapshot : null;
        BlockAndTintGetter destination = unshaded(source == null ? world : source.destination(), materials.lighting());
        PortalVertexTransform vertices = source == null ? null : new PortalVertexTransform(source.transform());
        PortalBlockTesselator.Session renderer = PortalBlockTesselator.installed().session(ambientOcclusion, true, colors);
        FluidRenderer fluidRenderer = new FluidRenderer(fluids);
        PortalQuad.Sink output = vertices == null
            ? quad -> {
                result.animated.add(quad.sprite);
                putQuad(result.consumer(result.layer(quad.layer)), quad);
            }
            : quad -> {
                result.animated.add(quad.sprite);
                putQuad(vertices.target(result.consumer(result.layer(quad.layer))), quad);
            };
        FluidRenderer.Output fluidOutput = vertices == null
            ? (layer, x, y, z, quad, color, brightness, light) -> {
                putFluidQuad(result.consumer(layer), x, y, z, quad, color, brightness, light);
            }
            : (layer, x, y, z, quad, color, brightness, light) -> {
                putFluidQuad(vertices.target(result.consumer(layer)), x, y, z, quad, color, brightness, light);
            };
        BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        int baseX = SectionPos.x(sectionKey) << 4;
        int baseY = SectionPos.y(sectionKey) << 4;
        int baseZ = SectionPos.z(sectionKey) << 4;
        BlockModelLighter.enableCaching();
        try (PortalShaderScope scope = PortalShaderScope.vertices(); PortalTerrainLighting lighting = new PortalTerrainLighting(materials.lighting())) {
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        position.set(baseX + x, baseY + y, baseZ + z);
                        BlockState state = world.getBlockState(position);
                        if (source != null) {
                            source.destinationBlock(baseX + x, baseY + y, baseZ + z, position);
                            vertices.destinationBlock(position, baseX, baseY, baseZ);
                        }
                        if (state.isAir()) {
                            continue;
                        }
                        result.centerX = vertices == null ? x + 0.5F : vertices.centerX();
                        result.centerY = vertices == null ? y + 0.5F : vertices.centerY();
                        result.centerZ = vertices == null ? z + 0.5F : vertices.centerZ();
                        result.materialEmission = state.getLightEmission();
                        FluidState fluid = state.getFluidState();
                        if (!fluid.isEmpty()) {
                            result.materialState = fluid.createLegacyBlock();
                            result.materialFluid = true;
                            result.opaque = false;
                            if (vertices != null) {
                                vertices.inputOrigin(position.getX() & 15, position.getY() & 15, position.getZ() & 15);
                            }
                            fluidRenderer.tesselate(destination, position, fluidOutput, state, fluid);
                            result.animated.add(fluids.get(fluid));
                        }
                        if (state.getRenderShape() == RenderShape.MODEL) {
                            result.materialState = state;
                            result.materialFluid = false;
                            result.opaque = ModelBlockRenderer.forceOpaque(cutoutLeaves, state);
                            if (vertices != null) {
                                vertices.inputOrigin(0, 0, 0);
                            }
                            renderer.tesselate(output, vertices == null ? x : 0, vertices == null ? y : 0,
                                vertices == null ? z : 0, destination, position, state, models.get(state), state.getSeed(position));
                        }
                    }
                }
            }
            result.build(vertices);
            return result;
        } catch (RuntimeException | Error failure) {
            result.close();
            throw failure;
        } finally {
            BlockModelLighter.clearCache();
        }
    }

    /**
     * The caps of the blocks in this section that the view's clip plane passes through inside its aperture, built from
     * the same snapshot and renderer as the section's mesh. Empty when the plane misses every block.
     */
    static PortalSectionMesh compileCaps(long sectionKey, BlockAndTintGetter world, BlockStateModelSet models, FluidStateModelSet fluids,
                                         BlockColors colors, boolean ambientOcclusion, boolean cutoutLeaves, PortalTerrainMaterials materials,
                                         PortalCut cut) {
        PortalSectionMesh result = new PortalSectionMesh(materials, true);
        ClientMeshWorld source = world instanceof ClientMeshWorld snapshot ? snapshot : null;
        BlockAndTintGetter destination = unshaded(source == null ? world : source.destination(), materials.lighting());
        PortalVertexTransform vertices = source == null ? null : new PortalVertexTransform(source.transform());
        OpticTransform transform = source == null ? null : source.transform();
        PortalCut cells = transform == null ? cut : cut.inCells(transform);
        double nx = transform == null ? cut.nx() : cut.nx() * transform.permutation().x().x() + cut.ny() * transform.permutation().x().y()
            + cut.nz() * transform.permutation().x().z();
        double ny = transform == null ? cut.ny() : cut.nx() * transform.permutation().y().x() + cut.ny() * transform.permutation().y().y()
            + cut.nz() * transform.permutation().y().z();
        double nz = transform == null ? cut.nz() : cut.nx() * transform.permutation().z().x() + cut.ny() * transform.permutation().z().y()
            + cut.nz() * transform.permutation().z().z();
        double w = transform == null ? cut.w() : cut.w() + cut.nx() * transform.translationX() + cut.ny() * transform.translationY()
            + cut.nz() * transform.translationZ();
        PortalCutCap.CutLevel cutLevel = new PortalCutCap.CutLevel(destination, nx, ny, nz, w);
        PortalCutCap caps = new PortalCutCap(PortalBlockTesselator.installed().session(ambientOcclusion, false, colors));
        PortalCutCap.Layers output = vertices == null
            ? layer -> result.consumer(result.layer(layer))
            : layer -> vertices.target(result.consumer(result.layer(layer)));
        BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        int baseX = SectionPos.x(sectionKey) << 4;
        int baseY = SectionPos.y(sectionKey) << 4;
        int baseZ = SectionPos.z(sectionKey) << 4;
        BlockModelLighter.enableCaching();
        try (PortalShaderScope scope = PortalShaderScope.vertices(); PortalTerrainLighting lighting = new PortalTerrainLighting(materials.lighting())) {
            PortalCut.CellRange range = cells.range(baseX, baseY, baseZ);
            for (int y = range.minY(); y <= range.maxY(); y++) {
                for (int z = range.minZ(); z <= range.maxZ(); z++) {
                    for (int x = range.minX(); x <= range.maxX(); x++) {
                        if (!cells.crosses(baseX + x, baseY + y, baseZ + z, 1.0D, 1.0D, 1.0D)) {
                            continue;
                        }
                        position.set(baseX + x, baseY + y, baseZ + z);
                        BlockState state = world.getBlockState(position);
                        if (state.isAir()) {
                            continue;
                        }
                        if (source != null) {
                            source.destinationBlock(baseX + x, baseY + y, baseZ + z, position);
                            vertices.destinationBlock(position, baseX, baseY, baseZ);
                            vertices.inputOrigin(0, 0, 0);
                        }
                        result.centerX = vertices == null ? x + 0.5F : vertices.centerX();
                        result.centerY = vertices == null ? y + 0.5F : vertices.centerY();
                        result.centerZ = vertices == null ? z + 0.5F : vertices.centerZ();
                        result.materialEmission = state.getLightEmission();
                        result.materialState = state;
                        result.materialFluid = false;
                        result.opaque = ModelBlockRenderer.forceOpaque(cutoutLeaves, state);
                        double local = nx * position.getX() + ny * position.getY() + nz * position.getZ() + w;
                        caps.cap(output, vertices == null ? x : 0, vertices == null ? y : 0, vertices == null ? z : 0, destination, cutLevel,
                            position, state, models.get(state), fluids, nx, ny, nz, local);
                    }
                }
            }
            result.build(vertices);
            return result;
        } catch (RuntimeException | Error failure) {
            result.close();
            throw failure;
        } finally {
            BlockModelLighter.clearCache();
        }
    }

    private void build(PortalVertexTransform vertices) {
        for (Map.Entry<ChunkSectionLayer, BufferBuilder> entry : builders.entrySet()) {
            MeshData mesh = entry.getValue().build();
            if (mesh != null) {
                if (vertices != null) {
                    vertices.winding(mesh);
                }
                if (materials.enabled()) {
                    mesh = extend(entry.getKey(), mesh);
                }
                meshes.put(entry.getKey(), mesh);
                if (entry.getKey() == ChunkSectionLayer.TRANSLUCENT) {
                    translucentSort = sortState(mesh, materials.format());
                }
            }
        }
    }

    /**
     * The level the block renderer reads, with no directional face shade when the view lights its terrain per pixel: the
     * renderer bakes the shade it reads from the level's cardinal lighting into the vertex colour.
     */
    private static BlockAndTintGetter unshaded(BlockAndTintGetter level, PortalTerrainMaterials.Lighting lighting) {
        return lighting.disableDirectionalShading() ? new UnshadedLevel(level) : level;
    }

    static void putQuad(VertexConsumer consumer, PortalQuad quad) {
        for (int vertex = 0; vertex < 4; vertex++) {
            consumer.addVertex(quad.x[vertex], quad.y[vertex], quad.z[vertex], quad.color[vertex], quad.u[vertex], quad.v[vertex],
                OverlayTexture.NO_OVERLAY, quad.light[vertex], quad.normalX, quad.normalY, quad.normalZ);
        }
    }

    static void putFluidQuad(VertexConsumer consumer, float x, float y, float z, BakedQuad quad, int color, int brightness, int light) {
        int shaded = ARGB.scaleRGB(color, brightness);
        for (int vertex = 0; vertex < 4; vertex++) {
            Vector3fc position = quad.position(vertex);
            long uv = quad.packedUV(vertex);
            consumer.addVertex(position.x() + x, position.y() + y, position.z() + z, shaded,
                UVPair.unpackU(uv), UVPair.unpackV(uv), OverlayTexture.NO_OVERLAY, light, 0.0F, 1.0F, 0.0F);
        }
    }

    static MeshData.SortState sortState(MeshData mesh, VertexFormat format) {
        int quads = mesh.drawState().vertexCount() / 4;
        CompactVectorArray centroids = new CompactVectorArray(quads);
        MeshData.decodeQuadCentroids(mesh.vertexBuffer(), mesh.drawState().vertexCount(), format, centroids, 0);
        return new MeshData.SortState(centroids, mesh.drawState().indexType());
    }

    Map<ChunkSectionLayer, MeshData> meshes() {
        return meshes;
    }

    MeshData.SortState translucentSort() {
        return translucentSort;
    }

    /** The animated block atlas sprites this mesh samples. */
    TextureAtlasSprite[] animatedSprites() {
        return animated.sprites();
    }

    /** Leaves draw solid when the client turns cutout leaves off, as the game's and Sodium's section compilers draw them. */
    private ChunkSectionLayer layer(ChunkSectionLayer layer) {
        return opaque ? ChunkSectionLayer.SOLID : layer;
    }

    private VertexConsumer consumer(ChunkSectionLayer layer) {
        BufferBuilder builder = builder(layer);
        if (!materials.enabled()) {
            return builder;
        }
        PortalTerrainVertices vertices = terrain.computeIfAbsent(layer, ignored -> {
            PortalTerrainVertices created = new PortalTerrainVertices(builder);
            if (caps) {
                created.carryNormals();
            }
            return created;
        });
        vertices.block(materials.blockId(materialState), materialFluid, materialEmission, centerX, centerY, centerZ);
        return vertices;
    }

    private MeshData extend(ChunkSectionLayer layer, MeshData source) {
        ByteBufferBuilder allocation = new ByteBufferBuilder(Math.multiplyExact(source.drawState().vertexCount(), materials.format().getVertexSize()));
        try {
            MeshData extended = terrain.get(layer).expand(source, DefaultVertexFormat.BLOCK, allocation);
            source.close();
            allocations.put(layer, allocation).close();
            return extended;
        } catch (RuntimeException | Error failure) {
            source.close();
            allocation.close();
            throw failure;
        }
    }

    private BufferBuilder builder(ChunkSectionLayer layer) {
        BufferBuilder builder = builders.get(layer);
        if (builder == null) {
            ByteBufferBuilder allocation = new ByteBufferBuilder(32768);
            allocations.put(layer, allocation);
            builder = new BufferBuilder(allocation, PrimitiveTopology.QUADS, DefaultVertexFormat.BLOCK);
            builders.put(layer, builder);
        }
        return builder;
    }

    private record UnshadedLevel(BlockAndTintGetter level) implements BlockAndTintGetter {
        @Override
        public CardinalLighting cardinalLighting() {
            return PortalTerrainLighting.cardinalLighting(level.cardinalLighting());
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
        public int getBrightness(LightLayer layer, BlockPos position) {
            return level.getBrightness(layer, position);
        }

        @Override
        public int getRawBrightness(BlockPos position, int skyDarken) {
            return level.getRawBrightness(position, skyDarken);
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos position) {
            return level.getBlockEntity(position);
        }

        @Override
        public BlockState getBlockState(BlockPos position) {
            return level.getBlockState(position);
        }

        @Override
        public FluidState getFluidState(BlockPos position) {
            return level.getFluidState(position);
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

    @Override
    public void close() {
        for (MeshData mesh : meshes.values()) {
            mesh.close();
        }
        for (ByteBufferBuilder allocation : allocations.values()) {
            allocation.close();
        }
        meshes.clear();
        allocations.clear();
    }
}
