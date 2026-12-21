import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.wormholes.modded.client.ClientPalette;
import art.arcane.wormholes.modded.client.ClientPortal;
import art.arcane.wormholes.modded.client.ClientViewSession;
import art.arcane.wormholes.modded.client.ResidentLevels;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.WormholesClientConfig;
import art.arcane.wormholes.modded.client.render.stencil.PortalViewSelection;
import art.arcane.wormholes.modded.client.render.stencil.PortalViews;
import com.sun.management.ThreadMXBean;
import net.minecraft.SharedConstants;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.joml.Matrix4f;
import org.objenesis.ObjenesisStd;

import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Measures the packaged Fabric 26.4.1 view planner with moving cameras, without a game, graphics API or server. */
public final class ReflectionBench {
    private static final ThreadMXBean METER = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final ObjenesisStd ALLOCATE = new ObjenesisStd();
    private static final int COUNT = 1024;
    private static final int DEPTH = 6;
    private final World level = ALLOCATE.newInstance(World.class);
    private final PortalViews views = new PortalViews(ALLOCATE.newInstance(ResidentLevels.class));
    private final ClientViewSession session = new ClientViewSession(new WormholesClientConfig(),
        new ClientPalette(BuiltInRegistries.BLOCK), 0, "bench");
    private final PortalViewSelection.Camera[] cameras = new PortalViewSelection.Camera[128];
    private final PortalViewSelection.Options[] options = new PortalViewSelection.Options[DEPTH];
    private final int pairs;

    // No constructor for a running world or connection is invoked. Use an empty, loaded
    // column so the timed loop includes the full visibility walk between each pair.
    private static final class World extends ClientLevel {
        Cache cache;
        World() { super(null, null, null, null, 0, 0, null, 0); }
        @Override public ClientChunkCache getChunkSource() { return cache; }
    }

    private static final class Cache extends ClientChunkCache {
        Column column;
        Cache() { super(null, 0); }
        @Override public LevelChunk getChunk(int x, int z, ChunkStatus status, boolean create) {
            if (create) throw new AssertionError("A visibility check loaded a chunk");
            return column;
        }
    }

    private static final class Column extends LevelChunk {
        int wall;
        long reads;
        Column() { super(null, (net.minecraft.world.level.ChunkPos) null); }
        @Override public BlockState getBlockState(BlockPos pos) {
            reads++;
            return (wall == pos.getZ() ? Blocks.STONE : Blocks.AIR).defaultBlockState();
        }
    }

    private static void set(Class<?> type, Object object, String name, Object value) throws Exception {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(object, value);
    }

    private ReflectionBench(int pairs) throws Exception {
        this.pairs = pairs;
        set(Level.class, level, "dimension", Level.OVERWORLD);
        level.cache = ALLOCATE.newInstance(Cache.class);
        level.cache.column = ALLOCATE.newInstance(Column.class);
        var client = ALLOCATE.newInstance(WormholesClient.class);
        set(WormholesClient.class, client, "session", session);
        set(WormholesClient.class, null, "instance", client);
        set(ClientViewSession.class, session, "caps", 0L);
        for (int i = 0; i < pairs; ++i) {
            for (int j = 0; j < 2; ++j) {
                int key = 2 * i + j + 1;
                var geometry = new ApertureDescriptor(40 + 6 * i, 70, j == 0 ? 20 : 44, (j == 0 ? Face.N : Face.S).ordinal(),
                    false, 0, true, 3, 3, new long[]{511L}, ShapeDescriptor.FULL, 0, 0, 0, 96, DEPTH,
                    0, 0, 0, 0, 0, 0, 0, 0, 0L, List.of());
                session.portals().put(key, new ClientPortal(key, geometry, 1, 0));
            }
        }
        session.bindSourceWorld("minecraft:overworld");
        for (int i = 0; i < cameras.length; i++) {
            double angle = i * Math.TAU / cameras.length;
            var pos = new Vec3d(41.5 + .25 * Math.cos(angle), 71.62, 30.5 + .8 * Math.sin(angle));
            var lens = new Matrix4f().setPerspective((float) Math.toRadians(70), 16f / 9, 256, .05f, true);
            cameras[i] = new PortalViewSelection.Camera(pos, new Matrix4f().rotateY((float) (.04 * Math.sin(angle))), lens, null,
                PortalViewSelection.Window.FULL, null, true);
        }
        for (int i = 0; i < DEPTH; ++i) options[i] = new PortalViewSelection.Options(level, i, DEPTH, 192, v -> true);
        frame(cameras[0]);
        if (views.current().size() != 2 * pairs) throw new AssertionError("Missing mirrors");
    }

    private void frame(PortalViewSelection.Camera camera) {
        views.frame(level, camera.eye(), List.of(), true, true, session.portals().values(), null);
    }

    // Follow the nearest path at each depth and include every visible sibling in the checksum.
    private long select(PortalViewSelection.Camera camera, boolean blocked) {
        long hash = 1;
        for (int depth = 0; depth < DEPTH; ++depth) {
            var visible = PortalViewSelection.collect(List.of(), views.current(), options[depth], camera);
            if (blocked) {
                if (!visible.isEmpty()) throw new AssertionError("Wall did not hide all roots");
                return 0;
            }
            if (visible.isEmpty()) throw new AssertionError("Lost reflection at depth " + depth);
            for (var view : visible) {
                var geometry = view.surface().geometry();
                hash = hash * 31 + geometry.originX() + geometry.originZ() * 256;
            }
            camera = PortalViewSelection.through(camera, visible.getFirst());
            hash = hash * 31 + camera.window().hashCode();
        }
        return hash;
    }

    private void run(String label, PrintStream out) {
        boolean blocked = label.equals("wall");
        boolean layoutOnly = label.equals("layout");
        level.cache.column.wall = blocked ? 25 : Integer.MIN_VALUE;
        double[] time = new double[11];
        double[] alloc = new double[time.length];
        long total = 0;
        for (int run = -8; run < time.length; run++) {
            level.cache.column.reads = 0;
            long bytes = METER.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            for (int i = 0; i < COUNT; i++) {
                var camera = cameras[i % cameras.length];
                frame(camera);
                total = total * 31 + views.current().size();
                if (!layoutOnly) total += select(camera, blocked);
            }
            long elapsed = System.nanoTime() - start;
            long used = METER.getCurrentThreadAllocatedBytes() - bytes;
            if (!layoutOnly && level.cache.column.reads == 0) throw new AssertionError("Visibility was bypassed");
            if (run >= 0) {
                time[run] = (double) elapsed / COUNT;
                alloc[run] = (double) used / COUNT;
            }
        }
        Arrays.sort(time);
        Arrays.sort(alloc);
        out.printf(Locale.ROOT, "BENCH %s %d %.1f %.1f %.1f %d%n", label, pairs,
            time[time.length / 2], alloc[alloc.length / 2], (double) level.cache.column.reads / COUNT, total);
    }

    public static void main(String[] args) throws Exception {
        var out = System.out;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var loaded = Path.of(PortalViews.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        if (!Path.of(args[0]).toRealPath().equals(loaded.toRealPath())) throw new AssertionError(loaded);
        for (int pairs : new int[]{1, 4}) {
            var test = new ReflectionBench(pairs);
            test.run("layout", out);
            test.run("wall", out);
            test.run("open", out);
        }
    }
}
