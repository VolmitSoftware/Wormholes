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
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

import java.util.BitSet;

/**
 * Builds a resident level's vanilla terrain around the arrival point while the portal view is drawn from streamed
 * meshes. Without it the level's own renderer has never compiled a section when the crossing installs it, and the
 * first frames on the far side show only fog.
 */
final class StreamedArrivalTerrain {
    static final int RECOVERY_TICKS = 40;

    private static final long[] LANDING = columns(1);
    private final BitSet ready = new BitSet();
    private long[] order;
    private long revision;
    private SectionPos center;
    private int lastTick;
    private boolean deferred;
    private RenderRegionCache copies;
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
        boolean refresh = moved || tick != lastTick || viewArea != lastArea || updates != lastUpdates
            || updates instanceof ArrivalTerrainUpdates tracker && tracker.wormholes$terrainRevision() != revision;
        if (refresh || deferred) {
            // The vanilla queue searches every pending task when choosing the next mesh. Keep enough
            // work for the free builders, with at least a 3x3 landing area even under pressure.
            int height = viewArea.getSections().height();
            int available = Math.max(LANDING.length, dispatcher.getFreeBufferCount()) * height - dispatcher.getCompileQueueSize();
            if (refresh) {
                updates.repositionCamera(cameraSection);
                if (moved) {
                    ready.clear();
                }
                copies = null;
                lastTick = tick;
            }
            if (refresh || available >= height) {
                deferred = rebuild(level, viewArea, updates, available);
            }
        }
        dispatcher.lock();
        try {
            dispatcher.uploadTerrainBuffersToGpu();
        } finally {
            dispatcher.unlock();
        }
    }

    // Section copies may be shared by several refills of one tick, never with a later world state.
    void endTick() {
        copies = null;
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
        var grid = area.getSections();
        return new Scan(minecraft.level, grid, updates, remaining).around(eye, null, grid.radius() == 0 ? columns(0) : LANDING);
    }

    boolean rebuild(ClientLevel level, ViewArea area, SectionUpdateTracker updates, int available) {
        var grid = area.getSections();
        SectionPos eye = grid.centerSectionPos();
        // Reuse only completed columns. Missing columns, pending lighting and cancelled worker jobs
        // must be revisited even when the world hasn't signalled another edit.
        var tracker = updates instanceof ArrivalTerrainUpdates tracked ? tracked : null;
        long current = tracker == null ? revision + 1 : tracker.wormholes$terrainRevision();
        if (area != lastArea) {
            order = columns(grid.radius());
        }
        if (area != lastArea || updates != lastUpdates || !eye.equals(center) || tracker == null || current < revision) {
            ready.clear();
            copies = null;
        } else if (revision != current) {
            // An edit also invalidates any cached neighbour copies for still-pending builds.
            copies = null;
            for (int slot = ready.nextSetBit(0); slot >= 0; slot = ready.nextSetBit(slot + 1)) {
                long offset = order[slot];
                if (!tracker.wormholes$columnUnchanged(eye.x() + ChunkPos.getX(offset), eye.z() + ChunkPos.getZ(offset), revision)) {
                    ready.clear(slot);
                }
            }
        }
        lastArea = area;
        lastUpdates = updates;
        revision = current;
        center = eye;
        var scan = new Scan(level, grid, updates, 0);
        scan.available = available;
        scan.regions = copies;
        scan.around(eye, ready, order);
        copies = scan.deferred ? scan.regions : null;
        return scan.deferred;
    }

    // Each build copies its eight neighbours. Walk 3x3 groups in a spiral to reuse those
    // copies within a batch. Store offsets so moving the camera needs no new traversal plan.
    static long[] columns(int radius) {
        int width = radius * 2 + 1;
        long[] order = new long[width * width];
        int slot = 1; // The origin is always the first column.
        for (var tile : BlockPos.spiralAround(BlockPos.ZERO, (radius + 1) / 3, Direction.EAST, Direction.SOUTH)) {
            int x = tile.getX() * 3;
            int z = tile.getZ() * 3;
            for (int dx = Math.max(-radius, x - 1); dx <= Math.min(radius, x + 1); dx++) {
                for (int dz = Math.max(-radius, z - 1); dz <= Math.min(radius, z + 1); dz++) {
                    if (dx != 0 || dz != 0) {
                        order[slot++] = ChunkPos.pack(dx, dz);
                    }
                }
            }
        }
        return order;
    }

    private static final class Scan {
        private final ClientLevel level;
        private final RotatingSectionStorage<RenderSection> grid;
        private final SectionUpdateTracker updates;
        private final int recovery;
        private final int firstSection;
        private RenderRegionCache regions;
        private int available;
        private boolean deferred;

        Scan(ClientLevel level, RotatingSectionStorage<RenderSection> grid, SectionUpdateTracker updates, int recovery) {
            this.level = level;
            this.grid = grid;
            this.updates = updates;
            this.recovery = recovery;
            this.firstSection = level.getMinSectionY();
        }

        boolean around(SectionPos eye, BitSet ready, long[] order) {
            int slot = ready == null ? 0 : ready.nextClearBit(0);
            if (slot == order.length) {
                return false;
            }
            boolean waiting = false;
            int[] heights = heights(eye.y());
            while (slot < order.length) {
                if (slot >= LANDING.length && available < grid.height()) {
                    deferred = true;
                    return true;
                }
                long offset = order[slot];
                if (!columnReady(eye.x() + ChunkPos.getX(offset), eye.z() + ChunkPos.getZ(offset), heights)) {
                    waiting = true;
                } else if (ready != null) {
                    ready.set(slot);
                }
                slot = ready == null ? slot + 1 : ready.nextClearBit(slot + 1);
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

        private boolean columnReady(int x, int z, int[] heights) {
            // hasAllNeighbors checks only the eight *other* columns and their lighting.
            var chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
            if (chunk == null) {
                return false;
            }
            boolean complete = true;
            var blocks = chunk.getSections();
            boolean checked = false;
            boolean lit = false;
            for (int y : heights) {
                long node = SectionPos.asLong(x, y, z);
                RenderSection section = grid.getValue(x, y, z);
                if (section == null || section.getSectionNode() != node) {
                    complete = false;
                    continue;
                }
                var mesh = section.getSectionMesh();
                boolean missing = mesh == CompiledSectionMesh.UNCOMPILED;
                if (recovery > 0 && !missing) {
                    continue;
                }
                var state = updates.getDirtyState(node);
                if (state == null || section.hasCompileTaskScheduled()) {
                    complete = false;
                    continue;
                }
                if (!missing && !state.isDirty()) {
                    continue;
                }
                int index = y - firstSection;
                if (index < 0 || index >= blocks.length) {
                    complete = false;
                    continue;
                }
                if ((missing || mesh == CompiledSectionMesh.EMPTY) && blocks[index].hasOnlyAir()) {
                    // Match SectionOcclusionGraph. A formerly drawn mesh must still go through the dispatcher
                    // to release its buffers when a player removes the last block.
                    if (!missing || section.sectionMesh.compareAndSet(CompiledSectionMesh.UNCOMPILED, CompiledSectionMesh.EMPTY)) {
                        section.updateUploadTime();
                        state.setNotDirty();
                    } else {
                        complete = false;
                    }
                    continue;
                }
                complete = false;
                if (!checked) {
                    lit = level.getLightEngine().lightOnInColumn(SectionPos.getZeroNode(node)) && updates.hasAllNeighbors(level, node);
                    checked = true;
                }
                if (lit || recovery > 0 && recovery <= RECOVERY_TICKS / 2) {
                    if (regions == null) {
                        regions = new RenderRegionCache();
                    }
                    section.compileAsync(regions.createRegion(level, node));
                    available--;
                    // Keep provisional meshes dirty until their light and neighbour updates arrive.
                    if (lit) {
                        state.setNotDirty();
                    } else {
                        state.setDirty(false);
                    }
                }
            }
            return complete;
        }
    }
}
