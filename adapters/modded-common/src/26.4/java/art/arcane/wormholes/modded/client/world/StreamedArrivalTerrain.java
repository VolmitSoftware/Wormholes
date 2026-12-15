package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.RotatingSectionStorage;
import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

/**
 * Builds a resident level's vanilla terrain around the arrival point while the portal view is drawn from streamed
 * meshes. Without it the level's own renderer has never compiled a section when the crossing installs it, and the
 * first frames on the far side show only fog.
 */
final class StreamedArrivalTerrain {
    static final int RECOVERY_TICKS = 40;

    private int lastTick;
    private ViewArea lastArea;
    private SectionUpdateTracker lastUpdates;

    void prepare(ClientLevel level, LevelRenderer renderer, SectionUpdateTracker updates, Vec3 camera) {
        if (updates == null) {
            lastUpdates = null;
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (renderer.viewArea() == null || renderer.sectionRenderDispatcher() == null) {
            renderer.invalidateCompiledGeometry(level, minecraft.options, minecraft.gameRenderer.mainCamera(), minecraft.getBlockColors());
        }
        ViewArea viewArea = renderer.viewArea();
        SectionRenderDispatcher dispatcher = renderer.sectionRenderDispatcher();
        if (viewArea == null || dispatcher == null || minecraft.player == null) {
            lastArea = null;
            return;
        }
        SectionPos cameraSection = SectionPos.of(camera);
        boolean moved = viewArea.repositionCamera(cameraSection);
        dispatcher.setCameraPosition(camera);
        // A shader reload can replace either store between two frames of the same tick.
        int tick = minecraft.player.tickCount;
        if (moved || tick != lastTick || viewArea != lastArea || updates != lastUpdates) {
            updates.repositionCamera(cameraSection);
            rebuild(level, viewArea, updates);
            lastArea = viewArea;
            lastUpdates = updates;
            lastTick = tick;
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
        if (remaining % 4 != 0) {
            return true;
        }
        ViewArea area = minecraft.levelRenderer.viewArea();
        SectionUpdateTracker updates = ((ArrivalExtractorAccess) minecraft.levelExtractor).wormholes$arrivalUpdates();
        if (area == null || updates == null) {
            return true;
        }
        SectionPos eye = SectionPos.of(minecraft.player.getEyePosition());
        return new Scan(minecraft.level, area.getSections(), updates, remaining).around(eye);
    }

    static void rebuild(ClientLevel level, ViewArea area, SectionUpdateTracker updates) {
        var grid = area.getSections();
        new Scan(level, grid, updates, 0).around(grid.centerSectionPos());
    }

    private static final class Scan {
        private final ClientLevel level;
        private final RotatingSectionStorage<RenderSection> grid;
        private final SectionUpdateTracker updates;
        private final int recovery;
        private final int firstSection;
        private RenderRegionCache regions;
        private boolean waiting;

        Scan(ClientLevel level, RotatingSectionStorage<RenderSection> grid, SectionUpdateTracker updates, int recovery) {
            this.level = level;
            this.grid = grid;
            this.updates = updates;
            this.recovery = recovery;
            this.firstSection = level.getMinSectionY();
        }

        boolean around(SectionPos eye) {
            int radius = recovery > 0 ? Math.min(1, grid.radius()) : grid.radius();
            int[] heights = heights(eye.y());
            // Visit the landing column first, then each square perimeter exactly once. The 26.4 storage
            // iterator misses its last slot and its backing order changes as the view rotates.
            for (int ring = 0; ring <= radius; ring++) {
                for (int dx = -ring; dx <= ring; dx++) {
                    int step = Math.abs(dx) == ring ? 1 : 2 * ring;
                    for (int dz = -ring; dz <= ring; dz += step) {
                        column(eye.x() + dx, eye.z() + dz, heights);
                    }
                }
            }
            return waiting;
        }

        private int[] heights(int eye) {
            int first = Math.clamp(eye, grid.minY(), grid.maxY());
            int min = recovery > 0 ? Math.max(grid.minY(), first - 1) : grid.minY();
            int max = recovery > 0 ? Math.min(grid.maxY(), first + 1) : grid.maxY();
            int[] order = new int[max - min + 1];
            order[0] = first;
            for (int distance = 1, i = 1; i < order.length; distance++) {
                if (first - distance >= min) {
                    order[i++] = first - distance;
                }
                if (first + distance <= max) {
                    order[i++] = first + distance;
                }
            }
            return order;
        }

        private void column(int x, int z, int[] heights) {
            // hasAllNeighbors checks only the eight *other* columns and their lighting.
            var chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
            if (chunk == null) {
                waiting = true;
                return;
            }
            var blocks = chunk.getSections();
            boolean checked = false;
            boolean lit = false;
            for (int y : heights) {
                long node = SectionPos.asLong(x, y, z);
                RenderSection section = grid.getValue(x, y, z);
                if (section == null || section.getSectionNode() != node) {
                    waiting = true;
                    continue;
                }
                var mesh = section.getSectionMesh();
                boolean missing = mesh == CompiledSectionMesh.UNCOMPILED;
                if (recovery > 0 && !missing) {
                    continue;
                }
                var state = updates.getDirtyState(node);
                if (state == null || !missing && !state.isDirty() || section.hasCompileTaskScheduled()) {
                    waiting |= missing;
                    continue;
                }
                int index = y - firstSection;
                if (index < 0 || index >= blocks.length) {
                    waiting = true;
                    continue;
                }
                if ((missing || mesh == CompiledSectionMesh.EMPTY) && blocks[index].hasOnlyAir()) {
                    // Match SectionOcclusionGraph. A formerly drawn mesh must still go through the dispatcher
                    // to release its buffers when a player removes the last block.
                    if (!missing || section.sectionMesh.compareAndSet(CompiledSectionMesh.UNCOMPILED, CompiledSectionMesh.EMPTY)) {
                        section.updateUploadTime();
                        state.setNotDirty();
                    }
                    continue;
                }
                waiting |= missing;
                if (!checked) {
                    lit = updates.hasAllNeighbors(level, node);
                    checked = true;
                }
                if (lit || recovery > 0 && recovery <= RECOVERY_TICKS / 2) {
                    if (regions == null) {
                        regions = new RenderRegionCache();
                    }
                    section.compileAsync(regions.createRegion(level, node));
                    // Keep provisional meshes dirty until their light and neighbour updates arrive.
                    if (lit) {
                        state.setNotDirty();
                    } else {
                        state.setDirty(false);
                    }
                }
            }
        }
    }
}
