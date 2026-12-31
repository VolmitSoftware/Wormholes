package art.arcane.automator.mixin;

import art.arcane.automator.CrossingCosts;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "art.arcane.wormholes.modded.client.world.LevelScenes", remap = false)
public abstract class CrossingCostLevelScenesMixin {
    @Inject(method = "enter", at = @At("HEAD"))
    private static void automator$enterBegin(CallbackInfo callback) {
        CrossingCosts.begin(CrossingCosts.Phase.CHANGE_LEVEL);
    }

    @Inject(method = "enter", at = @At("RETURN"))
    private static void automator$enterEnd(CallbackInfo callback) {
        CrossingCosts.end(CrossingCosts.Phase.CHANGE_LEVEL);
    }
}
