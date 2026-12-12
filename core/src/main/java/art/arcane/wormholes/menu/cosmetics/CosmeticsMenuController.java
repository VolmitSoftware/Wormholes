package art.arcane.wormholes.menu.cosmetics;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.volmlib.util.localization.LinesKey;
import art.arcane.volmlib.util.localization.MessageArgs;
import art.arcane.volmlib.util.localization.TextKey;
import art.arcane.wormholes.localization.MenuMessages;
import art.arcane.wormholes.localization.WormholesMessages;
import art.arcane.wormholes.menu.ButtonElement;
import art.arcane.wormholes.menu.ChestLayout;
import art.arcane.wormholes.menu.ChestPane;
import art.arcane.wormholes.menu.CycleElement;
import art.arcane.wormholes.menu.LabelElement;
import art.arcane.wormholes.menu.ListEntryElement;
import art.arcane.wormholes.menu.MenuAction;
import art.arcane.wormholes.menu.MenuBindings;
import art.arcane.wormholes.menu.MenuBuild;
import art.arcane.wormholes.menu.MenuContext;
import art.arcane.wormholes.menu.MenuController;
import art.arcane.wormholes.menu.MenuDecision;
import art.arcane.wormholes.menu.MenuElement;
import art.arcane.wormholes.menu.MenuElementCommon;
import art.arcane.wormholes.menu.MenuFeedbackStyle;
import art.arcane.wormholes.menu.MenuGuard;
import art.arcane.wormholes.menu.MenuGuards;
import art.arcane.wormholes.menu.MenuIcon;
import art.arcane.wormholes.menu.MenuInteraction;
import art.arcane.wormholes.menu.MenuLines;
import art.arcane.wormholes.menu.MenuNotice;
import art.arcane.wormholes.menu.MenuNotices;
import art.arcane.wormholes.menu.MenuResult;
import art.arcane.wormholes.menu.MenuRoute;
import art.arcane.wormholes.menu.MenuScope;
import art.arcane.wormholes.menu.MenuScreen;
import art.arcane.wormholes.menu.MenuSlot;
import art.arcane.wormholes.menu.MenuStrings;
import art.arcane.wormholes.menu.MenuValue;
import art.arcane.wormholes.menu.NavigateMode;
import art.arcane.wormholes.menu.NumberElement;
import art.arcane.wormholes.menu.ToggleElement;
import art.arcane.wormholes.menu.portal.PortalEdit;
import art.arcane.wormholes.menu.portal.PortalEditOutcome;
import art.arcane.wormholes.menu.portal.PortalMenuHost;
import art.arcane.wormholes.menu.portal.PortalMenuText;
import art.arcane.wormholes.menu.portal.PortalMenuView;
import art.arcane.wormholes.menu.portal.PortalRoutes;
import art.arcane.wormholes.portal.BlackoutColor;

public final class CosmeticsMenuController implements MenuController {
    public static final Map<LinesKey, Integer> CHEST_HINTS = Map.ofEntries(
        Map.entry(WormholesMessages.PORTAL_MENU_BLACKOUT_COLOR_PLACARD, 0),
        Map.entry(WormholesMessages.PORTAL_MENU_BLACKOUT_COLOR_OPTION, 1),
        Map.entry(WormholesMessages.PORTAL_MENU_AMBIENT_COLOR_PLACARD, 0),
        Map.entry(WormholesMessages.PORTAL_MENU_AMBIENT_CHANNEL, 4),
        Map.entry(WormholesMessages.PORTAL_MENU_AMBIENT_COLOR_OPTION, 1),
        Map.entry(WormholesMessages.PORTAL_MENU_COATING_PLACARD, 0),
        Map.entry(WormholesMessages.PORTAL_MENU_COATING_PERCENT, 4),
        Map.entry(WormholesMessages.PORTAL_MENU_STYLE_PLACARD, 0),
        Map.entry(WormholesMessages.PORTAL_MENU_STYLE_SWITCH, 1),
        Map.entry(WormholesMessages.PORTAL_MENU_SURFACE_SKIN_PLACARD, 0),
        Map.entry(WormholesMessages.PORTAL_MENU_SURFACE_SKIN_GLASS, 1),
        Map.entry(WormholesMessages.PORTAL_MENU_SURFACE_SKIN_CLEAR, 1),
        Map.entry(WormholesMessages.PORTAL_MENU_BACK_SETTINGS, 0));

    private static final Set<MenuInteraction> PRESS = Set.of(MenuInteraction.PRIMARY);
    private static final Set<MenuInteraction> NUMBER = Set.of(MenuInteraction.INCREMENT, MenuInteraction.DECREMENT,
        MenuInteraction.BIG_INCREMENT, MenuInteraction.BIG_DECREMENT, MenuInteraction.SET_VALUE);
    private static final String GLASS_SKIN = "minecraft:glass";
    private static final int GRID_WIDTH = 8;
    private static final int CHANNEL_STEP = 8;
    private static final int CHANNEL_BIG_STEP = 32;
    private static final int CHANNEL_MAX = 255;
    private static final int PERCENT_STEP = 5;
    private static final int PERCENT_BIG_STEP = 25;
    private static final int PERCENT_MAX = 100;

    private final PortalMenuHost portals;
    private final CosmeticsMenuHost cosmetics;

