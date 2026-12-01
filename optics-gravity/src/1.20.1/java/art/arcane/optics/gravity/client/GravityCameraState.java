package art.arcane.optics.gravity.client;

/**
 * Minecraft 1.20.1 builds the view matrix from yaw and pitch, so a camera turned by gravity says so and the view is
 * taken from its quaternion instead.
 */
public interface GravityCameraState {
    boolean opticsOriented();
}
