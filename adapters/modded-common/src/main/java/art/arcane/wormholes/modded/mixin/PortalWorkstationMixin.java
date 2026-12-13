package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.clientview.PortalInteractionContext;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractContainerMenu.class)
public abstract class PortalWorkstationMixin {
    @Inject(method = "lambda$stillValid$0",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;isWithinBlockInteractionRange(Lnet/minecraft/core/BlockPos;D)Z"),
        cancellable = true)
    private static void wormholes$menuRange(Block block, Player actor, Level level, BlockPos pos, CallbackInfoReturnable<Boolean> result) {
        if (PortalInteractionContext.menuInRange(actor, level, pos)) {
            result.setReturnValue(true);
        }
    }
}