    public CosmeticsMenuController(PortalMenuHost portals, CosmeticsMenuHost cosmetics) {
        this.portals = Objects.requireNonNull(portals, "portals");
        this.cosmetics = Objects.requireNonNull(cosmetics, "cosmetics");
    }

    @Override
    public String id() {
        return CosmeticsRoutes.CONTROLLER;
    }

    @Override
    public MenuDecision routeGuard(MenuContext context) {
        UUID portalId = PortalRoutes.portalId(context.route());
        Optional<PortalMenuView> portal = portals.portal(portalId);
        if (portal.isEmpty() || !portals.canManage(context.viewer(), portalId)) {
            return MenuDecision.denyAndClose(MenuNotices.hud(context.viewer(), WormholesMessages.PORTAL_EDIT_DENIED));
        }
        return MenuDecision.allow();
    }

    @Override
    public MenuBuild build(MenuContext context) {
        PortalMenuView view = require(context);
        return switch (context.route().screen()) {
            case CosmeticsRoutes.BLACKOUT -> blackout(context, view);
            case CosmeticsRoutes.AMBIENT -> ambient(context, view);
            case CosmeticsRoutes.SKIN -> skin(context, view);
            case CosmeticsRoutes.COATING -> coating(context, view);
            case CosmeticsRoutes.STYLE -> style(context, view);
            default -> throw new IllegalArgumentException("cosmetics menus have no screen " + context.route().screen());
        };
    }

    @Override
    public boolean touches(MenuRoute route, MenuScope scope) {
        return scope instanceof MenuScope.Portal portal && portal.portalId().equals(PortalRoutes.portalId(route));
    }

    private MenuBuild blackout(MenuContext context, PortalMenuView view) {
        Parts parts = parts(context, view);
        MenuStrings strings = parts.strings();
        BlackoutColor current = view.blackoutColor();
        parts.elements().add(new LabelElement(common("blackout-color-placard", lines(strings, WormholesMessages.PORTAL_MENU_BLACKOUT_COLOR_PLACARD,
            args("color", current.displayName())), MenuIcon.item(current.blockState()), null, new MenuSlot(0, 0)).build()));
        BlackoutColor[] colors = BlackoutColor.values();
        for (int index = 0; index < colors.length; index++) {
            BlackoutColor color = colors[index];
            boolean selected = color == current;
            String id = "blackout-color-" + color.name().toLowerCase(Locale.ROOT);
            parts.elements().add(new ListEntryElement(common(id, lines(strings, WormholesMessages.PORTAL_MENU_BLACKOUT_COLOR_OPTION,
                args("color", color.displayName())), MenuIcon.item(color.blockState(), 1, selected), null, grid(index, 1)).interactions(PRESS).build(),
                selected));
            parts.bindings().guard(id, parts.manage()).on(id, MenuInteraction.PRIMARY, (ctx, action) -> chooseBlackout(ctx, color));
        }
        back(parts, new MenuSlot(0, 3));
        return build(parts, CosmeticsRoutes.BLACKOUT, MenuMessages.TITLE_BLACKOUT, new ChestLayout(view.routerTitle(), 4, ChestPane.BLACK, null));
    }

    private MenuBuild ambient(MenuContext context, PortalMenuView view) {
        Parts parts = parts(context, view);
        MenuStrings strings = parts.strings();
        int rgb = view.ambientColor();
        parts.elements().add(new LabelElement(common("ambient-color-placard", lines(strings, WormholesMessages.PORTAL_MENU_AMBIENT_COLOR_PLACARD,
            args("color", hex(rgb))), MenuIcon.item("minecraft:firework_star"), null, new MenuSlot(0, 0)).build()));
        for (AmbientChannel channel : AmbientChannel.values()) {
            channel(parts, channel, rgb);
        }
        List<DyeSwatch> palette = cosmetics.dyePalette();
        DyeSwatch nearest = nearest(palette, rgb);
        for (int index = 0; index < palette.size(); index++) {
            DyeSwatch swatch = palette.get(index);
            boolean selected = swatch.equals(nearest);
            String id = "ambient-color-" + swatch.name();
            parts.elements().add(new ListEntryElement(common(id, lines(strings, WormholesMessages.PORTAL_MENU_AMBIENT_COLOR_OPTION,
                args("color", swatch.displayName())), MenuIcon.item(swatch.itemId(), 1, selected), null, grid(index, 2)).interactions(PRESS).build(),
                selected));
            parts.bindings().guard(id, parts.manage()).on(id, MenuInteraction.PRIMARY, (ctx, action) -> chooseDye(ctx, swatch));
        }
        back(parts, new MenuSlot(0, 4));
        return build(parts, CosmeticsRoutes.AMBIENT, MenuMessages.TITLE_AMBIENT, new ChestLayout(view.routerTitle(), 5, ChestPane.BLACK, null));
    }

