package art.arcane.wormholes.modded.client;

import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.gui.components.debug.DebugEntryCategory;
import net.minecraft.client.gui.components.debug.DebugGroup;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.core.Registry;
import net.minecraft.core.WritableRegistry;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public final class ClientViewDebugEntry implements DebugScreenEntry {
    public static final ResourceKey<DebugScreenEntry> STATUS_ID = key("status");
    public static final ResourceKey<DebugScreenEntry> DETAIL_ID = key("status_detail");
    public static final DebugGroup GROUP = DebugGroup.Builder.titleless().build();

    private static volatile Supplier<List<String>> summaryLines = List::of;
    private static volatile Supplier<List<String>> detailLines = List::of;

    private final Supplier<List<String>> lines;

    public ClientViewDebugEntry(Supplier<List<String>> lines) {
        this.lines = Objects.requireNonNull(lines, "lines");
    }

    public static void bootstrap(WritableRegistry<DebugScreenEntry> registry) {
        Registry.register(registry, STATUS_ID, new ClientViewDebugEntry(() -> summaryLines.get()));
        Registry.register(registry, DETAIL_ID, new ClientViewDebugEntry(() -> detailLines.get()));
    }

    public static void bind(Supplier<List<String>> summary, Supplier<List<String>> detail) {
        summaryLines = Objects.requireNonNull(summary, "summary");
        detailLines = Objects.requireNonNull(detail, "detail");
    }

    @Override
    public void display(DebugScreenDisplayer displayer, Level level, LevelChunk clientChunk, LevelChunk serverChunk) {
        displayer.addToGroup(GROUP, lines.get());
    }

    @Override
    public DebugEntryCategory category() {
        return DebugEntryCategory.SCREEN_TEXT;
    }

    private static ResourceKey<DebugScreenEntry> key(String path) {
        return ResourceKey.create(ClientRegistries.DEBUG_SCREEN_ENTRY, Identifier.fromNamespaceAndPath("wormholes", path));
    }
}
