package art.arcane.wormholes.network;

import art.arcane.wormholes.network.replication.ChunkBulk;
import art.arcane.wormholes.network.replication.ReplicationStreamKey;
import art.arcane.wormholes.portal.ProjectionRenderMode;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

final class TerrainTestFrames {
    static final UUID WORLD = new UUID(7L, 7L);

    private TerrainTestFrames() {
    }

    static ReplicationStreamKey stream(UUID portal, long chunkKey) {
        return new ReplicationStreamKey(portal, WORLD, chunkKey, ProjectionRenderMode.PANOPTIC);
    }

    static WireMessage.ChunkBulkBatch bulk(UUID portal, long sequence, int payloadBytes) {
        byte[] payload = new byte[payloadBytes];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) (i * 31 + sequence);
        }
        return new WireMessage.ChunkBulkBatch(List.of(new ChunkBulk(stream(portal, 1L), sequence, payload)));
    }

    static WireCodec.RawFrame raw(WireMessage message) {
        try {
            byte[] encoded = WireCodec.encodeFrame(message);
            return WireCodec.readRawFrame(new DataInputStream(new ByteArrayInputStream(encoded)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void await(String what, BooleanSupplier condition, long timeoutMillis) {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("Timed out waiting for " + what);
            }
            try {
                Thread.sleep(10L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted waiting for " + what, e);
            }
        }
    }
}
