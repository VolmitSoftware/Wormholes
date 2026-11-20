package art.arcane.wormholes.modded.client.viewer.jei;

import art.arcane.wormholes.modded.client.viewer.ViewerItems;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.ingredients.subtypes.IIngredientSubtypeInterpreter;
import mezz.jei.api.ingredients.subtypes.UidContext;
import mezz.jei.api.registration.ISubtypeRegistration;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lists the Wormholes items in JEI. Subtypes follow the Wormholes item key, so every live stack of an item, whatever its
 * own identity data, matches its entry and the recipe outputs that make it.
 */
@JeiPlugin
public final class WormholesJeiPlugin implements IModPlugin {
    private static final ResourceLocation ID = new ResourceLocation("wormholes", "items");
    private static final IIngredientSubtypeInterpreter<ItemStack> KEY = (ItemStack stack, UidContext context) -> {
        String key = ViewerItems.key(stack);
        return key == null ? IIngredientSubtypeInterpreter.NONE : key;
    };
    private static final AtomicBoolean LISTENING = new AtomicBoolean();
    private static volatile IJeiRuntime runtime;
    private static List<ItemStack> shown = List.of();

    @Override
    public ResourceLocation getPluginUid() {
        return ID;
    }

    @Override
    public void registerItemSubtypes(ISubtypeRegistration registration) {
        for (Item base : ViewerItems.bases()) {
            registration.registerSubtypeInterpreter(base, KEY);
        }
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime available) {
        runtime = available;
        shown = List.of();
        if (LISTENING.compareAndSet(false, true)) {
            ViewerItems.listen(WormholesJeiPlugin::refresh);
        }
        refresh();
    }

    @Override
    public void onRuntimeUnavailable() {
        runtime = null;
        shown = List.of();
    }

    private static void refresh() {
        IJeiRuntime current = runtime;
        if (current == null) {
            return;
        }
        IIngredientManager ingredients = current.getIngredientManager();
        if (!shown.isEmpty()) {
            ingredients.removeIngredientsAtRuntime(VanillaTypes.ITEM_STACK, shown);
        }
        shown = ViewerItems.stacks();
        if (!shown.isEmpty()) {
            ingredients.addIngredientsAtRuntime(VanillaTypes.ITEM_STACK, shown);
        }
    }
}
