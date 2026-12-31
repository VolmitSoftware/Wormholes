package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.mixin.client.VanillaTerrainRendererAccess;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Terrain of the views drawn by the game itself. A layer finds its own sections: the game's search belongs to one camera. */
public final class VanillaViewTerrain implements TerrainBackend {
    public static final VanillaViewTerrain INSTANCE = new VanillaViewTerrain();
    private static final MethodType ENTRY = MethodType.methodType(Object.class, ChunkRenderDispatcher.RenderChunk.class, Direction.class, int.class);
    private static final MethodHandle NEW_ENTRY = entryConstructor();

    private final Deque<OpenLayer> layers = new ArrayDeque<>();
    private final List<ObjectArrayList<Object>> visible = new ArrayList<>();
    // The chunk column each view area was last centred on.
    private final Map<ViewArea, Long> centres = new WeakHashMap<>();

    private VanillaViewTerrain() {
    }

    @Override
    public String name() {
        return "vanilla";
    }

    @Override
    public boolean clipsTerrain() {
        return true;
    }

    @Override
    public void beginLayer(PortalLayer layer) {
        VanillaTerrainRendererAccess access = (VanillaTerrainRendererAccess) layer.renderer();
        layers.push(new OpenLayer(layer, access.wormholes$visibleChunks(),
            new Vec3(access.wormholes$transparentX(), access.wormholes$transparentY(), access.wormholes$transparentZ())));
        while (visible.size() <= layer.depth()) {
            visible.add(new ObjectArrayList<>());
        }
        access.wormholes$visibleChunks(visible.get(layer.depth()));
        if (layer.shared()) {
            // Moving this makes the renderer sort its translucent blocks again, and the main view still draws them.
            sortedFrom(access, layer.camera().pos());
        }
    }

    @Override
    public void endLayer(PortalLayer layer) {
        OpenLayer open = layers.peek();
        if (open == null || open.layer() != layer) {
            throw new IllegalStateException("Only the innermost layer can end");
        }
        layers.pop();
        visible.get(layer.depth()).clear();
        VanillaTerrainRendererAccess access = (VanillaTerrainRendererAccess) layer.renderer();
        access.wormholes$visibleChunks(open.outerVisible());
        if (layer.shared()) {
            sortedFrom(access, open.outerSorted());
        }
    }

    /** Finds the sections of the open layer in place of the game. False when {@code renderer} is not drawing one. */
    public boolean setupLayer(LevelRenderer renderer, Camera camera) {
        PortalLayer layer = layers.isEmpty() ? null : layers.peek().layer();
        if (layer == null || layer.renderer() != renderer) {
            return false;
        }
        if (!layer.shared()) {
            follow(renderer, camera.getPosition());
        }
        ViewArea area = ((VanillaTerrainRendererAccess) renderer).wormholes$viewArea();
        if (area != null) {
            collect(area, layer, visible.get(layer.depth()));
        }
        return true;
    }

    private void follow(LevelRenderer renderer, Vec3 camera) {
        if (Minecraft.getInstance().options.getEffectiveRenderDistance() != renderer.getLastViewDistance()) {
            renderer.allChanged();
        }
        VanillaTerrainRendererAccess access = (VanillaTerrainRendererAccess) renderer;
        ViewArea area = access.wormholes$viewArea();
        if (area == null) {
            return;
        }
        Long column = ChunkPos.asLong(SectionPos.posToSectionCoord(camera.x), SectionPos.posToSectionCoord(camera.z));
        // Moving the area walks through all of its sections.
        if (!column.equals(centres.put(area, column))) {
            area.repositionCamera(camera.x, camera.z);
        }
        access.wormholes$chunkDispatcher().setCamera(camera);
    }

    private static void collect(ViewArea area, PortalLayer layer, ObjectArrayList<Object> visible) {
        Frustum frustum = layer.camera().frustum();
        Vec3 camera = layer.camera().pos();
        List<ChunkRenderDispatcher.RenderChunk> sections = new ArrayList<>();
        for (ChunkRenderDispatcher.RenderChunk section : area.chunks) {
            AABB bounds = section.getBoundingBox();
            if (!ViewTransforms.outside(bounds, layer.worldClipPlane()) && frustum.isVisible(bounds) && section.hasAllNeighbors()) {
                sections.add(section);
            }
        }
        SectionOrder.sort(sections, section -> section.getBoundingBox().getCenter().distanceToSqr(camera));
        for (ChunkRenderDispatcher.RenderChunk section : sections) {
            visible.add(entry(section));
        }
    }

    private static void sortedFrom(VanillaTerrainRendererAccess access, Vec3 position) {
        access.wormholes$transparentX(position.x);
        access.wormholes$transparentY(position.y);
        access.wormholes$transparentZ(position.z);
    }

    private static Object entry(ChunkRenderDispatcher.RenderChunk section) {
        try {
            return NEW_ENTRY.invokeExact(section, (Direction) null, 0);
        } catch (Throwable failure) {
            throw new IllegalStateException("Unable to list a section for a portal layer", failure);
        }
    }

    /** The type of the renderer's list entries is package-private and its name differs between loaders, its constructor does not. */
    private static MethodHandle entryConstructor() {
        for (Class<?> nested : LevelRenderer.class.getDeclaredClasses()) {
            for (Constructor<?> constructor : nested.getDeclaredConstructors()) {
                if (Arrays.equals(constructor.getParameterTypes(), ENTRY.parameterArray())) {
                    constructor.setAccessible(true);
                    try {
                        return MethodHandles.lookup().unreflectConstructor(constructor).asType(ENTRY);
                    } catch (IllegalAccessException failure) {
                        throw new IllegalStateException("Portal layers cannot list vanilla terrain", failure);
                    }
                }
            }
        }
        throw new IllegalStateException("Portal layers cannot list vanilla terrain: the section entry has no known constructor");
    }

    private record OpenLayer(PortalLayer layer, ObjectArrayList<?> outerVisible, Vec3 outerSorted) {
    }
}
