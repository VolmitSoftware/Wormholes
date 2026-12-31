package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.mixin.client.SceneFogAccess;
import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;

/** The fog vanilla fades from biome to biome, which would otherwise carry over from one level into the next. */
record AtmosphereState(float red, float green, float blue, int targetBiome, int previousBiome, long biomeChanged, float start, float end,
                       FogShape shape, float[] shaderColor) {
    static final AtmosphereState FRESH = new AtmosphereState(0.0F, 0.0F, 0.0F, -1, -1, -1L, 0.0F, 1.0F, FogShape.SPHERE, new float[4]);

    static AtmosphereState live() {
        return new AtmosphereState(SceneFogAccess.wormholes$red(), SceneFogAccess.wormholes$green(), SceneFogAccess.wormholes$blue(),
            SceneFogAccess.wormholes$targetBiomeFog(), SceneFogAccess.wormholes$previousBiomeFog(),
            SceneFogAccess.wormholes$biomeChangedTime(), RenderSystem.getShaderFogStart(), RenderSystem.getShaderFogEnd(),
            RenderSystem.getShaderFogShape(), RenderSystem.getShaderFogColor().clone());
    }

    void apply() {
        SceneFogAccess.wormholes$red(red);
        SceneFogAccess.wormholes$green(green);
        SceneFogAccess.wormholes$blue(blue);
        SceneFogAccess.wormholes$targetBiomeFog(targetBiome);
        SceneFogAccess.wormholes$previousBiomeFog(previousBiome);
        SceneFogAccess.wormholes$biomeChangedTime(biomeChanged);
        RenderSystem.setShaderFogStart(start);
        RenderSystem.setShaderFogEnd(end);
        RenderSystem.setShaderFogShape(shape);
        RenderSystem.setShaderFogColor(shaderColor[0], shaderColor[1], shaderColor[2], shaderColor[3]);
    }
}
