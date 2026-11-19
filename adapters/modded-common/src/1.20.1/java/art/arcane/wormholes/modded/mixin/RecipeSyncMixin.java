package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.MinecraftRecipeBook;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.world.item.crafting.Recipe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.Collection;

// Clients only know vanilla serializers, so Wormholes recipes are swapped for their vanilla form before the packet
// keeps its copy; disabled ones are left out.
@Mixin(ClientboundUpdateRecipesPacket.class)
public abstract class RecipeSyncMixin {
    @ModifyArg(method = "<init>(Ljava/util/Collection;)V",
        at = @At(value = "INVOKE", target = "Lcom/google/common/collect/Lists;newArrayList(Ljava/lang/Iterable;)Ljava/util/ArrayList;"))
    @SuppressWarnings("unchecked")
    private Iterable<?> wormholesClientRecipes(Iterable<?> recipes) {
        return MinecraftRecipeBook.clientRecipes((Collection<Recipe<?>>) recipes);
    }
}
