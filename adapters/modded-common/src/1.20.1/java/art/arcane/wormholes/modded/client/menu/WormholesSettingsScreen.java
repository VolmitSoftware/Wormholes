package art.arcane.wormholes.modded.client.menu;

import art.arcane.optics.render.ViewResolution;
import art.arcane.wormholes.modded.client.ClientViewDebugEntry;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.WormholesClientConfig;
import com.mojang.serialization.Codec;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.OptionsList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/**
 * The Wormholes client settings, opened from the mod list. View and portal settings apply as they change; the renderer
 * and memory budgets are read when the game starts. Closing the screen writes the settings file.
 */
public final class WormholesSettingsScreen extends Screen {
    private static final int MEMORY_STEP_MB = 16;
    private static final Component RESTART = Component.translatable("wormholes.settings.restart");

    private final Screen parent;
    private final WormholesClientConfig config;
    private final WormholesClientConfig.Renderer startRenderer;
    private final int startPlateMemory;
    private final int startResidentMemory;
    private OptionsList list;

    public WormholesSettingsScreen(Screen parent) {
        super(Component.translatable("wormholes.settings.title"));
        this.parent = parent;
        WormholesClient client = WormholesClient.instance();
        config = client == null ? new WormholesClientConfig() : client.config();
        startRenderer = config.rendererMode();
        startPlateMemory = config.maxPlateMemoryMb;
        startResidentMemory = config.residentLevelMemoryMb;
    }

    @Override
    protected void init() {
        list = new OptionsList(minecraft, width, height, 32, height - 32, 25);
        list.addSmall(new OptionInstance<?>[] {
            percent("shaded_view_scale", ViewResolution.MIN_SHADED_SCALE, config.shadedViewScale, value -> config.shadedViewScale = value / 100.0D),
            percent("nested_view_scale", ViewResolution.MIN_NESTED_SCALE, config.nestedViewScale, value -> config.nestedViewScale = value / 100.0D),
            toggle("client_mirror", config.clientMirror, value -> config.clientMirror = value),
            toggle("client_recursion", config.clientRecursion, value -> config.clientRecursion = value),
            toggle("self_reflection", config.selfReflection, value -> config.selfReflection = value),
            toggle("debug_overlay", config.showDebugOverlay, value -> {
                config.showDebugOverlay = value;
                ClientViewDebugEntry.setShown(ClientViewDebugEntry.DETAIL_ID, value);
            }),
            integer("portal_shape_subdivisions", 1, WormholesClientConfig.MAX_PORTAL_SHAPE_SUBDIVISIONS, config.portalShapeSubdivisions,
                value -> Component.literal(Integer.toString(value)), value -> config.portalShapeSubdivisions = value),
            fraction("portal_edge_feather", WormholesClientConfig.MAX_PORTAL_EDGE_FEATHER, 10, config.portalEdgeFeather,
                "wormholes.settings.unit.blocks", value -> config.portalEdgeFeather = value),
            fraction("camera_roll_ease", WormholesClientConfig.MAX_CAMERA_ROLL_EASE_SECONDS, 20, config.cameraRollEaseSeconds,
                "wormholes.settings.unit.seconds", value -> config.cameraRollEaseSeconds = value),
            fraction("atmosphere_dominance", WormholesClientConfig.MAX_ATMOSPHERE_DOMINANCE_BLOCKS, 10, config.atmosphereDominanceBlocks,
                "wormholes.settings.unit.blocks", value -> config.atmosphereDominanceBlocks = value),
            renderer(),
            memory("plate_memory", WormholesClientConfig.MIN_PLATE_MEMORY_MB, WormholesClientConfig.MAX_PLATE_MEMORY_MB, config.maxPlateMemoryMb,
                value -> config.maxPlateMemoryMb = value),
            memory("resident_memory", WormholesClientConfig.MIN_RESIDENT_LEVEL_MEMORY_MB, WormholesClientConfig.MAX_RESIDENT_LEVEL_MEMORY_MB,
                config.residentLevelMemoryMb, value -> config.residentLevelMemoryMb = value),
        });
        addWidget(list);
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose())
            .bounds(width / 2 - 100, height - 27, 200, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        list.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 8, 0xFFFFFF);
        if (restartPending()) {
            graphics.drawCenteredString(font, RESTART, width / 2, 20, 0xFFAA00);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void removed() {
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            client.saveConfig();
        }
        super.removed();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    private boolean restartPending() {
        return config.rendererMode() != startRenderer || config.maxPlateMemoryMb != startPlateMemory
            || config.residentLevelMemoryMb != startResidentMemory;
    }

    private static OptionInstance<Integer> percent(String key, double min, double value, IntConsumer update) {
        return integer(key, (int) Math.round(min * 100.0D), 100, (int) Math.round(value * 100.0D),
            percent -> Component.translatable("wormholes.settings.unit.percent", percent), update);
    }

    /** A slider from 0 to {@code max} in steps of {@code 1 / perUnit}. */
    private static OptionInstance<Integer> fraction(String key, double max, int perUnit, double value, String unit, DoubleConsumer update) {
        String format = perUnit > 10 ? "%.2f" : "%.1f";
        return integer(key, 0, (int) Math.round(max * perUnit), (int) Math.round(value * perUnit),
            steps -> Component.translatable(unit, String.format(Locale.ROOT, format, steps / (double) perUnit)),
            steps -> update.accept(steps / (double) perUnit));
    }

    private static OptionInstance<Integer> memory(String key, int min, int max, int value, IntConsumer update) {
        return integer(key, min / MEMORY_STEP_MB, max / MEMORY_STEP_MB, value / MEMORY_STEP_MB,
            steps -> Component.translatable("wormholes.settings.unit.mib", steps * MEMORY_STEP_MB),
            steps -> update.accept(steps * MEMORY_STEP_MB));
    }

    private static OptionInstance<Integer> integer(String key, int min, int max, int value,
                                                   IntFunction<Component> label, IntConsumer update) {
        return new OptionInstance<>("wormholes.settings." + key, OptionInstance.noTooltip(),
            (caption, current) -> Options.genericValueLabel(caption, label.apply(current)),
            new OptionInstance.IntRange(min, max), Math.max(min, Math.min(max, value)), update::accept);
    }

    private static OptionInstance<Boolean> toggle(String key, boolean value, Consumer<Boolean> update) {
        return OptionInstance.createBoolean("wormholes.settings." + key, value, update);
    }

    private OptionInstance<WormholesClientConfig.Renderer> renderer() {
        List<WormholesClientConfig.Renderer> values = List.of(WormholesClientConfig.Renderer.values());
        return new OptionInstance<>("wormholes.settings.renderer", OptionInstance.noTooltip(),
            (caption, mode) -> Component.translatable("wormholes.settings.renderer." + mode.key()),
            new OptionInstance.Enum<>(values, Codec.STRING.xmap(WormholesClientConfig.Renderer::parse, WormholesClientConfig.Renderer::key)),
            config.rendererMode(), mode -> config.renderer = mode.key());
    }
}
