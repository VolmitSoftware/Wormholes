package art.arcane.wormholes.modded.client;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;

/** The view-projection the camera will have after a crossing, for ordering the arrival terrain the camera will face. */
public final class ArrivalFacing {
    private ArrivalFacing() {
    }

    /** The camera rotation Minecraft derives from a yaw and pitch in degrees. */
    public static Quaternionf rotation(float yaw, float pitch) {
        return new Quaternionf().rotationYXZ((float) Math.PI - (float) Math.toRadians(yaw), (float) -Math.toRadians(pitch), 0.0F);
    }

    /** {@code viewRotationProjection} of a camera with {@code rotation}, turned to look along the arrival yaw and pitch. */
    public static Matrix4f matrix(Matrix4fc viewRotationProjection, Quaternionfc rotation, float arrivalYaw, float arrivalPitch) {
        return new Matrix4f(viewRotationProjection).rotate(rotation).rotate(rotation(arrivalYaw, arrivalPitch).conjugate());
    }
}
