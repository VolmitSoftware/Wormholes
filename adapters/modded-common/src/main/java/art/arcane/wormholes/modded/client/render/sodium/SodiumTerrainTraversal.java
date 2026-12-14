package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.SodiumClientMod;
import net.caffeinemc.mods.sodium.client.gui.SodiumOptions;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.CoordinateSectionVisitor;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.RemovableMultiForest;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Sodium added the spherical fog argument between the 26.3 alpha and release builds. */
final class SodiumTerrainTraversal {
    private static final MethodHandle TRAVERSE;
    private static final MethodHandle SPHERICAL_FOG;

    static {
        var lookup = MethodHandles.lookup();
        var signature = MethodType.methodType(void.class, CoordinateSectionVisitor.class, Viewport.class, float.class);
        try {
            MethodHandle traverse;
            MethodHandle fog;
            try {
                traverse = lookup.findVirtual(RemovableMultiForest.class, "traverse", signature);
                traverse = MethodHandles.dropArguments(traverse, 4, boolean.class);
                fog = null;
            } catch (NoSuchMethodException newer) {
                traverse = lookup.findVirtual(RemovableMultiForest.class, "traverse", signature.appendParameterTypes(boolean.class));
                fog = lookup.findGetter(SodiumOptions.PerformanceSettings.class, "useSphericalRenderFog", boolean.class);
            }
            TRAVERSE = traverse;
            SPHERICAL_FOG = fog;
        } catch (ReflectiveOperationException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    private SodiumTerrainTraversal() {
    }

    static void arrival(RemovableMultiForest forest, CoordinateSectionVisitor visitor, Viewport viewport, float distance) {
        traverse(forest, visitor, viewport, distance, false);
    }

    static void visible(RemovableMultiForest forest, CoordinateSectionVisitor visitor, Viewport viewport, float distance) {
        traverse(forest, visitor, viewport, distance, true);
    }

    private static void traverse(RemovableMultiForest forest, CoordinateSectionVisitor visitor, Viewport viewport, float distance,
                                 boolean visible) {
        forest.prepareForTraversal();
        try {
            boolean spherical = visible && SPHERICAL_FOG != null
                && (boolean) SPHERICAL_FOG.invokeExact(SodiumClientMod.options().performance);
            TRAVERSE.invokeExact(forest, visitor, viewport, distance, spherical);
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IllegalStateException("Unable to traverse Sodium terrain", failure);
        }
    }
}
