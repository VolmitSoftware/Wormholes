package art.arcane.wormholes.modded.client.render;

/**
 * The shader pipeline a view's sky and clouds are drawn under. A shader pack picks its sky programs by the stage being
 * drawn, tilts the sun's path, and can hide the vanilla sun and moon; without a pack none of that applies.
 */
public interface PortalSkyPass {
    PortalSkyPass PLAIN = new PortalSkyPass() {
        @Override
        public void stage(Stage stage) {
        }

        @Override
        public float sunPathRotation() {
            return 0.0F;
        }

        @Override
        public boolean sun() {
            return true;
        }

        @Override
        public boolean moon() {
            return true;
        }
    };

    void stage(Stage stage);

    /** Degrees the sun, moon and stars are turned about the south axis. */
    float sunPathRotation();

    boolean sun();

    boolean moon();

    enum Stage {
        CUSTOM_SKY,
        SKY,
        SUNSET,
        SUN,
        MOON,
        STARS,
        VOID,
        CLOUDS,
        NONE
    }
}
