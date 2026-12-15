package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.network.client.TravelMessage;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class RoutedPacketDecoderTest {
    @Test
    public void handlesReleaseIndependentlyAndInSequenceOrder() {
        RoutedPacketDecoder decoder = new RoutedPacketDecoder();
        byte[] large = payload(TravelMessage.TRAVEL_FRAGMENT_BYTES + 10, 1);
        byte[] small = payload(12, 2);
        TravelMessage.RoutedPacket first = fragment(1, 3, 0, large);
        TravelMessage.RoutedPacket second = fragment(1, 3, 1, large);
        assertTrue(decoder.accept(first).isEmpty());
        assertTrue(decoder.accept(fragment(1, 4, 0, small)).isEmpty());
        List<byte[]> other = decoder.accept(fragment(2, 1, 0, small));
        assertEquals(1, other.size());
        List<byte[]> released = decoder.accept(second);
        assertEquals(2, released.size());
        assertArrayEquals(large, released.get(0));
        assertArrayEquals(small, released.get(1));
        assertEquals(4, decoder.lastSequence(1));
        assertEquals(1, decoder.lastSequence(2));
        assertTrue(decoder.accept(fragment(1, 4, 0, small)).isEmpty());
        assertEquals(0L, decoder.pendingBytes());
    }

    @Test
    public void conflictingFragmentLayoutsAndOversizedBacklogsAreRejected() {
        RoutedPacketDecoder decoder = new RoutedPacketDecoder();
        byte[] large = payload(TravelMessage.TRAVEL_FRAGMENT_BYTES + 10, 1);
        decoder.accept(fragment(1, 3, 0, large));
        byte[] other = payload(TravelMessage.TRAVEL_FRAGMENT_BYTES * 2 + 10, 2);
        assertThrows(IllegalArgumentException.class, () -> decoder.accept(fragment(1, 3, 0, other)));
        decoder.forget(1);
        assertEquals(0L, decoder.pendingBytes());
        byte[] huge = payload(TravelMessage.MAX_ROUTED_PACKET_BYTES, 3);
        int sequence = 0;
        while (decoder.pendingBytes() + huge.length <= RoutedPacketDecoder.MAX_PENDING_BYTES) {
            decoder.accept(fragment(5, sequence++, 0, huge));
        }
        int next = sequence;
        assertThrows(IllegalArgumentException.class, () -> decoder.accept(fragment(5, next, 0, huge)));
    }

    @Test
    public void singletonRespectsGlobalPressureAndCanBeRetriedAfterForgettingTheOtherLevel() {
        RoutedPacketDecoder decoder = new RoutedPacketDecoder();
        byte[] large = payload(TravelMessage.MAX_ROUTED_PACKET_BYTES, 9);
        int count = (int) (RoutedPacketDecoder.MAX_PENDING_BYTES / large.length);
        for (int i = 0; i < count; i++) {
            assertTrue(decoder.accept(fragment(5, i, 0, large)).isEmpty());
        }
        byte[] expected = payload(TravelMessage.TRAVEL_FRAGMENT_BYTES, 8);
        var small = fragment(1, 0, 0, expected);
        assertThrows(IllegalArgumentException.class, () -> decoder.accept(small));
        assertEquals(-1, decoder.lastSequence(1));
        decoder.forget(5);
        byte[] released = decoder.accept(small).get(0);
        assertArrayEquals(expected, released);
        released[0] = 99;
        assertArrayEquals(expected, small.payload());
        assertTrue(decoder.accept(small).isEmpty());
        decoder.forget(1);
        assertArrayEquals(expected, decoder.accept(small).get(0));
        assertEquals(0L, decoder.pendingBytes());
    }

    @Test
    public void reversedMaximumPacketIgnoresConflictingDuplicatesAndHoldsBackFollowingPackets() {
        RoutedPacketDecoder decoder = new RoutedPacketDecoder();
        byte[] expected = payload(TravelMessage.MAX_ROUTED_PACKET_BYTES, 9);
        var parts = TravelMessage.RoutedPacket.fragments(7, 0, expected);
        byte[] next = payload(8, 19);
        for (int i = parts.size() - 1; i >= 1; i--) {
            var part = parts.get(i);
            assertTrue(decoder.accept(part).isEmpty());
            byte[] duplicate = part.payload();
            duplicate[0]++;
            assertTrue(decoder.accept(new TravelMessage.RoutedPacket(7, 0, i, parts.size(), expected.length, duplicate)).isEmpty());
        }
        assertTrue(decoder.accept(fragment(7, 1, 0, next)).isEmpty());
        assertEquals(expected.length + next.length, decoder.pendingBytes());
        assertThrows(IllegalArgumentException.class, () -> decoder.accept(fragment(7, 0, 0, next)));
        List<byte[]> packets = decoder.accept(parts.get(0));
        assertEquals(2, packets.size());
        assertArrayEquals(expected, packets.get(0));
        assertArrayEquals(next, packets.get(1));
        assertEquals(1, decoder.lastSequence(7));
        assertEquals(0L, decoder.pendingBytes());
    }

    private static TravelMessage.RoutedPacket fragment(int handle, int sequence, int index, byte[] payload) {
        int count = (payload.length + TravelMessage.TRAVEL_FRAGMENT_BYTES - 1) / TravelMessage.TRAVEL_FRAGMENT_BYTES;
        int offset = index * TravelMessage.TRAVEL_FRAGMENT_BYTES;
        byte[] piece = new byte[Math.min(TravelMessage.TRAVEL_FRAGMENT_BYTES, payload.length - offset)];
        System.arraycopy(payload, offset, piece, 0, piece.length);
        return new TravelMessage.RoutedPacket(handle, sequence, index, count, payload.length, piece);
    }

    private static byte[] payload(int length, int seed) {
        byte[] bytes = new byte[length];
        for (int index = 0; index < length; index++) {
            bytes[index] = (byte) (index * 31 + seed);
        }
        return bytes;
    }
}
