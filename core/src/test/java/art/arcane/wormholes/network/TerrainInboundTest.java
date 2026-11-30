package art.arcane.wormholes.network;

import art.arcane.wormholes.network.replication.ChunkBulk;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(60)
class TerrainInboundTest {
    @Test
    void everyViewSeesItsFramesInArrivalOrderDespiteParallelDecode() throws InterruptedException {
        Recorder recorder = new Recorder();
        AtomicLong credited = new AtomicLong();
        TerrainInbound inbound = new TerrainInbound("peer", new InboundLanes(), null, null, recorder, credited::addAndGet);
        inbound.start("test");
        List<UUID> views = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            views.add(UUID.randomUUID());
        }
        int perView = 200;
        long wireBytes = 0L;
        for (int sequence = 1; sequence <= perView; sequence++) {
            for (UUID view : views) {
                WireCodec.RawFrame frame = TerrainTestFrames.raw(TerrainTestFrames.bulk(view, sequence, 64 + (sequence % 7) * 900));
                wireBytes += frame.wireBytes();
                assertTrue(inbound.submit(frame));
            }
        }
        long expectedBytes = wireBytes;

        TerrainTestFrames.await("all frames delivered", () -> recorder.count.get() == views.size() * perView, 20_000L);
        for (UUID view : views) {
            List<Long> sequences = recorder.sequences.get(view);
            assertEquals(perView, sequences.size());
            for (int i = 0; i < perView; i++) {
                assertEquals(i + 1L, sequences.get(i), "view " + view + " reordered");
            }
        }
        TerrainTestFrames.await("every consumed byte credited back", () -> credited.get() == expectedBytes, 5_000L);
        assertEquals(0L, inbound.outstandingBytes());
        inbound.close();
    }

    @Test
    void mixedViewFrameIsSplitWithoutLosingEitherView() throws InterruptedException {
        Recorder recorder = new Recorder();
        TerrainInbound inbound = new TerrainInbound("peer", new InboundLanes(), null, null, recorder, ignored -> {
        });
        inbound.start("test");
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        WireMessage.ChunkBulkBatch mixed = new WireMessage.ChunkBulkBatch(List.of(
            new ChunkBulk(TerrainTestFrames.stream(first, 1L), 1L, new byte[8]),
            new ChunkBulk(TerrainTestFrames.stream(second, 1L), 1L, new byte[8]),
            new ChunkBulk(TerrainTestFrames.stream(first, 1L), 2L, new byte[8])));
        assertTrue(inbound.submit(TerrainTestFrames.raw(mixed)));
        assertTrue(inbound.submit(TerrainTestFrames.raw(new WireMessage.ViewBulkComplete(first))));

        TerrainTestFrames.await("split delivered", () -> recorder.count.get() == 3, 10_000L);
        assertEquals(List.of(1L, 2L, -1L), recorder.sequences.get(first));
        assertEquals(List.of(1L), recorder.sequences.get(second));
        TerrainTestFrames.await("budget released", () -> inbound.outstandingFrames() == 0, 5_000L);
        inbound.close();
    }

    @Test
    void fullBudgetBlocksTheReaderWithoutDroppingAnything() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        Recorder recorder = new Recorder(gate);
        TerrainInbound inbound = new TerrainInbound("peer", new InboundLanes(), null, null, recorder, ignored -> {
        });
        inbound.start("test");
        UUID view = UUID.randomUUID();
        int frameBytes = 1024 * 1024;
        int frames = (TerrainInbound.MAX_OUTSTANDING_BYTES / frameBytes) + 6;
        AtomicInteger submitted = new AtomicInteger();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread reader = Thread.ofVirtual().start(() -> {
            try {
                for (int sequence = 1; sequence <= frames; sequence++) {
                    if (!inbound.submit(TerrainTestFrames.raw(TerrainTestFrames.bulk(view, sequence, frameBytes)))) {
                        throw new AssertionError("submit refused while open");
                    }
                    submitted.incrementAndGet();
                }
            } catch (Throwable t) {
                failure.set(t);
            }
        });

        TerrainTestFrames.await("reader blocked on the budget", () -> reader.getState() == Thread.State.WAITING
            || reader.getState() == Thread.State.TIMED_WAITING, 10_000L);
        TerrainTestFrames.await("budget filled", () -> inbound.outstandingBytes() + frameBytes + 5L > TerrainInbound.MAX_OUTSTANDING_BYTES, 10_000L);
        assertTrue(submitted.get() < frames, "the reader must stop while the handler is stalled");
        assertTrue(inbound.outstandingBytes() <= TerrainInbound.MAX_OUTSTANDING_BYTES);

        gate.countDown();
        reader.join(20_000L);
        assertFalse(reader.isAlive());
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
        TerrainTestFrames.await("all delivered", () -> recorder.count.get() == frames, 20_000L);
        List<Long> sequences = recorder.sequences.get(view);
        for (int i = 0; i < frames; i++) {
            assertEquals(i + 1L, sequences.get(i));
        }
        inbound.close();
    }

    @Test
    void closeDiscardsQueuedTerrainAndWaitsForTheRunningHandler() throws InterruptedException {
        CountDownLatch gate = new CountDownLatch(1);
        Recorder recorder = new Recorder(gate);
        TerrainInbound inbound = new TerrainInbound("peer", new InboundLanes(), null, null, recorder, ignored -> {
        });
        inbound.start("test");
        UUID view = UUID.randomUUID();
        for (int sequence = 1; sequence <= 20; sequence++) {
            assertTrue(inbound.submit(TerrainTestFrames.raw(TerrainTestFrames.bulk(view, sequence, 32))));
        }
        TerrainTestFrames.await("first handler running", () -> recorder.entered.get() == 1, 10_000L);

        inbound.close();
        assertFalse(inbound.awaitQuiescent(50L), "close must not report quiet while a handler is still running");
        gate.countDown();
        assertTrue(inbound.awaitQuiescent(10_000L));
        TerrainTestFrames.await("router stopped", () -> !inbound.routerThread().isAlive(), 10_000L);
        assertEquals(1, recorder.count.get(), "frames queued behind the running handler must be discarded");
        assertFalse(inbound.submit(TerrainTestFrames.raw(TerrainTestFrames.bulk(view, 99L, 32))));
    }

    @Test
    void undecodableFrameFailsTheLink() throws InterruptedException {
        Recorder recorder = new Recorder();
        AtomicReference<String> failed = new AtomicReference<>();
        TerrainInbound inbound = new TerrainInbound("peer", new InboundLanes(), null, null, new TerrainInbound.Sink() {
            @Override
            public void deliver(WireMessage message) {
                recorder.deliver(message);
            }

            @Override
            public void fail(String reason) {
                failed.set(reason);
            }
        }, ignored -> {
        });
        inbound.start("test");
        assertTrue(inbound.submit(new WireCodec.RawFrame(WireMessageType.CHUNK_BULK, new byte[] {0, 1})));

        TerrainTestFrames.await("failure reported", () -> failed.get() != null, 10_000L);
        assertNotNull(failed.get());
        assertEquals(0, recorder.count.get());
        inbound.close();
    }

    private static final class Recorder implements TerrainInbound.Sink {
        private final CountDownLatch gate;
        private final Map<UUID, List<Long>> sequences = new ConcurrentHashMap<>();
        private final AtomicInteger count = new AtomicInteger();
        private final AtomicInteger entered = new AtomicInteger();
        private final AtomicBoolean failed = new AtomicBoolean();

        private Recorder() {
            this(new CountDownLatch(0));
        }

        private Recorder(CountDownLatch gate) {
            this.gate = gate;
        }

        @Override
        public void deliver(WireMessage message) {
            entered.incrementAndGet();
            try {
                gate.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            switch (message) {
                case WireMessage.ChunkBulkBatch bulk -> {
                    for (ChunkBulk chunk : bulk.chunks()) {
                        sequences.computeIfAbsent(chunk.stream().portalId(), ignored -> Collections.synchronizedList(new ArrayList<>()))
                            .add(chunk.sequence());
                    }
                }
                case WireMessage.ViewBulkComplete complete -> sequences.computeIfAbsent(complete.portalId(),
                    ignored -> Collections.synchronizedList(new ArrayList<>())).add(-1L);
                default -> {
                }
            }
            count.incrementAndGet();
        }

        @Override
        public void fail(String reason) {
            failed.set(true);
        }
    }
}
