package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.WormholesClient;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
public abstract class ResidentLevelEffectsMixin {
    @Inject(method = {"addDestroyBlockEffect", "addBreakingBlockEffects"}, at = @At("HEAD"), cancellable = true)
    private void wormholes$terrainParticles(CallbackInfo callback) {
        var engine = (ParticleEngineAccess) net.minecraft.client.Minecraft.getInstance().particleEngine;
        if (engine.wormholes$level() != (Object) this) {
            callback.cancel();
        }
    }

    @Inject(method = "doAddParticle", at = @At("HEAD"), cancellable = true)
    private void wormholes$particle(ParticleOptions options, boolean always, boolean decreased, double x, double y, double z,
                                    double xa, double ya, double za, CallbackInfo callback) {
        WormholesClient client = WormholesClient.instance();
        if (client != null && client.seamlessTravel().residents().particle((ClientLevel) (Object) this, options, always, decreased,
            x, y, z, xa, ya, za)) {
            callback.cancel();
        }
    }

    @Inject(method = {"playSound",
        "playSeededSound(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V",
        "playLocalSound(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FF)V",
        "playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V",
        "playPlayerSound", "createFireworks"}, at = @At("HEAD"), cancellable = true)
    private void wormholes$muteResidentLevel(CallbackInfo callback) {
        WormholesClient client = WormholesClient.instance();
        if (client != null && client.seamlessTravel().residents().muted(this)) {
            callback.cancel();
        }
    }
}
