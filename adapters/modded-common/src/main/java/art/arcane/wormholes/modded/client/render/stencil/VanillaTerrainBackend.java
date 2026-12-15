/*
 * Derived from Immersive Portals (https://github.com/iPortalTeam/ImmersivePortalsMod),
 * Copyright 2020 qouteall, licensed under the Apache License, Version 2.0.
 * Modified for Wormholes: VisibleSectionDiscovery reduced to a synchronous frustum and clip plane sweep over the 26.x view area.
 */
package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.mixin.client.ClientWorldOcclusionAccess;
import art.arcane.wormholes.modded.mixin.client.PortalLevelRendererAccess;
import art.arcane.wormholes.modded.mixin.client.VanillaTerrainRendererAccess;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ChunkLoadingRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Vector4dc;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Future;

public final class VanillaTerrainBackend implements TerrainBackend {
    public static final VanillaTerrainBackend INSTANCE = new VanillaTerrainBackend();
    private static final int BAND_HEIGHT = 4;
    private static final double NEARBY_BLOCKS = 32.0D;

    private final Deque<LayerPreparation> layers = new ArrayDeque<>();
    private Arrival arrival;

    private VanillaTerrainBackend() {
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
        layer.visibleSections().clear();
        layer.nearbySections().clear();
        layers.push(new LayerPreparation(layer));
    }

    @Override
    public void endLayer(PortalLayer layer) {
        LayerPreparation preparation = layers.peek();
        if (preparation == null || preparation.layer != layer) {
            throw new IllegalStateException("Vanilla terrain layer preparation is unbalanced");
        }
        layers.pop();
    }

    /** Start discovery now, but let the extractor draw resident sections while the worker builds its graph. */
    public void arrive(LevelRenderer renderer, CameraRenderState camera, int fov, ChunkLoadingRenderState loading) {
        SectionOcclusionGraph graph = renderer.sectionOcclusionGraph();
        Future<?> previous = ((ClientWorldOcclusionAccess) graph).wormholes$fullUpdateTask();
        graph.invalidate();
        graph.update(camera, fov, loading);
        arrival = camera.isFrustumCaptured ? null : new Arrival(renderer.viewArea(), previous);
    }

    public void clearArrival() {
        arrival = null;
    }

    private static final class Arrival {
        private final ViewArea area;
        private Future<?> previous;
        private Future<?> incoming;
        private boolean retriedEmptyGraph;

        Arrival(ViewArea area, Future<?> previous) {
            this.area = area;
            this.previous = previous;
        }

        boolean draw(LevelRenderer renderer, Camera camera) {
            if (renderer.viewArea() != area) {
                return false;
            }
            SectionOcclusionGraph graph = renderer.sectionOcclusionGraph();
            renderer.clearVisibleSections();
            Frustum frustum = camera.getCullFrustum();
            // A reversal can find the outgoing job still in flight. Vanilla schedules the replacement
            // on its next graph update. Only a job started after this crossing can retire the fallback.
            if (incoming == null) {
                Future<?> task = ((ClientWorldOcclusionAccess) graph).wormholes$fullUpdateTask();
                if (task != previous) {
                    incoming = task;
                }
            }
            if (incoming != null && incoming.isDone()) {
                boolean completed = incoming.state() == Future.State.SUCCESS;
                if (completed) {
                    graph.addSectionsInFrustum(frustum, renderer.visibleSections(), renderer.nearbyVisibleSections());
                    if (retriedEmptyGraph || !keepPreparedTerrain(renderer, frustum, camera.position())) {
                        return false;
                    }
                    retriedEmptyGraph = true;
                }
                previous = incoming;
                incoming = null;
                graph.invalidate();
                if (completed) {
                    return true;
                }
            }
            discover(area, new Frustum(frustum).offsetToFullyIncludeCameraCube(8), null, camera.position(),
                renderer.visibleSections(), renderer.nearbyVisibleSections());
            return true;
        }

