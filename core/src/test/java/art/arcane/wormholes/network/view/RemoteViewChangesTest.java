package art.arcane.wormholes.network.view;

import art.arcane.optics.math.CellKeys;
import art.arcane.optics.scan.RemoteFootprint;
import art.arcane.wormholes.network.replication.BlockChange;
import art.arcane.wormholes.network.replication.BlockEntityDiff;
import art.arcane.wormholes.network.replication.ChunkBulk;
import art.arcane.wormholes.network.replication.ChunkBulkBuilder;
import art.arcane.wormholes.network.replication.ChunkDiffBatch;
import art.arcane.wormholes.network.replication.ChunkHashProbe;
import art.arcane.wormholes.network.replication.LightDiff;
import art.arcane.wormholes.network.replication.RemoteChunkStore;
import art.arcane.wormholes.network.replication.ReplicationStreamKey;
import art.arcane.wormholes.network.replication.ViewMemoryBudget;
import art.arcane.wormholes.portal.ProjectionRenderMode;
import art.arcane.wormholes.render.view.RemoteProjectionView;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemoteViewChangesTest {
    private static final UUID PORTAL = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID WORLD = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    @Test
    void everyPeerStoreDrawsOnOneBudgetAndReleasesItWhenDropped() throws IOException {
        RemoteViewCache<String, Object, Object> cache = cache();
        ViewMemoryBudget budget = cache.memoryBudget();
        RemoteChunkStore first = cache.chunkStore("a");
        RemoteChunkStore second = cache.chunkStore("b");
        assertSame(budget, first.budget());
        assertSame(budget, second.budget());

        cache.applyChunkBulk("a", List.of(bulk(0, 0, 1L)));
        cache.applyChunkBulk("b", List.of(bulk(1, 0, 1L)));
        assertEquals(first.retainedBytes() + second.retainedBytes(), budget.retainedBytes());
        assertTrue(budget.retainedBytes() > 0L);

        cache.clearChunkStore("a");
        assertEquals(second.retainedBytes(), budget.retainedBytes());
        cache.applyChunkBulk("a", List.of(bulk(0, 0, 1L)));
        assertEquals(cache.chunkStore("a").retainedBytes() + second.retainedBytes(), budget.retainedBytes());

        cache.clear();
        assertEquals(0L, budget.retainedBytes());
    }

    @Test
    void aFullSharedBudgetRefusesNewChunksAndResyncsForAnyPeer() throws IOException {
        ViewMemoryBudget budget = new ViewMemoryBudget(1L);
        RemoteChunkStore first = new RemoteChunkStore(state -> false, RemoteChunkStore.Options.defaults(), budget);
        RemoteChunkStore second = new RemoteChunkStore(state -> false, RemoteChunkStore.Options.defaults(), budget);
        first.applyBulk(bulk(0, 0, 1L));
        assertTrue(budget.full());
        assertTrue(budget.pressure() > 1.0D);

        ChunkBulk refused = bulk(1, 0, 1L);
        assertThrows(IOException.class, () -> second.applyBulk(refused));
        assertTrue(second.mismatches(List.of(new ChunkHashProbe.ChunkHashEntry(refused.stream(), 1L, 5L))).isEmpty());

        first.close();
        assertEquals(0L, budget.retainedBytes());
        assertEquals(1, second.mismatches(List.of(new ChunkHashProbe.ChunkHashEntry(refused.stream(), 1L, 5L))).size());
        assertNull(first.applyBulk(bulk(0, 0, 2L)), "a closed store takes nothing more");
        assertEquals(0L, budget.retainedBytes());
    }

    @Test
    void staleAndBufferedDiffsLeaveTheRevisionAlone() throws IOException {
        RemoteViewCache<String, Object, Object> cache = cache();
        RemoteViewCache.RemoteView<String, Object, Object> view = cache.getOrCreate("peer", PORTAL);
        cache.applyChunkBulk("peer", List.of(bulk(0, 0, 5L)));
        long revision = view.getRevision();

        List<RemoteChunkStore.ApplyOutcome> stale = cache.applyChunkDiff("peer", List.of(diff(0, 0, 4L, 1, 65, 1, "minecraft:dirt")));
        assertTrue(stale.get(0).applied());
        assertFalse(stale.get(0).changed());
        assertEquals(revision, view.getRevision());

        List<RemoteChunkStore.ApplyOutcome> buffered = cache.applyChunkDiff("peer", List.of(diff(0, 0, 7L, 2, 65, 2, "minecraft:dirt")));
        assertTrue(buffered.get(0).applied());
        assertFalse(buffered.get(0).changed());
        assertEquals(revision, view.getRevision());

        List<RemoteChunkStore.ApplyOutcome> sameState = cache.applyChunkDiff("peer", List.of(diff(0, 0, 6L, 3, 70, 3, "minecraft:air")));
        assertTrue(sameState.get(0).changed(), "the buffered diff drained behind it changed a cell");
        assertEquals(revision + 1L, view.getRevision());
        assertEquals("minecraft:dirt", view.sliceAt(2, 2).blockAt(2, 65, 2));

        List<RemoteChunkStore.ApplyOutcome> noop = cache.applyChunkDiff("peer", List.of(diff(0, 0, 8L, 3, 70, 3, "minecraft:air")));
        assertTrue(noop.get(0).applied());
        assertFalse(noop.get(0).changed());
        assertEquals(revision + 1L, view.getRevision());
    }

    @Test
    void changedCellsAreJournaledPerColumnAndSeenAcrossTheColumnBorder() throws IOException {
        RemoteViewCache<String, Object, Object> cache = cache();
        RemoteViewCache.RemoteView<String, Object, Object> view = cache.getOrCreate("peer", PORTAL);
        cache.applyChunkBulk("peer", List.of(bulk(0, 0, 1L), bulk(1, 0, 1L), bulk(3, 0, 1L)));
        long base = view.getRevision();
        RemoteFootprint footprint = new RemoteFootprint();
        footprint.record(15, 65, 4);

        cache.applyChunkDiff("peer", List.of(diff(3, 0, 2L, 4, 65, 4, "minecraft:dirt")));
        assertEquals(view.getRevision(), view.columnRevision(CellKeys.chunkKey(3, 0)));
        assertTrue(view.columnRevision(CellKeys.chunkKey(0, 0)) < view.columnRevision(CellKeys.chunkKey(3, 0)));
        assertFalse(view.changedSince(base, footprint), "a change two columns away misses the scanned section");

        long beforeBorder = view.getRevision();
        cache.applyChunkDiff("peer", List.of(diff(1, 0, 2L, 0, 65, 4, "minecraft:dirt")));
        assertTrue(view.changedSince(beforeBorder, footprint), "the neighbour column's border cell culls a scanned face");
        assertFalse(view.changedSince(view.getRevision(), footprint));
    }

    @Test
    void aScopedProjectionRevisionMovesOnlyForChangesTheFootprintCovers() throws IOException {
        RemoteViewCache<String, Object, Object> cache = cache();
        RemoteViewCache.RemoteView<String, Object, Object> view = cache.getOrCreate("peer", PORTAL);
        cache.applyChunkBulk("peer", List.of(bulk(0, 0, 1L), bulk(3, 0, 1L)));
        RemoteFootprint footprint = new RemoteFootprint();
        Supplier<RemoteFootprint> scope = () -> footprint;
        RemoteProjectionView<String, String, Object, Object> projection = new RemoteProjectionView<>(view,
            new RemoteProjectionView.Options<>("minecraft:air", state -> state, biome -> -1));
        projection.scopeRevision(scope);
        long first = projection.getRevision();

        cache.applyChunkDiff("peer", List.of(diff(3, 0, 2L, 4, 65, 4, "minecraft:dirt")));
        assertNotEquals(first, projection.getRevision(), "an empty footprint follows every change");

        footprint.record(5, 65, 5);
        long scoped = projection.getRevision();
        cache.applyChunkDiff("peer", List.of(diff(3, 0, 3L, 5, 65, 5, "minecraft:dirt")));
        assertEquals(scoped, projection.getRevision());
        assertNotEquals(scoped, projection.contentRevision());

        cache.applyChunkDiff("peer", List.of(diff(0, 0, 2L, 6, 66, 5, "minecraft:dirt")));
        assertNotEquals(scoped, projection.getRevision());
        assertEquals("minecraft:dirt", projection.sampleBlockData(6, 66, 5));
    }

    @Test
    void decodedSlicesReadThroughWideningAndMaterialisedBands() throws IOException {
        RemoteViewCache<String, Object, Object> cache = cache();
        RemoteViewCache.RemoteView<String, Object, Object> view = cache.getOrCreate("peer", PORTAL);
        cache.applyChunkBulk("peer", List.of(bulk(0, 0, 1L)));
        RemoteViewCache.DecodedSlice<String> before = view.sliceAt(0, 0);
        long sequence = 2L;
        for (int i = 0; i < 300; i++) {
            int x = i % 16;
            int z = (i / 16) % 16;
            int y = 66 + i / 256;
            cache.applyChunkDiff("peer", List.of(diff(0, 0, sequence++, x, y, z, "minecraft:test_" + i)));
        }
        RemoteViewCache.DecodedSlice<String> after = view.sliceAt(0, 0);
        assertEquals("minecraft:test_299", after.blockAt(299 % 16, 67, (299 / 16) % 16));
        assertEquals("minecraft:test_0", after.blockAt(0, 66, 0));
        assertEquals("minecraft:stone", after.blockAt(0, 64, 0));
        assertEquals("minecraft:air", before.blockAt(9, 70, 9));
        assertEquals(0xF0, after.lightAt(9, 70, 9));
        assertEquals(-1, after.lightAt(9, 200, 9));
    }

    private static RemoteViewCache<String, Object, Object> cache() {
        return new RemoteViewCache<>(new StringCodec(), RemoteViewCache.Options.defaults());
    }

    private static ReplicationStreamKey stream(int chunkX, int chunkZ) {
        return new ReplicationStreamKey(PORTAL, WORLD, CellKeys.chunkKey(chunkX, chunkZ), ProjectionRenderMode.PANOPTIC);
    }

    private static ChunkBulk bulk(int chunkX, int chunkZ, long sequence) throws IOException {
        int sizeY = 8;
        int minY = 64;
        int layerCells = 256;
        short[] indices = new short[layerCells * sizeY];
        byte[] light = new byte[layerCells * sizeY];
        for (int cell = 0; cell < indices.length; cell++) {
            boolean ground = cell < layerCells * 2;
            indices[cell] = (short) (ground ? 1 : 0);
            light[cell] = (byte) (ground ? 0 : 0xF0);
        }
        int minX = chunkX << 4;
        int minZ = chunkZ << 4;
        short[] biomes = new short[ViewSlice.biomeGridSpan(minX, 16) * ViewSlice.biomeGridSpan(minY, sizeY) * ViewSlice.biomeGridSpan(minZ, 16)];
        ViewSlice slice = new ViewSlice(minX, minY, minZ, 16, sizeY, 16, List.of("minecraft:air", "minecraft:stone"), indices, light,
            List.of("minecraft:plains"), biomes);
        return new ChunkBulk(stream(chunkX, chunkZ), sequence, ChunkBulkBuilder.encodeSliceBytes(slice));
    }

    private static ChunkDiffBatch diff(int chunkX, int chunkZ, long sequence, int localX, int y, int localZ, String state) {
        return new ChunkDiffBatch(stream(chunkX, chunkZ), sequence,
            List.of(new BlockChange(BlockChange.pack(localX, y, localZ), state, BlockChange.FLAG_NONE)),
            List.<LightDiff>of(), List.<BlockEntityDiff>of());
    }

    private static final class StringCodec implements RemoteViewCodec<String, Object, Object> {
        @Override
        public String parseBlock(String state) {
            return state;
        }

        @Override
        public String air() {
            return "minecraft:air";
        }

        @Override
        public String occluded() {
            return "occluded";
        }

        @Override
        public String[] palette(int size) {
            return new String[size];
        }

        @Override
        public boolean blockEntityCandidate(String state) {
            return false;
        }

        @Override
        public List<Object> metadata(byte[] data) {
            return List.of();
        }

        @Override
        public List<Object> equipment(byte[] data) {
            return List.of();
        }

        @Override
        public void warning(String message, Throwable error) {
        }

        @Override
        public void debug(Supplier<String> message) {
        }
    }
}
