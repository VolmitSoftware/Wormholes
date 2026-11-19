package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.MinecraftPortalTools;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// The wand is a blaze rod with a tag, so every recipe that takes blaze rods (vanilla blaze powder, Create milling,
// Mekanism and Thermal crushers, ...) would eat it. Those recipes all test plain item and tag ingredients here.
@Mixin(Ingredient.class)
public abstract class WandIngredientMixin {
    @Inject(method = "test(Lnet/minecraft/world/item/ItemStack;)Z", at = @At("HEAD"), cancellable = true)
    private void wormholesRejectWand(ItemStack stack, CallbackInfoReturnable<Boolean> callback) {
        if (stack != null && MinecraftPortalTools.isWand(stack)) {
            callback.setReturnValue(false);
        }
    }
}
