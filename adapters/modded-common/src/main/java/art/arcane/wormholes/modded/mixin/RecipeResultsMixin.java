package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.MinecraftRecipeBook;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.crafting.RecipeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Every load and reload finalizes on the server thread before the loader recipe sync, so the vanilla results clients
// receive are filled in here.
@Mixin(RecipeManager.class)
public abstract class RecipeResultsMixin {
    @Inject(method = "finalizeRecipeLoading", at = @At("HEAD"))
    private void wormholesResults(FeatureFlagSet features, CallbackInfo callback) {
        MinecraftRecipeBook.showResults(((RecipeManager) (Object) this).getRecipes());
    }
}
