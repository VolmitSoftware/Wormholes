package prism.probes;

import art.arcane.wormholes.modded.mixin.client.ParticleEngineAccess;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.TerrainParticle;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ParticleEngine.class)
abstract class DebrisProbe {
    private int debris;
    @Inject(method = "add", at = @At("HEAD"))
    private void chip(Particle particle, CallbackInfo ci) {
        if (particle instanceof TerrainParticle && ++debris % 20 == 1) {
            var game = Minecraft.getInstance();
            String owner = (Object) this != game.particleEngine ? "streamed"
                : ((ParticleEngineAccess) this).wormholes$level() == game.level ? "home" : "resident";
            System.out.println("PRISMCHECK debris " + owner + " " + debris);
        }
    }
}
