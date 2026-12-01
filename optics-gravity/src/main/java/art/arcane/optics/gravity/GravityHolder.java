package art.arcane.optics.gravity;

import art.arcane.optics.crossing.GravityEase;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.GravityLedger;

/**
 * Per-entity gravity state, mixed into {@link net.minecraft.world.entity.Entity} by the owning copy only. Embedders
 * never use it directly: a caller copy's interface is never applied, so they go through {@link GravityRuntime}.
 */
public interface GravityHolder {
    GravityFrame opticsGravity();

    void opticsGravity(GravityFrame frame);

    GravityLedger opticsGravityLedger();

    void opticsGravityLedger(GravityLedger ledger);

    GravityEase opticsGravityEase();

    void opticsGravityEase(GravityEase ease);
}
