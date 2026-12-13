package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.math.BlockBox;
import art.arcane.optics.math.Face;
import art.arcane.optics.stream.BrickCodec;
import art.arcane.optics.stream.SectionBiomes;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.ClientMeshSections;
import art.arcane.wormholes.modded.client.ClientMeshWorld;
import art.arcane.wormholes.modded.client.ClientPalette;
import com.mojang.blaze3d.vertex.MeshData;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3f;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class PortalSectionMeshTest {
    @BeforeClass
    public static void bootstrap() {
        MinecraftTestBase.bootstrap();
        Blocks.STONE.defaultBlockState().initCache();
        Blocks.AIR.defaultBlockState().initCache();
        PortalBlockTesselator.install(new ModelBlockTesselator());
    }

    @Test
    public void nativeModelTessellationCullsSharedFacesWithoutWorldChunks() {
        BlockAndTintGetter world = world();
        when(world.getBlockState(any())).thenAnswer(call -> {
            BlockPos position = call.getArgument(0);
            return position.getY() == 0 && position.getZ() == 0 && (position.getX() == -16 || position.getX() == -15)
                ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
        });
        BlockStateModel model = new EastFaceModel();
        BlockStateModelSet models = new BlockStateModelSet(Map.of(Blocks.STONE.defaultBlockState(), model), model);
        try (PortalSectionMesh result = PortalSectionMesh.compile(SectionPos.asLong(-1, 0, 0), world, models,
            new FluidStateModelSet(Map.of(), null), new BlockColors(), true, true, PortalTerrainMaterials.VANILLA)) {
            MeshData mesh = result.meshes().get(ChunkSectionLayer.SOLID);
            assertEquals(4, mesh.drawState().vertexCount());
            assertEquals(6, mesh.drawState().indexCount());
            assertEquals(2.0f, mesh.vertexBuffer().getFloat(0), 0.0f);
        }
    }

    @Test
    public void shaderTerrainCarriesDestinationMaterialIdentityThroughNativeModelTessellation() {
        BlockAndTintGetter world = world();
        when(world.getBlockState(any())).thenAnswer(call -> BlockPos.ZERO.equals(call.getArgument(0))
            ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
        BlockStateModel model = new EastFaceModel();
        BlockStateModelSet models = new BlockStateModelSet(Map.of(Blocks.STONE.defaultBlockState(), model), model);
        PortalTerrainMaterials materials = new PortalTerrainMaterials(true, Map.of(Blocks.STONE.defaultBlockState(), 31000), 2,
            PortalTerrainMaterials.Lighting.VANILLA);
        try (PortalSectionMesh result = PortalSectionMesh.compile(SectionPos.asLong(0, 0, 0), world, models,
            new FluidStateModelSet(Map.of(), null), new BlockColors(), true, true, materials)) {
            MeshData mesh = result.meshes().get(ChunkSectionLayer.SOLID);
            assertEquals(materials.format().getVertexSize(), PortalVertexTransform.stride(mesh));
            assertEquals(4, mesh.drawState().vertexCount());
            for (int vertex = 0; vertex < 4; vertex++) {
                int offset = vertex * PortalVertexTransform.stride(mesh);
                assertEquals(31000, mesh.vertexBuffer().getShort(offset + 32));
                assertEquals(-1, mesh.vertexBuffer().getShort(offset + 34));
                assertEquals(-32, mesh.vertexBuffer().get(offset + 48));
            }
        }
    }

    @Test
    public void emptySnapshotProducesNoGpuGeometry() {
        BlockAndTintGetter world = world();
        when(world.getBlockState(any())).thenReturn(Blocks.AIR.defaultBlockState());
        try (PortalSectionMesh result = PortalSectionMesh.compile(SectionPos.asLong(8, -4, -2), world,
            new BlockStateModelSet(Map.of(), null), new FluidStateModelSet(Map.of(), null), new BlockColors(), true, true, PortalTerrainMaterials.VANILLA)) {
            assertTrue(result.meshes().isEmpty());
        }
    }

    @Test
    public void cutThroughABlockCapsItWithTheFaceLookingAtTheViewer() {
        BlockAndTintGetter world = world();
        when(world.getBlockState(any())).thenAnswer(call -> BlockPos.ZERO.equals(call.getArgument(0))
            ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
        BlockStateModel model = new EastFaceModel();
        BlockStateModelSet models = new BlockStateModelSet(Map.of(Blocks.STONE.defaultBlockState(), model), model);
        PortalCut cut = new PortalCut(-1.0D, 0.0D, 0.0D, 0.5D, -4.0D, -4.0D, -4.0D, 4.0D, 4.0D, 4.0D);
        try (PortalSectionMesh result = PortalSectionMesh.compileCaps(SectionPos.asLong(0, 0, 0), world, models,
            new FluidStateModelSet(Map.of(), null), new BlockColors(), true, true, PortalTerrainMaterials.VANILLA, cut)) {
            MeshData mesh = result.meshes().get(ChunkSectionLayer.SOLID);
            assertEquals(4, mesh.drawState().vertexCount());
            int stride = PortalVertexTransform.stride(mesh);
            for (int vertex = 0; vertex < 4; vertex++) {
                assertEquals(0.5f - (float) PortalCut.OFFSET, mesh.vertexBuffer().getFloat(vertex * stride), 1.0E-6f);
            }
        }
    }

    @Test
    public void capUnderAShaderPackCarriesTheCutBlocksMaterialIdentity() {
        BlockAndTintGetter world = world();
        when(world.getBlockState(any())).thenAnswer(call -> BlockPos.ZERO.equals(call.getArgument(0))
            ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
        BlockStateModel model = new EastFaceModel();
        BlockStateModelSet models = new BlockStateModelSet(Map.of(Blocks.STONE.defaultBlockState(), model), model);
        PortalTerrainMaterials materials = new PortalTerrainMaterials(true, Map.of(Blocks.STONE.defaultBlockState(), 31000), 2,
            PortalTerrainMaterials.Lighting.VANILLA);
        PortalCut cut = new PortalCut(-1.0D, 0.0D, 0.0D, 0.5D, -4.0D, -4.0D, -4.0D, 4.0D, 4.0D, 4.0D);
        try (PortalSectionMesh result = PortalSectionMesh.compileCaps(SectionPos.asLong(0, 0, 0), world, models,
            new FluidStateModelSet(Map.of(), null), new BlockColors(), true, true, materials, cut)) {
            MeshData mesh = result.meshes().get(ChunkSectionLayer.SOLID);
            assertEquals(materials.format().getVertexSize(), PortalVertexTransform.stride(mesh));
            assertEquals(4, mesh.drawState().vertexCount());
            int stride = PortalVertexTransform.stride(mesh);
            for (int vertex = 0; vertex < 4; vertex++) {
                assertEquals(0.5f - (float) PortalCut.OFFSET, mesh.vertexBuffer().getFloat(vertex * stride), 1.0E-6f);
                assertEquals(31000, mesh.vertexBuffer().getShort(vertex * stride + 32));
            }
        }
    }

    @Test
    public void capAcrossATurnedCutCarriesTheNormalOfTheFaceItContinues() {
        BlockAndTintGetter world = world();
        when(world.getBlockState(any())).thenAnswer(call -> BlockPos.ZERO.equals(call.getArgument(0))
            ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
        BlockStateModel model = new EastFaceModel();
        BlockStateModelSet models = new BlockStateModelSet(Map.of(Blocks.STONE.defaultBlockState(), model), model);
        PortalTerrainMaterials materials = new PortalTerrainMaterials(true, Map.of(Blocks.STONE.defaultBlockState(), 31000), 2,
            PortalTerrainMaterials.Lighting.VANILLA);
        PortalCut cut = new PortalCut(-0.8D, 0.0D, -0.6D, 0.7D, -4.0D, -4.0D, -4.0D, 4.0D, 4.0D, 4.0D);
        try (PortalSectionMesh result = PortalSectionMesh.compileCaps(SectionPos.asLong(0, 0, 0), world, models,
            new FluidStateModelSet(Map.of(), null), new BlockColors(), true, true, materials, cut)) {
            MeshData mesh = result.meshes().get(ChunkSectionLayer.SOLID);
            int stride = PortalVertexTransform.stride(mesh);
            assertTrue(mesh.drawState().vertexCount() >= 4);
            for (int vertex = 0; vertex < mesh.drawState().vertexCount(); vertex++) {
                assertEquals(127, mesh.vertexBuffer().get(vertex * stride + 28));
                assertEquals(0, mesh.vertexBuffer().get(vertex * stride + 29));
                assertEquals(0, mesh.vertexBuffer().get(vertex * stride + 30));
            }
        }
    }

    @Test
    public void cutMissingEveryBlockBuildsNoCap() {
        BlockAndTintGetter world = world();
        when(world.getBlockState(any())).thenAnswer(call -> BlockPos.ZERO.equals(call.getArgument(0))
            ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
        BlockStateModel model = new EastFaceModel();
        BlockStateModelSet models = new BlockStateModelSet(Map.of(Blocks.STONE.defaultBlockState(), model), model);
        PortalCut cut = new PortalCut(-1.0D, 0.0D, 0.0D, 3.5D, -4.0D, -4.0D, -4.0D, 4.0D, 4.0D, 4.0D);
        try (PortalSectionMesh result = PortalSectionMesh.compileCaps(SectionPos.asLong(0, 0, 0), world, models,
            new FluidStateModelSet(Map.of(), null), new BlockColors(), true, true, PortalTerrainMaterials.VANILLA, cut)) {
            assertTrue(result.meshes().isEmpty());
        }
    }

    @Test
    public void capsAnyFindsOnlyNonAirCellsTheCutCrosses() {
        BlockAndTintGetter world = world();
        when(world.getBlockState(any())).thenAnswer(call -> BlockPos.ZERO.equals(call.getArgument(0))
            ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
        PortalCut through = new PortalCut(-1.0D, 0.0D, 0.0D, 0.5D, -4.0D, -4.0D, -4.0D, 4.0D, 4.0D, 4.0D);
        PortalCut beside = new PortalCut(-1.0D, 0.0D, 0.0D, 3.5D, -4.0D, -4.0D, -4.0D, 4.0D, 4.0D, 4.0D);

        assertTrue(through.capsAny(SectionPos.asLong(0, 0, 0), world));
        assertFalse(beside.capsAny(SectionPos.asLong(0, 0, 0), world));
        assertFalse(through.capsAny(SectionPos.asLong(-1, 0, 0), world));
    }

    /**
     * Model mods read the level around the block they draw (BetterGrassify reads the block itself, the block above, and
     * the horizontal neighbours and the blocks below them): under a turned, half-block view transform the level handed to
     * the renderer holds the captured block at every one of those positions, and a cap never sees its own block as air.
     */
    @Test
    public void rendererLevelHoldsTheDrawnBlockAndItsNeighboursUnderAHalfBlockTransform() throws Exception {
        Blocks.DIRT.defaultBlockState().initCache();
        Blocks.GRASS_BLOCK.defaultBlockState().initCache();
        ClientPalette palette = new ClientPalette(BuiltInRegistries.BLOCK);
        palette.apply(new ViewStreamMessage.Palette(List.of(new ViewStreamMessage.PaletteEntry(3, "minecraft:stone"),
            new ViewStreamMessage.PaletteEntry(4, "minecraft:dirt"), new ViewStreamMessage.PaletteEntry(5, "minecraft:grass_block"))));
        ClientMeshSections store = new ClientMeshSections(palette);
        store.begin(7, 1, new BlockBox(-16, -16, -16, 48, 48, 48), 27);
        int[] cells = new int[4096];
        for (int cell = 0; cell < cells.length; cell++) {
            cells[cell] = 3 + ((cell & 15) + (cell >> 8) * 2 + (cell >> 4 & 15) * 4) % 3;
        }
        for (int y = -1; y <= 1; y++) {
            for (int z = -1; z <= 1; z++) {
                for (int x = -1; x <= 1; x++) {
                    store.put(new ViewStreamMessage.MeshSection(7, 1, x, y, z, 1, 3, BrickCodec.pack(0, cells),
                        new SectionBiomes(List.of("minecraft:plains"), new byte[0])));
                }
            }
        }
        @SuppressWarnings("unchecked")
        Registry<Biome> biomes = mock(Registry.class);
        when(biomes.getOptional(Identifier.parse("minecraft:plains"))).thenReturn(Optional.of(mock(Biome.class)));
        RegistryAccess registry = mock(RegistryAccess.class);
        when(registry.lookupOrThrow(Registries.BIOME)).thenReturn(biomes);
        BlockStateModel model = new EastFaceModel();
        BlockStateModelSet models = new BlockStateModelSet(Map.of(Blocks.STONE.defaultBlockState(), model), model);
        FluidStateModelSet fluids = new FluidStateModelSet(Map.of(), null);
        List<String> mismatches = new ArrayList<>();
        int[] capped = new int[1];
        try {
            for (double[] translation : new double[][] {{100.5D, 0.5D, -200.5D}, {-100.5D, 63.5D, 200.5D}}) {
                for (Face[] axes : new Face[][] {{Face.E, Face.U, Face.S}, {Face.S, Face.U, Face.W}, {Face.W, Face.U, Face.N},
                    {Face.N, Face.U, Face.E}, {Face.U, Face.W, Face.S}}) {
                    OpticTransform transform = OpticTransform.of(AxisPermutation.of(axes[0], axes[1], axes[2]),
                        translation[0], translation[1], translation[2]);
                    ClientMeshWorld snapshot = new ClientMeshWorld(new ClientMeshWorld.Snapshot(store.view(7), 0L, registry,
                        PortalEnvironmentTest.environment(transform), 0));
                    OpticTransform display = transform.cellAligned();
                    PortalBlockTesselator.install((ambientOcclusion, cull, colors) -> (output, x, y, z, level, position, state, drawn, seed) ->
                        expectLevel(mismatches, display, snapshot, level, position, state, true));
                    PortalSectionMesh.compile(0L, snapshot, models, fluids, new BlockColors(), true, true, PortalTerrainMaterials.VANILLA).close();
                    PortalBlockTesselator.install((ambientOcclusion, cull, colors) -> (output, x, y, z, level, position, state, drawn, seed) -> {
                        capped[0]++;
                        expectLevel(mismatches, display, snapshot, level, position, state, false);
                    });
                    for (int axis = 0; axis < 3; axis++) {
                        for (double sign : new double[] {-1.0D, 1.0D}) {
                            for (double through : new double[] {8.3D, 8.7D}) {
                                PortalCut cut = new PortalCut(axis == 0 ? sign : 0.0D, axis == 1 ? sign : 0.0D, axis == 2 ? sign : 0.0D,
                                    -sign * through, -1.0D, -1.0D, -1.0D, 17.0D, 17.0D, 17.0D);
                                PortalSectionMesh.compileCaps(0L, snapshot, models, fluids, new BlockColors(), true, true,
                                    PortalTerrainMaterials.VANILLA, cut).close();
                            }
                        }
                    }
                }
            }
        } finally {
            PortalBlockTesselator.install(new ModelBlockTesselator());
        }
        assertTrue(capped[0] > 0);
        assertEquals(mismatches.size() + " mismatches, first " + mismatches.stream().limit(5).toList(), 0, mismatches.size());
    }

    private static void expectLevel(List<String> mismatches, OpticTransform display, ClientMeshWorld snapshot, BlockAndTintGetter level,
                                    BlockPos position, BlockState state, boolean neighbours) {
        List<BlockPos> read = new ArrayList<>();
        read.add(position.immutable());
        if (neighbours) {
            read.add(position.above());
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                read.add(position.relative(direction));
                read.add(position.relative(direction).below());
                read.add(position.above().relative(direction));
            }
        }
        int[] cell = new int[3];
        for (BlockPos at : read) {
            display.cellInto(at.getX(), at.getY(), at.getZ(), cell);
            BlockState expected = at.equals(position) ? state : snapshot.getBlockState(new BlockPos(cell[0], cell[1], cell[2]));
            BlockState actual = level.getBlockState(at);
            if (actual != expected) {
                mismatches.add(at + " read " + actual + " for " + expected + " drawing " + position);
            }
        }
    }

    private static BlockAndTintGetter world() {
        BlockAndTintGetter world = mock(BlockAndTintGetter.class);
        when(world.cardinalLighting()).thenReturn(CardinalLighting.DEFAULT);
        when(world.getRawBrightness(any(), anyInt())).thenReturn(15);
        when(world.getBrightness(any(), any())).thenReturn(15);
        return world;
    }

    private static final class EastFaceModel implements BlockStateModel, BlockStateModelPart {
        private final BakedQuad quad = new BakedQuad(new Vector3f(1, 0, 0), new Vector3f(1, 1, 0),
            new Vector3f(1, 1, 1), new Vector3f(1, 0, 1), 0L, 0L, 0L, 0L, Direction.EAST,
            NativeRenderFixtures.eastFaceMaterial());

        @Override
        public void collectParts(RandomSource random, List<BlockStateModelPart> parts) {
            parts.add(this);
        }

        @Override
        public List<BakedQuad> getQuads(Direction direction) {
            return direction == Direction.EAST ? List.of(quad) : List.of();
        }

        @Override
        public boolean useAmbientOcclusion() {
            return true;
        }

        @Override
        public Material.Baked particleMaterial() {
            return null;
        }

        @Override
        public int materialFlags() {
            return 0;
        }
    }
}
