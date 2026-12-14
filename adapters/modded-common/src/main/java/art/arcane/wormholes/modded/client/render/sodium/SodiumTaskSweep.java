package art.arcane.wormholes.modded.client.render.sodium;

import it.unimi.dsi.fastutil.longs.LongLists;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.CoordinateSectionVisitor;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.DeferredTaskList;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.TaskCollectingTree;
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.CullType;
import net.caffeinemc.mods.sodium.client.render.chunk.storage.SectionStorage;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.minecraft.core.SectionPos;

final class SodiumTaskSweep implements CoordinateSectionVisitor {
    private final SodiumPortalSections sections;
    private final SectionStorage storage;
    private final Viewport viewport;
    private final Viewport facing;
    private final CameraTransform camera;
    private final float distance;
    private PendingTasks tasks;
    private boolean complete = true;

    private SodiumTaskSweep(SodiumPortalSections sections, Viewport viewport, float distance, Viewport facing) {
        this.sections = sections;
        this.storage = sections.wormholes$storage();
        this.viewport = viewport;
        this.facing = facing;
        camera = viewport.getTransform();
        this.distance = distance;
    }

    /** This sweep only consumes the task heap. Sodium's normal visit also builds a visibility tree
     * that would be discarded here. Keep its priority calculation and first-build hooks. */
    private static final class PendingTasks extends TaskCollectingTree {
        PendingTasks(SodiumPortalSections sections, Viewport viewport, float distance) {
            super(viewport, distance, SodiumLayers.nextFrame(), CullType.WIDE, sections.wormholes$level());
            if ((Object) this instanceof SodiumFirstBuilds builds) {
                builds.wormholes$firstBuildsFirst(sections.wormholes$firstBuildsPending());
            }
        }

        void enqueue(RenderSection section, int update, boolean visible) {
            addPendingSection(section, update, visible);
        }
    }

    /**
     * The tasks of every dirty section within the distance, nearest first and those inside {@code facing}, the frustum of
     * the camera that will draw them, ahead of the rest. While the terrain is arriving, first builds go ahead of every
     * rebuild, until a sweep finds no section left unbuilt.
     */
    static Work collect(SodiumPortalSections sections, Viewport viewport, float distance, Viewport facing) {
        SodiumTaskSweep sweep = new SodiumTaskSweep(sections, viewport, distance, facing);
        SodiumTerrainTraversal.arrival(sections.wormholes$arrivalSections(), sweep, viewport, distance);
        // Uploads in flight still affect readiness, but only a dirty section needs a priority tree.
        if (sweep.tasks == null) {
            sections.wormholes$firstBuildsPending(false);
            return new Work(DeferredTaskList.createHeapCopyOf(LongLists.EMPTY_LIST, 0, 0), sweep.complete);
        }
        if ((Object) sweep.tasks instanceof SodiumFirstBuilds builds && builds.wormholes$firstBuildsFirst() && builds.wormholes$firstBuilds() == 0) {
            sections.wormholes$firstBuildsPending(false);
        }
        return new Work(sweep.tasks.getPendingTaskLists(), sweep.complete);
    }

    @Override
    public void visit(int x, int y, int z) {
        if (!withinDistance(x, y, z)) {
            return;
        }
        RenderSection section = storage.getConsistent(SectionPos.asLong(x, y, z));
        if (section == null || section.isDisposed()) {
            return;
        }
        // Once any build is outstanding, keep collecting tasks but skip further readiness checks.
        int update = section.getPendingUpdate();
        if (update != 0) {
            complete = false;
            if (tasks == null) {
                tasks = new PendingTasks(sections, viewport, distance);
            }
            tasks.enqueue(section, update, facing.isBoxVisible(section.getCenterX(), section.getCenterY(), section.getCenterZ()));
        } else if (complete) {
            complete = ((SodiumArrivalSection) section).wormholes$terrainComplete();
        }
    }

    private boolean withinDistance(int sectionX, int sectionY, int sectionZ) {
        int x = (sectionX << 4) - camera.intX;
        int y = (sectionY << 4) - camera.intY;
        int z = (sectionZ << 4) - camera.intZ;
        float nearestX = nearestToZero(x - 1, x + 17) - camera.fracX;
        float nearestY = nearestToZero(y - 1, y + 17) - camera.fracY;
        float nearestZ = nearestToZero(z - 1, z + 17) - camera.fracZ;
        return nearestX * nearestX + nearestZ * nearestZ < distance * distance && Math.abs(nearestY) < distance;
    }

    private static int nearestToZero(int min, int max) {
        return min > 0 ? min : Math.min(max, 0);
    }

    record Work(DeferredTaskList pending, boolean complete) {
    }
}
