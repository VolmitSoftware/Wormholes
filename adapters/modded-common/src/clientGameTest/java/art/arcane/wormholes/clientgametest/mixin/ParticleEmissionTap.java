package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.ParticleEmissions;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every particle an engine takes, the player's or a view's, for {@link ParticleEmissions}. */
@Mixin(ParticleEngine.class)
public abstract class ParticleEmissionTap {
    @Inject(method = "add", at = @At("HEAD"))
    private void wormholesTest$added(Particle particle, CallbackInfo callback) {
        if (ParticleEmissions.recording) {
            ParticleEmissions.added((ParticleEngine) (Object) this, particle);
        }
    }
}
