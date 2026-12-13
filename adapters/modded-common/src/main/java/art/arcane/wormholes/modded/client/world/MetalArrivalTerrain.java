package art.arcane.wormholes.modded.client.world;

import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;

/** Warms the sections immediately around a streamed exit before its renderer takes over. */
final class MetalArrivalTerrain {
    private int lastTick;
    private SectionPos center;
    private ViewArea area;

    void prepare(ClientLevel level, LevelRenderer renderer, SectionUpdateTracker updates, Vec3 eye, int tick) {
        ViewArea view = renderer.viewArea();
        SectionRenderDispatcher dispatcher = renderer.sectionRenderDispatcher();
        if (view == null || dispatcher == null || updates == null) {
            return;
        }
        SectionPos next = SectionPos.of(eye);
        if (view != area || tick != lastTick || !next.equals(center)) {
            boolean fresh = view != area;
            area = view;
            lastTick = tick;
            center = next;
            position(view, dispatcher, updates, eye);
            RenderRegionCache regions = new RenderRegionCache();
            // 26.3 cancels the previous compile when another is submitted. Use the extractor's
            // dirty flag to leave queued builds alone while a player waits at the aperture.
            for (SectionPos pos : SectionPos.cube(next, 1).toList()) {
                var section = view.getRenderSectionAt(pos.origin());
                long node = pos.asLong();
                if (section == null || section.getSectionNode() != node) {
                    continue;
                }
                var state = updates.getDirtyState(node);
                if (state == null || !state.isDirty() && (!fresh || section.getSectionMesh() != CompiledSectionMesh.UNCOMPILED)
                    || !updates.hasAllNeighbors(level, node)) {
                    continue;
                }
                section.compileAsync(regions.createRegion(level, node));
                state.setNotDirty();
            }
        }
        upload(dispatcher);
    }

    /** A reset during crossing leaves no prepared mesh. Build just the eye and floor sections for the first frame. */
    static void recover(ClientLevel level, LevelRenderer renderer, SectionUpdateTracker updates, Vec3 eye) {
        ViewArea view = renderer.viewArea();
        SectionRenderDispatcher dispatcher = renderer.sectionRenderDispatcher();
        if (view == null || dispatcher == null || updates == null) {
            return;
        }
        position(view, dispatcher, updates, eye);
        SectionPos head = SectionPos.of(eye);
        SectionPos floor = SectionPos.of(eye.subtract(0, 2, 0));
        RenderRegionCache regions = new RenderRegionCache();
        for (int y = floor.y(); y <= head.y(); y++) {
            SectionPos pos = SectionPos.of(head.x(), y, head.z());
            var section = view.getRenderSectionAt(pos.origin());
            if (section == null || section.getSectionNode() != pos.asLong() || section.getSectionMesh() != CompiledSectionMesh.UNCOMPILED
                || !level.hasChunk(pos.x(), pos.z())) {
                continue;
            }
            var state = updates.getDirtyState(pos.asLong());
            if (state != null) {
                section.compileSync(regions.createRegion(level, pos.asLong()));
                if (updates.hasAllNeighbors(level, pos.asLong())) {
                    state.setNotDirty();
                }
            }
        }
        upload(dispatcher);
    }

    private static void position(ViewArea area, SectionRenderDispatcher dispatcher, SectionUpdateTracker updates, Vec3 eye) {
        SectionPos center = SectionPos.of(eye);
        area.repositionCamera(center);
        dispatcher.setCameraPosition(eye);
        updates.repositionCamera(center);
    }

    private static void upload(SectionRenderDispatcher dispatcher) {
        dispatcher.lock();
        try {
            dispatcher.uploadTerrainBuffersToGpu();
        } finally {
            dispatcher.unlock();
        }
    }
}
