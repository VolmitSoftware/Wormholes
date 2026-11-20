package art.arcane.wormholes.modded.client.viewer;

import art.arcane.wormholes.modded.MinecraftItemKeys;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The Wormholes items recipe viewers list, taken from the Wormholes recipes the server sent this client, so they carry
 * the server's item names and follow which recipes it enables. Viewer plugins read {@link #stacks()} from any thread
 * and get {@link #listen(Runnable) change callbacks} on the client thread. Items are told apart by
 * {@link #key(ItemStack)}, which ignores per-item data such as door identities.
 */
public final class ViewerItems {
    private static final Set<Item> BASES = MinecraftItemKeys.bases();
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile List<ItemStack> stacks = List.of();

    private ViewerItems() {
    }

    /** Fresh copies of the listed stacks. */
    public static List<ItemStack> stacks() {
        List<ItemStack> copies = new ArrayList<>();
        for (ItemStack stack : stacks) {
            copies.add(stack.copy());
        }
        return copies;
    }

    /** Every item a listed stack can be made of. */
    public static Set<Item> bases() {
        return BASES;
    }

    /** The Wormholes item a stack is, or null for anything else; cheap for unrelated items. */
    public static String key(ItemStack stack) {
        return stack == null || !BASES.contains(stack.getItem()) ? null : MinecraftItemKeys.key(stack);
    }

    /** Runs {@code listener} on the client thread whenever the listed stacks change. */
    public static void listen(Runnable listener) {
        LISTENERS.add(Objects.requireNonNull(listener, "listener"));
    }

    /** Rebuilds the list from the client's recipes; on the client thread after they change. */
    public static void refresh(Minecraft minecraft) {
        List<ItemStack> found = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ItemStack stack : ClientRecipeItems.collect(minecraft)) {
            String key = key(stack);
            if (key != null && seen.add(key + '@' + Item.getId(stack.getItem()))) {
                found.add(stack.copyWithCount(1));
            }
        }
        found.sort(Comparator.comparing(ViewerItems::key));
        if (same(found, stacks)) {
            return;
        }
        stacks = List.copyOf(found);
        for (Runnable listener : LISTENERS) {
            listener.run();
        }
    }

    private static boolean same(List<ItemStack> first, List<ItemStack> second) {
        if (first.size() != second.size()) {
            return false;
        }
        for (int index = 0; index < first.size(); index++) {
            if (!ItemStack.matches(first.get(index), second.get(index))) {
                return false;
            }
        }
        return true;
    }
}
