package art.arcane.wormholes.modded.client.render.stencil;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector4dc;

/** Finds the loaded sections a layer shows, without the occlusion graph, which belongs to one camera. */
final class SectionSweep {
    private static final double NEARBY_BLOCKS = 32.0D;

    private SectionSweep() {
    }

    /** Adds what {@code frustum} shows behind {@code plane} to both lists, nearest first. */
    static void collect(ViewArea area, Frustum frustum, Vector4dc plane, Vec3 camera,
                        ObjectArrayList<SectionRenderDispatcher.RenderSection> visible, ObjectArrayList<SectionRenderDispatcher.RenderSection> nearby) {
        for (SectionRenderDispatcher.RenderSection section : area.sections) {
            if (!inArea(area, section.getSectionNode())) {
                continue;
            }
            AABB bounds = section.getBoundingBox();
            if (ViewTransforms.outside(bounds, plane) || !frustum.isVisible(bounds)) {
                continue;
            }
            visible.add(section);
            if (bounds.distanceToSqr(camera) <= NEARBY_BLOCKS * NEARBY_BLOCKS) {
                nearby.add(section);
            }
        }
        SectionOrder.sort(visible, section -> section.getBoundingBox().getCenter().distanceToSqr(camera));
        SectionOrder.sort(nearby, section -> section.getBoundingBox().getCenter().distanceToSqr(camera));
    }

    // Until the area has followed a camera once, some of its sections lie outside of it.
    private static boolean inArea(ViewArea area, long section) {
        SectionPos centre = area.getCameraSectionPos();
        int distance = area.getViewDistance();
        LevelHeightAccessor height = area.getLevelHeightAccessor();
        return Math.abs(SectionPos.x(section) - centre.x()) <= distance && Math.abs(SectionPos.z(section) - centre.z()) <= distance
            && SectionPos.y(section) >= height.getMinSectionY() && SectionPos.y(section) <= height.getMaxSectionY();
    }
}
