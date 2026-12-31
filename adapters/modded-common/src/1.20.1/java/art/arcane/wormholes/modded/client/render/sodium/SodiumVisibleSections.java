package art.arcane.wormholes.modded.client.render.sodium;

import me.jellysquid.mods.sodium.client.render.chunk.ChunkUpdateType;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSection;
import me.jellysquid.mods.sodium.client.render.chunk.lists.SortedRenderLists;
import me.jellysquid.mods.sodium.client.render.chunk.occlusion.OcclusionCuller;
import me.jellysquid.mods.sodium.client.render.viewport.CameraTransform;
import me.jellysquid.mods.sodium.client.render.viewport.Viewport;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector4dc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Finds a view's sections among all loaded ones. Sodium walks from the camera's section to its neighbours, and a portal
 * camera is often inside a wall or outside the loaded sections, where that walk ends at once.
 */
final class SodiumVisibleSections {
    private static final int SECTION_SIZE = 16;

    private SodiumVisibleSections() {
    }

    static Visible view(SodiumPortalSections sections, Viewport viewport, Vector4dc plane, float distance, int frame) {
        CameraTransform camera = viewport.getTransform();
        SectionColumns columns = new SectionColumns(viewport, distance);
        List<RenderSection> drawn = new ArrayList<>();
        List<RenderSection> waiting = new ArrayList<>();
        for (RenderSection section : sections.wormholes$storage().values()) {
            if (section.isDisposed() || !inRange(section, camera, distance)) {
                continue;
            }
            if (waiting(section)) {
                waiting.add(section);
            }
            if (reaches(plane, section) && columns.visible(section) && OcclusionCuller.isWithinFrustum(viewport, section)) {
                section.setLastVisibleFrame(frame);
                drawn.add(section);
            }
        }
        SortedRenderLists.Builder lists = new SortedRenderLists.Builder(frame);
        for (RenderSection section : nearestFirst(drawn, camera)) {
            lists.add(section);
        }
        return new Visible(lists.build(), rebuilds(nearestFirst(waiting, camera), true));
    }

    static Arrival arrival(SodiumPortalSections sections, Viewport viewport, float distance) {
        CameraTransform camera = viewport.getTransform();
        List<RenderSection> waiting = new ArrayList<>();
        boolean complete = true;
        for (RenderSection section : sections.wormholes$storage().values()) {
            if (section.isDisposed() || !inRange(section, camera, distance)) {
                continue;
            }
            complete &= complete(section);
            if (waiting(section)) {
                waiting.add(section);
            }
        }
        return new Arrival(rebuilds(nearestFirst(waiting, camera), false), complete);
    }

    static boolean complete(@Nullable RenderSection section) {
        return section != null && !section.isDisposed() && section.isBuilt() && section.getPendingUpdate() == null
            && section.getBuildCancellationToken() == null;
    }

    static boolean pending(Map<ChunkUpdateType, ArrayDeque<RenderSection>> rebuilds) {
        for (ArrayDeque<RenderSection> queue : rebuilds.values()) {
            if (!queue.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean waiting(RenderSection section) {
        return section.getPendingUpdate() != null && section.getBuildCancellationToken() == null;
    }

    // Sodium reads the queue of every type and Embeddium has more of them, so empty ones stay in the map.
    private static Map<ChunkUpdateType, ArrayDeque<RenderSection>> rebuilds(List<RenderSection> waiting, boolean limited) {
        Map<ChunkUpdateType, ArrayDeque<RenderSection>> rebuilds = new EnumMap<>(ChunkUpdateType.class);
        for (ChunkUpdateType type : ChunkUpdateType.values()) {
            rebuilds.put(type, new ArrayDeque<>());
        }
        for (RenderSection section : waiting) {
            ChunkUpdateType type = section.getPendingUpdate();
            ArrayDeque<RenderSection> queue = rebuilds.get(type);
            if (!limited || queue.size() < type.getMaximumQueueSize()) {
                queue.add(section);
            }
        }
        return rebuilds;
    }

    /** Sodium's own range, a cylinder around the camera measured to the nearest point of the section. */
    private static boolean inRange(RenderSection section, CameraTransform camera, float distance) {
        float x = nearest(section.getOriginX() - camera.intX) - camera.fracX;
        float y = nearest(section.getOriginY() - camera.intY) - camera.fracY;
        float z = nearest(section.getOriginZ() - camera.intZ) - camera.fracZ;
        return x * x + z * z < distance * distance && Math.abs(y) < distance;
    }

    private static int nearest(int origin) {
        return origin > 0 ? origin : Math.min(origin + SECTION_SIZE, 0);
    }

    private static boolean reaches(Vector4dc plane, RenderSection section) {
        double x = section.getOriginX() + (plane.x() > 0.0D ? SECTION_SIZE : 0);
        double y = section.getOriginY() + (plane.y() > 0.0D ? SECTION_SIZE : 0);
        double z = section.getOriginZ() + (plane.z() > 0.0D ? SECTION_SIZE : 0);
        return plane.x() * x + plane.y() * y + plane.z() * z + plane.w() >= 0.0D;
    }

    private static List<RenderSection> nearestFirst(List<RenderSection> sections, CameraTransform camera) {
        // The bits of positive floats sort like the floats, so distance and index fit one primitive key.
        long[] keys = new long[sections.size()];
        for (int index = 0; index < keys.length; index++) {
            keys[index] = (long) Float.floatToRawIntBits(distanceSquared(sections.get(index), camera)) << Integer.SIZE | index;
        }
        Arrays.sort(keys);
        List<RenderSection> sorted = new ArrayList<>(keys.length);
        for (long key : keys) {
            sorted.add(sections.get((int) key));
        }
        return sorted;
    }

    private static float distanceSquared(RenderSection section, CameraTransform camera) {
        double x = section.getCenterX() - camera.x;
        double y = section.getCenterY() - camera.y;
        double z = section.getCenterZ() - camera.z;
        return (float) (x * x + y * y + z * z);
    }

    record Visible(SortedRenderLists lists, Map<ChunkUpdateType, ArrayDeque<RenderSection>> rebuilds) {
    }

    record Arrival(Map<ChunkUpdateType, ArrayDeque<RenderSection>> rebuilds, boolean complete) {
    }
}
