package art.arcane.wormholes.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import art.arcane.optics.math.CellKeys;
import java.util.UUID;

import org.junit.jupiter.api.Test;

public final class ProjectionClientChunkTrackerTest {
    @Test
    public void packedUnloadOnlyRemovesTheMatchingChunk() {
        var tracker = new ProjectionClientChunkTracker();
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000072");
        try (var packets = new ProjectionBlockPacketFixture(id)) {
            for (int x : new int[]{1, -1}) {
                int z = x * 2;
                packets.send(tracker, packets.chunk(x, z));
                packets.send(tracker, packets.chunk(z, x));
                packets.send(tracker, packets.unload(x, z));
                assertFalse(tracker.isTracked(id, x, z));
                assertTrue(tracker.isTracked(id, z, x));
            }
        }
    }

    @Test
    public void sentUnloadAndResetTransitionsAreIdempotent() {
        ProjectionClientChunkTracker tracker = new ProjectionClientChunkTracker();
        UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000071");
        long chunkKey = CellKeys.chunkKey(-3, 5);

        assertFalse(tracker.isTracked(playerId, -3, 5));
        assertEquals(Long.MIN_VALUE, tracker.revision(playerId));
        tracker.markSent(playerId, chunkKey);
        long firstRevision = tracker.revision(playerId);
        assertEquals(firstRevision, tracker.chunkRevision(playerId, -3, 5));
        tracker.markSent(playerId, chunkKey);
        long replacementRevision = tracker.revision(playerId);
        assertTrue(replacementRevision > firstRevision);
        assertEquals(replacementRevision, tracker.chunkRevision(playerId, -3, 5));
        assertTrue(tracker.isTracked(playerId, -3, 5));

        tracker.markUnsent(playerId, chunkKey);
        assertTrue(tracker.revision(playerId) > replacementRevision);
        assertEquals(Long.MIN_VALUE, tracker.chunkRevision(playerId, -3, 5));
        tracker.markUnsent(playerId, chunkKey);
        assertFalse(tracker.isTracked(playerId, -3, 5));

        tracker.markSent(playerId, chunkKey);
        tracker.forget(playerId);
        assertFalse(tracker.isTracked(playerId, -3, 5));
        assertEquals(Long.MIN_VALUE, tracker.revision(playerId));
    }
}
