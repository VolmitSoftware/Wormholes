package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;

/**
 * Builds a resident level's vanilla terrain around the arrival point while the portal view is drawn from streamed
 * meshes. Without it the level's own renderer has never compiled a section when the crossing installs it, and the
 * first frames on the far side show only fog.
 */
final class StreamedArrivalTerrain {
    static final int RECOVERY_TICKS = 40;

    private int lastTick;
    private SectionPos center;

    void prepare(ClientLevel level, LevelRenderer renderer, SectionUpdateTracker updates, Vec3 camera) {
        if (renderer.viewArea() == null || renderer.sectionRenderDispatcher() == null) {
            Minecraft minecraft = Minecraft.getInstance();
            renderer.invalidateCompiledGeometry(level, minecraft.options, minecraft.gameRenderer.mainCamera(), minecraft.getBlockColors());
            center = null;
        }
        ViewArea viewArea = renderer.viewArea();
        SectionRenderDispatcher dispatcher = renderer.sectionRenderDispatcher();
        SectionPos cameraSection = SectionPos.of(camera);
        viewArea.repositionCamera(cameraSection);
        dispatcher.setCameraPosition(camera);
        // Scan once per client tick. Upload completed work every frame, including the last frame before crossing.
        int tick = Minecraft.getInstance().player.tickCount;
        if (tick != lastTick || !cameraSection.equals(center)) {
            center = cameraSection;
            lastTick = tick;
            updates.repositionCamera(cameraSection);
            rebuild(level, viewArea, updates);
        }
        dispatcher.lock();
        try {
            dispatcher.uploadTerrainBuffersToGpu();
        } finally {
            dispatcher.unlock();
        }
    }

    // A reset or a cancelled asynchronous build can leave a clean tracker entry with no mesh. Bootstrap
    // just the sections touching the player until the normal visibility graph can take over.
    static boolean recover(Minecraft minecraft, int remaining) {
        ViewArea area = minecraft.levelRenderer.viewArea();
        SectionUpdateTracker updates = ((ArrivalExtractorAccess) minecraft.levelExtractor).wormholes$arrivalUpdates();
        if (area == null || updates == null || remaining % 4 != 0) {
            return true;
        }
        ClientLevel level = minecraft.level;
        SectionPos center = SectionPos.of(minecraft.player.getEyePosition());
        RenderRegionCache regions = new RenderRegionCache();
        boolean waiting = false;
        for (SectionPos pos : SectionPos.cube(center, 1).toList()) {
            var section = area.getRenderSectionAt(pos.origin());
            if (section == null || section.getSectionNode() != pos.asLong() || section.getSectionMesh() != CompiledSectionMesh.UNCOMPILED) {
                continue;
            }
            waiting = true;
            var state = updates.getDirtyState(pos.asLong());
            if (state == null || section.hasCompileTaskScheduled() || !level.hasChunk(pos.x(), pos.z())) {
                continue;
            }
            boolean lit = updates.hasAllNeighbors(level, pos.asLong());
            if (lit || remaining <= RECOVERY_TICKS / 2) {
                section.compileAsync(regions.createRegion(level, pos.asLong()));
                // Keep provisional meshes dirty so light and neighbour updates can replace them.
                if (lit) {
                    state.setNotDirty();
                }
            }
        }
        return waiting;
    }

    // Use the extractor's dirty flags so changes received after the first build reach the arrival mesh too.
    static void rebuild(ClientLevel level, ViewArea area, SectionUpdateTracker updates) {
        RenderRegionCache regions = new RenderRegionCache();
        // In 26.4 the storage iterator stops one slot early. Its own forEach visits the entire backing array.
        area.getSections().forEach(section -> {
            long node = section.getSectionNode();
            var state = updates.getDirtyState(node);
            if (state == null || !state.isDirty() && section.getSectionMesh() != CompiledSectionMesh.UNCOMPILED
                || section.hasCompileTaskScheduled() || !updates.hasAllNeighbors(level, node)) {
                return;
            }
            section.compileAsync(regions.createRegion(level, node));
            state.setNotDirty();
        });
    }
}
