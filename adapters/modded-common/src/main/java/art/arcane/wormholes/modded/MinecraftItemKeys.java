package art.arcane.wormholes.modded;

import art.arcane.wormholes.door.DoorForm;
import art.arcane.wormholes.door.DoorItemIdentity;
import art.arcane.wormholes.door.DoorKind;
import art.arcane.wormholes.portal.PortalType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Names which Wormholes item a stack is, independent of per-item data such as door identities, so recipe viewers can
 * list each Wormholes item once and match live stacks and recipe outputs to it. Recipe previews carry no live identity,
 * only a marker with their key.
 */
public final class MinecraftItemKeys {
    private static final String MARKER = "wormholes:item";

    private MinecraftItemKeys() {
    }

    /** The Wormholes item key of a stack, or null for anything that is not a Wormholes item or preview. */
    public static String key(ItemStack item) {
        if (item.isEmpty()) {
            return null;
        }
        CustomData data = item.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        String marked = data.copyTag().getStringOr(MARKER, "");
        if (!marked.isEmpty()) {
            return marked;
        }
        if (MinecraftPortalTools.isWand(item)) {
            return "portal_wand";
        }
        Optional<PortalType> rune = MinecraftPortalConstruction.runeType(item);
        if (rune.isPresent()) {
            return lower(rune.get()) + "_rune";
        }
        Optional<DoorItemIdentity> door = MinecraftDoorItems.identity(item);
        if (door.isPresent()) {
            return lower(door.get().kind()) + '_' + lower(door.get().form());
        }
        return MinecraftDoorItems.kit(item).map(kit -> lower(kit.form()) + "_pair_kit").orElse(null);
    }

    /** Every item a Wormholes item or preview can be made of. */
    public static Set<Item> bases() {
        Set<Item> bases = new HashSet<>(List.of(Items.BLAZE_ROD, Items.PRISMARINE, Items.DARK_PRISMARINE, Items.BUNDLE, Items.OAK_DOOR, Items.OAK_TRAPDOOR));
        for (DoorKind kind : DoorKind.values()) {
            for (DoorForm form : DoorForm.values()) {
                bases.add(MinecraftDoorItems.material(kind, form));
            }
        }
        return Set.copyOf(bases);
    }

    /** Replaces the stack's custom data with just the marker for {@code key}. */
    static void mark(ItemStack item, String key) {
        CompoundTag marker = new CompoundTag();
        marker.putString(MARKER, key);
        item.set(DataComponents.CUSTOM_DATA, CustomData.of(marker));
    }

    static String skin(DoorForm form) {
        return lower(form) + "_skin";
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
