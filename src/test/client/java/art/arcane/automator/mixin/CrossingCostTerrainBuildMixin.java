package art.arcane.automator.mixin;

import art.arcane.automator.CrossingCosts;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "art.arcane.wormholes.modded.client.render.sodium.SodiumTerrainBuild", remap = false)
public abstract class CrossingCostTerrainBuildMixin {
    @Inject(method = "run", at = @At("HEAD"))
    private static void automator$buildBegin(@Coerce Object world, @Coerce Object viewport, @Coerce Object facing, @Coerce Object origin,
                                             boolean arrival, float distance, CallbackInfoReturnable<Boolean> callback) {
        CrossingCosts.begin(automator$phase(arrival));
    }

    @Inject(method = "run", at = @At("RETURN"))
    private static void automator$buildEnd(@Coerce Object world, @Coerce Object viewport, @Coerce Object facing, @Coerce Object origin,
                                           boolean arrival, float distance, CallbackInfoReturnable<Boolean> callback) {
        CrossingCosts.end(automator$phase(arrival));
    }

    @Unique
    private static CrossingCosts.Phase automator$phase(boolean arrival) {
        return arrival ? CrossingCosts.Phase.ARRIVAL_BUILD : CrossingCosts.Phase.PORTAL_BUILD;
    }
}
