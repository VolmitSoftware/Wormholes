package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.MinecraftPortalTools;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Shapeless recipes with several ingredients count grid items by item type here instead of testing each ingredient,
// so the wand would still pass as a blaze rod without this.
@Mixin(StackedItemContents.class)
public abstract class WandStackedContentsMixin {
    @Inject(method = "accountStack(Lnet/minecraft/world/item/ItemStack;I)V", at = @At("HEAD"), cancellable = true)
    private void wormholesSkipWand(ItemStack stack, int maxCount, CallbackInfo callback) {
        if (MinecraftPortalTools.isWand(stack)) {
            callback.cancel();
        }
    }
}
