package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.mixin.client.SceneOcclusionAccess;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ChunkLoadingRenderState;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.Future;

/** Draws the resident terrain after a crossing until the game's own section graph for the new camera is ready. */
final class ArrivalView {
    private static final int CAMERA_CUBE = 8;

    private ViewArea area;
    private Future<?> previous;
    private Future<?> incoming;
    private boolean retriedEmptyGraph;

    /** Start discovery now, but let the extractor draw resident sections while the worker builds its graph. */
    void arrive(LevelRenderer renderer, CameraRenderState camera, int fov, ChunkLoadingRenderState loading) {
        SectionOcclusionGraph graph = renderer.sectionOcclusionGraph();
        clear();
        previous = ((SceneOcclusionAccess) graph).wormholes$fullUpdateTask();
        graph.invalidate();
        graph.update(camera, fov, loading);
        area = camera.isFrustumCaptured ? null : renderer.viewArea();
    }

    void clear() {
        area = null;
        previous = null;
        incoming = null;
        retriedEmptyGraph = false;
    }

    /** Fills the section lists of the renderer; false when there is no arrival or the game's graph has taken over. */
    boolean draw(LevelRenderer renderer, Camera camera) {
        if (area == null || renderer.viewArea() != area) {
            return false;
        }
        SectionOcclusionGraph graph = renderer.sectionOcclusionGraph();
        renderer.clearVisibleSections();
        Frustum frustum = camera.getCullFrustum();
        // A reversal can find the outgoing job still in flight. Vanilla schedules the replacement
        // on its next graph update. Only a job started after this crossing can retire the fallback.
        if (incoming == null) {
            Future<?> task = ((SceneOcclusionAccess) graph).wormholes$fullUpdateTask();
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
        sweep(frustum, camera.position(), renderer.visibleSections(), renderer.nearbyVisibleSections());
        return true;
    }

    // A successful graph can predate the first uploads. Retain vanilla's cold build requests
    // and bridge one more discovery only if the resident view already has terrain to draw.
    private boolean keepPreparedTerrain(LevelRenderer renderer, Frustum frustum, Vec3 camera) {
        ObjectArrayList<SectionRenderDispatcher.RenderSection> visible = renderer.visibleSections();
        for (SectionRenderDispatcher.RenderSection section : visible) {
            if (section.getSectionMesh().hasRenderableLayers()) {
                return false;
            }
        }
        ObjectArrayList<SectionRenderDispatcher.RenderSection> prepared = new ObjectArrayList<>();
        ObjectArrayList<SectionRenderDispatcher.RenderSection> nearby = new ObjectArrayList<>();
        sweep(frustum, camera, prepared, nearby);
        prepared.removeIf(section -> !section.getSectionMesh().hasRenderableLayers());
        if (prepared.isEmpty()) {
            return false;
        }
        nearby.removeIf(section -> !section.getSectionMesh().hasRenderableLayers());
        visible.addAll(prepared);
        renderer.nearbyVisibleSections().addAll(nearby);
        return true;
    }

    private void sweep(Frustum frustum, Vec3 camera, ObjectArrayList<SectionRenderDispatcher.RenderSection> visible,
                       ObjectArrayList<SectionRenderDispatcher.RenderSection> nearby) {
        SectionSweep.collect(area, new Frustum(frustum).offsetToFullyIncludeCameraCube(CAMERA_CUBE), null, camera, visible, nearby);
    }
}
