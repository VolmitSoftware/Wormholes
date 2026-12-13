package art.arcane.wormholes.modded.client.render;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.Objects;

/** Inputs to the last section sort. An uncropped list depends only on the eye position. */
final class PortalSortView {
    private final Matrix4f projection = new Matrix4f();
    private final Matrix4f rotation = new Matrix4f();
    private Vec3 eye;
    private PortalViewport crop;

    boolean matches(Vec3 position, PortalViewport viewport, Matrix4fc frameProjection, Matrix4fc viewRotation) {
        return position.equals(eye) && Objects.equals(viewport, crop)
            && (viewport == null || projection.equals(frameProjection) && rotation.equals(viewRotation));
    }

    void set(Vec3 position, PortalViewport viewport, Matrix4fc frameProjection, Matrix4fc viewRotation) {
        eye = position;
        crop = viewport;
        if (viewport != null) {
            projection.set(frameProjection);
            rotation.set(viewRotation);
        }
    }
}
