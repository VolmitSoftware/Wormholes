package art.arcane.wormholes.network;

import art.arcane.wormholes.network.replication.ChunkBulk;
import art.arcane.wormholes.network.replication.ChunkDiffBatch;
import art.arcane.wormholes.network.replication.ChunkHashProbe;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainTrafficTest {
    private static final UUID PORTAL_A = new UUID(1L, 1L);
    private static final UUID PORTAL_B = new UUID(2L, 2L);

    @Test
    void terrainClassMatchesTheWriterDataQueue() {
        for (WireMessageType type : WireMessageType.values()) {
            if (type == WireMessageType.SIDEBAND_FRAGMENT) {
                continue;
            }
            boolean data = !RawOutbox.isControl(new OutboundFrame(sample(type)));
            assertEquals(data, TerrainTraffic.isTerrain(type), type.name());
        }
        assertFalse(TerrainTraffic.isTerrain(WireMessageType.HANDOFF_ACK));
        assertFalse(TerrainTraffic.isTerrain(WireMessageType.TERRAIN_CREDIT));
        assertFalse(TerrainTraffic.isTerrain(WireMessageType.VIEW_SUBSCRIBE));
    }

    @Test
    void singleViewBatchIsKeptWhole() {
        WireMessage.ChunkBulkBatch batch = new WireMessage.ChunkBulkBatch(List.of(
            new ChunkBulk(TerrainTestFrames.stream(PORTAL_A, 1L), 1L, new byte[1]),
            new ChunkBulk(TerrainTestFrames.stream(PORTAL_A, 2L), 1L, new byte[1])));

        List<TerrainTraffic.Part> parts = TerrainTraffic.partition(batch);

        assertEquals(1, parts.size());
        assertEquals(PORTAL_A, parts.getFirst().viewKey());
        assertSame(batch, parts.getFirst().message());
    }

    @Test
    void mixedBatchSplitsPerViewAndKeepsEachViewsOrder() {
        WireMessage.ChunkDiff diff = new WireMessage.ChunkDiff(List.of(
            diffBatch(PORTAL_A, 1L),
            diffBatch(PORTAL_B, 1L),
            diffBatch(PORTAL_A, 2L),
            diffBatch(PORTAL_B, 2L),
            diffBatch(PORTAL_A, 3L)));

        List<TerrainTraffic.Part> parts = TerrainTraffic.partition(diff);

        assertEquals(2, parts.size());
        assertEquals(PORTAL_A, parts.get(0).viewKey());
        assertEquals(List.of(1L, 2L, 3L), sequences((WireMessage.ChunkDiff) parts.get(0).message()));
        assertEquals(PORTAL_B, parts.get(1).viewKey());
        assertEquals(List.of(1L, 2L), sequences((WireMessage.ChunkDiff) parts.get(1).message()));
    }

    @Test
    void hashProbeSplitsPerView() {
        WireMessage.ChunkHashProbeMessage probe = new WireMessage.ChunkHashProbeMessage(new ChunkHashProbe(List.of(
            new ChunkHashProbe.ChunkHashEntry(TerrainTestFrames.stream(PORTAL_A, 1L), 4L, 9L),
            new ChunkHashProbe.ChunkHashEntry(TerrainTestFrames.stream(PORTAL_B, 1L), 4L, 9L))));

        List<TerrainTraffic.Part> parts = TerrainTraffic.partition(probe);

        assertEquals(2, parts.size());
        assertTrue(parts.stream().allMatch(part -> ((WireMessage.ChunkHashProbeMessage) part.message()).probe().entries().size() == 1));
    }

    @Test
    void viewScopedMessagesUseTheirPortal() {
        assertEquals(PORTAL_B, TerrainTraffic.partition(new WireMessage.ViewBulkComplete(PORTAL_B)).getFirst().viewKey());
        assertEquals(PORTAL_A, TerrainTraffic.partition(
            new WireMessage.ViewEntities(PORTAL_A, List.of(), List.of())).getFirst().viewKey());
    }

    private static ChunkDiffBatch diffBatch(UUID portal, long sequence) {
        return new ChunkDiffBatch(TerrainTestFrames.stream(portal, 1L), sequence, List.of(), List.of(), List.of());
    }

    private static List<Long> sequences(WireMessage.ChunkDiff diff) {
        return diff.batches().stream().map(ChunkDiffBatch::sequence).toList();
    }

    private static WireMessage sample(WireMessageType type) {
        return new WireMessage.Routed("alpha", "beta", 1, type, new byte[0], new byte[0]);
    }
}
