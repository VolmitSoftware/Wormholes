package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.clientview.PortalBlockHit;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerPlayerGameMode.class)
public abstract class PortalItemContextMixin {
    // Vanilla builds the item context from player.level(), even when useItemOn received a different level.
    @WrapOperation(method = "useItemOn", at = @At(value = "NEW", target = "net/minecraft/world/item/context/UseOnContext"))
    private UseOnContext wormholes$destination(Player player, InteractionHand hand, BlockHitResult hit, Operation<UseOnContext> original) {
        return hit instanceof PortalBlockHit portal ? portal.context(player, hand) : original.call(player, hand, hit);
    }
}
