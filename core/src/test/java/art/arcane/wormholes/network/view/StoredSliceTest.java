package art.arcane.wormholes.network.view;

import art.arcane.optics.fidelity.BlockEntitySample;
import art.arcane.optics.math.CellKeys;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StoredSliceTest {
    private static final int SIZE_X = 16;
    private static final int SIZE_Z = 16;

    @Test
    void contentHashMatchesThePreviousImplementationForTheSameCells() {
        Random random = new Random(7L);
        ViewSlice source = randomSlice(random, 40, 12);
        long reference = referenceHash(source);
        assertEquals(reference, source.contentHash());
        StoredSlice stored = StoredSlice.of(source);
        assertEquals(reference, stored.contentHash());

        for (int i = 0; i < 500; i++) {
            int cell = random.nextInt(source.cellCount());
            int paletteIndex = random.nextInt(source.palette().size());
            source.indices()[cell] = (short) paletteIndex;
            stored.setBlock(cell, paletteIndex);
        }
        assertEquals(referenceHash(source), stored.contentHash());
    }

    @Test
    void contentHashStaysEqualAfterTheStoreWidensItsIndices() {
        Random random = new Random(11L);
        ViewSlice source = randomSlice(random, 200, 8);
        StoredSlice stored = StoredSlice.of(source);
        List<String> palette = source.palette();
        for (int i = palette.size(); i < 300; i++) {
            String state = "minecraft:test_" + i;
            palette.add(state);
            stored.palette().add(state);
        }
        source.indices()[5] = (short) 299;
        assertTrue(stored.setBlock(5, 299));
        assertTrue(stored.wideIndices());
        assertEquals(referenceHash(source), stored.contentHash());
    }

    @Test
    void indicesStayOneBytePerCellUntilThePaletteOutgrowsIt() {
        ViewSlice source = layeredSlice(8, 256);
        StoredSlice stored = StoredSlice.of(source);
        assertFalse(stored.wideIndices());
        long narrowBytes = stored.retainedBytes();
        int target = stored.cellIndex(3, 66, 4);
        stored.palette().add("minecraft:extra");
        assertTrue(stored.setBlock(target, 256));
        assertTrue(stored.wideIndices());
        assertEquals("minecraft:extra", stored.stateAt(3, 66, 4));
        assertEquals(source.indices()[0] & 0xFFFF, stored.blockIndexAt(0));
        assertTrue(stored.retainedBytes() > narrowBytes, "widened rows must be accounted at two bytes per cell");
    }

    @Test
    void aSliceWithAWidePaletteReadsBackWithoutTruncation() {
        ViewSlice source = layeredSlice(4, 300);
        source.indices()[17] = (short) 299;
        StoredSlice stored = StoredSlice.of(source);
        assertTrue(stored.wideIndices());
        assertEquals(299, stored.blockIndexAt(17));
        assertEquals(referenceHash(source), stored.contentHash());
    }

    @Test
    void uniformBandsCostNothingUntilADiffWritesIntoThem() {
        ViewSlice source = layeredSlice(6, 4);
        StoredSlice stored = StoredSlice.of(source);
        assertEquals(1, stored.materializedBlockLayers());
        assertEquals(1, stored.materializedLightLayers());
        long before = stored.retainedBytes();

        int airCell = stored.cellIndex(2, 64 + 5, 9);
        assertFalse(stored.setBlock(airCell, 0), "writing the band's own value must not materialise it");
        assertFalse(stored.setLight(airCell, 0xF0));
        assertEquals(before, stored.retainedBytes());

        assertTrue(stored.setBlock(airCell, 2));
        assertEquals(2, stored.materializedBlockLayers());
        assertEquals(2, stored.blockIndexAt(airCell));
        assertEquals(0, stored.blockIndexAt(airCell + 1), "the rest of the band keeps its uniform value");
        assertEquals(before + 16L + SIZE_X * SIZE_Z, stored.retainedBytes());

        assertTrue(stored.setLight(airCell, 0x3A));
        assertEquals(0x3A, stored.lightAt(airCell));
        assertEquals(0xF0, stored.lightAt(airCell + 1));
        assertEquals(2, stored.materializedLightLayers());
    }

    @Test
    void aTypicalColumnRetainsAFractionOfTheFlatArrays() {
        int sizeY = 384;
        int cells = SIZE_X * sizeY * SIZE_Z;
        short[] indices = new short[cells];
        byte[] light = new byte[cells];
        Random random = new Random(3L);
        for (int y = 0; y < sizeY; y++) {
            for (int z = 0; z < SIZE_Z; z++) {
                for (int x = 0; x < SIZE_X; x++) {
                    int cell = (y * SIZE_Z + z) * SIZE_X + x;
                    int surface = 130 + random.nextInt(4);
                    if (y < surface) {
                        indices[cell] = (short) (random.nextInt(20) == 0 ? 3 + random.nextInt(6) : 1);
                        light[cell] = (byte) (y >= surface - 2 ? 0x70 : 0);
                    } else {
                        indices[cell] = 0;
                        light[cell] = (byte) 0xF0;
                    }
                }
            }
        }
        List<String> palette = new ArrayList<>();
        palette.add("minecraft:air");
        for (int i = 1; i < 9; i++) {
            palette.add("minecraft:block_" + i);
        }
        ViewSlice source = new ViewSlice(0, -64, 0, SIZE_X, sizeY, SIZE_Z, palette, indices, light,
            List.of("minecraft:plains"), new short[biomeLength(-64, sizeY)]);
        long flat = cells * 3L;
        long stored = StoredSlice.of(source).retainedBytes();
        assertTrue(stored * 2L < flat, "stored " + stored + " bytes against " + flat + " flat");
    }

    static ViewSlice layeredSlice(int sizeY, int paletteSize) {
        int cells = SIZE_X * sizeY * SIZE_Z;
        short[] indices = new short[cells];
        byte[] light = new byte[cells];
        int layerCells = SIZE_X * SIZE_Z;
        for (int cell = 0; cell < cells; cell++) {
            int layer = cell / layerCells;
            if (layer == 0) {
                indices[cell] = (short) (1 + cell % 3);
                light[cell] = (byte) (cell % 16);
            } else {
                indices[cell] = 0;
                light[cell] = (byte) 0xF0;
            }
        }
        List<String> palette = new ArrayList<>();
        palette.add("minecraft:air");
        for (int i = 1; i < paletteSize; i++) {
            palette.add("minecraft:block_" + i);
        }
        return new ViewSlice(0, 64, 0, SIZE_X, sizeY, SIZE_Z, palette, indices, light,
            List.of("minecraft:plains"), new short[biomeLength(64, sizeY)]);
    }

    private static ViewSlice randomSlice(Random random, int paletteSize, int sizeY) {
        int cells = SIZE_X * sizeY * SIZE_Z;
        short[] indices = new short[cells];
        byte[] light = new byte[cells];
        for (int cell = 0; cell < cells; cell++) {
            indices[cell] = (short) (cell < SIZE_X * SIZE_Z * 3 ? random.nextInt(paletteSize) : 0);
            light[cell] = (byte) random.nextInt(256);
        }
        List<String> palette = new ArrayList<>();
        for (int i = 0; i < paletteSize; i++) {
            palette.add("minecraft:state_" + i);
        }
        Map<Long, BlockEntitySample> blockEntities = new HashMap<>();
        blockEntities.put(CellKeys.pack(1, 70, 2), new BlockEntitySample("minecraft:sign", new byte[]{1, 2, 3}));
        return new ViewSlice(0, 64, 0, SIZE_X, sizeY, SIZE_Z, palette, indices, light,
            List.of("minecraft:plains", "minecraft:desert"), new short[biomeLength(64, sizeY)], blockEntities);
    }

    private static int biomeLength(int minY, int sizeY) {
        return ViewSlice.biomeGridSpan(0, SIZE_X) * ViewSlice.biomeGridSpan(minY, sizeY) * ViewSlice.biomeGridSpan(0, SIZE_Z);
    }

    private static long referenceHash(ViewSlice slice) {
        long h = 1469598103934665603L;
        int paletteSize = slice.palette().size();
        int[] paletteHashes = new int[paletteSize];
        for (int i = 0; i < paletteSize; i++) {
            paletteHashes[i] = slice.palette().get(i).hashCode();
        }
        for (int i = 0; i < slice.indices().length; i++) {
            int idx = slice.indices()[i] & 0xFFFF;
            h ^= (idx < paletteSize ? paletteHashes[idx] : 0) & 0xFFFFFFFFL;
            h *= 1099511628211L;
        }
        int biomeSize = slice.biomePalette().size();
        int[] biomeHashes = new int[biomeSize];
        for (int i = 0; i < biomeSize; i++) {
            biomeHashes[i] = slice.biomePalette().get(i).hashCode();
        }
        for (int i = 0; i < slice.biomes().length; i++) {
            int idx = slice.biomes()[i] & 0xFFFF;
            h ^= (idx < biomeSize ? biomeHashes[idx] : 0) & 0xFFFFFFFFL;
            h *= 1099511628211L;
        }
        if (!slice.blockEntities().isEmpty()) {
            TreeMap<Long, BlockEntitySample> ordered = new TreeMap<Long, BlockEntitySample>(slice.blockEntities());
            for (Map.Entry<Long, BlockEntitySample> entry : ordered.entrySet()) {
                h ^= entry.getKey().longValue();
                h *= 1099511628211L;
                h ^= entry.getValue().hashCode() & 0xFFFFFFFFL;
                h *= 1099511628211L;
            }
        }
        return h;
    }
}
