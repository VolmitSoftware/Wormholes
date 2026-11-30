package art.arcane.wormholes.network.view;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import art.arcane.optics.math.CellKeys;
import art.arcane.optics.fidelity.BlockEntitySample;
import art.arcane.optics.stream.BiomeVisual;
import art.arcane.optics.stream.ViewStreamReader;
import art.arcane.optics.stream.ViewStreamWriter;

/**
 * One chunk column of a remote view. The block-entity map is keyed by world cell and is only carried
 * on the wire when both peers negotiated {@code WireCapability.VIEW_BLOCK_ENTITIES}. Both layouts
 * carry destination biome visual definitions.
 */
public record ViewSlice(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, List<String> palette, short[] indices, byte[] light, List<String> biomePalette, short[] biomes, Map<Long, BlockEntitySample> blockEntities, Map<String, BiomeVisual> biomeVisuals) {
    public static final int MAX_PALETTE_ENTRIES = 4096;
    public static final int MAX_CELLS = 16 * 4064 * 16;
    public static final int MAX_BLOCK_ENTITIES = 4096;
    private static final int LAYOUT_BASE = 2;
    private static final int LAYOUT_BLOCK_ENTITIES = 3;
    static final long HASH_OFFSET = 1469598103934665603L;
    static final long HASH_PRIME = 1099511628211L;

    public ViewSlice(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, List<String> palette, short[] indices, byte[] light, List<String> biomePalette, short[] biomes) {
        this(minX, minY, minZ, sizeX, sizeY, sizeZ, palette, indices, light, biomePalette, biomes, Map.of(), Map.of());
    }

    public ViewSlice(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, List<String> palette, short[] indices, byte[] light, List<String> biomePalette, short[] biomes, Map<Long, BlockEntitySample> blockEntities) {
        this(minX, minY, minZ, sizeX, sizeY, sizeZ, palette, indices, light, biomePalette, biomes, blockEntities, Map.of());
    }

    public ViewSlice {
        blockEntities = blockEntities == null ? new HashMap<Long, BlockEntitySample>() : blockEntities;
        biomeVisuals = Map.copyOf(biomeVisuals);
        if (!biomePalette.containsAll(biomeVisuals.keySet())) {
            throw new IllegalArgumentException("Biome visual definition is outside the slice palette");
        }
    }

    public BlockEntitySample blockEntityAt(int x, int y, int z) {
        if (blockEntities.isEmpty()) {
            return null;
        }
        return blockEntities.get(Long.valueOf(CellKeys.pack(x, y, z)));
    }

    public int cellCount() {
        return sizeX * sizeY * sizeZ;
    }

    public int cellIndex(int x, int y, int z) {
        return (((y - minY) * sizeZ + (z - minZ)) * sizeX) + (x - minX);
    }

    public boolean contains(int x, int y, int z) {
        return x >= minX && x < minX + sizeX && y >= minY && y < minY + sizeY && z >= minZ && z < minZ + sizeZ;
    }

    public long columnKey() {
        return CellKeys.chunkKey(minX >> 4, minZ >> 4);
    }

    public static int biomeGridSpan(int min, int size) {
        return ((min + size - 1) >> 2) - (min >> 2) + 1;
    }

    public int biomeGridSizeX() {
        return biomeGridSpan(minX, sizeX);
    }

    public int biomeGridSizeY() {
        return biomeGridSpan(minY, sizeY);
    }

    public int biomeGridSizeZ() {
        return biomeGridSpan(minZ, sizeZ);
    }

    public int biomeGridLength() {
        return biomeGridSizeX() * biomeGridSizeY() * biomeGridSizeZ();
    }

    public int biomeGridIndex(int x, int y, int z) {
        return ((((y >> 2) - (minY >> 2)) * biomeGridSizeZ() + ((z >> 2) - (minZ >> 2))) * biomeGridSizeX()) + ((x >> 2) - (minX >> 2));
    }

    /**
     * Palette-order- and light-independent hash of the slice's logical content (blocks + biomes).
     * Each cell contributes the hash of the actual block/biome it resolves to, so two slices with
     * identical per-cell content hash equal regardless of how each server ordered its palette or
     * what the current lighting is. This is what the cross-server hash probe compares, so a resync
     * only fires on a real block/biome divergence -- not on palette re-ordering after a diff, and
     * not on day/night light changes.
     */
    public long contentHash() {
        long h = HASH_OFFSET;
        int[] paletteHashes = paletteHashes(palette);
        int paletteSize = paletteHashes.length;
        for (int i = 0; i < indices.length; i++) {
            int idx = indices[i] & 0xFFFF;
            h ^= (idx < paletteSize ? paletteHashes[idx] : 0) & 0xFFFFFFFFL;
            h *= HASH_PRIME;
        }
        return hashBiomesAndBlockEntities(h, biomePalette, biomeVisuals, biomes, blockEntities);
    }

