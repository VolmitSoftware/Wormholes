package art.arcane.optics.gravity;

import art.arcane.optics.crossing.GravityEase;

/**
 * The gravity state last sent to a player about itself.
 */
public interface GravitySelf {
    GravityEase opticsSentGravity();

    void opticsSentGravity(GravityEase ease);
}
