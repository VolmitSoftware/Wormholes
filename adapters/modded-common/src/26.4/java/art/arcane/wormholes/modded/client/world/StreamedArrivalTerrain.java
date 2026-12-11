package art.arcane.wormholes.modded.client.world;

import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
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
    private final LongOpenHashSet pending = new LongOpenHashSet();
    private SectionPos center;

    /** Returns true when this call created the renderer's section store. */
    boolean prepare(ClientLevel level, LevelRenderer renderer, Vec3 camera) {
        boolean created = false;
        if (renderer.viewArea() == null || renderer.sectionRenderDispatcher() == null) {
            Minecraft minecraft = Minecraft.getInstance();
            renderer.invalidateCompiledGeometry(level, minecraft.options, minecraft.gameRenderer.mainCamera(), minecraft.getBlockColors());
            center = null;
            created = true;
        }
        ViewArea viewArea = renderer.viewArea();
        SectionRenderDispatcher dispatcher = renderer.sectionRenderDispatcher();
        SectionPos cameraSection = SectionPos.of(camera);
        viewArea.repositionCamera(cameraSection);
        dispatcher.setCameraPosition(camera);
        if (!cameraSection.equals(center)) {
            center = cameraSection;
            pending.clear();
            for (SectionRenderDispatcher.RenderSection section : viewArea.getSections()) {
                if (section.getSectionMesh() == CompiledSectionMesh.UNCOMPILED) {
                    pending.add(section.getSectionNode());
                }
            }
        }
        ClientChunkCache chunks = level.getChunkSource();
        RenderRegionCache regions = new RenderRegionCache();
        LongIterator iterator = pending.iterator();
        while (iterator.hasNext()) {
            long node = iterator.nextLong();
            SectionRenderDispatcher.RenderSection section = viewArea.getRenderSectionAt(SectionPos.of(node).origin());
            if (section == null || section.getSectionNode() != node || section.getSectionMesh() != CompiledSectionMesh.UNCOMPILED) {
                iterator.remove();
                continue;
            }
            if (section.hasCompileTaskScheduled() || !neighborsLoaded(chunks, node)) {
                continue;
            }
            section.compileAsync(regions.createRegion(level, node));
        }
        dispatcher.lock();
        try {
            dispatcher.uploadTerrainBuffersToGpu();
        } finally {
            dispatcher.unlock();
        }
        return created;
    }

    private static boolean neighborsLoaded(ClientChunkCache chunks, long node) {
        int chunkX = SectionPos.x(node);
        int chunkZ = SectionPos.z(node);
        for (int x = chunkX - 1; x <= chunkX + 1; x++) {
            for (int z = chunkZ - 1; z <= chunkZ + 1; z++) {
                if (!chunks.hasChunk(x, z)) {
                    return false;
                }
            }
        }
        return true;
    }
}
