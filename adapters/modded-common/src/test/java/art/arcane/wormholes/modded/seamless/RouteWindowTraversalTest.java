package art.arcane.wormholes.modded.seamless;

import art.arcane.wormholes.modded.MinecraftTestBase;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.world.level.ChunkPos;
import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.*;

public class RouteWindowTraversalTest extends MinecraftTestBase {
    @Test
    public void everyRadiusVisitsTheVanillaShapeOnceInStableRings() {
        for (int radius = 1; radius <= RouteWindow.MAX_RADIUS; radius++) {
            RouteWindow window = new RouteWindow(-1943, 119, radius);
            var expected = new LongArrayList();
            for (int ring = 0; ring <= radius + 1; ring++) {
                for (int x = -ring; x <= ring; x++) {
                    for (int z = -ring; z <= ring; z++) {
                        if (Math.max(Math.abs(x), Math.abs(z)) == ring && window.contains(-1943 + x, 119 + z)) {
                            expected.add(ChunkPos.pack(-1943 + x, 119 + z));
                        }
                    }
                }
            }
            assertEquals(expected, window.keys());
            assertSame(window.keys(), window.keys());
            assertThrows(UnsupportedOperationException.class, () -> window.keys().removeLong(0));
            for (int offset : new int[] {0, 1, -1, 3, -5}) {
                for (int change : new int[] {-1, 0, 1, 4}) {
                    var view = ChunkTrackingView.of(new ChunkPos(-1943 + offset, 119), Math.max(1, radius + change));
                    boolean within = expected.longStream().allMatch(k -> view.contains(ChunkPos.getX(k), ChunkPos.getZ(k)));
                    assertEquals(within, window.within(view));
                }
            }
        }
    }

    @Test
    public void incrementalDeliveryMatchesAFullScanAfterMovementEditsAndUnreadyLight() {
        Random random = new Random(14122026);
        RouteStream stream = new RouteStream(new RouteWindow(-3, 9, 5));
        for (int tick = 0; tick < 3000; tick++) {
            if (tick % 102 == 0) {
                int x = random.nextInt(9) - 4;
                int z = random.nextInt(9) - 4;
                stream.window(new RouteWindow(x, z, random.nextInt(5) + 1), new RouteWindow(x, z, 5), tick);
            }
            if (tick % 277 == 0) stream.clear();
            stream.forgets(tick);
            var keys = stream.retained().keys();
            long selected = keys.getLong(random.nextInt(keys.size()));
            switch (random.nextInt(7)) {
                case 0 -> stream.failed(selected);
                case 1 -> stream.adopt(selected, tick);
                case 2 -> stream.markDelivered(selected);
                default -> stream.changed(selected);
            }
            int budget = 1 + random.nextInt(16);
            int phase = tick % 7;
            var expected = new LongArrayList();
            for (int i = 0; i < keys.size() && expected.size() < budget; i++) {
                long key = keys.getLong(i);
                if (stream.needs(key) && (key + phase) % 7 != 0) expected.add(key);
            }
            var actual = stream.plan(budget, k -> (k + phase) % 7 != 0);
            assertEquals("tick " + tick, expected, actual);
            // Leave a suffix unsent, as when the byte budget runs out before the chunk budget.
            for (int i = 0; i < actual.size() - (tick & 1); i++) stream.markDelivered(actual.getLong(i));
        }
    }

    @Test
    public void anEmptyQueueReopensForAnEditAndFailedFirstDelivery() {
        RouteWindow window = new RouteWindow(-1, -1, 3);
        RouteStream stream = new RouteStream(window);
        long first = window.keys().getLong(0);
        stream.failed(first);
        for (int i = 1; i < window.keys().size(); i++) stream.markDelivered(window.keys().getLong(i));
        assertTrue(stream.plan(8, k -> true).isEmpty());
        assertFalse(stream.changed(first));
        assertEquals(first, stream.plan(8, k -> true).getLong(0));
        stream.markDelivered(first);
        assertTrue(stream.plan(8, k -> true).isEmpty());
        assertTrue(stream.changed(first));
        assertEquals(first, stream.plan(8, k -> true).getLong(0));
    }
}