    private MenuBuild skin(MenuContext context, PortalMenuView view) {
        Parts parts = parts(context, view);
        MenuStrings strings = parts.strings();
        parts.elements().add(new LabelElement(common("surface-skin-placard", lines(strings, WormholesMessages.PORTAL_MENU_SURFACE_SKIN_PLACARD,
            args("skin", skinDisplay(strings, view))), MenuIcon.item(view.surfaceSkinItemId()), null, new MenuSlot(0, 0)).build()));
        parts.elements().add(new ButtonElement(common("surface-skin-glass", lines(strings, WormholesMessages.PORTAL_MENU_SURFACE_SKIN_GLASS,
            MessageArgs.empty()), MenuIcon.item(GLASS_SKIN, 1, GLASS_SKIN.equals(view.surfaceSkin())), null, new MenuSlot(-1, 1))
            .interactions(PRESS).build()));
        parts.bindings().guard("surface-skin-glass", parts.manage().and(MenuGuards.surfaceSkin(portals, view.id())))
            .on("surface-skin-glass", MenuInteraction.PRIMARY, (ctx, action) -> setSkin(ctx, GLASS_SKIN));
        parts.elements().add(new ButtonElement(common("surface-skin-clear", lines(strings, WormholesMessages.PORTAL_MENU_SURFACE_SKIN_CLEAR,
            MessageArgs.empty()), MenuIcon.item("minecraft:barrier"), "delete", new MenuSlot(1, 1)).interactions(PRESS).build()));
        parts.bindings().guard("surface-skin-clear", parts.manage().and(this::clearAllowed))
            .on("surface-skin-clear", MenuInteraction.PRIMARY, (ctx, action) -> hasSkin(require(ctx)) ? setSkin(ctx, "") : MenuResult.stay());
        back(parts, new MenuSlot(0, 2));
        return build(parts, CosmeticsRoutes.SKIN, MenuMessages.TITLE_SKIN, new ChestLayout(view.routerTitle(), 3, ChestPane.CYAN, null));
    }

    private MenuBuild coating(MenuContext context, PortalMenuView view) {
        Parts parts = parts(context, view);
        MenuStrings strings = parts.strings();
        ApertureCoating coating = view.coating();
        parts.elements().add(new LabelElement(common("coating-placard", lines(strings, WormholesMessages.PORTAL_MENU_COATING_PLACARD,
            coatingArgs(strings, coating, view.mirror())), MenuIcon.item("minecraft:glass"), null, new MenuSlot(0, 0)).build()));
        for (CoatingPercent percent : CoatingPercent.values()) {
            percent(parts, percent, percent.get(coating, view.mirror()), view.mirror());
        }
        for (CoatingChannel channel : CoatingChannel.values()) {
            coatingChannel(parts, channel, coating.rgb());
        }
        List<DyeSwatch> palette = cosmetics.dyePalette();
        DyeSwatch nearest = nearest(palette, coating.rgb());
        for (int index = 0; index < palette.size(); index++) {
            DyeSwatch swatch = palette.get(index);
            boolean selected = swatch.equals(nearest);
            String id = "coating-color-" + swatch.name();
            parts.elements().add(new ListEntryElement(common(id, lines(strings, WormholesMessages.PORTAL_MENU_AMBIENT_COLOR_OPTION,
                args("color", swatch.displayName())), MenuIcon.item(swatch.itemId(), 1, selected), null, grid(index, 3)).interactions(PRESS).build(),
                selected));
            parts.bindings().guard(id, parts.manage()).on(id, MenuInteraction.PRIMARY, (ctx, action) -> chooseBase(ctx, swatch));
        }
        back(parts, new MenuSlot(0, 5));
        return build(parts, CosmeticsRoutes.COATING, MenuMessages.TITLE_COATING, new ChestLayout(view.routerTitle(), 6, ChestPane.BLACK, null));
    }

    private MenuBuild style(MenuContext context, PortalMenuView view) {
        Parts parts = parts(context, view);
        MenuStrings strings = parts.strings();
        ViewStyle style = view.style();
        parts.elements().add(new LabelElement(common("style-placard", lines(strings, WormholesMessages.PORTAL_MENU_STYLE_PLACARD,
            styleArgs(strings, style)), MenuIcon.item("minecraft:painting"), null, new MenuSlot(0, 0)).build()));
        for (StyleNumber number : StyleNumber.values()) {
            styleNumber(parts, number, style);
        }
        List<String> filters = List.of(PortalMenuText.plain(strings, WormholesMessages.PORTAL_LABEL_STYLE_FILTER_NEAREST),
            PortalMenuText.plain(strings, WormholesMessages.PORTAL_LABEL_STYLE_FILTER_SMOOTH));
        String filter = filters.get(style.filter().ordinal());
        parts.elements().add(new CycleElement(common("style-filter", styleSwitchLines(strings, WormholesMessages.PORTAL_LABEL_STYLE_FILTER, filter),
            MenuIcon.item("minecraft:map", 1, style.filter() == ViewStyle.Filter.SMOOTH), null, new MenuSlot(-2, 2)).interactions(PRESS).build(),
            filters, style.filter().ordinal()));
        parts.bindings().guard("style-filter", parts.manage()).on("style-filter", MenuInteraction.PRIMARY, (ctx, action) -> {
            ViewStyle current = require(ctx).style();
            ViewStyle.Filter next = current.filter() == ViewStyle.Filter.NEAREST ? ViewStyle.Filter.SMOOTH : ViewStyle.Filter.NEAREST;
            return apply(ctx, new PortalEdit.StyleChange(current.withFilter(next)), WormholesMessages.PORTAL_LABEL_STYLE_FILTER,
                filterName(ctx.strings(), next));
        });
        parts.elements().add(new ToggleElement(common("style-hold", styleSwitchLines(strings, WormholesMessages.PORTAL_LABEL_STYLE_HOLD,
            PortalMenuText.onOff(strings, style.hold())), MenuIcon.item("minecraft:clock", 1, style.hold()), null, new MenuSlot(0, 2))
            .interactions(PRESS).build(), style.hold()));
        parts.bindings().guard("style-hold", parts.manage()).on("style-hold", MenuInteraction.PRIMARY, (ctx, action) -> {
            ViewStyle current = require(ctx).style();
            return apply(ctx, new PortalEdit.StyleChange(current.withHold(!current.hold())), WormholesMessages.PORTAL_LABEL_STYLE_HOLD,
                PortalMenuText.onOff(ctx.strings(), !current.hold()));
        });
        back(parts, new MenuSlot(0, 3));
        return build(parts, CosmeticsRoutes.STYLE, MenuMessages.TITLE_STYLE, new ChestLayout(view.routerTitle(), 4, ChestPane.BLACK, null));
    }

