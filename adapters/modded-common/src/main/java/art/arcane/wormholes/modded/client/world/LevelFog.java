package art.arcane.wormholes.modded.client.world;

/** The fog of one level, kept here while another level's fog is the live one. */
final class LevelFog {
    private static LevelFog live;

    private AtmosphereState kept = AtmosphereState.FRESH;

    /** Fog for the level whose values the game uses now. */
    static LevelFog installed() {
        live = new LevelFog();
        return live;
    }

    FogScope open() {
        LevelFog outer = live;
        AtmosphereState remembered = AtmosphereState.live();
        if (outer != null) {
            // A view back into the outer level continues from the values that level draws with now.
            outer.kept = remembered;
        }
        kept.apply();
        live = this;
        return () -> {
            kept = AtmosphereState.live();
            remembered.apply();
            live = outer;
        };
    }

    /** Makes this the live fog for good. The fog it replaces keeps the values it had. */
    void takeOver() {
        if (live != null) {
            live.kept = AtmosphereState.live();
        }
        kept.apply();
        live = this;
    }
}
