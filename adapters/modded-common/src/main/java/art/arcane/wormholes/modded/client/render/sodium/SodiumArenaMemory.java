package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegionManager;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;

/** Sodium 0.9.1 owns buffers per region. Later versions share arenas and must count them only once. */
final class SodiumArenaMemory {
    private static final MethodHandle AGGREGATOR;
    private static final MethodHandle GEOMETRY;
    private static final MethodHandle INDEX;
    private static final MethodHandle MISC;

    static {
        try {
            MethodHandle aggregator;
            try {
                aggregator = getter(RenderRegionManager.class, "getArenaAggregator");
            } catch (NoSuchMethodException perRegion) {
                aggregator = null;
            }
            AGGREGATOR = aggregator;
            if (aggregator != null) {
                Class<?> type = aggregator.type().returnType();
                GEOMETRY = getter(type, "getGeometryDeviceAllocatedMemory");
                INDEX = getter(type, "getIndexDeviceAllocatedMemory");
                MISC = getter(type, "getMiscAllocatedMemory");
            } else {
                GEOMETRY = regionBytes("getGeometryArena");
                INDEX = regionBytes("getIndexArena");
                MISC = null;
            }
        } catch (ReflectiveOperationException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    private SodiumArenaMemory() {
    }

    private static MethodHandle getter(Class<?> type, String method) throws ReflectiveOperationException {
        return MethodHandles.lookup().unreflect(type.getMethod(method));
    }

    private static MethodHandle regionBytes(String method) throws ReflectiveOperationException {
        MethodHandle arena = getter(RenderRegion.DeviceResources.class, method);
        return MethodHandles.filterReturnValue(arena, getter(arena.type().returnType(), "getDeviceAllocatedMemory"));
    }

    static long bytes(RenderRegionManager regions) {
        try {
            if (AGGREGATOR != null) {
                Object arenas = AGGREGATOR.invoke(regions);
                return (long) GEOMETRY.invoke(arenas) + (long) INDEX.invoke(arenas) + (long) MISC.invoke(arenas);
            }
            long bytes = 0L;
            for (RenderRegion region : regions.getLoadedRegions()) {
                var resources = region.getResources();
                if (resources != null) {
                    bytes += (long) GEOMETRY.invokeExact(resources) + (long) INDEX.invokeExact(resources);
                }
            }
            return bytes;
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IllegalStateException("Unable to measure Sodium terrain buffers", failure);
        }
    }
}
