package art.arcane.wormholes.modded.client.world;

import net.minecraft.client.multiplayer.ClientLevel;

/** Everything needed to draw one level. Engine and atmosphere are each made on first use, because one can be needed without the other. */
public final class LevelScene extends SceneEngine {
    private LevelAtmosphere atmosphere;
    private boolean drawn;

    LevelScene(ClientLevel level) {
        super(level);
    }

    public LevelAtmosphere atmosphere() {
        if (atmosphere == null) {
            atmosphere = LevelAtmosphere.create(level());
        }
        return atmosphere;
    }

    void atmosphere(LevelAtmosphere next) {
        atmosphere = next;
    }

    void swapAtmosphere(LevelScene other) {
        LevelAtmosphere own = atmosphere;
        atmosphere = other.atmosphere;
        other.atmosphere = own;
    }

    /** Whether anything needed the atmosphere yet. */
    boolean hasAtmosphere() {
        return atmosphere != null;
    }

    /** Notes that this scene drew in this frame. */
    public void drawn() {
        drawn = true;
    }

    /** Whether the scene drew since the last call. */
    boolean finishFrame() {
        boolean finished = drawn;
        drawn = false;
        return finished;
    }

    void closeAtmosphere() {
        if (atmosphere != null) {
            atmosphere.close();
        }
    }
}
