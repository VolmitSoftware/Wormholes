package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.CoordinateSectionVisitor;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.DeferredTaskList;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.TaskCollectingTree;
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.CullType;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.minecraft.core.SectionPos;

final class SodiumTaskSweep implements CoordinateSectionVisitor {
    private final SodiumPortalSections sections;
    private final TaskCollectingTree tasks;
    private final Viewport facing;
    private final CameraTransform camera;
    private final float distance;
    private boolean complete = true;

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
    static Work collect(SodiumPortalSections sections, Viewport viewport, float distance, Viewport facing) {
        SodiumTaskSweep sweep = new SodiumTaskSweep(sections, viewport, distance, facing);
        sweep.traverse(viewport, distance);
        if ((Object) sweep.tasks instanceof SodiumFirstBuilds builds && builds.wormholes$firstBuildsFirst() && builds.wormholes$firstBuilds() == 0) {
            sections.wormholes$firstBuildsPending(false);
        }
        return new Work(sweep.tasks.getPendingTaskLists(), sweep.complete);
    }

    @Override
    public void visit(int x, int y, int z) {
        RenderSection section = sections.wormholes$storage().getConsistent(SectionPos.asLong(x, y, z));
        if (section == null || section.isDisposed() || !withinDistance(section)) {
            return;
        }
        // Once any build is outstanding, keep collecting tasks but skip further readiness checks.
        if (section.getPendingUpdate() != 0) {
            complete = false;
            tasks.visit(section, facing.isBoxVisible(section.getCenterX(), section.getCenterY(), section.getCenterZ()));
        } else if (complete) {
            complete = ((SodiumArrivalSection) section).wormholes$terrainComplete();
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

    record Work(DeferredTaskList pending, boolean complete) {
    }
}
