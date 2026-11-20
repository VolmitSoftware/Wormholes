package art.arcane.wormholes.modded.client.viewer.emi;

import art.arcane.wormholes.modded.client.viewer.ViewerItems;
import dev.emi.emi.api.EmiEntrypoint;
import dev.emi.emi.api.EmiPlugin;
import dev.emi.emi.api.EmiRegistry;
import dev.emi.emi.api.stack.Comparison;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.runtime.EmiReloadManager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lists the Wormholes items in EMI and tells them apart from their base items by Wormholes item key. EMI builds its
 * index in a reload, so a changed list asks for one once EMI has loaded; the reload call is EMI's runtime class.
 */
@EmiEntrypoint
public final class WormholesEmiPlugin implements EmiPlugin {
    private static final AtomicBoolean LISTENING = new AtomicBoolean();

    @Override
    public void register(EmiRegistry registry) {
        if (LISTENING.compareAndSet(false, true)) {
            ViewerItems.listen(WormholesEmiPlugin::reload);
        }
        for (Item base : ViewerItems.bases()) {
            registry.setDefaultComparison(base, (Comparison previous) -> Comparison.of(
                (EmiStack first, EmiStack second) -> previous.compare(first, second) && Objects.equals(key(first), key(second)),
                (EmiStack stack) -> 31 * previous.getHash(stack) + Objects.hashCode(key(stack))));
        }
        for (ItemStack stack : ViewerItems.stacks()) {
            registry.addEmiStack(EmiStack.of(stack));
        }
    }

    private static String key(EmiStack stack) {
        return ViewerItems.key(stack.getItemStack());
    }

    private static void reload() {
        if (EmiReloadManager.getStatus() != 0) {
            EmiReloadManager.reload();
        }
    }
}
