package art.arcane.wormholes.network;

import art.arcane.wormholes.network.replication.ChunkBulk;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(60)
class PeerTerrainFlowTest {
    private final List<PeerConnection> connections = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (PeerConnection connection : connections) {
            connection.close("test complete");
        }
        for (PeerConnection connection : connections) {
            connection.awaitWorkersStopped(5_000L);
        }
    }

    @Test
    void controlFramesOvertakeStalledTerrainInBothDirections() throws Exception {
        Side alpha = new Side(new CountDownLatch(0));
        Side beta = new Side(new CountDownLatch(1));
        link(alpha, beta, WireCapability.localSet(), WireCapability.localSet());
        assertTrue(alpha.connection.isTerrainCreditFlow());
        assertTrue(beta.connection.isTerrainCreditFlow());
        TerrainTestFrames.await("initial credit granted", () -> alpha.connection.getTerrainCredit() == TerrainInbound.WINDOW_BYTES, 10_000L);

        UUID view = UUID.randomUUID();
        int frameBytes = 1024 * 1024;
        int frames = 40;
        for (int sequence = 1; sequence <= frames; sequence++) {
            assertTrue(alpha.connection.send(TerrainTestFrames.bulk(view, sequence, frameBytes)));
        }
        TerrainTestFrames.await("sender out of terrain credit", () -> alpha.connection.getTerrainCredit() <= 0L, 10_000L);
        assertTrue(alpha.connection.getDataQueueSize() > 0, "unsent terrain must wait on the sender, not on the wire");
        assertTrue(beta.connection.getInboundTerrainBytes() <= TerrainInbound.MAX_OUTSTANDING_BYTES);

        UUID transfer = UUID.randomUUID();
        assertTrue(alpha.connection.send(new WireMessage.HandoffAck(transfer)));
        WireMessage control = beta.control.poll(10L, TimeUnit.SECONDS);
        assertNotNull(control, "a handoff ack must arrive while terrain is stalled");
        assertEquals(new WireMessage.HandoffAck(transfer), control);
        assertEquals(0, beta.terrainDone.get(), "terrain is still stalled, so the ack overtook it");

        UUID reply = UUID.randomUUID();
        assertTrue(beta.connection.send(new WireMessage.HandoffAck(reply)));
        assertEquals(new WireMessage.HandoffAck(reply), alpha.control.poll(10L, TimeUnit.SECONDS));

        beta.gate.countDown();
        TerrainTestFrames.await("all terrain delivered", () -> beta.terrainDone.get() == frames, 30_000L);
        for (int i = 0; i < frames; i++) {
            assertEquals(i + 1L, beta.sequences.get(i), "terrain reordered");
        }
        TerrainTestFrames.await("sender credit restored", () -> alpha.connection.getTerrainCredit() == TerrainInbound.WINDOW_BYTES, 10_000L);
        assertEquals(PeerConnection.State.READY, alpha.connection.getState());
        assertEquals(PeerConnection.State.READY, beta.connection.getState());
    }

    @Test
    void peerWithoutTheCapabilityFallsBackToUncreditedTerrain() throws Exception {
        Side alpha = new Side(new CountDownLatch(0));
        Side beta = new Side(new CountDownLatch(0));
        long legacy = WireCapability.localSet() & ~WireCapability.TERRAIN_CREDIT.mask();
        link(alpha, beta, WireCapability.localSet(), legacy);
        assertFalse(alpha.connection.isTerrainCreditFlow());
        assertFalse(beta.connection.isTerrainCreditFlow());

        UUID view = UUID.randomUUID();
        int frames = 30;
        for (int sequence = 1; sequence <= frames; sequence++) {
            assertTrue(alpha.connection.send(TerrainTestFrames.bulk(view, sequence, 512 * 1024)));
        }
        assertTrue(alpha.connection.send(new WireMessage.HandoffAck(view)));

        assertEquals(new WireMessage.HandoffAck(view), beta.control.poll(10L, TimeUnit.SECONDS));
        TerrainTestFrames.await("all terrain delivered", () -> beta.terrainDone.get() == frames, 30_000L);
        for (int i = 0; i < frames; i++) {
            assertEquals(i + 1L, beta.sequences.get(i));
        }
        assertEquals(0L, alpha.connection.getTerrainCredit(), "a legacy peer must never grant terrain credit");
        assertEquals(0L, beta.connection.getTerrainCredit(), "a legacy peer must never be granted terrain credit");
    }

    @Test
    void peerDownWaitsForTheRunningHandlerAndDropsQueuedTerrain() throws Exception {
        Side alpha = new Side(new CountDownLatch(0));
        Side beta = new Side(new CountDownLatch(1));
        link(alpha, beta, WireCapability.localSet(), WireCapability.localSet());

        UUID view = UUID.randomUUID();
        for (int sequence = 1; sequence <= 10; sequence++) {
            assertTrue(alpha.connection.send(TerrainTestFrames.bulk(view, sequence, 1024)));
        }
        TerrainTestFrames.await("handler running", () -> beta.terrainEntered.get() == 1, 10_000L);
        TerrainTestFrames.await("rest of the terrain admitted", () -> beta.connection.getInboundTerrainBytes() > 5 * 1024L, 10_000L);

        Thread closer = Thread.ofVirtual().start(() -> beta.connection.close("peer down"));
        TerrainTestFrames.await("close in progress", () -> beta.connection.getState() == PeerConnection.State.CLOSED, 10_000L);
        assertFalse(beta.closed.await(100L, TimeUnit.MILLISECONDS), "peer-down must wait for the running terrain handler");

        beta.gate.countDown();
        assertTrue(beta.closed.await(10L, TimeUnit.SECONDS));
        closer.join(10_000L);
        assertTrue(beta.connection.awaitWorkersStopped(10_000L));
        assertEquals(1, beta.terrainDone.get(), "terrain queued behind the running handler must be discarded");
        TerrainTestFrames.await("sender saw the link drop", () -> alpha.connection.getState() == PeerConnection.State.CLOSED, 10_000L);
    }

    private void link(Side dialer, Side acceptor, long dialerCapabilities, long acceptorCapabilities) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            AtomicReference<Socket> accepted = new AtomicReference<>();
            Thread acceptThread = Thread.ofVirtual().start(() -> {
                try {
                    accepted.set(server.accept());
                } catch (IOException ignored) {
                }
            });
            PeerTransport.PeerChannel dialed = TcpPeerTransport.dialDirect("127.0.0.1", server.getLocalPort(), 5_000);
            acceptThread.join(5_000L);
            assertNotNull(accepted.get());
            acceptor.connection = new PeerConnection(TcpPeerTransport.adopt(accepted.get()), false,
                identity("beta", acceptorCapabilities), null, null, acceptor, null, new InboundLanes());
            dialer.connection = new PeerConnection(dialed, true, identity("alpha", dialerCapabilities), "beta", null,
                dialer, null, new InboundLanes());
        }
        connections.add(acceptor.connection);
        connections.add(dialer.connection);
        acceptor.connection.start();
        dialer.connection.start();
        assertTrue(dialer.ready.await(10L, TimeUnit.SECONDS));
        assertTrue(acceptor.ready.await(10L, TimeUnit.SECONDS));
    }

    private static LocalIdentity identity(String name, long capabilities) throws GeneralSecurityException {
        KeyPair keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        return new LocalIdentity(name, "26.2", "test", "127.0.0.1", 0, new GameEndpoint("127.0.0.1", 25565), null,
            keys.getPublic().getEncoded(), keys.getPrivate(), capabilities);
    }

    private static final class Side implements PeerConnection.Listener {
        private final CountDownLatch gate;
        private final CountDownLatch ready = new CountDownLatch(1);
        private final CountDownLatch closed = new CountDownLatch(1);
        private final LinkedBlockingQueue<WireMessage> control = new LinkedBlockingQueue<>();
        private final List<Long> sequences = Collections.synchronizedList(new ArrayList<>());
        private final AtomicInteger terrainEntered = new AtomicInteger();
        private final AtomicInteger terrainDone = new AtomicInteger();
        private volatile PeerConnection connection;

        private Side(CountDownLatch gate) {
            this.gate = gate;
        }

        @Override
        public boolean approvePeer(PeerConnection connection, String peerName, String mcVersion, String pluginVersion, byte[] publicKey) {
            return true;
        }

        @Override
        public void onReady(PeerConnection connection) {
            ready.countDown();
        }

        @Override
        public void onMessage(PeerConnection connection, WireMessage message) {
            if (message instanceof WireMessage.ChunkBulkBatch bulk) {
                terrainEntered.incrementAndGet();
                try {
                    gate.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                for (ChunkBulk chunk : bulk.chunks()) {
                    sequences.add(chunk.sequence());
                }
                terrainDone.incrementAndGet();
                return;
            }
            control.add(message);
        }

        @Override
        public void onClosed(PeerConnection connection, String reason) {
            closed.countDown();
        }
    }
}
