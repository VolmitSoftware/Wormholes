package art.arcane.wormholes.modded.client;

import art.arcane.optics.stream.ViewStreamCodec;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.wormholes.modded.seamless.RoutedPackets;
import art.arcane.wormholes.network.client.ArrivalExtension;
import art.arcane.wormholes.network.client.ArrivalMessage;
import art.arcane.wormholes.network.client.TravelExtension;
import art.arcane.wormholes.network.client.TravelMessage;
import com.sun.management.ThreadMXBean;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** CPU-only packet framing and reassembly. No server, graphics API or audio devices. */
public final class ArrivalPacketBench {
    private static final ThreadMXBean THREAD = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final UUID TOKEN = new UUID(128L, 47L);
    private static final ViewStreamCodec CODEC = new ViewStreamCodec(List.of(TravelExtension.INSTANCE, ArrivalExtension.INSTANCE));
    private static volatile long checksum;

    public static void main(String[] args) throws Exception {
        for (int length : new int[]{64, 17408, 49152, 65537}) measure(length, false);
        for (int length : new int[]{17408, 24576}) measure(length, true);
    }

    private static void measure(int length, boolean plugin) throws Exception {
        byte[] payload = new byte[length];
        for (int i = 0; i < length; i++) payload[i] = (byte) (31 * i + 11);
        var shared = plugin ? ArrivalMessage.Chunk.Fragment.split(payload)[0] : null;
        int repeats = Math.max(256, Math.min(131072, (16 << 20) / length));
        long[] times = new long[17];
        long[] sizes = new long[times.length];
        for (int sample = -16; sample < times.length; sample++) {
            var decoder = new RoutedPacketDecoder();
            long total = 0;
            long allocated = THREAD.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            for (int i = 0; i < repeats; i++) {
                if (plugin) {
                    var chunk = new ArrivalMessage.Chunk(TOKEN, 1, 32, 0, shared);
                    byte[] frame = CODEC.encodeS2C(ArrivalExtension.INSTANCE.wrap(chunk), i, 0);
                    total += frame[frame.length - 1] + frame.length;
                } else {
                    for (var fragment : RoutedPackets.fragments(1, i, payload)) {
                        byte[] frame = CODEC.encodeS2C(TravelExtension.INSTANCE.wrap(fragment), i, 0);
                        var decoded = (ViewStreamMessage.Extension) CODEC.decodeS2C(frame, CODEC.capabilities()).message();
                        for (byte[] result : decoder.accept((TravelMessage.RoutedPacket) decoded.payload())) {
                            if (!Arrays.equals(payload, result)) throw new AssertionError("Incorrect reassembly");
                            total += result[result.length - 1] + result.length;
                        }
                    }
                }
            }
            long elapsed = System.nanoTime() - start;
            long bytes = THREAD.getCurrentThreadAllocatedBytes() - allocated;
            checksum = total;
            if (!plugin && (decoder.pendingBytes() != 0 || decoder.lastSequence(1) != repeats - 1)) {
                throw new AssertionError("Packet sequence not drained");
            }
            if (sample >= 0) {
                times[sample] = elapsed / repeats;
                sizes[sample] = bytes / repeats;
            }
        }
        Arrays.sort(times);
        Arrays.sort(sizes);
        System.out.printf("%s payload=%d allocated=%d ns=%d checksum=%d%n",
            plugin ? "arrivalEncode" : "routeRoundTrip", length, sizes[sizes.length / 2], times[times.length / 2], checksum);
    }
}
