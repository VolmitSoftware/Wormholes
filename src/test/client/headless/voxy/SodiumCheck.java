package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.SodiumClientMod;
import net.caffeinemc.mods.sodium.client.gui.SodiumOptions;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.RemovableMultiForest;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import org.joml.Vector3d;
import org.joml.Vector4d;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** Exercise the renderer binary supplied on the command line, including its actual terrain tree. */
public final class SodiumCheck {
    public static void run() throws Exception {
        allocations();
        terrain();
        System.out.println("PASS Sodium memory accounting and visible/arrival traversal");
    }

    private static void allocations() throws Exception {
        var manager = mock(RenderRegionManager.class);
        long expected;
        try {
            var getter = RenderRegionManager.class.getMethod("getArenaAggregator");
            var arenas = mock(getter.getReturnType());
            when(getter.invoke(manager)).thenReturn(arenas);
            when(arenas.getClass().getMethod("getGeometryDeviceAllocatedMemory").invoke(arenas)).thenReturn(1L << 33);
            when(arenas.getClass().getMethod("getIndexDeviceAllocatedMemory").invoke(arenas)).thenReturn(128L);
            when(arenas.getClass().getMethod("getMiscAllocatedMemory").invoke(arenas)).thenReturn(16L);
            expected = (1L << 33) + 144;
        } catch (NoSuchMethodException perRegion) {
            var first = region(1L << 33, 12L);
            var second = region(524L, 137L);
            when(manager.getLoadedRegions()).thenReturn(List.of(first, mock(RenderRegion.class), second));
            expected = (1L << 33) + 673;
        }
        long actual = SodiumArenaMemory.bytes(manager);
        if (actual != expected) throw new AssertionError(actual + " bytes, expected " + expected);
    }

    private static RenderRegion region(long geometry, long index) throws Exception {
        var region = mock(RenderRegion.class);
        var resources = mock(RenderRegion.DeviceResources.class);
        when(region.getResources()).thenReturn(resources);
        for (String name : List.of("getGeometryArena", "getIndexArena")) {
            var getter = RenderRegion.DeviceResources.class.getMethod(name);
            var arena = mock(getter.getReturnType());
            when(getter.invoke(resources)).thenReturn(arena);
            when(arena.getClass().getMethod("getDeviceAllocatedMemory").invoke(arena))
                .thenReturn(name.equals("getGeometryArena") ? geometry : index);
        }
        return region;
    }

    private static void terrain() throws Exception {
        var forest = new RemovableMultiForest(128);
        var clip = PortalClipFrustum.clipped(PortalClipFrustum.OPEN, new Vector4d(-1, 0, 0, 128), -0.25, 72, 8);
        var viewport = new Viewport(clip, new Vector3d(-0.25, 72, 8));
        for (int x : new int[]{-1, 0, 1, 80}) forest.add(x, 4, 0);
        Set<Integer> actual = new HashSet<>();
        SodiumTerrainTraversal.arrival(forest, (x, y, z) -> actual.add(x), viewport, 128);
        if (!actual.equals(Set.of(-1, 0, 1))) throw new AssertionError("arrival " + actual);
        forest.remove(0, 4, 0);
        var options = SodiumOptions.defaults();
        try (var client = mockStatic(SodiumClientMod.class)) {
            client.when(SodiumClientMod::options).thenReturn(options);
            for (boolean fog : new boolean[]{false, true}) {
                try {
                    options.performance.getClass().getField("useSphericalRenderFog").setBoolean(options.performance, fog);
                } catch (NoSuchFieldException legacy) {
                    if (fog) break;
                }
                actual.clear();
                SodiumTerrainTraversal.visible(forest, (x, y, z) -> actual.add(x), viewport, 128);
                if (!actual.equals(Set.of(-1, 1))) throw new AssertionError("visible spherical=" + fog + ", sections=" + actual);
            }
        }
    }
}
