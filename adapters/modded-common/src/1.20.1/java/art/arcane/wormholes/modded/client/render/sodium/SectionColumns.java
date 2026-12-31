package art.arcane.wormholes.modded.client.render.sodium;

import me.jellysquid.mods.sodium.client.render.chunk.RenderSection;
import me.jellysquid.mods.sodium.client.render.viewport.CameraTransform;
import me.jellysquid.mods.sodium.client.render.viewport.Viewport;

/**
 * Frustum visibility of whole section columns around the camera, tested once per column on first use. A column's
 * box holds every in-range section box of the column, so a hidden column hides all of them and their own tests are
 * skipped.
 */
final class SectionColumns {
    private static final int SECTION_SIZE = 16;
    private static final byte UNKNOWN = 0;
    private static final byte VISIBLE = 1;
    private static final byte HIDDEN = 2;
    private final Viewport viewport;
    private final int cameraX;
    private final int cameraY;
    private final int cameraZ;
    private final int radius;
    private final int span;
    private final float halfHeight;
    private final byte[] states;

    SectionColumns(Viewport viewport, float distance) {
        this.viewport = viewport;
        CameraTransform camera = viewport.getTransform();
        cameraX = camera.intX >> 4;
        cameraY = camera.intY;
        cameraZ = camera.intZ >> 4;
        radius = (int) Math.ceil(distance / SECTION_SIZE) + 2;
        span = radius * 2 + 1;
        halfHeight = distance + SECTION_SIZE * 2;
        states = new byte[span * span];
    }

    boolean visible(RenderSection section) {
        int x = section.getChunkX() - cameraX + radius;
        int z = section.getChunkZ() - cameraZ + radius;
        if (x < 0 || z < 0 || x >= span || z >= span) {
            return true;
        }
        int index = x * span + z;
        byte state = states[index];
        if (state == UNKNOWN) {
            state = viewport.isBoxVisible(section.getCenterX(), cameraY, section.getCenterZ(), 9.125F, halfHeight, 9.125F) ? VISIBLE : HIDDEN;
            states[index] = state;
        }
        return state == VISIBLE;
    }
}