        // A successful graph can predate the first uploads. Retain vanilla's cold build requests
        // and bridge one more discovery only if the resident view already has terrain to draw.
        private boolean keepPreparedTerrain(LevelRenderer renderer, Frustum frustum, Vec3 camera) {
            var visible = renderer.visibleSections();
            for (var section : visible) {
                if (section.getSectionMesh().hasRenderableLayers()) {
                    return false;
                }
            }
            var prepared = new ObjectArrayList<SectionRenderDispatcher.RenderSection>();
            var nearby = new ObjectArrayList<SectionRenderDispatcher.RenderSection>();
            discover(area, new Frustum(frustum).offsetToFullyIncludeCameraCube(8), null, camera, prepared, nearby);
            prepared.removeIf(section -> !section.getSectionMesh().hasRenderableLayers());
            if (prepared.isEmpty()) {
                return false;
            }
            nearby.removeIf(section -> !section.getSectionMesh().hasRenderableLayers());
            visible.addAll(prepared);
            renderer.nearbyVisibleSections().addAll(nearby);
            return true;
        }
    }

    public void discoverSections(LevelRenderer renderer, Camera cameraView) {
        if (arrival != null && layers.isEmpty() && !arrival.draw(renderer, cameraView)) {
            arrival = null;
        }
        LayerPreparation preparation = current(renderer);
        if (preparation == null) {
            return;
        }
        PortalLayer layer = preparation.layer;
        ObjectArrayList<SectionRenderDispatcher.RenderSection> visible = layer.visibleSections();
        ObjectArrayList<SectionRenderDispatcher.RenderSection> nearby = layer.nearbySections();
        visible.clear();
        nearby.clear();
        ViewArea area = renderer.viewArea();
        Vec3 camera = layer.camera().pos;
        if (area != null) {
            if (!layer.shared()) {
                area.repositionCamera(SectionPos.of(camera));
            }
            discover(area, layer.camera().cullFrustum, layer.worldClipPlane(), camera, visible, nearby);
        }
        preparation.discovered = area != null;
    }

    public void prepareDraw(LevelRenderer renderer, CameraRenderState camera) {
        LayerPreparation preparation = current(renderer);
        if (preparation == null || !preparation.discovered || preparation.prepared || preparation.layer.shared()
            || preparation.layer.camera() != camera) {
            return;
        }
        VanillaTerrainRendererAccess access = (VanillaTerrainRendererAccess) renderer;
        SectionRenderDispatcher dispatcher = access.wormholes$terrainDispatcher();
        if (dispatcher == null) {
            return;
        }
        access.wormholes$compileTerrain(camera);
        ((PortalLevelRendererAccess) renderer).wormholes$portalState().sectionUpdateRenderStates.clear();
        dispatcher.lock();
        try {
            dispatcher.uploadTerrainBuffersToGpu();
        } finally {
            dispatcher.unlock();
        }
        preparation.prepared = true;
    }

    public boolean preparedDraw(LevelRenderer renderer) {
        LayerPreparation preparation = current(renderer);
        return preparation != null && preparation.prepared;
    }

    private LayerPreparation current(LevelRenderer renderer) {
        LayerPreparation preparation = layers.peek();
        return preparation != null && preparation.layer.renderer() == renderer ? preparation : null;
    }

