package art.arcane.wormholes.modded;

import art.arcane.optics.math.Box;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Server-thread broad phase. A portal keeps its registry order even when dragged into a populated cell. */
final class MinecraftPortalCandidates {
    private static final double CELL_SIZE = 128.0D;
    private final Map<ResourceKey<Level>, Grid> worlds = new HashMap<>();
    private final Map<MinecraftPortal, Entry> entries = new HashMap<>();
    private final double padding;
    private long sequence;

    MinecraftPortalCandidates(double padding) {
        this.padding = padding;
    }

    static MinecraftPortalCandidates capture(Collection<MinecraftPortal> portals, double padding) {
        var result = new MinecraftPortalCandidates(padding);
        portals.forEach(result::update);
        return result;
    }

    void update(MinecraftPortal portal) {
        var world = portal.dimensionKey();
        if (world == null) {
            return;
        }
        Box area = portal.placedArea();
        if (area == null) {
            remove(portal);
            return;
        }
        Region region = new Region(cell(area.getXa() - padding), cell(area.getXb() + padding),
            cell(area.getZa() - padding), cell(area.getZb() + padding));
        Entry before = entries.get(portal);
        if (before != null && before.region.equals(region)) {
            return;
        }
        Grid grid = worlds.computeIfAbsent(world, ignored -> new Grid());
        if (before != null) {
            grid.change(before, null);
        }
        Entry after = new Entry(before == null ? sequence++ : before.order, region);
        entries.put(portal, after);
        grid.change(after, portal);
    }

    void remove(MinecraftPortal portal) {
        Entry entry = entries.remove(portal);
        if (entry != null) {
            Grid grid = worlds.get(portal.dimensionKey());
            grid.change(entry, null);
            if (grid.cells.isEmpty() && grid.large.isEmpty()) {
                worlds.remove(portal.dimensionKey());
            }
        }
    }

    void clear() {
        worlds.clear();
        entries.clear();
    }

    List<MinecraftPortal> near(ResourceKey<Level> world, double x, double z) {
        Grid grid = worlds.get(world);
        return grid == null ? List.of() : grid.near(cell(x), cell(z));
    }

    private static int cell(double coordinate) {
        return (int) Math.floor(coordinate / CELL_SIZE);
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    private record Entry(long order, Region region) {}

    private record Region(int minX, int maxX, int minZ, int maxZ) {
        // Exceptionally large or malformed saved apertures must never expand into an unbounded grid.
        boolean large() {
            return (1.0 + maxX - minX) * (1.0 + maxZ - minZ) > 4096;
        }
    }

    private static final class Grid {
        private final Long2ObjectOpenHashMap<Bucket> cells = new Long2ObjectOpenHashMap<>();
        private final TreeMap<Long, MinecraftPortal> large = new TreeMap<>();

        void change(Entry entry, MinecraftPortal portal) {
            Region region = entry.region;
            if (region.large()) {
                if (portal == null) {
                    large.remove(entry.order);
                } else {
                    large.put(entry.order, portal);
                }
                return;
            }
            for (long x = region.minX; x <= region.maxX; x++) {
                for (long z = region.minZ; z <= region.maxZ; z++) {
                    long key = key((int) x, (int) z);
                    Bucket bucket = cells.computeIfAbsent(key, ignored -> new Bucket());
                    bucket.snapshot = null;
                    if (portal != null) {
                        bucket.entries.put(entry.order, portal);
                    } else {
                        bucket.entries.remove(entry.order);
                        if (bucket.entries.isEmpty()) {
                            cells.remove(key);
                        }
                    }
                }
            }
        }

        List<MinecraftPortal> near(int x, int z) {
            Bucket bucket = cells.get(key(x, z));
            if (!large.isEmpty()) {
                var merged = new TreeMap<>(large);
                if (bucket != null) {
                    merged.putAll(bucket.entries);
                }
                return List.copyOf(merged.values());
            }
            return bucket == null ? List.of() : bucket.snapshot();
        }
    }

    private static final class Bucket {
        private final TreeMap<Long, MinecraftPortal> entries = new TreeMap<>();
        private List<MinecraftPortal> snapshot;

        List<MinecraftPortal> snapshot() {
            if (snapshot == null) {
                snapshot = List.copyOf(entries.values());
            }
            return snapshot;
        }
    }
}
