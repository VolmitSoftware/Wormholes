package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.mixin.client.SceneAtmosphereAccess;
import art.arcane.wormholes.modded.mixin.client.SceneFogAccess;
import net.minecraft.client.renderer.fog.environment.AtmosphericFogEnvironment;
import net.minecraft.client.renderer.fog.environment.FogEnvironment;

/** The fog value vanilla eases from frame to frame, which would otherwise carry over from one level into the next. */
record AtmosphereState(float rainFog) {
    static final AtmosphereState FRESH = new AtmosphereState(0.0F);

    static AtmosphereState live() {
        SceneAtmosphereAccess environment = environment();
        return environment == null ? FRESH : new AtmosphereState(environment.wormholes$rainFogMultiplier());
    }

    void apply() {
        SceneAtmosphereAccess environment = environment();
        if (environment != null) {
            environment.wormholes$rainFogMultiplier(rainFog);
        }
    }

    private static SceneAtmosphereAccess environment() {
        for (FogEnvironment environment : SceneFogAccess.wormholes$environments()) {
            if (environment instanceof AtmosphericFogEnvironment) {
                return (SceneAtmosphereAccess) environment;
            }
        }
        return null;
    }
}
