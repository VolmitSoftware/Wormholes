package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.clientview.PortalInteractionContext;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Item.class)
public abstract class PortalItemRayMixin {
    // Reusing the validated hit keeps the hidden segment between the mapped eye and exit out of item raycasts.
    @Inject(method = "getPlayerPOVHitResult", at = @At("HEAD"), cancellable = true)
    private static void wormholes$itemHit(Level world, Player actor, ClipContext.Fluid fluid,
                                           CallbackInfoReturnable<BlockHitResult> callback) {
        var context = PortalInteractionContext.current(actor);
        if (context != null && context.view().world() == world && context.view().target().hit() instanceof BlockHitResult hit) {
            callback.setReturnValue(hit);
        }
    }
}
