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
    private final Sender sender;
    private int count;
    private long tick = Long.MIN_VALUE;
    private int chunks;
    private int bytes;

    RouteDelivery(Sender sender) {
        this.sender = sender;
    }

    void begin(RemoteViewOptions options, long tick) {
        Arrays.fill(active, 0, count, null);
        count = 0;
        budget(options, tick);
    }

    private void budget(RemoteViewOptions options, long tick) {
        if (this.tick == tick) return;
        this.tick = tick;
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
        active[count++] = route;
    }

    void send(List<RemoteRoute> routes) {
        // The first 3x3 columns allow the arrival section to compile with all its neighbours.
        if (count > 1) {
            for (int i = 0; i < count && available(); i++) {
                send(active[i], true);
            }
        }
        // Alternate who gets first choice of the rest, even with a one-column budget.
        for (int i = 0; i < count && available(); i++) {
            int index = Math.floorMod(tick + i, count);
            send(active[index], false);
        }
        // Retained return views stay current without delaying a visible destination.
        for (int i = 0; i < routes.size() && available(); i++) {
            RemoteRoute route = routes.get(i);
            if (route.resident() && route.lingerUntil() != Long.MAX_VALUE) {
                send(route, false);
            }
        }
    }

    private boolean available() {
        return chunks > 0 && bytes > 0;
    }

    // Between the last view update and acceptance, more columns can finish loading or lighting.
    // Send only missing columns around the final pose, while the handle still names the destination.
    void landing(RemoteRoute route, int x, int z, RemoteViewOptions options, long tick) {
        if (route == null || !route.resident() || !route.opened() || route.closed()) return;
        budget(options, tick);
        if (!available()) return;
        RouteStream stream = route.stream();
        int allowance = stream.remaining(tick, chunks);
        if (allowance <= 0) return;
        RouteWindow window = route.window();
        LongList keys = window.centerX() == x && window.centerZ() == z ? window.keys() : new RouteWindow(x, z, 1).keys();
        for (int i = 0; i < Math.min(9, keys.size()) && allowance > 0 && available(); i++) {
            long key = keys.getLong(i);
            if (!stream.present(key) && stream.needs(key) && sender.ready(route, key)) {
                column(route, key);
                allowance--;
            }
        }
    }

    private void send(RemoteRoute route, boolean landing) {
        RouteStream stream = route.stream();
        int allowance = stream.remaining(tick, chunks);
        if (allowance <= 0) return;
        LongList plan = stream.plan(allowance, key -> sender.ready(route, key), landing);
        for (int i = 0; i < plan.size() && available(); i++) {
            column(route, plan.getLong(i));
            allowance--;
        }
        if (!landing && allowance > 0 && available()) {
            LongList lights = stream.lightPlan(Math.min(chunks, allowance), key -> sender.ready(route, key));
            for (int i = 0; i < lights.size() && available(); i++) {
                long key = lights.getLong(i);
                sent(stream, key, sender.light(route, key, stream.takeLight(key)));
            }
        }
    }

    private void column(RemoteRoute route, long key) {
        RouteStream stream = route.stream();
        if (sent(stream, key, sender.column(route, key))) {
            stream.markDelivered(key);
            stream.live(key, sender.ticking(route, key));
            route.viewersDirty();
        }
    }

    private boolean sent(RouteStream stream, long key, int size) {
        // Even failed serialisation or a partially accepted fragment batch consumes a slot.
        stream.attempted();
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