    static int[] paletteHashes(List<String> palette) {
        int paletteSize = palette.size();
        int[] paletteHashes = new int[paletteSize];
        for (int i = 0; i < paletteSize; i++) {
            paletteHashes[i] = palette.get(i).hashCode();
        }
        return paletteHashes;
    }

    static long hashBiomesAndBlockEntities(long seed, List<String> biomePalette, Map<String, BiomeVisual> biomeVisuals,
                                           short[] biomes, Map<Long, BlockEntitySample> blockEntities) {
        long h = seed;
        int biomeSize = biomePalette.size();
        int[] biomeHashes = new int[biomeSize];
        for (int i = 0; i < biomeSize; i++) {
            String key = biomePalette.get(i);
            biomeHashes[i] = key.hashCode();
            BiomeVisual visual = biomeVisuals.get(key);
            if (visual != null) {
                ViewStreamWriter encoded = new ViewStreamWriter(BiomeVisual.ENCODED_BYTES);
                visual.write(encoded);
                biomeHashes[i] = 31 * biomeHashes[i] + Arrays.hashCode(encoded.toByteArray());
            }
        }
        for (int i = 0; i < biomes.length; i++) {
            int idx = biomes[i] & 0xFFFF;
            h ^= (idx < biomeSize ? biomeHashes[idx] : 0) & 0xFFFFFFFFL;
            h *= HASH_PRIME;
        }
        if (!blockEntities.isEmpty()) {
            TreeMap<Long, BlockEntitySample> ordered = new TreeMap<Long, BlockEntitySample>(blockEntities);
            for (Map.Entry<Long, BlockEntitySample> entry : ordered.entrySet()) {
                h ^= entry.getKey().longValue();
                h *= HASH_PRIME;
                h ^= entry.getValue().hashCode() & 0xFFFFFFFFL;
                h *= HASH_PRIME;
            }
        }
        return h;
    }

    public void write(DataOutputStream out) throws IOException {
        write(out, false);
    }

    /**
     * Writes the slice, block-entity map included when the peer negotiated VIEW_BLOCK_ENTITIES. The
     * leading layout byte says which of the two shapes follows, so a reader never has to reach the
     * same conclusion from its own view of the link and run off the end of the payload.
     */
    public void write(DataOutputStream out, boolean withBlockEntities) throws IOException {
        if (biomes.length != biomeGridLength()) {
            throw new IOException("View slice biome grid length mismatch: " + biomes.length + " != " + biomeGridLength());
        }
        out.writeByte(withBlockEntities ? LAYOUT_BLOCK_ENTITIES : LAYOUT_BASE);
        out.writeInt(minX);
        out.writeInt(minY);
        out.writeInt(minZ);
        out.writeShort(sizeX);
        out.writeShort(sizeY);
        out.writeShort(sizeZ);
        out.writeShort(palette.size());
        for (String entry : palette) {
            out.writeUTF(entry);
        }
        writePackedIndices(out, indices, palette.size());
        out.write(light);
        out.writeShort(biomePalette.size());
        for (String entry : biomePalette) {
            out.writeUTF(entry);
            BiomeVisual visual = biomeVisuals.get(entry);
            out.writeBoolean(visual != null);
            if (visual != null) {
                ViewStreamWriter encoded = new ViewStreamWriter(BiomeVisual.ENCODED_BYTES);
                visual.write(encoded);
                out.write(encoded.toByteArray());
            }
        }
        writePackedIndices(out, biomes, biomePalette.size());
        if (!withBlockEntities) {
            return;
        }
        TreeMap<Long, BlockEntitySample> ordered = new TreeMap<Long, BlockEntitySample>(blockEntities);
        out.writeShort(Math.min(MAX_BLOCK_ENTITIES, ordered.size()));
        int written = 0;
        for (Map.Entry<Long, BlockEntitySample> entry : ordered.entrySet()) {
            if (written >= MAX_BLOCK_ENTITIES) {
                break;
            }
            out.writeLong(entry.getKey().longValue());
            entry.getValue().write(out);
            written++;
        }
    }

