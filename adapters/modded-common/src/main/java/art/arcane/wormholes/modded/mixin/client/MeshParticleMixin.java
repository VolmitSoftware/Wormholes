package art.arcane.wormholes.modded.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.particle.ParticleEngine;
import art.arcane.wormholes.modded.client.ClientMeshEntities;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sends particles a view's destination emits, while that view's scope is active, to the view instead of the world, and
 * lets only the emitters the view shows emit.
 */
@Mixin(ClientLevel.class)
public abstract class MeshParticleMixin {
    // Terrain particles bypass doAddParticle and go directly to the Minecraft engine.
    // NeoForge 26.1–26.2 delegates to an overload with a HitResult. Its extension hooks
    // also receive the particle engine directly, before the vanilla particle is created.
    @ModifyExpressionValue(method = {"addBreakingParticles", "addBreakingBlockEffect*", "addBreakingBlockEffects",
        "addDestroyBlockEffect", "lambda$addDestroyBlockEffect$0"},
        at = @At(value = "FIELD", target = "Lnet/minecraft/client/Minecraft;particleEngine:Lnet/minecraft/client/particle/ParticleEngine;"),
        require = 2)
    private ParticleEngine wormholes$terrainParticles(ParticleEngine engine) {
        ClientMeshEntities scene = ClientMeshEntities.inScope(this);
        return scene == null ? engine : scene.particleEngine();
    }

    @Inject(method = "doAddParticle", at = @At("HEAD"), cancellable = true)
    private void wormholes$viewParticle(ParticleOptions options, boolean always, boolean decreased, double x, double y, double z,
                                        double xa, double ya, double za, CallbackInfo callback) {
        ClientMeshEntities scene = ClientMeshEntities.active(this);
        if (scene != null && scene.particle(options, always, decreased, x, y, z, xa, ya, za)) {
            callback.cancel();
        }
    }

    @Inject(method = "doAnimateTick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/core/BlockPos$MutableBlockPos;set(III)Lnet/minecraft/core/BlockPos$MutableBlockPos;", shift = At.Shift.AFTER),
        cancellable = true)
    private void wormholes$visibleEmitter(int x, int y, int z, int range, RandomSource random, Block marker, BlockPos.MutableBlockPos position,
                                          CallbackInfo callback) {
        ClientMeshEntities scene = ClientMeshEntities.inScope(this);
        if (scene != null && !scene.emits(position)) {
            callback.cancel();
        }
    }
}