    static void discover(ViewArea area, Frustum frustum, Vector4dc plane, Vec3 camera,
                         ObjectArrayList<SectionRenderDispatcher.RenderSection> visible,
                         ObjectArrayList<SectionRenderDispatcher.RenderSection> nearby) {
        SectionPos center = area.getCameraSectionPos();
        int radius = area.getViewDistance();
        // The main view uses the same distance limits as SectionOcclusionGraph. A portal layer may
        // share a view area centered on another camera, so it must keep the full clipped intersection.
        int bottom = area.minSectionY();
        int top = area.maxSectionY();
        SectionPos eye = plane == null ? SectionPos.of(camera) : null;
        if (eye != null) {
            // Outside build height vanilla seeds the graph on the closest boundary layer.
            bottom = Math.clamp(eye.y() - radius, bottom, top);
            top = Math.clamp(eye.y() + radius, bottom, top);
        }
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = center.x() - radius; x <= center.x() + radius; x++) {
            for (int z = center.z() - radius; z <= center.z() + radius; z++) {
                if (eye != null && !ChunkTrackingView.isInViewDistance(eye.x(), eye.z(), radius, x, z)) {
                    continue;
                }
                int minX = x << 4;
                int minZ = z << 4;
                AABB column = new AABB(minX, bottom << 4, minZ, minX + 16, (top + 1) << 4, minZ + 16);
                if (!frustum.isVisible(column) || plane != null && clipped(column, plane)) {
                    continue;
                }
                // Most columns only intersect part of the view. Reject whole bands before looking up
                // their sections, but keep each modded frustum's own per-section visibility test.
                for (int low = bottom; low <= top; low += BAND_HEIGHT) {
                    int high = Math.min(top, low + BAND_HEIGHT - 1);
                    int hit = band(frustum, plane, minX, low << 4, minZ, (high + 1) << 4);
                    boolean inside = hit == FrustumIntersection.INSIDE;
                    if (!inside && hit != FrustumIntersection.INTERSECT) {
                        continue;
                    }
                    for (int y = low; y <= high; y++) {
                        SectionRenderDispatcher.RenderSection section = area.getRenderSectionAt(cursor.set(minX, y << 4, minZ));
                        if (section == null || section.getSectionNode() != SectionPos.asLong(x, y, z)) {
                            continue;
                        }
                        AABB bounds = section.getBoundingBox();
                        if ((!inside && !frustum.isVisible(bounds)) || (plane != null && clipped(bounds, plane))) {
                            continue;
                        }
                        boolean near = bounds.distanceToSqr(camera) <= NEARBY_BLOCKS * NEARBY_BLOCKS;
                        // During handoff, don't enqueue a whole frustum of cold builds ahead of vanilla's occlusion result.
                        if (plane == null && !near && section.getSectionMesh() == CompiledSectionMesh.UNCOMPILED) {
                            continue;
                        }
                        visible.add(section);
                        if (near) {
                            nearby.add(section);
                        }
                    }
                }
            }
        }
        SectionOrder.sort(visible, section -> section.getBoundingBox().getCenter().distanceToSqr(camera));
        SectionOrder.sort(nearby, section -> section.getBoundingBox().getCenter().distanceToSqr(camera));
    }

    private static int band(Frustum frustum, Vector4dc plane, int x, int bottom, int z, int top) {
        if (plane != null && clipped(new AABB(x, bottom, z, x + 16, top, z + 16), plane)) {
            return FrustumIntersection.OUTSIDE;
        }
        if (frustum.getClass() != Frustum.class) {
            return FrustumIntersection.INTERSECT;
        }
        // Minecraft takes an inclusive block box and adds one to each maximum before testing.
        return frustum.cubeInFrustum(new BoundingBox(x, bottom, z, x + 15, top - 1, z + 15));
    }

    private static boolean clipped(AABB bounds, Vector4dc plane) {
        double x = plane.x() >= 0.0D ? bounds.maxX : bounds.minX;
        double y = plane.y() >= 0.0D ? bounds.maxY : bounds.minY;
        double z = plane.z() >= 0.0D ? bounds.maxZ : bounds.minZ;
        return plane.x() * x + plane.y() * y + plane.z() * z + plane.w() < 0.0D;
    }

    private static final class LayerPreparation {
        private final PortalLayer layer;
        private boolean discovered;
        private boolean prepared;

        private LayerPreparation(PortalLayer layer) {
            this.layer = layer;
        }
    }
}
