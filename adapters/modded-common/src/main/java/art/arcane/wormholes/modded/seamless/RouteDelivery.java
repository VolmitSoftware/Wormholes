package art.arcane.wormholes.modded.seamless;

import art.arcane.wormholes.network.client.RemoteViewOptions;
import it.unimi.dsi.fastutil.longs.LongList;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.Arrays;
import java.util.List;

/** One player's chunk budget. Open handles keep their identity when the nearest portal changes. */
final class RouteDelivery {
    private final RemoteRoute[] active = new RemoteRoute[RemoteViewOptions.MAX_ROUTES];
    private final int[] remaining = new int[active.length];
    private final Sender sender;
    private int count;
    private int chunks;
    private int bytes;

    RouteDelivery(Sender sender) {
        this.sender = sender;
    }

    void begin(RemoteViewOptions options) {
        Arrays.fill(active, 0, count, null);
        count = 0;
        chunks = options.chunksPerTick();
        bytes = options.bytesPerTick();
    }

    /** Candidates arrive in increasing distance order, excluding locally tracked windows. */
    void include(RemoteRoute route) {
        if (route == null || !route.resident()) {
            return;
        }
        for (int i = 0; i < count; i++) {
            if (active[i] == route) {
                return;
            }
        }
        active[count] = route;
        remaining[count++] = route.stream().chunkBudget(chunks);
    }

    void send(List<RemoteRoute> routes, long tick) {
        // The first 3x3 columns allow the arrival section to compile with all its neighbours.
        if (count > 1) {
            for (int i = 0; i < count && available(); i++) {
                remaining[i] = send(active[i], remaining[i], true);
            }
        }
        // Alternate who gets first choice of the rest, even with a one-column budget.
        for (int i = 0; i < count && available(); i++) {
            int index = Math.floorMod(tick + i, count);
            send(active[index], remaining[index], false);
        }
        // Retained return views stay current without delaying a visible destination.
        for (int i = 0; i < routes.size() && available(); i++) {
            RemoteRoute route = routes.get(i);
            if (route.resident() && route.lingerUntil() != Long.MAX_VALUE) {
                send(route, route.stream().chunkBudget(chunks), false);
            }
        }
    }

    private boolean available() {
        return chunks > 0 && bytes > 0;
    }

    private int send(RemoteRoute route, int allowance, boolean landing) {
        if (allowance <= 0) {
            return 0;
        }
        RouteStream stream = route.stream();
        LongList plan = stream.plan(Math.min(chunks, allowance), key -> sender.ready(route, key), landing);
        for (int i = 0; i < plan.size() && available(); i++) {
            long key = plan.getLong(i);
            if (sent(stream, key, sender.column(route, key))) {
                stream.markDelivered(key);
                stream.live(key, sender.ticking(route, key));
                route.viewersDirty();
            }
            allowance--;
        }
        if (!landing && allowance > 0 && available()) {
            LongList lights = stream.lightPlan(Math.min(chunks, allowance), key -> sender.ready(route, key));
            for (int i = 0; i < lights.size() && available(); i++) {
                long key = lights.getLong(i);
                sent(stream, key, sender.light(route, key, stream.takeLight(key)));
                allowance--;
            }
        }
        return allowance;
    }

    private boolean sent(RouteStream stream, long key, int size) {
        // Even failed serialisation or a partially accepted fragment batch consumes a slot.
        chunks--;
        if (size == RoutedSends.FAILED) {
            stream.failed(key);
            return false;
        }
        bytes -= Math.max(1, size);
        return true;
    }

    interface Sender {
        boolean ready(RemoteRoute route, long key);
        boolean ticking(RemoteRoute route, long key);
        int column(RemoteRoute route, long key);
        int light(RemoteRoute route, long key, RouteStream.LightSections sections);
    }

    record Packets(RoutedSends sends) implements Sender {
        public boolean ready(RemoteRoute route, long key) {
            return RemoteRoutes.sendable(route.level(), route.stream(), key);
        }

        public boolean ticking(RemoteRoute route, long key) {
            return RemoteRoutes.ticking(route.level(), key);
        }

        public int column(RemoteRoute route, long key) {
            ServerLevel level = route.level();
            var chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key));
            return sends.send(route, new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null));
        }

        public int light(RemoteRoute route, long key, RouteStream.LightSections sections) {
            ChunkPos pos = new ChunkPos(ChunkPos.getX(key), ChunkPos.getZ(key));
            return sends.send(route, new ClientboundLightUpdatePacket(pos, route.level().getLightEngine(), sections.sky(), sections.block()));
        }
    }
}
