package art.arcane.wormholes.modded.client.viewer.rei;

import art.arcane.wormholes.modded.client.viewer.ViewerItems;
import me.shedaniel.rei.api.client.plugins.REIClientPlugin;
import me.shedaniel.rei.api.client.registry.entry.EntryRegistry;
import me.shedaniel.rei.api.common.entry.EntryStack;
import me.shedaniel.rei.api.common.entry.comparison.EntryComparator;
import me.shedaniel.rei.api.common.entry.comparison.ItemComparatorRegistry;
import me.shedaniel.rei.api.common.plugins.PluginManager;
import me.shedaniel.rei.api.common.util.EntryStacks;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lists the Wormholes items in REI, at reload and whenever the list changes, and keeps them apart from their base items
 * by adding the Wormholes item key to the hash of the items they are made of. Forge loads an annotated subclass.
 */
public class WormholesReiPlugin implements REIClientPlugin {
    private static final EntryComparator<ItemStack> KEY = (context, stack) -> Objects.hashCode(ViewerItems.key(stack));
    private static final AtomicBoolean LISTENING = new AtomicBoolean();
    private static final Set<EntryStack<?>> ADDED = Collections.newSetFromMap(new IdentityHashMap<>());

    @Override
    public void registerItemComparators(ItemComparatorRegistry registry) {
        registry.registerGlobal(KEY);
    }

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
