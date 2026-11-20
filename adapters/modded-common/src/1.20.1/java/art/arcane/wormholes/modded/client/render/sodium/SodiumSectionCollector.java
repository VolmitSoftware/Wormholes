/*
 * Derived from Immersive Portals (https://github.com/iPortalTeam/ImmersivePortalsMod),
 * Copyright 2020 qouteall, licensed under the Apache License, Version 2.0.
 * Modified for Wormholes: the inner portal culling of FrustumCuller and MixinSodiumRenderSectionManager for Sodium 0.5,
 * a nearest-first sweep of every loaded section that skips the occlusion graph, since a portal camera usually sits in
 * a section the graph cannot start from, and rejects sections behind the destination plane.
 */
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
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

final class SodiumSectionCollector {
    private static final int SECTION_SIZE = 16;
    private static final Comparator<Candidate> NEAREST_FIRST = (left, right) -> Float.compare(left.distance(), right.distance());

    private SodiumSectionCollector() {
    }

    /**
     * Collects the sections within {@code distance} of the viewport, nearest first. A section is drawn when it reaches the
     * kept side of {@code plane} and passes the frustum (if {@code cullFrustum}); every in-range section with a pending
     * update is queued for building, nearest first.
     */
    static Result collect(SodiumPortalSections sections, Viewport viewport, boolean cullFrustum, @Nullable Vector4dc plane, float distance,
                          int frame, boolean unlimitedQueues) {
        CameraTransform camera = viewport.getTransform();
        // Only drawn and pending sections need ordering; a portal's frustum keeps few of the loaded sections, and
        // sorting every loaded section each frame cost more than the rest of the layer's terrain setup.
        List<Candidate> drawn = new ArrayList<>();
        List<Candidate> pending = new ArrayList<>();
        Columns columns = cullFrustum ? new Columns(viewport, distance) : null;
        boolean complete = true;
        for (RenderSection section : sections.wormholes$storage().values()) {
            if (section.isDisposed() || !withinDistance(camera, section, distance)) {
                continue;
            }
            boolean visible = (plane == null || reaches(plane, section)) && (columns == null || columns.visible(section)
                && OcclusionCuller.isWithinFrustum(viewport, section));
            boolean queued = section.getPendingUpdate() != null && section.getBuildCancellationToken() == null;
            if (visible || queued) {
                Candidate candidate = new Candidate(section, section.getSquaredDistance((float) camera.x, (float) camera.y, (float) camera.z));
                if (visible) {
                    drawn.add(candidate);
                }
                if (queued) {
                    pending.add(candidate);
                }
            }
            complete &= complete(section);
        }
        drawn.sort(NEAREST_FIRST);
        pending.sort(NEAREST_FIRST);
        SortedRenderLists.Builder lists = new SortedRenderLists.Builder(frame);
        for (Candidate candidate : drawn) {
            candidate.section().setLastVisibleFrame(frame);
            lists.add(candidate.section());
        }
        Map<ChunkUpdateType, ArrayDeque<RenderSection>> rebuilds = new EnumMap<>(ChunkUpdateType.class);
        for (ChunkUpdateType type : ChunkUpdateType.values()) {
            rebuilds.put(type, new ArrayDeque<>());
        }
        for (Candidate candidate : pending) {
            ChunkUpdateType type = candidate.section().getPendingUpdate();
            ArrayDeque<RenderSection> queue = rebuilds.get(type);
            if (unlimitedQueues || queue.size() < type.getMaximumQueueSize()) {
                queue.add(candidate.section());
            }
        }
        return new Result(lists.build(), rebuilds, complete);
    }

    /** Built, uploaded and with nothing queued or running. */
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

    private static boolean reaches(Vector4dc plane, RenderSection section) {
        double x = section.getOriginX() + (plane.x() >= 0.0 ? SECTION_SIZE : 0);
        double y = section.getOriginY() + (plane.y() >= 0.0 ? SECTION_SIZE : 0);
        double z = section.getOriginZ() + (plane.z() >= 0.0 ? SECTION_SIZE : 0);
        return plane.x() * x + plane.y() * y + plane.z() * z + plane.w() >= 0.0;
    }

    private static boolean withinDistance(CameraTransform camera, RenderSection section, float distance) {
        int x = section.getOriginX() - camera.intX;
        int y = section.getOriginY() - camera.intY;
        int z = section.getOriginZ() - camera.intZ;
        float nearestX = nearestToZero(x, x + SECTION_SIZE) - camera.fracX;
        float nearestY = nearestToZero(y, y + SECTION_SIZE) - camera.fracY;
        float nearestZ = nearestToZero(z, z + SECTION_SIZE) - camera.fracZ;
        return nearestX * nearestX + nearestZ * nearestZ < distance * distance && Math.abs(nearestY) < distance;
    }

    private static int nearestToZero(int min, int max) {
        return min > 0 ? min : Math.min(max, 0);
    }

    /**
     * Frustum visibility of whole section columns around the camera, tested once per column on first use. A column's
     * box holds every in-range section box of the column, so a hidden column hides all of them and their own tests are
     * skipped.
     */
    private static final class Columns {
        private static final byte UNKNOWN = 0;
        private static final byte VISIBLE = 1;
        private static final byte HIDDEN = 2;
        private final Viewport viewport;
        private final int cameraX;
        private final int cameraY;
        private final int cameraZ;
        private final int radius;
        private final int span;
        private final float halfHeight;
        private final byte[] states;

        private Columns(Viewport viewport, float distance) {
            this.viewport = viewport;
            CameraTransform camera = viewport.getTransform();
            cameraX = camera.intX >> 4;
            cameraY = camera.intY;
            cameraZ = camera.intZ >> 4;
            radius = (int) Math.ceil(distance / SECTION_SIZE) + 2;
            span = radius * 2 + 1;
            halfHeight = distance + SECTION_SIZE * 2;
            states = new byte[span * span];
        }

        boolean visible(RenderSection section) {
            int x = section.getChunkX() - cameraX + radius;
            int z = section.getChunkZ() - cameraZ + radius;
            if (x < 0 || z < 0 || x >= span || z >= span) {
                return true;
            }
            int index = x * span + z;
            byte state = states[index];
            if (state == UNKNOWN) {
                state = viewport.isBoxVisible(section.getCenterX(), cameraY, section.getCenterZ(), 9.125F, halfHeight, 9.125F) ? VISIBLE : HIDDEN;
                states[index] = state;
            }
            return state == VISIBLE;
        }
    }

    record Result(SortedRenderLists lists, Map<ChunkUpdateType, ArrayDeque<RenderSection>> rebuilds, boolean complete) {
    }

    private record Candidate(RenderSection section, float distance) {
    }
}
