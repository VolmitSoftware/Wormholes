package art.arcane.wormholes.render;

import art.arcane.optics.claim.BlockClaim;
import art.arcane.optics.claim.ClaimSet;
import art.arcane.optics.math.CellKeys;
import art.arcane.wormholes.portal.ILocalPortal;
import art.arcane.wormholes.render.view.ProjectionWorldView;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import com.sun.management.ThreadMXBean;
import io.netty.buffer.ByteBuf;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Simulates the plugin packet path after the visibility scan. No server, socket or Minecraft client. */
public final class ProjectionCrowdBench {
    private static final ThreadMXBean CPU = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final ServerVersion VERSION = ServerVersion.getLatest();
    private final ProjectionClientChunkTracker tracker = new ProjectionClientChunkTracker();
    private boolean sent = true;
    private long revision = 1;
    private final ProjectionChunkVisibility chunks = new ProjectionChunkVisibility() {
        public boolean isChunkSent(Player player, int x, int z) { return sent; }
        public boolean tracksWriteCompletion() { return true; }
        public long revision(Player player) { return revision; }
        public long chunkRevision(Player player, int x, int z) { return 1L; }
        public void watchBlockUpdates(UUID id, ProjectionBlockUpdateRepair repair) { tracker.watchBlockUpdates(id, repair); }
        public void unwatchBlockUpdates(UUID id, ProjectionBlockUpdateRepair repair) { tracker.unwatchBlockUpdates(id, repair); }
    };
    private final World world = proxy(World.class, new UUID(0, 1), null);
    private final ILocalPortal portal = proxy(ILocalPortal.class, new UUID(0, 2), null);
    private final ProjectionClaimArbiter arbiter = new ProjectionClaimArbiter(ignored -> null,
        new BukkitProjectionOutput(chunks, ignored -> List.of()));
    private final ProjectedEntityPacketRecorder recorder;
    private final Player[] viewers;
    private final User[] users;
    private final int cells;
    private int packets;
    private long bytes;

    private ProjectionCrowdBench(int count, int cells, ProjectedEntityPacketRecorder recorder) {
        this.recorder = recorder;
        this.cells = cells;
        viewers = new Player[count];
        users = new User[count];
        for (int i = 0; i < count; i++) {
            UUID id = new UUID(1, i);
            viewers[i] = proxy(Player.class, id, world);
            users[i] = new User(null, ConnectionState.PLAY, VERSION.toClientVersion(), new UserProfile(id, "Observer" + i));
        }
    }