    public static MessageArgs styleArgs(MenuStrings strings, ViewStyle style) {
        String off = PortalMenuText.onOff(strings, false);
        return MessageArgs.builder()
            .untrusted("grid", style.grid() ? style.gridColumns() + " x " + style.gridRows() : off)
            .untrusted("filter", filterName(strings, style.filter()))
            .untrusted("ratio", StyleNumber.FRAME_RATIO.display(strings, style))
            .untrusted("hz", StyleNumber.MAX_HZ.display(strings, style))
            .untrusted("state", PortalMenuText.onOff(strings, style.hold()))
            .untrusted("trail", StyleNumber.TRAIL.display(strings, style))
            .build();
    }

    private void styleNumber(Parts parts, StyleNumber number, ViewStyle style) {
        MenuStrings strings = parts.strings();
        double value = number.get(style);
        String display = number.display(strings, style);
        MenuLines lines = lines(strings, WormholesMessages.PORTAL_MENU_AMBIENT_CHANNEL, MessageArgs.builder()
            .untrusted("label", PortalMenuText.plain(strings, number.label()))
            .untrusted("value", display)
            .untrusted("step", stepText(number.step()))
            .untrusted("large_step", stepText(number.bigStep()))
            .build());
        parts.elements().add(new NumberElement(common(number.id(), lines, MenuIcon.item(number.itemId(), 1, value > number.min()), null,
            new MenuSlot(number.position(), number.row())).interactions(NUMBER).build(), value, number.min(), number.max(), number.step(),
            number.bigStep(), display));
        parts.bindings().guard(number.id(), parts.manage());
        for (MenuInteraction interaction : NUMBER) {
            parts.bindings().on(number.id(), interaction, (ctx, action) -> adjustStyle(ctx, action, number));
        }
    }

    private MenuResult adjustStyle(MenuContext context, MenuAction action, StyleNumber number) {
        PortalMenuView view = require(context);
        double previous = number.get(view.style());
        double target = Math.max(number.min(), Math.min(number.max(), switch (action.interaction()) {
            case INCREMENT -> previous + number.step();
            case DECREMENT -> previous - number.step();
            case BIG_INCREMENT -> previous + number.bigStep();
            case BIG_DECREMENT -> previous - number.bigStep();
            case SET_VALUE -> ((MenuValue.Number) action.value()).number();
            default -> previous;
        }));
        PortalEditOutcome outcome = portals.edit(context.viewer(), view.id(), new PortalEdit.StyleChange(number.set(view.style(), target)));
        if (outcome instanceof PortalEditOutcome.Refused refused) {
            return MenuResult.stay(notice(context, view, refused.reason(), refused.arguments(), MenuFeedbackStyle.WARNING));
        }
        PortalMenuView after = portals.portal(view.id()).orElse(view);
        if (number.get(after.style()) == previous) {
            return MenuResult.stay();
        }
        return MenuResult.stay(changed(context, after, number.label(), number.display(context.strings(), after.style())));
    }

    private static MenuLines styleSwitchLines(MenuStrings strings, TextKey label, String value) {
        return lines(strings, WormholesMessages.PORTAL_MENU_STYLE_SWITCH, MessageArgs.builder()
            .untrusted("label", PortalMenuText.plain(strings, label))
            .untrusted("value", value)
            .build());
    }

    private static String filterName(MenuStrings strings, ViewStyle.Filter filter) {
        return PortalMenuText.plain(strings, filter == ViewStyle.Filter.SMOOTH
            ? WormholesMessages.PORTAL_LABEL_STYLE_FILTER_SMOOTH
            : WormholesMessages.PORTAL_LABEL_STYLE_FILTER_NEAREST);
    }

    public static MessageArgs coatingArgs(MenuStrings strings, ApertureCoating coating, boolean mirror) {
        return MessageArgs.builder()
            .untrusted("level_label", PortalMenuText.plain(strings, CoatingPercent.LEVEL.label(mirror)))
            .untrusted("level", CoatingPercent.LEVEL.get(coating, mirror))
            .untrusted("sheen", CoatingPercent.SHEEN.get(coating, mirror))
            .untrusted("color", hex(coating.rgb()))
            .build();
    }

