package art.arcane.wormholes.network.view;

import art.arcane.optics.fidelity.BlockEntitySample;
import art.arcane.optics.math.CellKeys;
import art.arcane.optics.stream.BiomeVisual;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The hub's copy of one remote column. Each Y layer keeps its own block and light rows; a layer that is a
 * single palette index (or a single light value) keeps no row at all until a write lands in it. Rows are
 * one byte per cell while the palette fits in 256 entries and widen to two bytes once it grows past that.
 * Writers must hold the owning chunk's lock; readers may run on any thread.
 */
public final class StoredSlice {
    private static final int NARROW_PALETTE_LIMIT = 256;
    private static final long ARRAY_HEADER_BYTES = 16L;
    private static final long REFERENCE_BYTES = 4L;
    private static final long OBJECT_BYTES = 96L;

    private final int minX;
    private final int minY;
    private final int minZ;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final int layerCells;
    private final List<String> palette;
    private final List<String> biomePalette;
    private final short[] biomes;
    private final Map<Long, BlockEntitySample> blockEntities;
    private final Map<String, BiomeVisual> biomeVisuals;
    private volatile Layers layers;

    private record Layers(byte[][] narrow, short[][] wide, int[] uniformBlocks, byte[][] light, byte[] uniformLight) {
    }

    private StoredSlice(ViewSlice slice, Layers layers) {
        this.minX = slice.minX();
        this.minY = slice.minY();
        this.minZ = slice.minZ();
        this.sizeX = slice.sizeX();
        this.sizeY = slice.sizeY();
        this.sizeZ = slice.sizeZ();
        this.layerCells = sizeX * sizeZ;
        this.palette = new ArrayList<>(slice.palette());
        this.biomePalette = List.copyOf(slice.biomePalette());
        this.biomes = slice.biomes();
        this.blockEntities = new HashMap<>(slice.blockEntities());
        this.biomeVisuals = slice.biomeVisuals();
        this.layers = layers;
    }

    public static StoredSlice of(ViewSlice slice) {
        int layerCount = slice.sizeY();
        int cellsPerLayer = slice.sizeX() * slice.sizeZ();
        short[] indices = slice.indices();
        byte[] light = slice.light();
        boolean wide = slice.palette().size() > NARROW_PALETTE_LIMIT;
        for (int i = 0; i < indices.length && !wide; i++) {
            wide = (indices[i] & 0xFFFF) >= NARROW_PALETTE_LIMIT;
        }
        byte[][] narrowRows = wide ? null : new byte[layerCount][];
        short[][] wideRows = wide ? new short[layerCount][] : null;
        int[] uniformBlocks = new int[layerCount];
        byte[][] lightRows = new byte[layerCount][];
        byte[] uniformLight = new byte[layerCount];
        for (int layer = 0; layer < layerCount; layer++) {
            int start = layer * cellsPerLayer;
            int end = start + cellsPerLayer;
            int firstBlock = indices[start] & 0xFFFF;
            uniformBlocks[layer] = firstBlock;
            if (!uniform(indices, start, end)) {
                if (wide) {
                    wideRows[layer] = Arrays.copyOfRange(indices, start, end);
                } else {
                    byte[] row = new byte[cellsPerLayer];
                    for (int i = 0; i < cellsPerLayer; i++) {
                        row[i] = (byte) indices[start + i];
                    }
                    narrowRows[layer] = row;
                }
            }
            uniformLight[layer] = light[start];
            if (!uniform(light, start, end)) {
                lightRows[layer] = Arrays.copyOfRange(light, start, end);
            }
        }
        return new StoredSlice(slice, new Layers(narrowRows, wideRows, uniformBlocks, lightRows, uniformLight));
    }

    private static boolean uniform(short[] values, int start, int end) {
        short first = values[start];
        for (int i = start + 1; i < end; i++) {
            if (values[i] != first) {
                return false;
            }
        }
        return true;
    }

