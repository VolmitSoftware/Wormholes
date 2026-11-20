package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.viewer.ViewerItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Rebuilds the recipe viewer item list after the server sends its recipes. */
@Mixin(ClientPacketListener.class)
public abstract class ViewerRecipesMixin {
    @Inject(method = "handleUpdateRecipes", at = @At("TAIL"))
    private void wormholes$recipesChanged(CallbackInfo callback) {
        ViewerItems.refresh(Minecraft.getInstance());
    }
}
