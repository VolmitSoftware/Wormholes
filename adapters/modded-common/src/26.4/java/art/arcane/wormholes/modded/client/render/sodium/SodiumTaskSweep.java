package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.CoordinateSectionVisitor;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.DeferredTaskList;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.TaskCollectingTree;
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.CullType;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.minecraft.core.SectionPos;

import java.util.ArrayList;
import java.util.List;

final class SodiumTaskSweep implements CoordinateSectionVisitor {
    private final SodiumPortalSections sections;
    private final TaskCollectingTree tasks;
    private final Viewport facing;
    private final CameraTransform camera;
    private final float distance;
    private List<SodiumArrivalSection> unfinished;

    private SodiumTaskSweep(SodiumPortalSections sections, Viewport viewport, float distance, Viewport facing) {
        this.sections = sections;
        this.facing = facing;
        camera = viewport.getTransform();
        this.distance = distance;
        tasks = new TaskCollectingTree(viewport, distance, SodiumLayers.nextFrame(), CullType.WIDE, sections.wormholes$level());
        if ((Object) tasks instanceof SodiumFirstBuilds builds) {
            builds.wormholes$firstBuildsFirst(sections.wormholes$firstBuildsPending());
        }
    }

    /**
     * The tasks of every dirty section within the distance, nearest first and those inside {@code facing}, the frustum of
     * the camera that will draw them, ahead of the rest. While the terrain is arriving, first builds go ahead of every
     * rebuild, until a sweep finds no section left unbuilt.
     */
    static DeferredTaskList pending(SodiumPortalSections sections, Viewport viewport, float distance, Viewport facing) {
        SodiumTaskSweep sweep = new SodiumTaskSweep(sections, viewport, distance, facing);
        sweep.traverse(viewport, distance);
        if ((Object) sweep.tasks instanceof SodiumFirstBuilds builds && builds.wormholes$firstBuildsFirst() && builds.wormholes$firstBuilds() == 0) {
            sections.wormholes$firstBuildsPending(false);
        }
        return sweep.tasks.getPendingTaskLists();
    }

    /**
     * Every section within the distance that is not finished: unbuilt, dirty, or with a build or sort still on its way to
     * the GPU, with the tasks of those that are dirty.
     */
    static Work arrival(SodiumPortalSections sections, Viewport viewport, float distance) {
        SodiumTaskSweep sweep = new SodiumTaskSweep(sections, viewport, distance, viewport);
        sweep.unfinished = new ArrayList<>();
        sweep.traverse(viewport, distance);
        return new Work(sweep.tasks.getPendingTaskLists(), sweep.unfinished);
    }

    @Override
    public void visit(int x, int y, int z) {
        RenderSection section = sections.wormholes$storage().getConsistent(SectionPos.asLong(x, y, z));
        if (section == null || section.isDisposed() || !withinDistance(section)) {
            return;
        }
        if (unfinished != null && !((SodiumArrivalSection) section).wormholes$terrainComplete()) {
            unfinished.add((SodiumArrivalSection) section);
        }
        if (section.getPendingUpdate() != 0) {
            tasks.visit(section, facing.isBoxVisible(section.getCenterX(), section.getCenterY(), section.getCenterZ()));
        }
    }

    private void traverse(Viewport viewport, float distance) {
        sections.wormholes$arrivalSections().prepareForTraversal();
        sections.wormholes$arrivalSections().traverse(this, viewport, distance, false);
    }

    private boolean withinDistance(RenderSection section) {
        int x = (section.getChunkX() << 4) - camera.intX;
        int y = (section.getChunkY() << 4) - camera.intY;
        int z = (section.getChunkZ() << 4) - camera.intZ;
        float nearestX = nearestToZero(x - 1, x + 17) - camera.fracX;
        float nearestY = nearestToZero(y - 1, y + 17) - camera.fracY;
        float nearestZ = nearestToZero(z - 1, z + 17) - camera.fracZ;
        return nearestX * nearestX + nearestZ * nearestZ < distance * distance && Math.abs(nearestY) < distance;
    }

    private static int nearestToZero(int min, int max) {
        return min > 0 ? min : Math.min(max, 0);
    }

    record Work(DeferredTaskList pending, List<SodiumArrivalSection> unfinished) {
        boolean complete() {
            return pending.isEmpty() && unfinished.isEmpty();
        }
    }
}