    private static <T> T proxy(Class<T> type, UUID id, World world) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (obj, method, args) ->
            switch (method.getName()) {
                case "getUniqueId", "getUID", "getId" -> id;
                case "isOnline" -> true;
                case "getWorld" -> world;
                case "equals" -> obj == args[0];
                case "hashCode" -> System.identityHashCode(obj);
                case "toString" -> type.getSimpleName();
                default -> null;
            }));
    }

    private static final class Sent extends PacketSendEvent {
        Sent(PacketWrapper<?> wrapper, User user, Player player) {
            super(0, wrapper.getPacketTypeData().getPacketType(), VERSION, null, user, player, wrapper.getBuffer());
        }
    }

    private void verify(Sent event, Long2ObjectMap<BlockClaim<BlockData, ProjectionWorldView>> expected) {
        ByteBuf buffer = (ByteBuf) event.getByteBuf();
        int start = buffer.readerIndex();
        if (event.getPacketType() == PacketType.Play.Server.BLOCK_CHANGE) {
            var change = new WrapperPlayServerBlockChange(event);
            var pos = change.getBlockPosition();
            check(expected, pos.getX(), pos.getY(), pos.getZ(), change.getBlockId());
        } else {
            for (var block : new WrapperPlayServerMultiBlockChange(event).getBlocks()) {
                check(expected, block.getX(), block.getY(), block.getZ(), block.getBlockId());
            }
        }
        if (buffer.isReadable()) throw new AssertionError("Trailing data");
        buffer.readerIndex(start);
    }

    private static void check(Long2ObjectMap<BlockClaim<BlockData, ProjectionWorldView>> expected,
                              int x, int y, int z, int id) {
        var claim = expected.remove(CellKeys.pack(x, y, z));
        if (claim == null || claim.getGlobalId() != id) {
            throw new AssertionError("Unexpected block at " + x + "," + y + "," + z + " id=" + id);
        }
    }

    private void deliver(int viewer, int expected,
                         Long2ObjectMap<BlockClaim<BlockData, ProjectionWorldView>> remaining) {
        int received = 0;
        for (var wrapper : recorder.sent()) {
            var buffer = (ByteBuf) wrapper.getBuffer();
            try {
                wrapper.write();
                bytes += buffer.readableBytes();
                ++packets;
                received += wrapper instanceof WrapperPlayServerMultiBlockChange multi ? multi.getBlocks().length : 1;
                var event = new Sent(wrapper, users[viewer], viewers[viewer]);
                if (remaining != null) verify(new Sent(wrapper, users[viewer], viewers[viewer]), remaining);
                tracker.onPacketSend(event);
                for (var task : event.getTasksOnWriteCompletion()) task.accept(true, null);
                for (var task : event.getTasksAfterSend()) task.run();
            } finally {
                buffer.release();
            }
        }
        recorder.sent().clear();
        if (remaining != null && !remaining.isEmpty()) throw new AssertionError("Missing updates");
        if (received != expected) throw new AssertionError("viewer " + viewer + " received " + received + " of " + expected);
    }

    private static BlockClaim<BlockData, ProjectionWorldView> claim(int id) {
        var claim = new BlockClaim<BlockData, ProjectionWorldView>(proxy(BlockData.class, new UUID(2, id), null),
            null, BlockClaim.NO_REMOTE_KEY, false);
        claim.setGlobalId(id);
        return claim;
    }

    // Around 74k entries, growing a table while copying another table in
    // bucket order can create severe clustering. Exercise actual frame staging.
    private void opening(int rounds, boolean departure) {
        var claims = new Long2ObjectOpenHashMap<BlockClaim<BlockData, ProjectionWorldView>>(cells);
        var palette = java.util.stream.IntStream.range(10, 74).mapToObj(ProjectionCrowdBench::claim).toList();
        for (int i = 0; i < cells; i++) {
            long key = CellKeys.pack(i % 48 - 16, 119 - i / 2304, i / 48 % 48 - 16);
            claims.put(key, palette.get(i & 63));
        }
        var first = new ClaimSet.ClaimDelta<>(null, claims, LongSets.EMPTY_SET, LongSets.EMPTY_SET);
        long[] nanos = new long[rounds];
        long[] allocated = new long[rounds];
        long[] cpu = new long[rounds];
        for (int pass = -3; pass < rounds; pass++) {
            arbiter.clear();
            packets = 0;
            bytes = 0;
            sent = true;
            revision++;
            long cpuStart = CPU.getCurrentThreadCpuTime();
            long alloc = CPU.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            for (int i = 0; i < viewers.length; i++) {
                arbiter.beginFrame(viewers[i], world, false);
                arbiter.submitDelta(viewers[i], portal, world, first, 2, false, false);
                if (arbiter.flushFrame(viewers[i]).getBlockChanges() != cells) throw new AssertionError();
                deliver(i, cells, pass == -3 ? claims.clone() : null);
            }
            if (departure) {
                sent = false;
                revision++;
                cpuStart = CPU.getCurrentThreadCpuTime();
                alloc = CPU.getCurrentThreadAllocatedBytes();
                start = System.nanoTime();
                for (Player viewer : viewers) {
                    arbiter.beginFrame(viewer, world, false);
                    arbiter.retryPending(viewer, world);
                    arbiter.release(viewer, portal, world, false);
                    var result = arbiter.flushFrame(viewer);
                    if (result.getBlockChanges() != 0 || result.getReverts() != cells) throw new AssertionError();
                }
                if (!arbiter.isIdle() || !recorder.sent().isEmpty()) throw new AssertionError();
            }
            if (pass >= 0) {
                cpu[pass] = CPU.getCurrentThreadCpuTime() - cpuStart;
                nanos[pass] = System.nanoTime() - start;
                allocated[pass] = CPU.getCurrentThreadAllocatedBytes() - alloc;
            }
        }
        Arrays.sort(cpu);
        Arrays.sort(nanos);
        Arrays.sort(allocated);
        System.out.printf("%s viewers=%d cells=%d packets=%d bytes=%d median_ns=%d p95_ns=%d cpu_ns=%d alloc=%d%n",
            departure ? "DEPARTURE" : "OPENING",
            viewers.length, cells, departure ? 0 : packets, departure ? 0 : bytes, nanos[rounds / 2], nanos[(int) Math.ceil(rounds * 0.95) - 1],
            cpu[rounds / 2], allocated[rounds / 2]);
        arbiter.clear();
    }

    // Slow clients often receive unrelated chunks while waiting for the aperture.
    // Time only retries. Loading the missing chunk must still deliver every cell.
    private void deferred(int rounds) {
        sent = false;
        var claims = new Long2ObjectOpenHashMap<BlockClaim<BlockData, ProjectionWorldView>>(cells);
        var block = claim(21);
        for (int i = 0; i < cells; i++) {
            claims.put(CellKeys.pack(-16 + (i & 15), 64 + (i >>> 8), -17 + ((i >>> 4) & 15)), block);
        }
        for (Player viewer : viewers) {
            if (arbiter.submit(viewer, portal, world, claims, 2, false).getBlockChanges() != 0) throw new AssertionError();
        }
        long[] nanos = new long[rounds];
        long[] allocated = new long[rounds];
        for (int pass = -5; pass < rounds; pass++) {
            revision++;
            long alloc = CPU.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            for (Player viewer : viewers) {
                if (arbiter.retryPending(viewer, world).getBlockChanges() != 0) throw new AssertionError();
            }
            if (pass >= 0) {
                nanos[pass] = System.nanoTime() - start;
                allocated[pass] = CPU.getCurrentThreadAllocatedBytes() - alloc;
            }
        }
        if (!recorder.sent().isEmpty()) throw new AssertionError("Wrote into missing chunk");
        sent = true;
        revision++;
        for (int i = 0; i < viewers.length; i++) {
            if (arbiter.retryPending(viewers[i], world).getBlockChanges() != cells) throw new AssertionError();
            deliver(i, cells, claims.clone());
        }
        Arrays.sort(nanos);
        Arrays.sort(allocated);
        System.out.printf("DEFERRED viewers=%d cells=%d packets=%d bytes=%d median_ns=%d p95_ns=%d alloc=%d%n",
            viewers.length, cells, packets, bytes, nanos[rounds / 2], nanos[(int) Math.ceil(rounds * 0.95) - 1],
            allocated[rounds / 2]);
        arbiter.clear();
    }

    private void run(int edits, int rounds) {
        var a = new Long2ObjectOpenHashMap<BlockClaim<BlockData, ProjectionWorldView>>(cells);
        var b = new Long2ObjectOpenHashMap<BlockClaim<BlockData, ProjectionWorldView>>(cells);
        var changed = new LongOpenHashSet(edits);
        var palette = java.util.stream.IntStream.range(10, 138).mapToObj(ProjectionCrowdBench::claim).toList();
        for (int i = 0; i < cells; i++) {
            long key = CellKeys.pack(-16 + (i & 15), 64 + (i >>> 8), -17 + ((i >>> 4) & 15));
            int index = (i * 31 + (i >>> 5)) & 63;
            var stone = palette.get(index);
            var dirt = palette.get(index + 64);
            a.put(key, stone);
            b.put(key, i < edits ? dirt : stone);
            if (i < edits) changed.add(key);
        }
        var forward = new ClaimSet.ClaimDelta<>(a, b, changed, LongSets.EMPTY_SET);
        var back = new ClaimSet.ClaimDelta<>(b, a, changed, LongSets.EMPTY_SET);
        for (int i = 0; i < viewers.length; i++) {
            arbiter.submit(viewers[i], portal, world, a, 2, false);
            deliver(i, cells, a.clone());
        }
        long[] nanos = new long[rounds];
        long[] cpu = new long[rounds];
        long[] allocated = new long[rounds];
        for (int pass = -6; pass < rounds; pass++) {
            packets = 0;
            bytes = 0;
            long startCpu = CPU.getCurrentThreadCpuTime();
            long alloc = CPU.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            for (int i = 0; i < viewers.length; i++) {
                int updates = arbiter.submitDelta(viewers[i], portal, world, (pass & 1) == 0 ? forward : back,
                    2, false, false).getBlockChanges();
                if (updates != edits) throw new AssertionError(updates + " updates, expected " + edits);
                if (pass == -6 || pass == -5) {
                    var expected = (pass == -6 ? b : a).clone();
                    expected.keySet().retainAll(changed);
                    deliver(i, edits, expected);
                } else {
                    deliver(i, edits, null);
                }
            }
            if (pass >= 0) {
                nanos[pass] = System.nanoTime() - start;
                allocated[pass] = CPU.getCurrentThreadAllocatedBytes() - alloc;
                cpu[pass] = CPU.getCurrentThreadCpuTime() - startCpu;
            }
        }
        Arrays.sort(nanos);
        Arrays.sort(cpu);
        Arrays.sort(allocated);
        System.out.printf("VANILLA viewers=%d cells=%d edits=%d packets=%d bytes=%d median_ns=%d p95_ns=%d cpu_ns=%d alloc=%d%n",
            viewers.length, cells, edits, packets, bytes, nanos[rounds / 2], nanos[(int) Math.ceil(rounds * 0.95) - 1],
            cpu[rounds / 2], allocated[rounds / 2]);
        arbiter.clear();
    }

    public static void main(String[] args) {
        if (args.length == 0) args = new String[]{"128", "1024", "31"};
        int count = Integer.parseInt(args[0]);
        int cells = Integer.parseInt(args[1]);
        int rounds = Integer.parseInt(args[2]);
        boolean departure = args.length == 4 && args[3].equals("departure");
        boolean opening = departure || (args.length == 4 && args[3].equals("opening"));
        if (count < 1 || cells < 128 || cells > (opening ? 48 * 48 * 48 : 65536) || rounds < 1) {
            throw new IllegalArgumentException();
        }
        var recorder = ProjectedEntityPacketRecorder.installWithBatchUser();
        try {
            if (args.length == 4 && args[3].equals("deferred")) {
                new ProjectionCrowdBench(count, cells, recorder).deferred(rounds);
                return;
            }
            if (opening) {
                new ProjectionCrowdBench(count, cells, recorder).opening(rounds, departure);
                return;
            }
            for (int edits : new int[]{0, 1, 16, 128, cells}) {
                new ProjectionCrowdBench(count, cells, recorder).run(edits, rounds);
            }
        } finally {
            recorder.uninstall();
        }
    }
}
