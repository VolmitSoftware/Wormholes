package art.arcane.wormholes.modded.client.render.stencil;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Vector4dc;

/** Finds the loaded sections a frustum shows, without the occlusion graph, which belongs to one camera. */
final class SectionSweep {
    private static final int BAND_SECTIONS = 4;
    private static final double NEARBY_BLOCKS = 32.0D;

    private final ViewArea area;
    private final Frustum frustum;
    private final Vector4dc plane;
    private final Vec3 camera;
    private final ObjectArrayList<SectionRenderDispatcher.RenderSection> visible;
    private final ObjectArrayList<SectionRenderDispatcher.RenderSection> nearby;

    private SectionSweep(ViewArea area, Frustum frustum, Vector4dc plane, Vec3 camera,
                         ObjectArrayList<SectionRenderDispatcher.RenderSection> visible, ObjectArrayList<SectionRenderDispatcher.RenderSection> nearby) {
        this.area = area;
        this.frustum = frustum;
        this.plane = plane;
        this.camera = camera;
        this.visible = visible;
        this.nearby = nearby;
    }

    /** Adds what {@code frustum} shows to both lists, nearest first. Without a {@code plane} it is the main view, not a layer. */
    static void collect(ViewArea area, Frustum frustum, Vector4dc plane, Vec3 camera,
                        ObjectArrayList<SectionRenderDispatcher.RenderSection> visible, ObjectArrayList<SectionRenderDispatcher.RenderSection> nearby) {
        new SectionSweep(area, frustum, plane, camera, visible, nearby).columns();
        SectionOrder.sort(visible, section -> section.getBoundingBox().getCenter().distanceToSqr(camera));
        SectionOrder.sort(nearby, section -> section.getBoundingBox().getCenter().distanceToSqr(camera));
    }

    private void columns() {
        SectionPos centre = area.getCameraSectionPos();
        int distance = area.getViewDistance();
        int bottom = area.minSectionY();
        int top = area.maxSectionY();
        if (plane == null) {
            int height = SectionPos.blockToSectionCoord(camera.y);
            int lowest = bottom;
            int highest = top;
            bottom = Math.clamp(height - distance, lowest, highest);
            top = Math.clamp(height + distance, lowest, highest);
        }
        for (int x = centre.x() - distance; x <= centre.x() + distance; x++) {
            for (int z = centre.z() - distance; z <= centre.z() + distance; z++) {
                // A shared area is centred on another camera, so a layer takes its corners too.
                if (plane != null || ChunkTrackingView.isInViewDistance(centre.x(), centre.z(), distance, x, z)) {
                    column(x, z, bottom, top);
                }
            }
        }
    }

    private void column(int x, int z, int bottom, int top) {
        int column = band(x, z, bottom, top);
        if (outside(column)) {
            return;
        }
        for (int low = bottom; low <= top; low += BAND_SECTIONS) {
            int high = Math.min(low + BAND_SECTIONS - 1, top);
            int band = column == FrustumIntersection.INSIDE ? column : band(x, z, low, high);
            if (outside(band)) {
                continue;
            }
            for (int y = low; y <= high; y++) {
                section(x, y, z, band == FrustumIntersection.INSIDE);
            }
        }
    }

    private int band(int x, int z, int low, int high) {
        int minX = SectionPos.sectionToBlockCoord(x);
        int minY = SectionPos.sectionToBlockCoord(low);
        int minZ = SectionPos.sectionToBlockCoord(z);
        int maxY = SectionPos.sectionToBlockCoord(high + 1);
        if (plane != null && ViewTransforms.outside(new AABB(minX, minY, minZ, minX + 16, maxY, minZ + 16), plane)) {
            return FrustumIntersection.OUTSIDE;
        }
        // Mods override the test of single sections.
        if (frustum.getClass() != Frustum.class) {
            return FrustumIntersection.INTERSECT;
        }
        // Minecraft takes an inclusive block box and adds one to each maximum before testing.
        return frustum.cubeInFrustum(new BoundingBox(minX, minY, minZ, minX + 15, maxY - 1, minZ + 15));
    }

    // A box outside the frustum is reported as the index of the plane that rejects it.
    private static boolean outside(int band) {
        return band != FrustumIntersection.INSIDE && band != FrustumIntersection.INTERSECT;
    }

    private void section(int x, int y, int z, boolean inFrustum) {
        SectionRenderDispatcher.RenderSection section = area.getRenderSectionAt(new BlockPos(SectionPos.sectionToBlockCoord(x),
            SectionPos.sectionToBlockCoord(y), SectionPos.sectionToBlockCoord(z)));
        // The area is a ring, so a slot can hold a section from the other side of it.
        if (section == null || section.getSectionNode() != SectionPos.asLong(x, y, z)) {
            return;
        }
        AABB bounds = section.getBoundingBox();
        if (plane != null && ViewTransforms.outside(bounds, plane) || !inFrustum && !frustum.isVisible(bounds)) {
            return;
        }
        boolean near = bounds.distanceToSqr(camera) <= NEARBY_BLOCKS * NEARBY_BLOCKS;
        // The game's own graph can still find a far section hidden, so the main view does not ask for its first build.
        if (plane == null && !near && section.getSectionMesh() == CompiledSectionMesh.UNCOMPILED) {
            return;
        }
        visible.add(section);
        if (near) {
            nearby.add(section);
        }
    }
}
