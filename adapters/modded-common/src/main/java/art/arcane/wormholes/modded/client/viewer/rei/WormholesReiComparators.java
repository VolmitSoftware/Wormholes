package art.arcane.wormholes.modded.client.viewer.rei;

import art.arcane.wormholes.modded.MinecraftItemKeys;
import me.shedaniel.rei.api.common.entry.comparison.EntryComparator;
import me.shedaniel.rei.api.common.entry.comparison.ItemComparatorRegistry;
import me.shedaniel.rei.api.common.plugins.REICommonPlugin;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;
import java.util.Set;

/**
 * Keeps Wormholes items apart from their base items in REI, exact and fuzzy, by adding the Wormholes item key to the
 * hash of the items they are made of. REI takes comparators from common plugins, which also load on a server running
 * REI, so this reads no client state.
 */
public class WormholesReiComparators implements REICommonPlugin {
    private static final Set<Item> BASES = MinecraftItemKeys.bases();
    private static final EntryComparator<ItemStack> KEY = (context, stack) ->
        BASES.contains(stack.getItem()) ? Objects.hashCode(MinecraftItemKeys.key(stack)) : 0L;

    @Override
    public void registerItemComparators(ItemComparatorRegistry registry) {
        registry.registerGlobal(KEY);
    }
}
