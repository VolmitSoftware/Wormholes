package art.arcane.wormholes.modded.client.viewer.rei;

import art.arcane.wormholes.modded.client.viewer.ViewerItems;
import me.shedaniel.rei.api.client.plugins.REIClientPlugin;
import me.shedaniel.rei.api.client.registry.entry.EntryRegistry;
import me.shedaniel.rei.api.common.entry.EntryStack;
import me.shedaniel.rei.api.common.plugins.PluginManager;
import me.shedaniel.rei.api.common.util.EntryStacks;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lists the Wormholes items in REI, at reload and whenever the list changes; {@link WormholesReiComparators} keeps them
 * apart from their base items. Forge-family loaders load an annotated subclass.
 */
public class WormholesReiPlugin implements REIClientPlugin {
    private static final AtomicBoolean LISTENING = new AtomicBoolean();
    private static final Set<EntryStack<?>> ADDED = Collections.newSetFromMap(new IdentityHashMap<>());

    @Override
    public void registerEntries(EntryRegistry registry) {
        if (LISTENING.compareAndSet(false, true)) {
            ViewerItems.listen(WormholesReiPlugin::refresh);
        }
        synchronized (ADDED) {
            ADDED.clear();
            List<EntryStack<ItemStack>> entries = entries();
            ADDED.addAll(entries);
            registry.addEntries(entries);
        }
    }

    private static List<EntryStack<ItemStack>> entries() {
        List<EntryStack<ItemStack>> entries = new ArrayList<>();
        for (ItemStack stack : ViewerItems.stacks()) {
            entries.add(EntryStacks.of(stack));
        }
        return entries;
    }

    private static void refresh() {
        if (PluginManager.areAnyReloading()) {
            return;
        }
        EntryRegistry registry = EntryRegistry.getInstance();
        synchronized (ADDED) {
            if (!ADDED.isEmpty()) {
                registry.removeEntryIf(ADDED::contains);
                ADDED.clear();
            }
            List<EntryStack<ItemStack>> entries = entries();
            ADDED.addAll(entries);
            registry.addEntries(entries);
        }
        registry.refilter();
    }
}