    private void percent(Parts parts, CoatingPercent percent, int value, boolean mirror) {
        MenuStrings strings = parts.strings();
        MenuLines lines = lines(strings, WormholesMessages.PORTAL_MENU_COATING_PERCENT, MessageArgs.builder()
            .untrusted("label", PortalMenuText.plain(strings, percent.label(mirror)))
            .untrusted("value", value)
            .untrusted("step", PERCENT_STEP)
            .untrusted("large_step", PERCENT_BIG_STEP)
            .build());
        parts.elements().add(new NumberElement(common(percent.id(), lines, MenuIcon.item(percent.itemId()), null, new MenuSlot(percent.position(), 1))
            .interactions(NUMBER).build(), value, 0, PERCENT_MAX, PERCENT_STEP, PERCENT_BIG_STEP, value + "%"));
        parts.bindings().guard(percent.id(), parts.manage());
        for (MenuInteraction interaction : NUMBER) {
            parts.bindings().on(percent.id(), interaction, (ctx, action) -> adjustPercent(ctx, action, percent));
        }
    }

    private void coatingChannel(Parts parts, CoatingChannel channel, int rgb) {
        MenuStrings strings = parts.strings();
        int value = channel.channel().get(rgb);
        MenuLines lines = lines(strings, WormholesMessages.PORTAL_MENU_AMBIENT_CHANNEL, MessageArgs.builder()
            .untrusted("label", PortalMenuText.plain(strings, channel.channel().label()))
            .untrusted("value", value)
            .untrusted("step", CHANNEL_STEP)
            .untrusted("large_step", CHANNEL_BIG_STEP)
            .build());
        parts.elements().add(new NumberElement(common(channel.id(), lines, MenuIcon.item(channel.channel().itemId()), null,
            new MenuSlot(channel.channel().position(), 2)).interactions(NUMBER).build(), value, 0, CHANNEL_MAX, CHANNEL_STEP, CHANNEL_BIG_STEP,
            Integer.toString(value)));
        parts.bindings().guard(channel.id(), parts.manage());
        for (MenuInteraction interaction : NUMBER) {
            parts.bindings().on(channel.id(), interaction, (ctx, action) -> adjustCoatingChannel(ctx, action, channel.channel()));
        }
    }

    private void channel(Parts parts, AmbientChannel channel, int rgb) {
        MenuStrings strings = parts.strings();
        int value = channel.get(rgb);
        MenuLines lines = lines(strings, WormholesMessages.PORTAL_MENU_AMBIENT_CHANNEL, MessageArgs.builder()
            .untrusted("label", PortalMenuText.plain(strings, channel.label()))
            .untrusted("value", value)
            .untrusted("step", CHANNEL_STEP)
            .untrusted("large_step", CHANNEL_BIG_STEP)
            .build());
        parts.elements().add(new NumberElement(common(channel.id(), lines, MenuIcon.item(channel.itemId()), null, new MenuSlot(channel.position(), 1))
            .interactions(NUMBER).build(), value, 0, CHANNEL_MAX, CHANNEL_STEP, CHANNEL_BIG_STEP, Integer.toString(value)));
        parts.bindings().guard(channel.id(), parts.manage());
        for (MenuInteraction interaction : NUMBER) {
            parts.bindings().on(channel.id(), interaction, (ctx, action) -> adjustChannel(ctx, action, channel));
        }
    }

    private void back(Parts parts, MenuSlot slot) {
        parts.elements().add(new ButtonElement(common("back-to-settings", lines(parts.strings(), WormholesMessages.PORTAL_MENU_BACK_SETTINGS,
            MessageArgs.empty()), MenuIcon.item("minecraft:arrow"), null, slot).interactions(PRESS).nativeHidden(true).build()));
        UUID portalId = parts.view().id();
        parts.bindings().guard("back-to-settings", parts.manage())
            .on("back-to-settings", MenuInteraction.PRIMARY, (ctx, action) -> MenuResult.navigate(PortalRoutes.settings(portalId), NavigateMode.POP_TO, null));
    }

    private MenuResult chooseBlackout(MenuContext context, BlackoutColor color) {
        return apply(context, new PortalEdit.BlackoutColorChoice(color), WormholesMessages.PORTAL_NETWORK_LABEL_BLACKOUT_COLOR, color.displayName());
    }

    private MenuResult chooseDye(MenuContext context, DyeSwatch swatch) {
        return apply(context, new PortalEdit.AmbientColor(swatch.rgb()), WormholesMessages.PORTAL_NETWORK_LABEL_AMBIENT_COLOR, swatch.displayName());
    }

    private MenuResult setSkin(MenuContext context, String skin) {
        PortalMenuView view = require(context);
        PortalEditOutcome outcome = portals.edit(context.viewer(), view.id(), new PortalEdit.SurfaceSkin(skin));
        if (outcome instanceof PortalEditOutcome.Refused refused) {
            return MenuResult.stay(notice(context, view, refused.reason(), refused.arguments(), MenuFeedbackStyle.WARNING));
        }
        PortalMenuView after = portals.portal(view.id()).orElse(view);
        return MenuResult.stay(changed(context, after, WormholesMessages.PORTAL_NETWORK_LABEL_SURFACE_SKIN, skinDisplay(context.strings(), after)));
    }