    private static boolean uniform(byte[] values, int start, int end) {
        byte first = values[start];
        for (int i = start + 1; i < end; i++) {
            if (values[i] != first) {
                return false;
            }
        }
        return true;
    }

    public int minX() {
        return minX;
    }

    public int minY() {
        return minY;
    }

    public int minZ() {
        return minZ;
    }

    public int sizeX() {
        return sizeX;
    }

    public int sizeY() {
        return sizeY;
    }

    public int sizeZ() {
        return sizeZ;
    }

    public int layerCells() {
        return layerCells;
    }

    public List<String> palette() {
        return palette;
    }

    public List<String> biomePalette() {
        return biomePalette;
    }

    public short[] biomes() {
        return biomes;
    }

    public Map<Long, BlockEntitySample> blockEntities() {
        return blockEntities;
    }

    public Map<String, BiomeVisual> biomeVisuals() {
        return biomeVisuals;
    }

    public int biomeGridSizeX() {
        return ViewSlice.biomeGridSpan(minX, sizeX);
    }

    public int biomeGridSizeZ() {
        return ViewSlice.biomeGridSpan(minZ, sizeZ);
    }

    public boolean contains(int x, int y, int z) {
        return x >= minX && x < minX + sizeX && y >= minY && y < minY + sizeY && z >= minZ && z < minZ + sizeZ;
    }

    public int cellIndex(int x, int y, int z) {
        return (((y - minY) * sizeZ + (z - minZ)) * sizeX) + (x - minX);
    }

    public BlockEntitySample blockEntityAt(int x, int y, int z) {
        if (blockEntities.isEmpty()) {
            return null;
        }
        return blockEntities.get(Long.valueOf(CellKeys.pack(x, y, z)));
    }

    public int blockIndex(int layer, int offset) {
        Layers current = layers;
        byte[][] narrow = current.narrow;
        if (narrow != null) {
            byte[] row = narrow[layer];
            return row == null ? current.uniformBlocks[layer] : row[offset] & 0xFF;
        }
        short[] row = current.wide[layer];
        return row == null ? current.uniformBlocks[layer] : row[offset] & 0xFFFF;
    }

    public int light(int layer, int offset) {
        Layers current = layers;
        byte[] row = current.light[layer];
        return (row == null ? current.uniformLight[layer] : row[offset]) & 0xFF;
    }

    public int blockIndexAt(int cellIndex) {
        int layer = cellIndex / layerCells;
        return blockIndex(layer, cellIndex - layer * layerCells);
    }

    public int lightAt(int cellIndex) {
        int layer = cellIndex / layerCells;
        return light(layer, cellIndex - layer * layerCells);
    }

    public String stateAt(int x, int y, int z) {
        int paletteIndex = blockIndexAt(cellIndex(x, y, z));
        return paletteIndex < palette.size() ? palette.get(paletteIndex) : null;
    }

    public boolean setBlock(int cellIndex, int paletteIndex) {
        int layer = cellIndex / layerCells;
        int offset = cellIndex - layer * layerCells;
        if (blockIndex(layer, offset) == paletteIndex) {
            return false;
        }
        Layers current = layers;
        if (current.narrow != null && paletteIndex >= NARROW_PALETTE_LIMIT) {
            current = widened(current);
        }
        if (current.narrow != null) {
            byte[] row = current.narrow[layer];
            if (row == null) {
                row = new byte[layerCells];
                Arrays.fill(row, (byte) current.uniformBlocks[layer]);
                row[offset] = (byte) paletteIndex;
                byte[][] narrow = current.narrow.clone();
                narrow[layer] = row;
                layers = new Layers(narrow, null, current.uniformBlocks, current.light, current.uniformLight);
                return true;
            }
            row[offset] = (byte) paletteIndex;
        } else {
            short[] row = current.wide[layer];
            if (row == null) {
                row = new short[layerCells];
                Arrays.fill(row, (short) current.uniformBlocks[layer]);
                row[offset] = (short) paletteIndex;
                short[][] wide = current.wide.clone();
                wide[layer] = row;
                layers = new Layers(null, wide, current.uniformBlocks, current.light, current.uniformLight);
                return true;
            }
            row[offset] = (short) paletteIndex;
        }
        if (current != layers) {
            layers = current;
        }
        return true;
    }

