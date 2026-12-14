package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.clientview.PortalInteractionContext;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Player.class)
public abstract class PortalActorReachMixin {
    @ModifyReturnValue(method = "blockInteractionRange", at = @At("RETURN"))
    private double wormholes$blockReach(double actual) {
        var context = PortalInteractionContext.current(this);
        return context == null ? actual : context.view().reach().block();
    }

    @ModifyReturnValue(method = "entityInteractionRange", at = @At("RETURN"))
    private double wormholes$entityReach(double actual) {
        var context = PortalInteractionContext.current(this);
        return context == null ? actual : context.view().reach().entity();
    }
}
