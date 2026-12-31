package art.arcane.automator.mixin;

import art.arcane.automator.CrossingCosts;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "art.arcane.wormholes.modded.client.world.SceneArrivals", remap = false)
public abstract class CrossingCostSceneArrivalsMixin {
    @Inject(method = "prepare(Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/world/phys/Vec3;Ljava/util/function/Consumer;)V", at = @At("HEAD"))
    private static void automator$prepareBegin(CallbackInfo callback) {
        CrossingCosts.begin(CrossingCosts.Phase.ARRIVAL_PREPARE);
    }

    @Inject(method = "prepare(Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/world/phys/Vec3;Ljava/util/function/Consumer;)V", at = @At("RETURN"))
    private static void automator$prepareEnd(CallbackInfo callback) {
        CrossingCosts.end(CrossingCosts.Phase.ARRIVAL_PREPARE);
    }
}
