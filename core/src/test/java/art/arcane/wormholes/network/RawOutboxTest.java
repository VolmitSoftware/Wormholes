package art.arcane.wormholes.network;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RawOutboxTest {
    @Test
    void controlFramesOvertakeDataWithoutReversingEitherQueue() throws InterruptedException {
        RawOutbox outbox = new RawOutbox(8, 2);
        OutboundFrame firstData = new OutboundFrame(new WireMessage.ViewEntityAnimation(
            UUID.randomUUID(), UUID.randomUUID(), false, 0, 0.0F));
        OutboundFrame firstControl = new OutboundFrame(new WireMessage.HandoffAck(UUID.randomUUID()));
        OutboundFrame secondData = new OutboundFrame(new WireMessage.ViewBulkComplete(UUID.randomUUID()));
        OutboundFrame secondControl = new OutboundFrame(new WireMessage.HandoffAck(UUID.randomUUID()));

        assertTrue(outbox.offer(firstData));
        assertTrue(outbox.offer(firstControl));
        assertTrue(outbox.offer(secondData));
        assertTrue(outbox.offer(secondControl));
        assertEquals(4, outbox.size());

        assertSame(firstControl, outbox.poll(1L, TimeUnit.SECONDS, () -> true));
        assertEquals(3, outbox.size());
        assertSame(secondControl, outbox.poll(1L, TimeUnit.SECONDS, () -> true));
        assertSame(firstData, outbox.poll(1L, TimeUnit.SECONDS, () -> true));
        assertSame(secondData, outbox.poll(1L, TimeUnit.SECONDS, () -> true));
        assertEquals(0, outbox.size());
    }

    @Test
    void controlReserveRemainsAvailableWhenDataCapacityIsFull() throws InterruptedException {
        RawOutbox outbox = new RawOutbox(2, 1);
        OutboundFrame firstData = new OutboundFrame(new WireMessage.ViewBulkComplete(UUID.randomUUID()));
        OutboundFrame secondData = new OutboundFrame(new WireMessage.ViewBulkComplete(UUID.randomUUID()));
        OutboundFrame control = new OutboundFrame(new WireMessage.HandoffAck(UUID.randomUUID()));

        assertTrue(outbox.offer(firstData));
        assertTrue(outbox.offer(secondData));
        assertFalse(outbox.offer(new OutboundFrame(new WireMessage.ViewBulkComplete(UUID.randomUUID()))));
        assertTrue(outbox.offer(control));
        assertFalse(outbox.offer(new OutboundFrame(new WireMessage.HandoffAck(UUID.randomUUID()))));
        assertSame(control, outbox.poll(1L, TimeUnit.SECONDS, () -> true));
    }

    @Test
    void stalledDataWaitsWhileControlStillFlows() throws InterruptedException {
        RawOutbox outbox = new RawOutbox(8, 2);
        AtomicBoolean credit = new AtomicBoolean(false);
        OutboundFrame data = new OutboundFrame(new WireMessage.ViewBulkComplete(UUID.randomUUID()));
        OutboundFrame control = new OutboundFrame(new WireMessage.HandoffAck(UUID.randomUUID()));

        assertTrue(outbox.offer(data));
        assertFalse(outbox.hasSendable(credit::get));
        assertNull(outbox.poll(20L, TimeUnit.MILLISECONDS, credit::get));
        assertTrue(outbox.offer(control));
        assertSame(control, outbox.poll(1L, TimeUnit.SECONDS, credit::get));

        Thread waker = Thread.ofVirtual().start(() -> {
            credit.set(true);
            outbox.wake();
        });
        assertSame(data, outbox.poll(5L, TimeUnit.SECONDS, credit::get));
        waker.join();
    }
}