    private MenuResult adjustChannel(MenuContext context, MenuAction action, AmbientChannel channel) {
        PortalMenuView view = require(context);
        int previous = channel.get(view.ambientColor());
        int target = Math.max(0, Math.min(CHANNEL_MAX, target(previous, action)));
        PortalEditOutcome outcome = portals.edit(context.viewer(), view.id(), new PortalEdit.AmbientColor(channel.set(view.ambientColor(), target)));
        if (outcome instanceof PortalEditOutcome.Refused refused) {
            return MenuResult.stay(notice(context, view, refused.reason(), refused.arguments(), MenuFeedbackStyle.WARNING));
        }
        PortalMenuView after = portals.portal(view.id()).orElse(view);
        int current = channel.get(after.ambientColor());
        if (current == previous) {
            return MenuResult.stay();
        }
        return MenuResult.stay(changed(context, after, channel.label(), Integer.toString(current)));
    }

    private MenuResult chooseBase(MenuContext context, DyeSwatch swatch) {
        PortalMenuView view = require(context);
        return apply(context, new PortalEdit.CoatingChange(view.coating().withRgb(swatch.rgb())),
            WormholesMessages.PORTAL_LABEL_COATING_COLOR, swatch.displayName());
    }

    private MenuResult adjustPercent(MenuContext context, MenuAction action, CoatingPercent percent) {
        PortalMenuView view = require(context);
        int previous = percent.get(view.coating(), view.mirror());
        int target = Math.max(0, Math.min(PERCENT_MAX, percentTarget(previous, action)));
        PortalEditOutcome outcome = portals.edit(context.viewer(), view.id(),
            new PortalEdit.CoatingChange(percent.set(view.coating(), target, view.mirror())));
        if (outcome instanceof PortalEditOutcome.Refused refused) {
            return MenuResult.stay(notice(context, view, refused.reason(), refused.arguments(), MenuFeedbackStyle.WARNING));
        }
        PortalMenuView after = portals.portal(view.id()).orElse(view);
        int current = percent.get(after.coating(), after.mirror());
        if (current == previous) {
            return MenuResult.stay();
        }
        return MenuResult.stay(changed(context, after, percent.label(after.mirror()), current + "%"));
    }

    private MenuResult adjustCoatingChannel(MenuContext context, MenuAction action, AmbientChannel channel) {
        PortalMenuView view = require(context);
        ApertureCoating coating = view.coating();
        int previous = channel.get(coating.rgb());
        int target = Math.max(0, Math.min(CHANNEL_MAX, target(previous, action)));
        PortalEditOutcome outcome = portals.edit(context.viewer(), view.id(),
            new PortalEdit.CoatingChange(coating.withRgb(channel.set(coating.rgb(), target))));
        if (outcome instanceof PortalEditOutcome.Refused refused) {
            return MenuResult.stay(notice(context, view, refused.reason(), refused.arguments(), MenuFeedbackStyle.WARNING));
        }
        PortalMenuView after = portals.portal(view.id()).orElse(view);
        int current = channel.get(after.coating().rgb());
        if (current == previous) {
            return MenuResult.stay();
        }
        return MenuResult.stay(changed(context, after, channel.label(), Integer.toString(current)));
    }

    private MenuResult apply(MenuContext context, PortalEdit edit, TextKey label, String value) {
        PortalMenuView view = require(context);
        PortalEditOutcome outcome = portals.edit(context.viewer(), view.id(), edit);
        if (outcome instanceof PortalEditOutcome.Refused refused) {
            return MenuResult.stay(notice(context, view, refused.reason(), refused.arguments(), MenuFeedbackStyle.WARNING));
        }
        return MenuResult.stay(changed(context, view, label, value));
    }

    private MenuDecision clearAllowed(MenuContext context, MenuAction action) {
        PortalMenuView view = require(context);
        if (!hasSkin(view)) {
            return MenuDecision.allow();
        }
        return MenuGuards.surfaceSkin(portals, view.id()).check(context, action);
    }

    private MenuNotice changed(MenuContext context, PortalMenuView view, TextKey label, String value) {
        return notice(context, view, WormholesMessages.PORTAL_NETWORK_VALUE_CHANGED, MessageArgs.builder()
            .untrusted("label", PortalMenuText.plain(context.strings(), label))
            .untrusted("value", value)
            .build(), MenuFeedbackStyle.SUCCESS);
    }

    private MenuNotice notice(MenuContext context, PortalMenuView view, TextKey key, MessageArgs arguments, MenuFeedbackStyle style) {
        return PortalMenuText.settingNotice(context.viewer(), view, key, arguments, style);
    }

    private PortalMenuView require(MenuContext context) {
        UUID portalId = PortalRoutes.portalId(context.route());
        return portals.portal(portalId).orElseThrow(() -> new IllegalStateException("portal " + portalId + " is gone"));
    }

    private Parts parts(MenuContext context, PortalMenuView view) {
        return new Parts(context, view, MenuGuards.manage(portals, view.id()), new ArrayList<>(36), MenuBindings.builder());
    }

