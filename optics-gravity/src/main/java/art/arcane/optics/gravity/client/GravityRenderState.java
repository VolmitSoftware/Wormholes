package art.arcane.optics.gravity.client;

import org.joml.Quaternionf;

/**
 * The eased model rotation carried by an entity render state; null in the world frame.
 */
public interface GravityRenderState {
    Quaternionf opticsModelRotation();

    void opticsModelRotation(Quaternionf rotation);
}
