package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.MinecraftPortalTools;
import net.minecraft.world.entity.player.StackedContents;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Shapeless recipes such as vanilla blaze powder match by counting item ids here instead of testing ingredients, so
// the wand has to stay out of the count as well as out of Ingredient.test.
@Mixin(StackedContents.class)
public abstract class WandStackedContentsMixin {
    @Inject(method = "accountStack(Lnet/minecraft/world/item/ItemStack;I)V", at = @At("HEAD"), cancellable = true)
    private void wormholesSkipWand(ItemStack stack, int maxCount, CallbackInfo callback) {
        if (MinecraftPortalTools.isWand(stack)) {
            callback.cancel();
        }
    }
}