    private static MenuBuild build(Parts parts, String screenId, TextKey title, ChestLayout chest) {
        MenuStrings strings = parts.strings();
        PortalMenuView view = parts.view();
        MenuScreen screen = MenuScreen.builder(screenId)
            .title(strings.text(title))
            .context(strings.text(MenuMessages.CONTEXT_PORTAL, MessageArgs.builder()
                .untrusted("portal", view.name())
                .untrusted("type", PortalMenuText.currentMode(strings, view))
                .build()))
            .elements(parts.elements())
            .build();
        return new MenuBuild(screen, chest, parts.bindings().build());
    }

    private static DyeSwatch nearest(List<DyeSwatch> palette, int rgb) {
        int red = (rgb >> 16) & 0xFF;
        int green = (rgb >> 8) & 0xFF;
        int blue = rgb & 0xFF;
        DyeSwatch best = null;
        long bestDistance = Long.MAX_VALUE;
        for (DyeSwatch swatch : palette) {
            long dr = red - ((swatch.rgb() >> 16) & 0xFF);
            long dg = green - ((swatch.rgb() >> 8) & 0xFF);
            long db = blue - (swatch.rgb() & 0xFF);
            long distance = dr * dr + dg * dg + db * db;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = swatch;
            }
        }
        return best;
    }

    private static String skinDisplay(MenuStrings strings, PortalMenuView view) {
        return hasSkin(view) ? view.surfaceSkin() : PortalMenuText.plain(strings, WormholesMessages.PORTAL_LABEL_SKIN_NONE);
    }

    private static boolean hasSkin(PortalMenuView view) {
        return !view.surfaceSkin().isEmpty();
    }

    private static int target(int previous, MenuAction action) {
        return switch (action.interaction()) {
            case INCREMENT -> previous + CHANNEL_STEP;
            case DECREMENT -> previous - CHANNEL_STEP;
            case BIG_INCREMENT -> previous + CHANNEL_BIG_STEP;
            case BIG_DECREMENT -> previous - CHANNEL_BIG_STEP;
            case SET_VALUE -> (int) Math.round(((MenuValue.Number) action.value()).number());
            default -> previous;
        };
    }

    private static int percentTarget(int previous, MenuAction action) {
        return switch (action.interaction()) {
            case INCREMENT -> previous + PERCENT_STEP;
            case DECREMENT -> previous - PERCENT_STEP;
            case BIG_INCREMENT -> previous + PERCENT_BIG_STEP;
            case BIG_DECREMENT -> previous - PERCENT_BIG_STEP;
            case SET_VALUE -> (int) Math.round(((MenuValue.Number) action.value()).number());
            default -> previous;
        };
    }

    private static int percent(float fraction) {
        return Math.round(fraction * PERCENT_MAX);
    }

    private static MenuSlot grid(int index, int firstRow) {
        return new MenuSlot(-4 + index % GRID_WIDTH, firstRow + index / GRID_WIDTH);
    }

    private static String stepText(double step) {
        return step == Math.rint(step) ? Long.toString((long) step) : Double.toString(step);
    }

    private static String hex(int rgb) {
        return String.format(Locale.ROOT, "#%06X", rgb);
    }

    private static MenuElementCommon.Builder common(String id, MenuLines lines, MenuIcon icon, String sprite, MenuSlot slot) {
        return MenuElementCommon.builder(id)
            .lines(lines)
            .icon(icon)
            .nativeIcon(sprite == null ? null : MenuIcon.sprite(sprite))
            .chestSlot(slot);
    }

    private static MenuLines lines(MenuStrings strings, LinesKey key, MessageArgs arguments) {
        return strings.lines(key, arguments, CHEST_HINTS.getOrDefault(key, 0));
    }

    private static MessageArgs args(String name, Object value) {
        return MessageArgs.builder().untrusted(name, value).build();
    }

    private enum AmbientChannel {
        RED("ambient-red", WormholesMessages.PORTAL_LABEL_AMBIENT_RED, "minecraft:red_dye", 16, -2),
        GREEN("ambient-green", WormholesMessages.PORTAL_LABEL_AMBIENT_GREEN, "minecraft:green_dye", 8, 0),
        BLUE("ambient-blue", WormholesMessages.PORTAL_LABEL_AMBIENT_BLUE, "minecraft:blue_dye", 0, 2);

        private final String id;
        private final TextKey label;
        private final String itemId;
        private final int shift;
        private final int position;

        AmbientChannel(String id, TextKey label, String itemId, int shift, int position) {
            this.id = id;
            this.label = label;
            this.itemId = itemId;
            this.shift = shift;
            this.position = position;
        }

        String id() {
            return id;
        }

        TextKey label() {
            return label;
        }

        String itemId() {
            return itemId;
        }

        int position() {
            return position;
        }

        int get(int rgb) {
            return (rgb >> shift) & 0xFF;
        }

        int set(int rgb, int value) {
            return (rgb & ~(0xFF << shift) & 0xFFFFFF) | (value << shift);
        }
    }

    /** A mirror shows its opacity as reflectance, the share of the reflection left visible. */
    private enum CoatingPercent {
        LEVEL("coating-opacity", WormholesMessages.PORTAL_LABEL_COATING_OPACITY, "minecraft:glass", -1),
        SHEEN("coating-sheen", WormholesMessages.PORTAL_LABEL_COATING_SHEEN, "minecraft:spyglass", 1);

        private final String id;
        private final TextKey label;
        private final String itemId;
        private final int position;

        CoatingPercent(String id, TextKey label, String itemId, int position) {
            this.id = id;
            this.label = label;
            this.itemId = itemId;
            this.position = position;
        }

        String id() {
            return id;
        }

        TextKey label(boolean mirror) {
            return this == LEVEL && mirror ? WormholesMessages.PORTAL_LABEL_COATING_REFLECTANCE : label;
        }

        String itemId() {
            return itemId;
        }

        int position() {
            return position;
        }

        int get(ApertureCoating coating, boolean mirror) {
            if (this == SHEEN) {
                return percent(coating.sheen());
            }
            int opacity = percent(coating.opacity());
            return mirror ? PERCENT_MAX - opacity : opacity;
        }

        ApertureCoating set(ApertureCoating coating, int percent, boolean mirror) {
            if (this == SHEEN) {
                return coating.withSheen(percent / (float) PERCENT_MAX);
            }
            return coating.withOpacity((mirror ? PERCENT_MAX - percent : percent) / (float) PERCENT_MAX);
        }
    }

    private enum CoatingChannel {
        RED("coating-red", AmbientChannel.RED),
        GREEN("coating-green", AmbientChannel.GREEN),
        BLUE("coating-blue", AmbientChannel.BLUE);

        private final String id;
        private final AmbientChannel channel;

        CoatingChannel(String id, AmbientChannel channel) {
            this.id = id;
            this.channel = channel;
        }

        String id() {
            return id;
        }

        AmbientChannel channel() {
            return channel;
        }
    }

    /** Frame ratio is shown and edited as a whole percentage of rendered frames. */
    private enum StyleNumber {
        GRID_COLUMNS("style-grid-columns", WormholesMessages.PORTAL_LABEL_STYLE_GRID_COLUMNS, "minecraft:iron_bars", -3, 1, 0, ViewStyle.MAX_GRID, 1, 16),
        GRID_ROWS("style-grid-rows", WormholesMessages.PORTAL_LABEL_STYLE_GRID_ROWS, "minecraft:chain", -1, 1, 0, ViewStyle.MAX_GRID, 1, 16),
        FRAME_RATIO("style-frame-ratio", WormholesMessages.PORTAL_LABEL_STYLE_FRAME_RATIO, "minecraft:repeater", 1, 1, 1, PERCENT_MAX, 5, 25),
        MAX_HZ("style-max-hz", WormholesMessages.PORTAL_LABEL_STYLE_MAX_HZ, "minecraft:comparator", 3, 1, 0, (int) ViewStyle.MAX_HZ, 1, 10),
        TRAIL("style-trail", WormholesMessages.PORTAL_LABEL_STYLE_TRAIL, "minecraft:phantom_membrane", 2, 2, 0, (int) ViewStyle.MAX_TRAIL_HALF_LIFE, 0.5D, 5);

        private final String id;
        private final TextKey label;
        private final String itemId;
        private final int position;
        private final int row;
        private final double min;
        private final double max;
        private final double step;
        private final double bigStep;

        StyleNumber(String id, TextKey label, String itemId, int position, int row, double min, double max, double step, double bigStep) {
            this.id = id;
            this.label = label;
            this.itemId = itemId;
            this.position = position;
            this.row = row;
            this.min = min;
            this.max = max;
            this.step = step;
            this.bigStep = bigStep;
        }

        String id() {
            return id;
        }

        TextKey label() {
            return label;
        }

        String itemId() {
            return itemId;
        }

        int position() {
            return position;
        }

        int row() {
            return row;
        }

        double min() {
            return min;
        }

        double max() {
            return max;
        }

        double step() {
            return step;
        }

        double bigStep() {
            return bigStep;
        }

        double get(ViewStyle style) {
            return switch (this) {
                case GRID_COLUMNS -> style.gridColumns();
                case GRID_ROWS -> style.gridRows();
                case FRAME_RATIO -> Math.max(1, Math.round(style.frameRatio() * PERCENT_MAX));
                case MAX_HZ -> Math.round(style.maxHz());
                case TRAIL -> Math.round(style.trailHalfLife() * 10.0F) / 10.0D;
            };
        }

        ViewStyle set(ViewStyle style, double value) {
            return switch (this) {
                case GRID_COLUMNS -> style.withGrid((int) Math.round(value), style.gridRows());
                case GRID_ROWS -> style.withGrid(style.gridColumns(), (int) Math.round(value));
                case FRAME_RATIO -> style.withFrameRatio(Math.round(value) / (float) PERCENT_MAX);
                case MAX_HZ -> style.withMaxHz(Math.round(value));
                case TRAIL -> style.withTrailHalfLife(Math.round(value * 10.0D) / 10.0F);
            };
        }

        String display(MenuStrings strings, ViewStyle style) {
            double value = get(style);
            if (this != FRAME_RATIO && value <= 0.0D) {
                return PortalMenuText.onOff(strings, false);
            }
            return switch (this) {
                case FRAME_RATIO -> (long) value + "%";
                case TRAIL -> String.format(Locale.ROOT, "%.1fs", value);
                default -> Long.toString((long) value);
            };
        }
    }

    private record Parts(MenuContext context, PortalMenuView view, MenuGuard manage, List<MenuElement> elements, MenuBindings.Builder bindings) {
        MenuStrings strings() {
            return context.strings();
        }
    }
}
