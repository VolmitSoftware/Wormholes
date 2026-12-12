package art.arcane.wormholes.clientgametest;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.render.counters.FrameSnapshot;
import art.arcane.optics.render.counters.FrameWindow;
import art.arcane.optics.render.counters.WindowStat;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.ClientPortal;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.WormholesClientConfig;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CloudStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.cells;
import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * Portal view styles: windows onto walls of coloured stripes. A 4x1 grid shows four flat columns with edges at u = k/4, the
 * smooth filter the midpoint of neighbouring cells there; a frame ratio of 1/4 captures exactly one frame in four, and on the
 * other frames neither the view nor the portal inside it renders; an Hz cap spaces captures; a held capture stays fixed to
 * the aperture while the camera moves and the destination changes; a trail blends a capture by its weight; standing at the
 * aperture shows the live view; clearing the style restores the exact pixels and frame counters; an unstyled window beside a
 * styled one keeps its projection table row; a coating draws over the surface; a circle and a nested portal are styled too.
 * Runs per streamed view path, then with seamless travel, where a device with native stencil views would draw the windows
 * and the mirror natively unless they are styled. Where the renderer draws no styles, a styled window must show its live view.
 */
public final class ViewStyleClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesViewStyle");
    private static final int TIMEOUT_TICKS = 900;
    private static final int SETTLE_TICKS = 12;
    private static final int COUNTED_FRAMES = 60;
    private static final int SETTLE_TIMEOUT_TICKS = 3000;
    private static final int STABLE_TICKS = 40;
    private static final Pattern RENDER_LINE = Pattern.compile("mesh=(\\d+) pending=(\\d+)");
    private static final double EYE_HEIGHT = 1.62D;
    private static final int Y = 100;
    private static final double PLANE = 20.5D;
    private static final BlockPos WINDOW = new BlockPos(40, Y, 20);
    private static final BlockPos WINDOW_DESTINATION = new BlockPos(40, Y, -30);
    private static final BlockPos NEIGHBOUR = new BlockPos(34, Y, 20);
    private static final BlockPos NEIGHBOUR_DESTINATION = new BlockPos(34, Y, -200);
    private static final BlockPos OUTER = new BlockPos(46, Y, 20);
    private static final BlockPos OUTER_DESTINATION = new BlockPos(46, Y, -70);
    private static final BlockPos INNER = new BlockPos(46, Y, -76);
    private static final BlockPos INNER_DESTINATION = new BlockPos(46, Y, -140);
    private static final BlockPos MIRROR = new BlockPos(52, Y, 20);
    /** Where the inner window appears through the outer portal: the outer pair moves the view by 90 blocks along z. */
    private static final double INNER_APPARENT_PLANE = -75.5D + 90.0D;
    private static final Vec3 CENTER = new Vec3(41.5D, 101.5D, PLANE);
    private static final Vec3 HEAD_ON_EYE = new Vec3(41.5D, 101.5D, 26.5D);
    private static final Vec3 SIDE_EYE = new Vec3(42.1D, 101.6D, 26.5D);
    private static final Vec3 LIVE_EYE = new Vec3(41.5D, 101.5D, 22.0D);
    private static final Vec3 OUTER_CENTER = new Vec3(47.5D, 101.5D, PLANE);
    private static final Vec3 NESTED_EYE = new Vec3(47.5D, 101.5D, 25.5D);
    private static final Vec3 MIRROR_CENTER = new Vec3(53.5D, 101.5D, PLANE);
    private static final Vec3 MIRROR_EYE = new Vec3(53.5D, 101.5D, 26.5D);
    private static final Vec3 SHAPE_CORNER = new Vec3(40.25D, 100.25D, PLANE);
    private static final int OPAQUE = 0xC03020;
    private static final int MID = 0x2060A0;
    private static final ViewStyle GRID = ViewStyle.NONE.withGrid(4, 1);
    private static final ViewStyle SMOOTH = GRID.withFilter(ViewStyle.Filter.SMOOTH);
    private static final ShapeDescriptor CIRCLE = ShapeDescriptor.parse("circle");
    private static final float TRAIL_HALF_LIFE = 4.0F;
    private static final boolean SHADER_PACK = Boolean.getBoolean("wormholes.test.shaderPackRequested");

    @Override
    public void runTest(ClientGameTestContext context) {
        List<String> failures = new ArrayList<>();
        boolean styles = context.computeOnClient(client -> StyleTap.supported()) && !SHADER_PACK;
        boolean counters = StreamedBenchTap.supported() && !SHADER_PACK;
        List<WormholesClientConfig.StreamedViewPath> paths = counters
            ? List.of(WormholesClientConfig.StreamedViewPath.PER_PROJECTION, WormholesClientConfig.StreamedViewPath.PROJECTION_TABLE,
                WormholesClientConfig.StreamedViewPath.MERGED)
            : List.of(WormholesClientConfig.StreamedViewPath.PER_PROJECTION);
        phase(context, false, paths, styles, failures);
        phase(context, true, List.of(WormholesClientConfig.StreamedViewPath.PER_PROJECTION), styles, failures);
        if (!failures.isEmpty()) {
            throw new AssertionError("View style checks failed: " + String.join("; ", failures));
        }
    }

    private static void phase(ClientGameTestContext context, boolean seamless, List<WormholesClientConfig.StreamedViewPath> paths, boolean styles,
                              List<String> failures) {
        ClientViewTestConfig.enableSeamless(seamless);
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            FabricConnection.of(singleplayer).waitForChunksDownload();
            context.waitFor(client -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            TestServerContext server = singleplayer.getServer();
            ServerPlayer player = server.computeOnServer(minecraftServer -> FabricConnection.of(singleplayer).getServerPlayer());
            Scene scene = server.computeOnServer(minecraftServer -> build(minecraftServer, player));
            boolean hidden = context.computeOnClient(ClientGui::hudHidden);
            CloudStatus clouds = context.computeOnClient(client -> client.options.cloudStatus().get());
            try {
                context.runOnClient(client -> {
                    client.options.cloudStatus().set(CloudStatus.OFF);
                    StreamedBenchTap.freeze(true);
                    if (!ClientGui.hudHidden(client)) {
                        ClientGui.toggleHud(client);
                    }
                });
                place(context, server, player, HEAD_ON_EYE, CENTER);
                FabricConnection.of(singleplayer).waitForChunksRender();
                context.waitFor(client -> drawn(WINDOW) && drawn(NEIGHBOUR) && drawn(OUTER), TIMEOUT_TICKS);
                settle(context);
                for (WormholesClientConfig.StreamedViewPath path : paths) {
                    context.runOnClient(client -> WormholesClient.instance().config().streamedViewPath = path.key());
                    if (StreamedBenchTap.supported()) {
                        context.waitFor(client -> path.key().equals(StreamedBenchTap.path()), TIMEOUT_TICKS);
                    }
                    context.waitTicks(SETTLE_TICKS);
                    String label = (seamless ? "seamless" : "streamed") + "-" + path.key();
                    LOGGER.info("WORMHOLES_VIEW_STYLE_PATH {} {}", label, route(WINDOW));
                    Ctx ctx = new Ctx(context, server, player, scene, label, failures);
                    if (!styles) {
                        unsupported(ctx);
                        continue;
                    }
                    grid(ctx, path);
                    nested(ctx);
                    if (path == paths.getFirst()) {
                        heldTrailAndCadence(ctx);
                        circle(ctx);
                    }
                    if (seamless) {
                        nativeViews(ctx);
                    }
                }
            } finally {
                context.runOnClient(client -> {
                    StreamedBenchTap.freeze(false);
                    client.options.cloudStatus().set(clouds);
                    if (ClientGui.hudHidden(client) != hidden) {
                        ClientGui.toggleHud(client);
                    }
                    WormholesClient.instance().config().streamedViewPath = WormholesClientConfig.DEFAULT_STREAMED_VIEW_PATH.key();
                });
            }
        } finally {
            ClientViewTestConfig.enable();
        }
    }

    /** The grid, its smooth filter, a coating over it, an unstyled neighbour, and clearing it again. */
    private static void grid(Ctx ctx, WormholesClientConfig.StreamedViewPath path) {
        place(ctx.context, ctx.server, ctx.player, HEAD_ON_EYE, CENTER);
        style(ctx, ctx.scene.window, WINDOW, ViewStyle.NONE);
        Probe plain = capture(ctx.context);
        Counters plainCounters = counters(ctx.context);
        ctx.context.takeScreenshot("view-style-" + ctx.label + "-plain");

        style(ctx, ctx.scene.window, WINDOW, GRID);
        Probe grid = capture(ctx.context);
        ctx.context.takeScreenshot("view-style-" + ctx.label + "-grid");
        StyleTap.Proof window = proof(ctx.context, WINDOW);
        ctx.check("surface-drawn", window != null && window.surfaceDrawn() && window.captures() > 0, String.valueOf(window));
        columns(ctx, "grid", grid, WINDOW_FRAME, true);
        int neighbourChanged = plain.differingPixels(grid, plain.box(NEIGHBOUR_FRAME));
        ctx.check("neighbour-identical", neighbourChanged == 0, neighbourChanged + " differing pixels in the unstyled window");
        if (path != WormholesClientConfig.StreamedViewPath.PER_PROJECTION) {
            StyleTap.Proof neighbour = proof(ctx.context, NEIGHBOUR);
            String drawnPath = ctx.context.computeOnClient(client -> StreamedBenchTap.path());
            ctx.check("neighbour-keeps-path", neighbour != null && neighbour.planned() && !neighbour.surfaceDrawn() && !window.planned()
                && drawnPath.equals(path.key()), "neighbour " + neighbour + " window " + window + " path " + drawnPath);
        }
        Counters gridCounters = counters(ctx.context);
        if (gridCounters != null) {
            ctx.check("grid-counters", gridCounters.surfaceDraws.equals("1..1") && gridCounters.captures.equals("1..1"),
                "captures " + gridCounters.captures + " surface draws " + gridCounters.surfaceDraws);
        }

        style(ctx, ctx.scene.window, WINDOW, SMOOTH);
        Probe smooth = capture(ctx.context);
        ctx.context.takeScreenshot("view-style-" + ctx.label + "-smooth");
        for (int k = 1; k < 4; k++) {
            int left = smooth.at(WINDOW_FRAME.point((2 * k - 1) / 8.0D, 0.5D));
            int right = smooth.at(WINDOW_FRAME.point((2 * k + 1) / 8.0D, 0.5D));
            int edge = smooth.at(WINDOW_FRAME.point(k / 4.0D, 0.5D));
            int expected = midpoint(left, right);
            ctx.check("smooth-edge-" + k, within(edge, expected, 4) && distance(left, right) > 30,
                "u=" + k + "/4 " + hex(edge) + " expected " + hex(expected) + " between " + hex(left) + " and " + hex(right));
        }

        style(ctx, ctx.scene.window, WINDOW, GRID);
        coat(ctx, new ApertureCoating(1.0F, 0.0F, OPAQUE));
        Probe opaque = capture(ctx.context);
        int centre = opaque.at(WINDOW_FRAME.point(0.375D, 0.5D));
        ctx.check("coating-opaque", within(centre, OPAQUE, 3), "centre " + hex(centre));
        coat(ctx, new ApertureCoating(0.5F, 0.0F, MID));
        Probe mid = capture(ctx.context);
        ctx.context.takeScreenshot("view-style-" + ctx.label + "-coated");
        int cell = grid.at(WINDOW_FRAME.point(0.375D, 0.5D));
        int coated = mid.at(WINDOW_FRAME.point(0.375D, 0.5D));
        ctx.check("coating-over-surface", within(coated, midpoint(cell, MID), 3),
            "cell " + hex(cell) + " coated " + hex(coated) + " expected " + hex(midpoint(cell, MID)));
        coat(ctx, ApertureCoating.NONE);

        style(ctx, ctx.scene.window, WINDOW, ViewStyle.NONE);
        Probe cleared = capture(ctx.context);
        Counters clearedCounters = counters(ctx.context);
        int changed = plain.differingPixels(cleared, plain.box(new int[] {0, 0, plain.frame.width() - 1, plain.frame.height() - 1}));
        ctx.check("cleared-identical", changed == 0, changed + " differing pixels in the frame");
        if (plainCounters != null) {
            ctx.check("cleared-counters", plainCounters.equals(clearedCounters), "plain " + plainCounters + ", cleared " + clearedCounters);
        }
    }

    /** A styled window inside another portal's view, then the outer portal on a 1/4 frame ratio. */
    private static void nested(Ctx ctx) {
        place(ctx.context, ctx.server, ctx.player, NESTED_EYE, OUTER_CENTER);
        style(ctx, ctx.scene.inner, INNER, ViewStyle.NONE);
        Probe before = capture(ctx.context);
        style(ctx, ctx.scene.inner, INNER, GRID);
        Probe after = capture(ctx.context);
        ctx.context.takeScreenshot("view-style-" + ctx.label + "-nested");
        columns(ctx, "nested", after, INNER_FRAME, true);
        int outsideOuter = before.differingPixels(after, before.box(new int[] {0, 0, before.frame.width() - 1, before.frame.height() - 1}))
            - before.differingPixels(after, before.box(OUTER_FRAME.box(ctx.context, 6)));
        ctx.check("nested-confined", outsideOuter == 0, outsideOuter + " pixels changed outside the outer aperture");
        style(ctx, ctx.scene.inner, INNER, ViewStyle.NONE);

        if (StreamedBenchTap.supported()) {
            style(ctx, ctx.scene.outer, OUTER, GRID.withFrameRatio(0.25F));
            FrameWindow window = count(ctx.context);
            int due = window.count(frame -> frame.captures() == 1 && frame.projections(1) == 1);
            int skipped = window.count(frame -> frame.captures() == 0 && frame.projections(1) == 0 && frame.surfaceDraws() >= 1);
            long depthZero = window.stat(frame -> frame.projections(0)).max() - window.stat(frame -> frame.projections(0)).min();
            ctx.check("ratio-quarter", due == COUNTED_FRAMES / 4 && skipped == COUNTED_FRAMES - COUNTED_FRAMES / 4 && depthZero == 1,
                due + " frames rendered the outer view and its child, " + skipped + " drew the surface only, depth-0 views vary by " + depthZero);
            style(ctx, ctx.scene.outer, OUTER, ViewStyle.NONE);
        }
        place(ctx.context, ctx.server, ctx.player, HEAD_ON_EYE, CENTER);
    }

    /** Hold, its lock to the aperture, a trailed release, an Hz cap and the live view beside the aperture. */
    private static void heldTrailAndCadence(Ctx ctx) {
        place(ctx.context, ctx.server, ctx.player, HEAD_ON_EYE, CENTER);
        style(ctx, ctx.scene.window, WINDOW, GRID);
        Probe live = capture(ctx.context);
        style(ctx, ctx.scene.window, WINDOW, GRID.withHold(true));
        long heldCaptures = proof(ctx.context, WINDOW).captures();
        ctx.server.runOnServer(minecraftServer -> stripes(minecraftServer.overworld(), WINDOW_DESTINATION.getZ() - 10, true));
        ctx.context.waitTicks(SETTLE_TICKS * 2);
        Probe held = capture(ctx.context);
        int changed = live.differingPixels(held, live.box(WINDOW_FRAME.box(ctx.context, 4)));
        long afterCaptures = proof(ctx.context, WINDOW).captures();
        ctx.check("hold-keeps-capture", changed == 0 && afterCaptures == heldCaptures,
            changed + " aperture pixels changed, captures " + heldCaptures + " -> " + afterCaptures);
        place(ctx.context, ctx.server, ctx.player, SIDE_EYE, CENTER);
        Probe moved = capture(ctx.context);
        ctx.context.takeScreenshot("view-style-" + ctx.label + "-held-moved");
        boolean locked = true;
        StringBuilder cells = new StringBuilder();
        for (int k = 0; k < 4; k++) {
            int was = live.at(WINDOW_FRAME.point((2 * k + 1) / 8.0D, 0.5D));
            int now = moved.at(WINDOW_FRAME.point((2 * k + 1) / 8.0D, 0.5D));
            locked &= within(now, was, 1);
            cells.append(' ').append(hex(was)).append("->").append(hex(now));
        }
        ctx.check("hold-locked-to-aperture", locked, "cells" + cells);
        place(ctx.context, ctx.server, ctx.player, HEAD_ON_EYE, CENTER);

        ViewStyle trail = GRID.withTrailHalfLife(TRAIL_HALF_LIFE).withMaxHz(ViewStyle.MIN_HZ);
        style(ctx, ctx.scene.window, WINDOW, trail);
        StyleTap.Proof released = proof(ctx.context, WINDOW);
        Probe trailed = capture(ctx.context);
        ctx.context.takeScreenshot("view-style-" + ctx.label + "-trail");
        style(ctx, ctx.scene.window, WINDOW, GRID.withMaxHz(1.0F));
        long first = proof(ctx.context, WINDOW).captures();
        ctx.context.waitTicks(60);
        StyleTap.Proof capped = proof(ctx.context, WINDOW);
        long taken = capped.captures() - first;
        double interval = (capped.capturedNanos() - capped.previousNanos()) / 1_000_000_000.0D;
        ctx.check("hz-cap", taken >= 1 && taken <= 4 && interval >= 0.99D,
            String.format(Locale.ROOT, "%d captures in 60 ticks, last interval %.3fs", taken, interval));

        Probe dark = capture(ctx.context);
        double seconds = (released.capturedNanos() - released.previousNanos()) / 1_000_000_000.0D;
        double weight = trail.trailWeight(seconds);
        boolean blended = Math.abs(weight - released.weight()) < 1.0E-4D && released.captures() == heldCaptures + 1;
        StringBuilder mixed = new StringBuilder();
        for (int k = 0; k < 4; k++) {
            Vec3 point = WINDOW_FRAME.point((2 * k + 1) / 8.0D, 0.5D);
            int expected = blend(live.at(point), dark.at(point), weight);
            int actual = trailed.at(point);
            blended &= within(actual, expected, 3);
            mixed.append(' ').append(hex(actual)).append('/').append(hex(expected));
        }
        ctx.check("trail-weight", blended, String.format(Locale.ROOT, "weight %.4f after %.3fs (renderer %.4f), cells%s", weight, seconds,
            released.weight(), mixed));

        ctx.server.runOnServer(minecraftServer -> stripes(minecraftServer.overworld(), WINDOW_DESTINATION.getZ() - 10, false));
        style(ctx, ctx.scene.window, WINDOW, GRID);
        place(ctx.context, ctx.server, ctx.player, LIVE_EYE, CENTER);
        Counters near = counters(ctx.context);
        Probe nearStyled = capture(ctx.context);
        style(ctx, ctx.scene.window, WINDOW, ViewStyle.NONE);
        Probe nearPlain = capture(ctx.context);
        int nearChanged = nearStyled.differingPixels(nearPlain, nearStyled.box(new int[] {0, 0, nearStyled.frame.width() - 1, nearStyled.frame.height() - 1}));
        ctx.check("near-aperture-live", nearChanged == 0 && (near == null || near.captures.equals("0..0") && near.surfaceDraws.equals("0..0")),
            nearChanged + " differing pixels from the unstyled view, counters " + near);
        place(ctx.context, ctx.server, ctx.player, HEAD_ON_EYE, CENTER);
    }

    private static void circle(Ctx ctx) {
        ShapeDescriptor original = ctx.context.computeOnClient(client -> portal(WINDOW).geometry().shape());
        shape(ctx, CIRCLE);
        Probe plain = capture(ctx.context);
        style(ctx, ctx.scene.window, WINDOW, GRID);
        Probe styled = capture(ctx.context);
        ctx.context.takeScreenshot("view-style-" + ctx.label + "-circle");
        boolean flat = true;
        for (int k = 1; k < 3; k++) {
            int top = styled.at(WINDOW_FRAME.point(k / 4.0D + 0.125D, 0.35D));
            int bottom = styled.at(WINDOW_FRAME.point(k / 4.0D + 0.125D, 0.65D));
            flat &= within(top, bottom, 1);
        }
        int cornerBefore = plain.at(SHAPE_CORNER);
        int cornerAfter = styled.at(SHAPE_CORNER);
        ctx.check("circle", flat && within(cornerAfter, cornerBefore, 1), "columns flat " + flat + ", outside the circle " + hex(cornerBefore)
            + " -> " + hex(cornerAfter));
        style(ctx, ctx.scene.window, WINDOW, ViewStyle.NONE);
        shape(ctx, original);
    }

    /** With seamless travel: a styled same-dimension window and mirror leave native stencil views and draw from surfaces. */
    private static void nativeViews(Ctx ctx) {
        boolean stencil = ctx.context.computeOnClient(client -> PortalBackends.decision().stencilViews());
        place(ctx.context, ctx.server, ctx.player, HEAD_ON_EYE, CENTER);
        boolean claimedPlain = ctx.context.computeOnClient(client -> PortalStencilRenderer.instance().claims(portal(WINDOW).geometry()));
        style(ctx, ctx.scene.window, WINDOW, GRID);
        boolean claimedStyled = ctx.context.computeOnClient(client -> PortalStencilRenderer.instance().claims(portal(WINDOW).geometry()));
        Probe styled = capture(ctx.context);
        columns(ctx, "native-window", styled, WINDOW_FRAME, true);
        ctx.check("native-window-route", claimedPlain == stencil && !claimedStyled && proof(ctx.context, WINDOW).surfaceDrawn(),
            "stencil views " + stencil + ", claimed unstyled " + claimedPlain + ", claimed styled " + claimedStyled);
        style(ctx, ctx.scene.window, WINDOW, ViewStyle.NONE);

        place(ctx.context, ctx.server, ctx.player, MIRROR_EYE, MIRROR_CENTER);
        ClientPortal mirrorPortal = ctx.context.computeOnClient(client -> portal(MIRROR));
        if (mirrorPortal == null) {
            ctx.check("native-mirror", false, "the mirror has no streamed portal on this client");
            return;
        }
        boolean mirrorClaimedPlain = ctx.context.computeOnClient(client -> PortalStencilRenderer.instance().claims(portal(MIRROR).geometry()));
        style(ctx, ctx.scene.mirror, MIRROR, GRID);
        Probe mirror = capture(ctx.context);
        ctx.context.takeScreenshot("view-style-" + ctx.label + "-mirror");
        boolean mirrorClaimed = ctx.context.computeOnClient(client -> PortalStencilRenderer.instance().claims(portal(MIRROR).geometry()));
        columns(ctx, "native-mirror", mirror, MIRROR_FRAME, false);
        StyleTap.Proof proof = proof(ctx.context, MIRROR);
        ctx.check("native-mirror-route", mirrorClaimedPlain == stencil && !mirrorClaimed && proof != null && proof.surfaceDrawn(),
            "claimed unstyled " + mirrorClaimedPlain + ", claimed styled " + mirrorClaimed + ", " + proof);
        style(ctx, ctx.scene.mirror, MIRROR, ViewStyle.NONE);
        place(ctx.context, ctx.server, ctx.player, HEAD_ON_EYE, CENTER);
    }

    /** Where styles are not drawn, or under a shader pack, a styled window arrives at the client and shows its live view. */
    private static void unsupported(Ctx ctx) {
        place(ctx.context, ctx.server, ctx.player, HEAD_ON_EYE, CENTER);
        style(ctx, ctx.scene.window, WINDOW, ViewStyle.NONE);
        Probe plain = capture(ctx.context);
        style(ctx, ctx.scene.window, WINDOW, GRID);
        Probe styled = capture(ctx.context);
        ctx.context.takeScreenshot("view-style-" + ctx.label + "-live");
        int[] box = WINDOW_FRAME.box(ctx.context, 4);
        int before = plain.boxAverage(box);
        int after = styled.boxAverage(box);
        boolean flat = true;
        for (int k = 0; k < 4; k++) {
            flat &= within(styled.at(WINDOW_FRAME.point(k / 4.0D + 0.05D, 0.5D)), styled.at(WINDOW_FRAME.point(k / 4.0D + 0.2D, 0.5D)), 1);
        }
        ctx.check("live-unstyled", within(after, before, SHADER_PACK ? 4 : 1) && !flat,
            "aperture mean " + hex(before) + " -> " + hex(after) + ", columns flat " + flat);
        style(ctx, ctx.scene.window, WINDOW, ViewStyle.NONE);
    }

    /**
     * The four columns of a 4x1 grid: flat inside, and with {@code edges} different across every interior edge u = k/4,
     * since each cell centre sees a different stripe.
     */
    private static void columns(Ctx ctx, String name, Probe probe, Aperture aperture, boolean edges) {
        boolean flat = true;
        StringBuilder detail = new StringBuilder();
        for (int k = 0; k < 4; k++) {
            int reference = probe.at(aperture.point(k / 4.0D + 0.125D, 0.5D));
            for (double u : new double[] {0.05D, 0.2D}) {
                for (double v : new double[] {0.2D, 0.5D, 0.8D}) {
                    int sample = probe.at(aperture.point(k / 4.0D + u, v));
                    if (!within(sample, reference, 1)) {
                        flat = false;
                        detail.append(" column ").append(k).append(" at ").append(k / 4.0D + u).append(',').append(v).append(' ')
                            .append(hex(sample)).append('/').append(hex(reference));
                    }
                }
            }
        }
        boolean distinct = true;
        if (edges) {
            for (int k = 1; k < 4; k++) {
                int left = probe.at(aperture.point(k / 4.0D - 0.03D, 0.5D));
                int right = probe.at(aperture.point(k / 4.0D + 0.03D, 0.5D));
                if (distance(left, right) <= 30) {
                    distinct = false;
                    detail.append(" edge ").append(k).append(' ').append(hex(left)).append('|').append(hex(right));
                }
            }
        }
        ctx.check(name + "-columns", flat && distinct, flat && distinct ? "flat columns with edges at k/4" : detail.toString());
    }

    /** Waits until no mesh build is pending and the mesh count has held for a while. */
    private static void settle(ClientGameTestContext context) {
        long stableSince = -1L;
        String last = "";
        for (int tick = 0; tick < SETTLE_TIMEOUT_TICKS; tick++) {
            String line = context.computeOnClient(client -> ClientPortalRenderer.instance().debugLine());
            Matcher matcher = RENDER_LINE.matcher(line);
            boolean idle = matcher.find() && matcher.group(2).equals("0");
            String meshes = idle ? matcher.group(1) : "";
            if (idle && meshes.equals(last)) {
                if (stableSince < 0L) {
                    stableSince = tick;
                }
                if (tick - stableSince >= STABLE_TICKS) {
                    return;
                }
            } else {
                stableSince = -1L;
            }
            last = meshes;
            context.waitTick();
        }
        throw new AssertionError("scene did not settle in " + SETTLE_TIMEOUT_TICKS + " ticks");
    }

    private static FrameWindow count(ClientGameTestContext context) {
        FrameWindow window = new FrameWindow(COUNTED_FRAMES);
        context.runOnClient(client -> StreamedBenchTap.start(window, COUNTED_FRAMES, true));
        context.waitFor(client -> StreamedBenchTap.recorded(), TIMEOUT_TICKS);
        context.runOnClient(client -> StreamedBenchTap.stop());
        return window;
    }

    private static Counters counters(ClientGameTestContext context) {
        if (!StreamedBenchTap.supported() || SHADER_PACK) {
            return null;
        }
        FrameWindow window = count(context);
        return new Counters(range(window.stat(FrameSnapshot::passes)), range(window.stat(FrameSnapshot::draws)),
            range(window.stat(FrameSnapshot::uploads)), range(window.stat(FrameSnapshot::projections)), range(window.stat(FrameSnapshot::captures)),
            range(window.stat(FrameSnapshot::surfaceDraws)));
    }

    private static String range(WindowStat stat) {
        return stat.min() + ".." + stat.max();
    }

    private record Counters(String passes, String draws, String uploads, String projections, String captures, String surfaceDraws) {
    }

    private static StyleTap.Proof proof(ClientGameTestContext context, BlockPos origin) {
        return context.computeOnClient(client -> {
            ClientPortal portal = portal(origin);
            return portal == null ? null : StyleTap.proof(portal.portalKey());
        });
    }

    private static String route(BlockPos origin) {
        return "stencilViews=" + PortalBackends.decision().stencilViews() + " stencilDrawn=" + PortalStencilRenderer.instance().drawnViews()
            + " streamedDrawn=" + ClientPortalRenderer.instance().drawnViews();
    }

    private static boolean drawn(BlockPos origin) {
        ClientPortal portal = portal(origin);
        if (portal == null) {
            return false;
        }
        return PortalStencilRenderer.instance().claims(portal.geometry()) || NativeClientViewAssertions.ready(portal.portalKey());
    }

    private record Scene(UUID window, UUID neighbour, UUID outer, UUID inner, UUID mirror) {
    }

    /**
     * Windows onto walls of sixteen coloured stripes ten blocks behind each destination, under the noon sky, with a grey
     * backdrop around the windows and a mirror at the end of the row.
     */
    private static Scene build(MinecraftServer server, ServerPlayer player) {
        ServerLevel level = server.overworld();
        level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        fill(level, new BlockPos(20, Y - 2, -215), 45, 30, 250, Blocks.AIR.defaultBlockState());
        fill(level, new BlockPos(20, Y - 2, 19), 45, 12, 1, MinecraftDyedItems.concreteBlock(DyeColor.GRAY).defaultBlockState());
        fill(level, new BlockPos(20, Y - 2, 20), 45, 1, 15, MinecraftDyedItems.concreteBlock(DyeColor.WHITE).defaultBlockState());
        for (BlockPos opening : List.of(WINDOW, NEIGHBOUR, OUTER)) {
            fill(level, new BlockPos(opening.getX(), opening.getY(), 19), 3, 3, 1, Blocks.AIR.defaultBlockState());
        }
        stripes(level, WINDOW_DESTINATION.getZ() - 10, false);
        stripes(level, NEIGHBOUR_DESTINATION.getZ() - 10, false);
        stripes(level, INNER_DESTINATION.getZ() - 10, false);
        fill(level, new BlockPos(20, Y - 1, OUTER_DESTINATION.getZ() - 12), 45, 20, 1, MinecraftDyedItems.concreteBlock(DyeColor.LIGHT_GRAY).defaultBlockState());
        WormholesModRuntime runtime = runtime(server);
        MinecraftPortal window = create(runtime, player, level, WINDOW);
        MinecraftPortal neighbour = create(runtime, player, level, NEIGHBOUR);
        MinecraftPortal outer = create(runtime, player, level, OUTER);
        MinecraftPortal inner = create(runtime, player, level, INNER);
        MinecraftPortal mirror = create(runtime, player, level, MIRROR);
        mirror.setMirrorMode(true);
        runtime.portals().save(mirror);
        link(runtime, player, window, create(runtime, player, level, WINDOW_DESTINATION));
        link(runtime, player, neighbour, create(runtime, player, level, NEIGHBOUR_DESTINATION));
        link(runtime, player, outer, create(runtime, player, level, OUTER_DESTINATION));
        link(runtime, player, inner, create(runtime, player, level, INNER_DESTINATION));
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().mayfly = true;
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
        return new Scene(window.getId(), neighbour.getId(), outer.getId(), inner.getId(), mirror.getId());
    }

    /** A wall at {@code z} of one-block stripes cycling through the dye colours, or all black. */
    private static void stripes(ServerLevel level, int z, boolean black) {
        DyeColor[] colors = DyeColor.values();
        for (int x = 20; x < 65; x++) {
            DyeColor color = black ? DyeColor.BLACK : colors[Math.floorMod(x, colors.length)];
            fill(level, new BlockPos(x, Y - 1, z), 1, 20, 1, MinecraftDyedItems.concreteBlock(color).defaultBlockState());
        }
    }

    private static MinecraftPortal create(WormholesModRuntime runtime, ServerPlayer player, ServerLevel level, BlockPos min) {
        MinecraftPortal portal = runtime.portals().create(player.getUUID(), level, cells(min), PortalType.PORTAL, new Vec3(0, 0, -1));
        if (portal == null) {
            throw new AssertionError("portal at " + min + " refused");
        }
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        runtime.portals().save(portal);
        return portal;
    }

    private static void link(WormholesModRuntime runtime, ServerPlayer player, MinecraftPortal source, MinecraftPortal destination) {
        if (!runtime.portals().link(player, source.getId(), destination.getId())) {
            throw new AssertionError("link from " + source.getId() + " refused");
        }
    }

    private static void place(ClientGameTestContext context, TestServerContext server, ServerPlayer player, Vec3 eye, Vec3 target) {
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        Vec3 feet = new Vec3(eye.x, eye.y - EYE_HEIGHT, eye.z);
        server.runOnServer(minecraftServer -> {
            player.teleportTo(player.level(), feet.x, feet.y, feet.z, Set.of(), yaw, pitch, false);
            player.setDeltaMovement(Vec3.ZERO);
        });
        context.waitFor(client -> client.player.position().distanceTo(feet) < 0.05D, TIMEOUT_TICKS);
        context.getInput().lookAt(yaw, pitch);
        context.waitTicks(SETTLE_TICKS);
    }

    private static void style(Ctx ctx, UUID id, BlockPos origin, ViewStyle style) {
        boolean updated = ctx.server.computeOnServer(minecraftServer -> runtime(minecraftServer).portals().update(ctx.player, id,
            portal -> portal.setStyle(style)));
        assertTrue(updated, "style update refused");
        ViewStyle sent = style.isNone() ? ViewStyle.NONE : style;
        ctx.context.waitFor(client -> portal(origin) != null && sent.equals(portal(origin).style()), TIMEOUT_TICKS);
        ctx.context.waitTicks(SETTLE_TICKS);
    }

    private static void coat(Ctx ctx, ApertureCoating coating) {
        boolean updated = ctx.server.computeOnServer(minecraftServer -> runtime(minecraftServer).portals().update(ctx.player, ctx.scene.window,
            portal -> portal.setCoating(coating)));
        assertTrue(updated, "coating update refused");
        ApertureCoating sent = coating.isNone(false) ? ApertureCoating.NONE : coating;
        ctx.context.waitFor(client -> portal(WINDOW) != null && sent.equals(portal(WINDOW).coating()), TIMEOUT_TICKS);
        ctx.context.waitTicks(SETTLE_TICKS);
    }

    private static void shape(Ctx ctx, ShapeDescriptor shape) {
        boolean[] accepted = new boolean[1];
        boolean updated = ctx.server.computeOnServer(minecraftServer -> runtime(minecraftServer).portals().update(ctx.player, ctx.scene.window,
            portal -> accepted[0] = portal.setApertureShape(shape)));
        assertTrue(updated && accepted[0], "shape " + shape + " refused");
        ctx.context.waitFor(client -> portal(WINDOW) != null && portal(WINDOW).geometry().shape().equals(shape) && drawn(WINDOW), TIMEOUT_TICKS);
        ctx.context.waitTicks(SETTLE_TICKS);
    }

    /** A window, or for {@link #INNER} the child the outer portal's view carries, since the client knows it only as that. */
    private static ClientPortal portal(BlockPos origin) {
        if (origin.equals(INNER)) {
            int parent = NativeClientViewAssertions.portalKey(OUTER);
            if (parent == 0) {
                return null;
            }
            for (ClientPortal candidate : WormholesClient.instance().session().portals().values()) {
                if (candidate.geometry().parentPortalKey() == parent) {
                    return candidate;
                }
            }
            return null;
        }
        int key = NativeClientViewAssertions.portalKey(origin);
        return key == 0 ? null : WormholesClient.instance().session().portal(key);
    }

    private static Probe capture(ClientGameTestContext context) {
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        context.runOnClient(client -> FramebufferProbe.capture(client, captured::set));
        context.waitFor(client -> captured.get() != null, TIMEOUT_TICKS);
        return new Probe(context, captured.get());
    }

    private static final Aperture WINDOW_FRAME = new Aperture(WINDOW.getX(), PLANE);
    private static final Aperture NEIGHBOUR_FRAME = new Aperture(NEIGHBOUR.getX(), PLANE);
    private static final Aperture OUTER_FRAME = new Aperture(OUTER.getX(), PLANE);
    private static final Aperture INNER_FRAME = new Aperture(INNER.getX(), INNER_APPARENT_PLANE);
    private static final Aperture MIRROR_FRAME = new Aperture(MIRROR.getX(), PLANE);

    /** A 3x3 aperture facing +z: {@code u} runs along +x, {@code v} up. */
    private record Aperture(int minX, double z) {
        Vec3 point(double u, double v) {
            return new Vec3(minX + 3.0D * u, Y + 3.0D * v, z);
        }

        /** Its screen box, shrunk by {@code margin} pixels, or grown for a negative margin. */
        int[] box(ClientGameTestContext context, int margin) {
            int[][] corners = context.computeOnClient(client -> new int[][] {FramebufferProbe.screen(client, point(0.0D, 1.0D)),
                FramebufferProbe.screen(client, point(1.0D, 0.0D))});
            assertTrue(corners[0] != null && corners[1] != null, "an aperture corner is off screen");
            return new int[] {Math.min(corners[0][0], corners[1][0]) + margin, Math.min(corners[0][1], corners[1][1]) + margin,
                Math.max(corners[0][0], corners[1][0]) - margin, Math.max(corners[0][1], corners[1][1]) - margin};
        }
    }

    private static final class Probe {
        private final ClientGameTestContext context;
        private final FramebufferProbe frame;

        private Probe(ClientGameTestContext context, FramebufferProbe frame) {
            this.context = context;
            this.frame = frame;
        }

        int at(Vec3 world) {
            int[] point = context.computeOnClient(client -> FramebufferProbe.screen(client, world));
            assertTrue(point != null, "sample point " + world + " is off screen");
            return frame.read(point[0], point[1]) & 0xFFFFFF;
        }

        int[] box(Aperture aperture) {
            return aperture.box(context, -2);
        }

        int[] box(int[] box) {
            return new int[] {Math.max(0, box[0]), Math.max(0, box[1]), Math.min(frame.width() - 1, box[2]), Math.min(frame.height() - 1, box[3])};
        }

        int boxAverage(int[] box) {
            long red = 0;
            long green = 0;
            long blue = 0;
            long count = 0;
            for (int y = box[1]; y <= box[3]; y++) {
                for (int x = box[0]; x <= box[2]; x++) {
                    int rgb = frame.read(x, y);
                    red += (rgb >> 16) & 255;
                    green += (rgb >> 8) & 255;
                    blue += rgb & 255;
                    count++;
                }
            }
            long divisor = Math.max(1, count);
            return (int) (red / divisor) << 16 | (int) (green / divisor) << 8 | (int) (blue / divisor);
        }

        int differingPixels(Probe other, int[] box) {
            int differing = 0;
            for (int y = box[1]; y <= box[3]; y++) {
                for (int x = box[0]; x <= box[2]; x++) {
                    if ((frame.read(x, y) & 0xFFFFFF) != (other.frame.read(x, y) & 0xFFFFFF)) {
                        differing++;
                    }
                }
            }
            return differing;
        }
    }

    private record Ctx(ClientGameTestContext context, TestServerContext server, ServerPlayer player, Scene scene, String label,
                       List<String> failures) {
        void check(String name, boolean passed, String detail) {
            LOGGER.info("WORMHOLES_VIEW_STYLE_CHECK {} {} {}", label + " " + name, passed ? "PASS" : "FAIL", detail);
            if (!passed) {
                failures.add(label + " " + name + ": " + detail);
            }
        }
    }

    private static int midpoint(int first, int second) {
        int red = (((first >> 16) & 255) + ((second >> 16) & 255) + 1) / 2;
        int green = (((first >> 8) & 255) + ((second >> 8) & 255) + 1) / 2;
        int blue = ((first & 255) + (second & 255) + 1) / 2;
        return red << 16 | green << 8 | blue;
    }

    private static int blend(int previous, int next, double weight) {
        int red = (int) Math.round(((previous >> 16) & 255) * (1.0D - weight) + ((next >> 16) & 255) * weight);
        int green = (int) Math.round(((previous >> 8) & 255) * (1.0D - weight) + ((next >> 8) & 255) * weight);
        int blue = (int) Math.round((previous & 255) * (1.0D - weight) + (next & 255) * weight);
        return red << 16 | green << 8 | blue;
    }

    private static boolean within(int actual, int expected, int tolerance) {
        for (int shift = 0; shift <= 16; shift += 8) {
            if (Math.abs(((actual >> shift) & 255) - ((expected >> shift) & 255)) > tolerance) {
                return false;
            }
        }
        return true;
    }

    private static int distance(int first, int second) {
        int distance = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            distance += Math.abs(((first >> shift) & 255) - ((second >> shift) & 255));
        }
        return distance;
    }

    private static String hex(int rgb) {
        return String.format(Locale.ROOT, "#%06X", rgb & 0xFFFFFF);
    }

    private static void fill(ServerLevel level, BlockPos min, int sizeX, int sizeY, int sizeZ, BlockState state) {
        for (int x = 0; x < sizeX; x++) {
            for (int y = 0; y < sizeY; y++) {
                for (int z = 0; z < sizeZ; z++) {
                    level.setBlockAndUpdate(min.offset(x, y, z), state);
                }
            }
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
