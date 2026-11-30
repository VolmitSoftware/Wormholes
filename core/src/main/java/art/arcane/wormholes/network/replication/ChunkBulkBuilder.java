package art.arcane.wormholes.network.replication;

import art.arcane.optics.math.BlockBox;
import art.arcane.wormholes.network.view.ViewSlice;
import art.arcane.wormholes.portal.ProjectionRenderMode;
import art.arcane.optics.math.CellKeys;
import art.arcane.optics.fidelity.BlockEntitySample;
import art.arcane.optics.stream.BiomeVisual;


import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class ChunkBulkBuilder<S, B, T> {
    private final Map<B, String> blockDataStrings;
    private final Map<T, String> biomeStrings = new ConcurrentHashMap<>();

    private final SnapshotReader<S, B, T> reader;

    public ChunkBulkBuilder(Map<B, String> blockDataStrings, SnapshotReader<S, B, T> reader) {
        this.blockDataStrings = blockDataStrings;
        this.reader = reader;
    }

    public ViewSlice buildSlice(BlockBox box, int chunkX, int chunkZ, S snapshot, ProjectionRenderMode mode) {
        return buildSlice(box, chunkX, chunkZ, snapshot, mode, Map.of());
    }

    public ViewSlice buildSlice(BlockBox box, int chunkX, int chunkZ, S snapshot, ProjectionRenderMode mode,
                                Map<Long, BlockEntitySample> blockEntities) {
        int minX = Math.max(box.minX(), chunkX << 4);
        int maxX = Math.min(box.maxX(), (chunkX << 4) + 15);
        int minZ = Math.max(box.minZ(), chunkZ << 4);
        int maxZ = Math.min(box.maxZ(), (chunkZ << 4) + 15);
        if (minX > maxX || minZ > maxZ) {
            return null;
        }
        int minY = box.minY();
        int maxY = box.maxY();
        int sizeX = maxX - minX + 1;
        int sizeY = maxY - minY + 1;
        int sizeZ = maxZ - minZ + 1;
        int cells = sizeX * sizeY * sizeZ;

        List<String> palette = new ArrayList<>(16);
        HashMap<String, Integer> paletteLookup = new HashMap<>(32);
        List<String> biomePalette = new ArrayList<>(8);
        HashMap<String, Integer> biomePaletteLookup = new HashMap<>(16);
        short[] indices = new short[cells];
        byte[] light = new byte[cells];
        boolean buriedCellCulling = mode.scanMode().buriedCellCulling();
        boolean[] occluding = buriedCellCulling ? new boolean[cells] : null;

        int cell = 0;
        B runData = null;
        short runIndex = 0;
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                int lz = z & 0xF;
                for (int x = minX; x <= maxX; x++) {
                    int lx = x & 0xF;
                    B data = reader.block(snapshot, lx, y, lz);
                    if (!data.equals(runData)) {
                        String stateString = blockDataStrings.computeIfAbsent(data, reader::blockKey);
                        Integer paletteIndex = paletteLookup.get(stateString);
                        if (paletteIndex == null) {
                            paletteIndex = palette.size();
                            palette.add(stateString);
                            paletteLookup.put(stateString, paletteIndex);
                        }
                        runData = data;
                        runIndex = (short) paletteIndex.intValue();
                    }
                    indices[cell] = runIndex;
                    if (buriedCellCulling) {
                        occluding[cell] = reader.occluding(data);
                    }
                    int sky = reader.skyLight(snapshot, lx, y, lz);
                    int emitted = reader.blockLight(snapshot, lx, y, lz);
                    light[cell] = (byte) (((sky & 0x0F) << 4) | (emitted & 0x0F));
                    cell++;
                }
            }
        }

        if (buriedCellCulling) {
            substituteDeeplyBuriedCells(
                minX, minY, minZ, sizeX, sizeY, sizeZ, occluding, indices, palette, paletteLookup);
        }

        short[] biomes = buildBiomeGrid(minX, minY, minZ, sizeX, sizeY, sizeZ, (localX, worldY, localZ) -> {
            T biome = reader.biome(snapshot, localX, worldY, localZ);
            String biomeString = biomeStrings.computeIfAbsent(biome, reader::biomeKey);
            Integer biomePaletteIndex = biomePaletteLookup.get(biomeString);
            if (biomePaletteIndex == null) {
                biomePaletteIndex = biomePalette.size();
                biomePalette.add(biomeString);
                biomePaletteLookup.put(biomeString, biomePaletteIndex);
            }
            return (short) biomePaletteIndex.intValue();
        });

        Map<Long, BlockEntitySample> inside = new HashMap<Long, BlockEntitySample>(Math.max(4, blockEntities.size()));
        for (Map.Entry<Long, BlockEntitySample> entry : blockEntities.entrySet()) {
            long key = entry.getKey().longValue();
            int x = CellKeys.unpackX(key);
            int y = CellKeys.unpackY(key);
            int z = CellKeys.unpackZ(key);
            if (x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ) {
                inside.put(entry.getKey(), entry.getValue());
            }
        }
        Map<String, BiomeVisual> capturedVisuals = reader.biomeVisuals(snapshot);
        Map<String, BiomeVisual> visuals = new HashMap<>(biomePalette.size());
        for (String key : biomePalette) {
            BiomeVisual visual = capturedVisuals.get(key);
            if (visual != null) {
                visuals.put(key, visual);
            }
        }
        return new ViewSlice(minX, minY, minZ, sizeX, sizeY, sizeZ, palette, indices, light, biomePalette, biomes, inside, visuals);
    }

    static void substituteDeeplyBuriedCells(int minX,
                                            int minY,
                                            int minZ,
                                            int sizeX,
                                            int sizeY,
                                            int sizeZ,
                                            boolean[] occluding,
                                            short[] indices,
                                            List<String> palette,
                                            HashMap<String, Integer> paletteLookup) {
        int maxX = minX + sizeX - 1;
        int maxY = minY + sizeY - 1;
        int maxZ = minZ + sizeZ - 1;
        boolean[] buried = new boolean[occluding.length];
        int cell = 0;
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    buried[cell] = surrounded(
                        occluding, minX, minY, minZ, sizeX, sizeY, sizeZ, x, y, z);
                    cell++;
                }
            }
        }

        int sentinelIndex = -1;
        cell = 0;
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    if (surrounded(buried, minX, minY, minZ, sizeX, sizeY, sizeZ, x, y, z)) {
                        if (sentinelIndex < 0) {
                            sentinelIndex = sentinelPaletteIndex(palette, paletteLookup);
                        }
                        indices[cell] = (short) sentinelIndex;
                    }
                    cell++;
                }
            }
        }
    }

    private static boolean surrounded(boolean[] cells,
                                      int minX,
                                      int minY,
                                      int minZ,
                                      int sizeX,
                                      int sizeY,
                                      int sizeZ,
                                      int x,
                                      int y,
                                      int z) {
        return sliceValue(cells, minX, minY, minZ, sizeX, sizeY, sizeZ, x, y, z)
            && sliceValue(cells, minX, minY, minZ, sizeX, sizeY, sizeZ, x + 1, y, z)
            && sliceValue(cells, minX, minY, minZ, sizeX, sizeY, sizeZ, x - 1, y, z)
            && sliceValue(cells, minX, minY, minZ, sizeX, sizeY, sizeZ, x, y + 1, z)
            && sliceValue(cells, minX, minY, minZ, sizeX, sizeY, sizeZ, x, y - 1, z)
            && sliceValue(cells, minX, minY, minZ, sizeX, sizeY, sizeZ, x, y, z + 1)
            && sliceValue(cells, minX, minY, minZ, sizeX, sizeY, sizeZ, x, y, z - 1);
    }

    private static boolean sliceValue(boolean[] values,
                                      int minX,
                                      int minY,
                                      int minZ,
                                      int sizeX,
                                      int sizeY,
                                      int sizeZ,
                                      int x,
                                      int y,
                                      int z) {
        if (x < minX || x >= minX + sizeX || y < minY || y >= minY + sizeY || z < minZ || z >= minZ + sizeZ) {
            return false;
        }
        int index = (((y - minY) * sizeZ + (z - minZ)) * sizeX) + (x - minX);
        return values[index];
    }

    private static int sentinelPaletteIndex(List<String> palette, HashMap<String, Integer> paletteLookup) {
        Integer existing = paletteLookup.get(BlockChange.OCCLUDED_STATE);
        if (existing != null) {
            return existing.intValue();
        }
        int index = palette.size();
        palette.add(BlockChange.OCCLUDED_STATE);
        paletteLookup.put(BlockChange.OCCLUDED_STATE, index);
        return index;
    }

    public interface SnapshotReader<S, B, T> {
        B block(S snapshot, int localX, int worldY, int localZ);
        T biome(S snapshot, int localX, int worldY, int localZ);
        int skyLight(S snapshot, int localX, int worldY, int localZ);
        int blockLight(S snapshot, int localX, int worldY, int localZ);
        String blockKey(B block);
        String biomeKey(T biome);
        boolean occluding(B block);
        default Map<String, BiomeVisual> biomeVisuals(S snapshot) {
            return Map.of();
        }
    }

    @FunctionalInterface
    interface QuartBiomeResolver {
        short paletteIndexFor(int localX, int worldY, int localZ);
    }

    static short[] buildBiomeGrid(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, QuartBiomeResolver resolver) {
        int gridSizeX = ViewSlice.biomeGridSpan(minX, sizeX);
        int gridSizeY = ViewSlice.biomeGridSpan(minY, sizeY);
        int gridSizeZ = ViewSlice.biomeGridSpan(minZ, sizeZ);
        short[] biomes = new short[gridSizeX * gridSizeY * gridSizeZ];
        int grid = 0;
        for (int gy = 0; gy < gridSizeY; gy++) {
            int sy = Math.max(minY, ((minY >> 2) + gy) << 2);
            for (int gz = 0; gz < gridSizeZ; gz++) {
                int sz = Math.max(minZ, ((minZ >> 2) + gz) << 2);
                for (int gx = 0; gx < gridSizeX; gx++) {
                    int sx = Math.max(minX, ((minX >> 2) + gx) << 2);
                    biomes[grid] = resolver.paletteIndexFor(sx & 0xF, sy, sz & 0xF);
                    grid++;
                }
            }
        }
        return biomes;
    }

    public static byte[] encodeSliceBytes(ViewSlice slice) throws IOException {
        return encodeSliceBytes(slice, false);
    }

    public static byte[] encodeSliceBytes(ViewSlice slice, boolean withBlockEntities) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(slice.cellCount() * 3 + 2048);
        DataOutputStream out = new DataOutputStream(buffer);
        slice.write(out, withBlockEntities);
        out.flush();
        return buffer.toByteArray();
    }
}
