package art.arcane.wormholes.clientgametest;

import art.arcane.optics.aperture.ApertureCoating;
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

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.cells;
import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * Coated windows: a portal (not a mirror) onto a flat lit wall. A coating with no opacity and no sheen is pixel-identical
 * to an uncoated window and, where the frame counters exist, draws and passes exactly as many; opacity 1 shows the colour,
 * 0.5 the midpoint, sheen thickens the tint toward grazing angles as {@link ApertureCoating#alpha} says, pixels outside the
 * aperture or its shape never change, and a coated window seen through another portal is coated too. Runs once with every
 * view streamed and once with seamless travel, where a device with native stencil views draws the window through one.
 */
public final class ApertureCoatingClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesApertureCoating");
    private static final int TIMEOUT_TICKS = 900;
    private static final int SETTLE_TICKS = 12;
    private static final int COUNTED_FRAMES = 60;
    private static final int RADIUS = 2;
    private static final double EYE_HEIGHT = 1.62D;
    private static final int Y = 100;
    private static final BlockPos WINDOW = new BlockPos(40, Y, 20);
    private static final BlockPos WINDOW_DESTINATION = new BlockPos(40, Y, -30);
    /** The outer portal of the nested pair, beside the window, and the coated window its view holds. */
    private static final BlockPos OUTER = new BlockPos(32, Y, 20);
    private static final BlockPos OUTER_DESTINATION = new BlockPos(32, Y, -70);
    private static final BlockPos INNER = new BlockPos(32, Y, -76);
    private static final BlockPos INNER_DESTINATION = new BlockPos(32, Y, -140);
    private static final Vec3 CENTER = new Vec3(41.5D, 101.5D, 20.5D);
    private static final Vec3 OUTSIDE = new Vec3(39.6D, 101.5D, 20.5D);
    private static final Vec3 SHAPE_CORNER = new Vec3(40.25D, 100.25D, 20.5D);
    private static final Vec3 HEAD_ON_EYE = new Vec3(41.5D, 101.5D, 26.5D);
    private static final Vec3 GRAZING_EYE = new Vec3(48.96D, 101.5D, 22.5D);
    private static final Vec3 OUTER_CENTER = new Vec3(33.5D, 101.5D, 20.5D);
    private static final Vec3 NESTED_EYE = new Vec3(33.5D, 101.5D, 25.5D);
    private static final int OPAQUE = 0xC03020;
    private static final int MID = 0x2060A0;
    private static final int NESTED_COLOR = 0x10C040;
    private static final int NESTED_MIN_PIXELS = 400;
    private static final ShapeDescriptor CIRCLE = ShapeDescriptor.parse("circle");
    private static final boolean SHADER_PACK = Boolean.getBoolean("wormholes.test.shaderPackRequested");

    @Override
    public void runTest(ClientGameTestContext context) {
        List<String> failures = new ArrayList<>();
        boolean counters = StreamedBenchTap.supported() && !SHADER_PACK;
        List<WormholesClientConfig.StreamedViewPath> streamedPaths = counters
            ? List.of(WormholesClientConfig.StreamedViewPath.PER_PROJECTION, WormholesClientConfig.StreamedViewPath.PROJECTION_TABLE,
                WormholesClientConfig.StreamedViewPath.MERGED)
            : List.of(WormholesClientConfig.StreamedViewPath.PER_PROJECTION);
        phase(context, false, streamedPaths, failures);
        phase(context, true, List.of(WormholesClientConfig.StreamedViewPath.PER_PROJECTION), failures);
        if (!failures.isEmpty()) {
            throw new AssertionError("Window coating checks failed: " + String.join("; ", failures));
        }
    }

    private static void phase(ClientGameTestContext context, boolean seamless, List<WormholesClientConfig.StreamedViewPath> paths, List<String> failures) {
        ClientViewTestConfig.enableSeamless(seamless);
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            FabricConnection.of(singleplayer).waitForChunksDownload();
            context.waitFor(client -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            TestServerContext server = singleplayer.getServer();
            ServerPlayer player = server.computeOnServer(minecraftServer -> FabricConnection.of(singleplayer).getServerPlayer());
            UUID[] portals = server.computeOnServer(minecraftServer -> build(minecraftServer, player));
            UUID window = portals[0];
            UUID inner = portals[1];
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
                context.waitFor(client -> drawn(WINDOW), TIMEOUT_TICKS);
                context.waitTicks(SETTLE_TICKS);
                ShapeDescriptor original = context.computeOnClient(client -> portal(WINDOW).geometry().shape());
                for (WormholesClientConfig.StreamedViewPath path : paths) {
                    context.runOnClient(client -> WormholesClient.instance().config().streamedViewPath = path.key());
                    if (StreamedBenchTap.supported()) {
                        context.waitFor(client -> path.key().equals(StreamedBenchTap.path()), TIMEOUT_TICKS);
                    }
                    context.waitTicks(SETTLE_TICKS);
                    String label = (seamless ? "seamless" : "streamed") + "-" + path.key();
                    String route = context.computeOnClient(client -> "stencilViews=" + PortalBackends.decision().stencilViews()
                        + " stencilDrawn=" + PortalStencilRenderer.instance().drawnViews() + " streamedDrawn=" + ClientPortalRenderer.instance().drawnViews());
                    LOGGER.info("WORMHOLES_WINDOW_COATING_PATH {} {}", label, route);
                    run(context, server, player, window, label, original, failures);
                    nested(context, server, player, inner, label, failures);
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

    private static void run(ClientGameTestContext context, TestServerContext server, ServerPlayer player, UUID window, String label,
                            ShapeDescriptor original, List<String> failures) {
        place(context, server, player, HEAD_ON_EYE, CENTER);
        coat(context, server, player, window, WINDOW, ApertureCoating.NONE);
        Probe baseline = capture(context);
        Counters plain = counters(context);
        context.takeScreenshot("window-coating-" + label + "-uncoated");

        coat(context, server, player, window, WINDOW, new ApertureCoating(0.0F, 0.0F, OPAQUE));
        Probe clear = capture(context);
        Counters clearCounters = counters(context);
        int changed = baseline.differingPixels(clear, baseline.frameBox());
        if (SHADER_PACK) {
            int before = baseline.boxAverage(baseline.apertureBox());
            int after = clear.boxAverage(baseline.apertureBox());
            check(failures, label + " clear-unchanged", within(after, before, 2), "aperture mean " + hex(before) + " -> " + hex(after));
        } else {
            check(failures, label + " clear-identical", changed == 0, changed + " differing pixels in the frame");
        }
        if (plain != null) {
            check(failures, label + " clear-counters", plain.sameCost(clearCounters), "uncoated " + plain + ", clear " + clearCounters);
        }

        coat(context, server, player, window, WINDOW, new ApertureCoating(1.0F, 0.0F, OPAQUE));
        Probe opaque = capture(context);
        context.takeScreenshot("window-coating-" + label + "-opaque");
        int center = opaque.average(opaque.center());
        check(failures, label + " opacity-1-colour", within(center, OPAQUE, 3), "centre " + hex(center) + " colour " + hex(OPAQUE));
        int outsideBefore = baseline.average(baseline.outside());
        int outsideAfter = opaque.average(opaque.outside());
        check(failures, label + " outside-unchanged", within(outsideAfter, outsideBefore, 2), "outside " + hex(outsideBefore) + " -> " + hex(outsideAfter));

        coat(context, server, player, window, WINDOW, new ApertureCoating(0.5F, 0.0F, MID));
        Probe mid = capture(context);
        int view = baseline.average(baseline.center());
        int expected = midpoint(view, MID);
        int actual = mid.average(mid.center());
        check(failures, label + " opacity-half-midpoint", within(actual, expected, 3),
            "centre " + hex(actual) + " expected " + hex(expected) + " from view " + hex(view) + " and colour " + hex(MID));

        ApertureCoating sheen = new ApertureCoating(0.2F, 1.0F, 0x000000);
        double headOn = alpha(baseline, captureCoated(context, server, player, window, sheen));
        place(context, server, player, GRAZING_EYE, CENTER);
        coat(context, server, player, window, WINDOW, ApertureCoating.NONE);
        Probe grazingBaseline = capture(context);
        double grazing = alpha(grazingBaseline, captureCoated(context, server, player, window, sheen));
        context.takeScreenshot("window-coating-" + label + "-grazing");
        double expectedHeadOn = sheen.alpha(facing(HEAD_ON_EYE, CENTER), false);
        double expectedGrazing = sheen.alpha(facing(GRAZING_EYE, CENTER), false);
        check(failures, label + " sheen-grazing", grazing > headOn && Math.abs(headOn - expectedHeadOn) < 0.03D
                && Math.abs(grazing - expectedGrazing) < 0.03D,
            String.format(Locale.ROOT, "alpha head-on %.3f (expected %.3f), grazing %.3f (expected %.3f)", headOn, expectedHeadOn, grazing,
                expectedGrazing));
        place(context, server, player, HEAD_ON_EYE, CENTER);

        shape(context, server, player, window, CIRCLE);
        coat(context, server, player, window, WINDOW, ApertureCoating.NONE);
        Probe shapedBaseline = capture(context);
        coat(context, server, player, window, WINDOW, new ApertureCoating(1.0F, 0.0F, OPAQUE));
        Probe shaped = capture(context);
        context.takeScreenshot("window-coating-" + label + "-shaped");
        int shapedCenter = shaped.average(shaped.center());
        check(failures, label + " shaped-centre-colour", within(shapedCenter, OPAQUE, 3), "shaped centre " + hex(shapedCenter));
        int cornerBefore = shapedBaseline.average(shapedBaseline.corner());
        int cornerAfter = shaped.average(shaped.corner());
        check(failures, label + " shaped-corner-unchanged", within(cornerAfter, cornerBefore, 2),
            "outside shape " + hex(cornerBefore) + " -> " + hex(cornerAfter));
        shape(context, server, player, window, original);
        coat(context, server, player, window, WINDOW, ApertureCoating.NONE);
    }

    /**
     * The coated inner window as the outer portal shows it: every pixel the coating changes lies inside the outer aperture,
     * there are enough of them, and they show the coating's colour.
     */
    private static void nested(ClientGameTestContext context, TestServerContext server, ServerPlayer player, UUID inner, String label,
                               List<String> failures) {
        place(context, server, player, NESTED_EYE, OUTER_CENTER);
        coat(context, server, player, inner, INNER, ApertureCoating.NONE);
        Probe before = captureAt(context, OUTER_CENTER, new Vec3(32.0D, 103.0D, 20.5D), new Vec3(35.0D, 100.0D, 20.5D));
        coat(context, server, player, inner, INNER, new ApertureCoating(1.0F, 0.0F, NESTED_COLOR));
        Probe after = captureAt(context, OUTER_CENTER, new Vec3(32.0D, 103.0D, 20.5D), new Vec3(35.0D, 100.0D, 20.5D));
        context.takeScreenshot("window-coating-" + label + "-nested");
        int[] box = before.apertureBox();
        if (SHADER_PACK) {
            // Clouds drift and the pack's fog tints the far window, so count pixels that moved clearly toward the colour.
            int toward = 0;
            for (int y = box[1]; y <= box[3]; y++) {
                for (int x = box[0]; x <= box[2]; x++) {
                    int was = before.frame().read(x, y) & 0xFFFFFF;
                    int now = after.frame().read(x, y) & 0xFFFFFF;
                    if (distance(was, NESTED_COLOR) - distance(now, NESTED_COLOR) >= 30) {
                        toward++;
                    }
                }
            }
            check(failures, label + " nested-coated", toward >= NESTED_MIN_PIXELS,
                toward + " outer aperture pixels moved toward " + hex(NESTED_COLOR));
            coat(context, server, player, inner, INNER, ApertureCoating.NONE);
            place(context, server, player, HEAD_ON_EYE, CENTER);
            return;
        }
        int inside = 0;
        int outside = 0;
        int matching = 0;
        for (int y = 0; y < before.frame().height(); y++) {
            for (int x = 0; x < before.frame().width(); x++) {
                int was = before.frame().read(x, y) & 0xFFFFFF;
                int now = after.frame().read(x, y) & 0xFFFFFF;
                if (was == now) {
                    continue;
                }
                boolean within = x >= box[0] - 8 && x <= box[2] + 8 && y >= box[1] - 8 && y <= box[3] + 8;
                if (within) {
                    inside++;
                    if (within(now, NESTED_COLOR, 3)) {
                        matching++;
                    }
                } else {
                    outside++;
                }
            }
        }
        check(failures, label + " nested-coated", inside >= NESTED_MIN_PIXELS && outside == 0 && matching * 10 >= inside * 9,
            inside + " changed pixels inside the outer aperture, " + matching + " of them the coating colour, " + outside + " outside");
        coat(context, server, player, inner, INNER, ApertureCoating.NONE);
        place(context, server, player, HEAD_ON_EYE, CENTER);
    }

    /** Passes and draws over a window of frames, or null where the frame counters do not exist. */
    private static Counters counters(ClientGameTestContext context) {
        if (!context.computeOnClient(client -> StreamedBenchTap.supported()) || SHADER_PACK) {
            return null;
        }
        int[] settled = new int[1];
        long[] content = {Long.MIN_VALUE};
        context.waitFor(client -> {
            long now = NativeClientViewAssertions.content();
            settled[0] = NativeClientViewAssertions.idle() && now == content[0] ? settled[0] + 1 : 0;
            content[0] = now;
            return settled[0] >= SETTLE_TICKS;
        }, TIMEOUT_TICKS);
        FrameWindow window = new FrameWindow(COUNTED_FRAMES);
        context.runOnClient(client -> StreamedBenchTap.start(window, COUNTED_FRAMES, true));
        context.waitFor(client -> StreamedBenchTap.recorded(), TIMEOUT_TICKS);
        context.runOnClient(client -> StreamedBenchTap.stop());
        return new Counters(range(window.stat(FrameSnapshot::passes)), range(window.stat(FrameSnapshot::draws)),
            range(window.stat(FrameSnapshot::elements)), range(window.stat(FrameSnapshot::uploads)));
    }

    private static String range(WindowStat stat) {
        return stat.min() + ".." + stat.max();
    }

    private record Counters(String passes, String draws, String elements, String uploads) {
        /** Elements are left out: terrain sections still meshing in the background move them between windows. */
        boolean sameCost(Counters other) {
            return passes.equals(other.passes) && draws.equals(other.draws) && uploads.equals(other.uploads);
        }
    }

    private static boolean drawn(BlockPos origin) {
        ClientPortal portal = portal(origin);
        if (portal == null) {
            return false;
        }
        return PortalStencilRenderer.instance().claims(portal.geometry()) || NativeClientViewAssertions.ready(portal.portalKey());
    }

    private static Probe captureCoated(ClientGameTestContext context, TestServerContext server, ServerPlayer player, UUID window, ApertureCoating coating) {
        coat(context, server, player, window, WINDOW, coating);
        return capture(context);
    }

    /** Cosine between the view ray to {@code center} from {@code eye} and the aperture normal along z. */
    private static double facing(Vec3 eye, Vec3 center) {
        return Math.abs(eye.z - center.z) / eye.distanceTo(center);
    }

    /** The coating's weight over a black colour: one minus how much of the view still shows. */
    private static double alpha(Probe uncoated, Probe coated) {
        int view = uncoated.average(uncoated.center());
        int result = coated.average(coated.center());
        return 1.0D - (double) channels(result) / Math.max(1, channels(view));
    }

    /**
     * The window onto a light grey wall under the open noon sky, and beside it a portal whose view holds a second window
     * onto a lime wall. A dark backdrop stands behind both windows so the camera sees nothing else of the destinations.
     */
    private static UUID[] build(MinecraftServer server, ServerPlayer player) {
        ServerLevel level = server.overworld();
        level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        fill(level, new BlockPos(20, Y - 2, -150), 40, 30, 185, Blocks.AIR.defaultBlockState());
        fill(level, new BlockPos(20, Y - 2, 19), 40, 12, 1, MinecraftDyedItems.concreteBlock(DyeColor.GRAY).defaultBlockState());
        fill(level, new BlockPos(20, Y - 2, 20), 40, 1, 15, MinecraftDyedItems.concreteBlock(DyeColor.WHITE).defaultBlockState());
        clear(level, WINDOW);
        clear(level, OUTER);
        fill(level, new BlockPos(20, Y - 1, -40), 40, 20, 1, MinecraftDyedItems.concreteBlock(DyeColor.LIGHT_GRAY).defaultBlockState());
        fill(level, new BlockPos(20, Y - 1, -146), 40, 20, 1, MinecraftDyedItems.concreteBlock(DyeColor.LIME).defaultBlockState());
        WormholesModRuntime runtime = runtime(server);
        MinecraftPortal window = create(runtime, player, level, WINDOW);
        MinecraftPortal outer = create(runtime, player, level, OUTER);
        MinecraftPortal inner = create(runtime, player, level, INNER);
        link(runtime, player, window, create(runtime, player, level, WINDOW_DESTINATION));
        link(runtime, player, outer, create(runtime, player, level, OUTER_DESTINATION));
        link(runtime, player, inner, create(runtime, player, level, INNER_DESTINATION));
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().mayfly = true;
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
        return new UUID[] {window.getId(), inner.getId()};
    }

    /** Opens the backdrop where a window stands. */
    private static void clear(ServerLevel level, BlockPos min) {
        fill(level, new BlockPos(min.getX(), min.getY(), 19), 3, 3, 1, Blocks.AIR.defaultBlockState());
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

    private static void coat(ClientGameTestContext context, TestServerContext server, ServerPlayer player, UUID id, BlockPos origin,
                             ApertureCoating coating) {
        boolean updated = server.computeOnServer(minecraftServer -> runtime(minecraftServer).portals().update(player, id,
            portal -> portal.setCoating(coating)));
        assertTrue(updated, "coating update refused");
        ApertureCoating sent = coating.isNone(false) ? ApertureCoating.NONE : coating;
        context.waitFor(client -> portal(origin) != null && sent.equals(portal(origin).coating()), TIMEOUT_TICKS);
        context.waitTicks(SETTLE_TICKS);
    }

    private static void shape(ClientGameTestContext context, TestServerContext server, ServerPlayer player, UUID id, ShapeDescriptor shape) {
        boolean[] accepted = new boolean[1];
        boolean updated = server.computeOnServer(minecraftServer -> runtime(minecraftServer).portals().update(player, id,
            portal -> accepted[0] = portal.setApertureShape(shape)));
        assertTrue(updated && accepted[0], "shape " + shape + " refused");
        context.waitFor(client -> portal(WINDOW) != null && portal(WINDOW).geometry().shape().equals(shape) && drawn(WINDOW), TIMEOUT_TICKS);
        context.waitTicks(SETTLE_TICKS);
    }

    /** The window, or for {@link #INNER} the child the outer portal's view carries, since the client knows it only as that. */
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
        return captureAt(context, CENTER, new Vec3(40.0D, 103.0D, 20.5D), new Vec3(43.0D, 100.0D, 20.5D));
    }

    private static Probe captureAt(ClientGameTestContext context, Vec3 center, Vec3 topLeft, Vec3 bottomRight) {
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        int[][] points = context.computeOnClient(client -> new int[][] {FramebufferProbe.screen(client, center), FramebufferProbe.screen(client, OUTSIDE),
            FramebufferProbe.screen(client, SHAPE_CORNER), FramebufferProbe.screen(client, topLeft), FramebufferProbe.screen(client, bottomRight)});
        for (int[] point : points) {
            assertTrue(point != null, "a window sample point is off screen");
        }
        context.runOnClient(client -> FramebufferProbe.capture(client, captured::set));
        context.waitFor(client -> captured.get() != null, TIMEOUT_TICKS);
        return new Probe(captured.get(), points);
    }

    private static int midpoint(int first, int second) {
        int red = (((first >> 16) & 255) + ((second >> 16) & 255) + 1) / 2;
        int green = (((first >> 8) & 255) + ((second >> 8) & 255) + 1) / 2;
        int blue = ((first & 255) + (second & 255) + 1) / 2;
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

    private static int channels(int rgb) {
        return ((rgb >> 16) & 255) + ((rgb >> 8) & 255) + (rgb & 255);
    }

    private static String hex(int rgb) {
        return String.format(Locale.ROOT, "#%06X", rgb & 0xFFFFFF);
    }

    private static void check(List<String> failures, String name, boolean passed, String detail) {
        LOGGER.info("WORMHOLES_WINDOW_COATING_CHECK {} {} {}", name, passed ? "PASS" : "FAIL", detail);
        if (!passed) {
            failures.add(name + ": " + detail);
        }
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

    private record Probe(FramebufferProbe frame, int[][] points) {
        int[] center() {
            return points[0];
        }

        int[] outside() {
            return points[1];
        }

        int[] corner() {
            return points[2];
        }

        /** The screen box of the aperture, shrunk by a few pixels so its anti-aliased rim is left out. */
        int[] apertureBox() {
            int margin = 4;
            return new int[] {Math.min(points[3][0], points[4][0]) + margin, Math.min(points[3][1], points[4][1]) + margin,
                Math.max(points[3][0], points[4][0]) - margin, Math.max(points[3][1], points[4][1]) - margin};
        }

        int[] frameBox() {
            return new int[] {0, 0, frame.width() - 1, frame.height() - 1};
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

        int average(int[] point) {
            return frame.average(point[0], point[1], RADIUS) & 0xFFFFFF;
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
}