    public boolean setLight(int cellIndex, int value) {
        int layer = cellIndex / layerCells;
        int offset = cellIndex - layer * layerCells;
        if (light(layer, offset) == (value & 0xFF)) {
            return false;
        }
        Layers current = layers;
        byte[] row = current.light[layer];
        if (row == null) {
            row = new byte[layerCells];
            Arrays.fill(row, current.uniformLight[layer]);
            row[offset] = (byte) value;
            byte[][] light = current.light.clone();
            light[layer] = row;
            layers = new Layers(current.narrow, current.wide, current.uniformBlocks, light, current.uniformLight);
            return true;
        }
        row[offset] = (byte) value;
        return true;
    }

    private static Layers widened(Layers narrow) {
        byte[][] rows = narrow.narrow;
        short[][] wide = new short[rows.length][];
        for (int layer = 0; layer < rows.length; layer++) {
            byte[] row = rows[layer];
            if (row == null) {
                continue;
            }
            short[] widened = new short[row.length];
            for (int i = 0; i < row.length; i++) {
                widened[i] = (short) (row[i] & 0xFF);
            }
            wide[layer] = widened;
        }
        return new Layers(null, wide, narrow.uniformBlocks, narrow.light, narrow.uniformLight);
    }

    public boolean wideIndices() {
        return layers.narrow == null;
    }

    public int materializedBlockLayers() {
        Layers current = layers;
        int count = 0;
        for (int layer = 0; layer < sizeY; layer++) {
            if (current.narrow != null ? current.narrow[layer] != null : current.wide[layer] != null) {
                count++;
            }
        }
        return count;
    }

    public int materializedLightLayers() {
        Layers current = layers;
        int count = 0;
        for (byte[] row : current.light) {
            if (row != null) {
                count++;
            }
        }
        return count;
    }

    public long retainedBytes() {
        Layers current = layers;
        long rowTable = ARRAY_HEADER_BYTES + sizeY * REFERENCE_BYTES;
        long bytes = OBJECT_BYTES + 2L * rowTable + ARRAY_HEADER_BYTES + sizeY * 4L + ARRAY_HEADER_BYTES + sizeY
            + ARRAY_HEADER_BYTES + biomes.length * 2L;
        long blockRow = ARRAY_HEADER_BYTES + (current.narrow != null ? layerCells : layerCells * 2L);
        long lightRow = ARRAY_HEADER_BYTES + layerCells;
        for (int layer = 0; layer < sizeY; layer++) {
            boolean blockRowPresent = current.narrow != null ? current.narrow[layer] != null : current.wide[layer] != null;
            if (blockRowPresent) {
                bytes += blockRow;
            }
            if (current.light[layer] != null) {
                bytes += lightRow;
            }
        }
        return bytes;
    }

    /** Equal to {@link ViewSlice#contentHash()} for a slice holding the same cells. */
    public long contentHash() {
        long h = ViewSlice.HASH_OFFSET;
        int[] paletteHashes = ViewSlice.paletteHashes(palette);
        int paletteSize = paletteHashes.length;
        for (int layer = 0; layer < sizeY; layer++) {
            for (int offset = 0; offset < layerCells; offset++) {
                int idx = blockIndex(layer, offset);
                h ^= (idx < paletteSize ? paletteHashes[idx] : 0) & 0xFFFFFFFFL;
                h *= ViewSlice.HASH_PRIME;
            }
        }
        return ViewSlice.hashBiomesAndBlockEntities(h, biomePalette, biomeVisuals, biomes, blockEntities);
    }
}