    private static void writePackedIndices(DataOutputStream out, short[] values, int paletteSize) throws IOException {
        int width = paletteSize <= 256 ? 1 : 2;
        out.writeByte(width);
        if (width == 1) {
            byte[] raw = new byte[values.length];
            for (int i = 0; i < values.length; i++) {
                raw[i] = (byte) values[i];
            }
            out.write(raw);
            return;
        }
        byte[] raw = new byte[values.length * 2];
        for (int i = 0; i < values.length; i++) {
            raw[i * 2] = (byte) (values[i] >> 8);
            raw[i * 2 + 1] = (byte) values[i];
        }
        out.write(raw);
    }

    private static short[] readPackedIndices(DataInputStream in, int count) throws IOException {
        int width = in.readByte();
        if (width != 1 && width != 2) {
            throw new IOException("Invalid view slice index width: " + width);
        }
        byte[] raw = new byte[count * width];
        in.readFully(raw);
        short[] values = new short[count];
        if (width == 1) {
            for (int i = 0; i < count; i++) {
                values[i] = (short) (raw[i] & 0xFF);
            }
            return values;
        }
        for (int i = 0; i < count; i++) {
            values[i] = (short) (((raw[i * 2] & 0xFF) << 8) | (raw[i * 2 + 1] & 0xFF));
        }
        return values;
    }

    /** Reads a slice in whatever layout its leading byte declares. */
    public static ViewSlice read(DataInputStream in) throws IOException {
        int layout = in.readByte();
        if (layout != LAYOUT_BASE && layout != LAYOUT_BLOCK_ENTITIES) {
            throw new IOException("Invalid view slice layout: " + layout);
        }
        boolean withBlockEntities = layout == LAYOUT_BLOCK_ENTITIES;
        int minX = in.readInt();
        int minY = in.readInt();
        int minZ = in.readInt();
        int sizeX = in.readUnsignedShort();
        int sizeY = in.readUnsignedShort();
        int sizeZ = in.readUnsignedShort();
        long cells = (long) sizeX * sizeY * sizeZ;
        if (cells <= 0 || cells > MAX_CELLS) {
            throw new IOException("Invalid view slice cell count: " + cells);
        }
        int paletteSize = in.readUnsignedShort();
        if (paletteSize > MAX_PALETTE_ENTRIES) {
            throw new IOException("View slice palette too large: " + paletteSize);
        }
        List<String> palette = new ArrayList<>(paletteSize);
        for (int i = 0; i < paletteSize; i++) {
            palette.add(in.readUTF());
        }
        short[] indices = readPackedIndices(in, (int) cells);
        byte[] light = new byte[(int) cells];
        in.readFully(light);
        int biomePaletteSize = in.readUnsignedShort();
        if (biomePaletteSize > MAX_PALETTE_ENTRIES) {
            throw new IOException("View slice biome palette too large: " + biomePaletteSize);
        }
        List<String> biomePalette = new ArrayList<>(biomePaletteSize);
        Map<String, BiomeVisual> visuals = new HashMap<>(biomePaletteSize);
        for (int i = 0; i < biomePaletteSize; i++) {
            String key = in.readUTF();
            biomePalette.add(key);
            int present = in.readUnsignedByte();
            if (present > 1) {
                throw new IOException("Invalid biome visual flag " + present);
            }
            if (present == 1) {
                byte[] encoded = new byte[BiomeVisual.ENCODED_BYTES];
                in.readFully(encoded);
                if (visuals.put(key, BiomeVisual.read(new ViewStreamReader(encoded))) != null) {
                    throw new IOException("Repeated biome visual definition " + key);
                }
            }
        }
        int gridLength = biomeGridSpan(minX, sizeX) * biomeGridSpan(minY, sizeY) * biomeGridSpan(minZ, sizeZ);
        short[] biomes = readPackedIndices(in, gridLength);
        Map<Long, BlockEntitySample> blockEntities = new HashMap<Long, BlockEntitySample>();
        if (withBlockEntities) {
            int count = in.readUnsignedShort();
            if (count > MAX_BLOCK_ENTITIES) {
                throw new IOException("View slice block entity count too large: " + count);
            }
            for (int i = 0; i < count; i++) {
                long key = in.readLong();
                blockEntities.put(Long.valueOf(key), BlockEntitySample.read(in));
            }
        }
        return new ViewSlice(minX, minY, minZ, sizeX, sizeY, sizeZ, palette, indices, light, biomePalette, biomes, blockEntities, visuals);
    }
}
