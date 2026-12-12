package art.arcane.wormholes.clientgametest;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.counters.FractionStat;
import art.arcane.optics.render.counters.FrameWindow;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.ViewStreamCapability;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.cells;
import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * Coated mirror against a flat lit wall: a coating without opacity keeps the mirror pixel-identical to the uncoated one,
 * full opacity shows the colour, 0.5 the midpoint, sheen raises reflectance at grazing angles, and pixels outside
 * the aperture or its shape never change. Runs once with native mirrors and once per streamed view path.
 */
public final class MirrorCoatingClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesMirrorCoating");
    private static final int TIMEOUT_TICKS = 900;
    private static final int SETTLE_TICKS = 12;
    private static final int RADIUS = 2;
    private static final double EYE_HEIGHT = 1.62D;
    private static final BlockPos MIRROR_MIN = new BlockPos(40, 70, 20);
    private static final Vec3 CENTER = new Vec3(41.5D, 71.5D, 20.5D);
    private static final Vec3 OUTSIDE = new Vec3(39.6D, 71.5D, 20.5D);
    private static final Vec3 SHAPE_CORNER = new Vec3(40.25D, 70.25D, 20.5D);
    /** 24 degrees off the normal, so a server-streamed mirror shows the player's own reflection beside the aperture. */
    private static final Vec3 FRONT_EYE = new Vec3(44.8D, 71.5D, 27.5D);
    private static final Vec3 GRAZING_EYE = new Vec3(48.96D, 71.5D, 22.5D);
    private static final int OPAQUE_BASE = 0xC03020;
    private static final Vec3 HEAD_ON_EYE = new Vec3(41.5D, 71.5D, 26.5D);
    /** Close enough that the aperture runs past the top and bottom of the screen. */
    private static final Vec3 CLOSE_EYE = new Vec3(42.4D, 71.5D, 22.2D);
    private static final int COVERAGE_FRAMES = 8;
    private static final int BASE_TOLERANCE = 12;
    private static final int MID_BASE = 0x2060A0;
    private static final ShapeDescriptor CIRCLE = ShapeDescriptor.parse("circle");
    /** A shader pack draws streamed views shaded and per projection, and its temporal passes change pixels between frames. */
    private static final boolean SHADER_PACK = Boolean.getBoolean("wormholes.test.shaderPackRequested");

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enable();
        List<String> failures = new ArrayList<>();
        phase(context, true, List.of(WormholesClientConfig.StreamedViewPath.PER_PROJECTION), failures);
        phase(context, false, SHADER_PACK || !StreamedBenchTap.supported() ? List.of(WormholesClientConfig.StreamedViewPath.PER_PROJECTION)
            : List.of(WormholesClientConfig.StreamedViewPath.PER_PROJECTION, WormholesClientConfig.StreamedViewPath.PROJECTION_TABLE,
                WormholesClientConfig.StreamedViewPath.MERGED), failures);
        if (!failures.isEmpty()) {
            throw new AssertionError("Mirror coating checks failed: " + String.join("; ", failures));
        }
    }

    private static void phase(ClientGameTestContext context, boolean clientMirror, List<WormholesClientConfig.StreamedViewPath> paths, List<String> failures) {
        context.runOnClient(client -> {
            WormholesClientConfig config = WormholesClient.instance().config();
            config.clientMirror = clientMirror;
            config.selfReflection = false;
        });
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            FabricConnection.of(singleplayer).waitForChunksDownload();
            context.waitFor(client -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            check(failures, "session-client-mirror-" + clientMirror,
                context.computeOnClient(client -> WormholesClient.instance().session().has(ViewStreamCapability.CLIENT_MIRROR)) == clientMirror,
                "client mirror capability " + clientMirror);
            TestServerContext server = singleplayer.getServer();
            ServerPlayer player = server.computeOnServer(minecraftServer -> FabricConnection.of(singleplayer).getServerPlayer());
            UUID mirror = server.computeOnServer(minecraftServer -> build(minecraftServer, player));
            boolean hidden = context.computeOnClient(ClientGui::hudHidden);
            try {
                context.runOnClient(client -> {
                    if (!ClientGui.hudHidden(client)) {
                        ClientGui.toggleHud(client);
                    }
                });
                place(context, server, player, FRONT_EYE);
                FabricConnection.of(singleplayer).waitForChunksRender();
                context.waitFor(client -> NativeClientViewAssertions.ready(NativeClientViewAssertions.portalKey(MIRROR_MIN)), TIMEOUT_TICKS);
                context.waitTicks(SETTLE_TICKS);
                ShapeDescriptor original = context.computeOnClient(client -> clientPortal().geometry().shape());
                for (WormholesClientConfig.StreamedViewPath path : paths) {
                    context.runOnClient(client -> WormholesClient.instance().config().streamedViewPath = path.key());
                    String label = (clientMirror ? "native" : "streamed") + "-" + path.key();
                    run(context, server, player, mirror, label, clientMirror ? null : path, original, failures);
                }
            } finally {
                context.runOnClient(client -> {
                    if (ClientGui.hudHidden(client) != hidden) {
                        ClientGui.toggleHud(client);
                    }
                    WormholesClient.instance().config().streamedViewPath = WormholesClientConfig.DEFAULT_STREAMED_VIEW_PATH.key();
                });
                server.runOnServer(minecraftServer -> runtime(minecraftServer).portals().remove(player, mirror));
            }
        } finally {
            context.runOnClient(client -> {
                WormholesClientConfig config = WormholesClient.instance().config();
                config.clientMirror = true;
                config.selfReflection = true;
            });
        }
    }

    private static void run(ClientGameTestContext context, TestServerContext server, ServerPlayer player, UUID mirror, String label,
                            WormholesClientConfig.StreamedViewPath streamed, ShapeDescriptor original, List<String> failures) {
        coat(context, server, player, mirror, ApertureCoating.NONE);
        Probe baseline = capture(context);
        String route = context.computeOnClient(client -> "stencilViews=" + PortalBackends.decision().stencilViews()
            + " stencilDrawn=" + PortalStencilRenderer.instance().drawnViews() + " streamedDrawn=" + ClientPortalRenderer.instance().drawnViews() + " " + PortalStencilRenderer.instance().debugLine());
        LOGGER.info("WORMHOLES_COATING_PATH {} {}", label, route);
        context.takeScreenshot("mirror-coating-" + label + "-uncoated");

        coat(context, server, player, mirror, new ApertureCoating(0.0F, 1.0F, OPAQUE_BASE));
        Probe opaque = capture(context);
        int changed = baseline.differingPixels(opaque, baseline.apertureBox());
        if (SHADER_PACK) {
            coat(context, server, player, mirror, ApertureCoating.NONE);
            Probe again = capture(context);
            int noise = baseline.differingPixels(again, baseline.apertureBox());
            int before = baseline.boxAverage(baseline.apertureBox());
            int after = opaque.boxAverage(baseline.apertureBox());
            check(failures, label + " reflectance-1-unchanged", within(after, before, 2),
                "aperture mean " + hex(before) + " -> " + hex(after) + ", " + changed + " differing pixels against " + noise + " between two uncoated frames");
        } else {
            check(failures, label + " reflectance-1-identical", changed == 0, changed + " differing aperture pixels");
        }

        coat(context, server, player, mirror, new ApertureCoating(1.0F, 0.0F, OPAQUE_BASE));
        Probe base = capture(context);
        drewOn(context, failures, label + " base", streamed);
        context.takeScreenshot("mirror-coating-" + label + "-base");
        int center = base.average(base.center());
        check(failures, label + " reflectance-0-base", within(center, OPAQUE_BASE, 3),
            "centre " + hex(center) + " base " + hex(OPAQUE_BASE));
        int outsideBefore = baseline.average(baseline.outside());
        int outsideAfter = base.average(base.outside());
        check(failures, label + " outside-unchanged", within(outsideAfter, outsideBefore, 2),
            "outside " + hex(outsideBefore) + " -> " + hex(outsideAfter));

        coat(context, server, player, mirror, new ApertureCoating(0.5F, 0.0F, MID_BASE));
        Probe mid = capture(context);
        int reflected = baseline.average(baseline.center());
        int expected = midpoint(reflected, MID_BASE);
        int actual = mid.average(mid.center());
        check(failures, label + " reflectance-half-midpoint", within(actual, expected, 3),
            "centre " + hex(actual) + " expected " + hex(expected) + " from reflection " + hex(reflected) + " and base " + hex(MID_BASE));

        ApertureCoating fresnel = new ApertureCoating(0.8F, 1.0F, 0x000000);
        double front = reflectance(baseline, captureCoated(context, server, player, mirror, fresnel));
        place(context, server, player, GRAZING_EYE);
        coat(context, server, player, mirror, ApertureCoating.NONE);
        Probe grazingBaseline = capture(context);
        Probe grazingCoated = captureCoated(context, server, player, mirror, fresnel);
        drewOn(context, failures, label + " grazing", streamed);
        context.takeScreenshot("mirror-coating-" + label + "-grazing");
        double grazing = reflectance(grazingBaseline, grazingCoated);
        double expectedFront = 1.0D - fresnel.alpha(facing(FRONT_EYE), true);
        double expectedGrazing = 1.0D - fresnel.alpha(facing(GRAZING_EYE), true);
        check(failures, label + " fresnel-grazing", Math.abs(front - expectedFront) < 0.03D && Math.abs(grazing - expectedGrazing) < 0.03D,
            String.format(java.util.Locale.ROOT, "reflectance front %.3f (expected %.3f), grazing %.3f (expected %.3f)", front, expectedFront,
                grazing, expectedGrazing));
        place(context, server, player, FRONT_EYE);

        shape(context, server, player, mirror, CIRCLE);
        coat(context, server, player, mirror, ApertureCoating.NONE);
        Probe shapedBaseline = capture(context);
        coat(context, server, player, mirror, new ApertureCoating(1.0F, 0.0F, OPAQUE_BASE));
        Probe shapedBase = capture(context);
        drewOn(context, failures, label + " shaped", streamed);
        context.takeScreenshot("mirror-coating-" + label + "-shaped");
        int shapedCenter = shapedBase.average(shapedBase.center());
        check(failures, label + " shaped-centre-base", within(shapedCenter, OPAQUE_BASE, 3),
            "shaped centre " + hex(shapedCenter) + " base " + hex(OPAQUE_BASE));
        int cornerBefore = shapedBaseline.average(shapedBaseline.corner());
        int cornerAfter = shapedBase.average(shapedBase.corner());
        check(failures, label + " shaped-corner-unchanged", within(cornerAfter, cornerBefore, 2),
            "outside shape " + hex(cornerBefore) + " -> " + hex(cornerAfter));
        shape(context, server, player, mirror, original);
        coat(context, server, player, mirror, ApertureCoating.NONE);
        if (streamed != null && !SHADER_PACK && StreamedBenchTap.supported()) {
            coverage(context, server, player, mirror, label, original, failures);
        }
    }

    /**
     * The frame counters' depth-0 coverage against the screen fraction the opaque base colour fills, for the rectangle and
     * the circle at a head-on, a grazing and a close pose that pushes part of the aperture off screen. Only pixels the
     * boundary crosses are partly covered and may be counted on either side, so the two may differ by up to the perimeter
     * in pixels over all pixels; the perimeter is half the pixels that have a neighbour on the other side.
     */
    private static void coverage(ClientGameTestContext context, TestServerContext server, ServerPlayer player, UUID mirror, String label,
                                 ShapeDescriptor original, List<String> failures) {
        coat(context, server, player, mirror, new ApertureCoating(1.0F, 0.0F, OPAQUE_BASE));
        for (ShapeDescriptor shape : List.of(original, CIRCLE)) {
            shape(context, server, player, mirror, shape);
            String shapeName = shape == CIRCLE ? "circle" : "rect";
            for (Vec3 eye : List.of(HEAD_ON_EYE, GRAZING_EYE, CLOSE_EYE)) {
                place(context, server, player, eye);
                FrameWindow window = new FrameWindow(COVERAGE_FRAMES);
                context.runOnClient(client -> StreamedBenchTap.start(window, COVERAGE_FRAMES, true));
                context.waitFor(client -> StreamedBenchTap.recorded(), TIMEOUT_TICKS);
                AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
                context.runOnClient(client -> FramebufferProbe.capture(client, captured::set));
                context.waitFor(client -> captured.get() != null, TIMEOUT_TICKS);
                context.runOnClient(client -> StreamedBenchTap.stop());
                FractionStat counted = window.fractionStat(frame -> frame.coverage(0));
                int projections = window.latest().projections(0);
                double[] pixels = baseFraction(captured.get());
                String pose = eye == HEAD_ON_EYE ? "head-on" : eye == GRAZING_EYE ? "grazing" : "close";
                double tolerance = pixels[1];
                check(failures, label + " coverage-" + shapeName + "-" + pose,
                    projections == 1 && counted.max() - counted.min() < 1.0e-6D && Math.abs(counted.median() - pixels[0]) <= tolerance,
                    String.format(java.util.Locale.ROOT, "counter %.5f, pixels %.5f, difference %.5f, perimeter %.5f, depth-0 projections %d",
                        counted.median(), pixels[0], counted.median() - pixels[0], pixels[1], projections));
            }
        }
        place(context, server, player, FRONT_EYE);
        shape(context, server, player, mirror, original);
        coat(context, server, player, mirror, ApertureCoating.NONE);
    }

    /** The fraction of the frame showing the opaque base colour, and its perimeter in pixels over all pixels. */
    private static double[] baseFraction(FramebufferProbe frame) {
        int width = frame.width();
        int height = frame.height();
        boolean[] base = new boolean[width * height];
        int inside = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (within(frame.read(x, y) & 0xFFFFFF, OPAQUE_BASE, BASE_TOLERANCE)) {
                    base[y * width + x] = true;
                    inside++;
                }
            }
        }
        int band = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                boolean here = base[y * width + x];
                boolean edge = x > 0 && base[y * width + x - 1] != here || x + 1 < width && base[y * width + x + 1] != here
                    || y > 0 && base[(y - 1) * width + x] != here || y + 1 < height && base[(y + 1) * width + x] != here;
                if (edge) {
                    band++;
                }
            }
        }
        double total = (double) width * height;
        return new double[] {inside / total, band / 2.0D / total};
    }

    /**
     * A streamed frame drew the coated mirror on the path the phase asked for, not a fallback. Shaded views leave no count
     * between frames, so with a shader pack only the path is checked and the coated pixels show the view drew.
     */
    private static void drewOn(ClientGameTestContext context, List<String> failures, String name, WormholesClientConfig.StreamedViewPath streamed) {
        if (streamed == null) {
            return;
        }
        String drawn = context.computeOnClient(client -> StreamedBenchTap.supported() ? StreamedBenchTap.path()
            : WormholesClientConfig.StreamedViewPath.PER_PROJECTION.key());
        int views = context.computeOnClient(client -> ClientPortalRenderer.instance().drawnViews());
        check(failures, name + "-path", drawn.equals(streamed.key()) && (views > 0 || SHADER_PACK),
            "path " + drawn + ", streamed views " + views + (SHADER_PACK ? ", shaded views are drawn per frame and not counted" : ""));
    }

    private static Probe captureCoated(ClientGameTestContext context, TestServerContext server, ServerPlayer player, UUID mirror, ApertureCoating coating) {
        coat(context, server, player, mirror, coating);
        return capture(context);
    }

    /** Cosine between the view ray to the aperture centre from {@code eye} and the mirror's normal along z. */
    private static double facing(Vec3 eye) {
        return Math.abs(eye.z - CENTER.z) / eye.distanceTo(CENTER);
    }

    private static double reflectance(Probe uncoated, Probe coated) {
        int reflected = uncoated.average(uncoated.center());
        int result = coated.average(coated.center());
        return (double) channels(result) / Math.max(1, channels(reflected));
    }

    private static UUID build(MinecraftServer server, ServerPlayer player) {
        ServerLevel level = server.overworld();
        level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        fill(level, new BlockPos(24, 70, 8), 40, 24, 34, Blocks.AIR.defaultBlockState());
        fill(level, new BlockPos(24, 69, 8), 40, 1, 34, MinecraftDyedItems.concreteBlock(DyeColor.WHITE).defaultBlockState());
        BlockState wall = MinecraftDyedItems.concreteBlock(DyeColor.LIGHT_BLUE).defaultBlockState();
        fill(level, new BlockPos(24, 70, 38), 40, 20, 1, wall);
        fill(level, new BlockPos(26, 70, 8), 1, 20, 30, wall);
        fill(level, MIRROR_MIN.offset(-1, 0, -1), 5, 4, 1, MinecraftDyedItems.concreteBlock(DyeColor.YELLOW).defaultBlockState());
        WormholesModRuntime runtime = runtime(server);
        MinecraftPortal mirror = runtime.portals().create(player.getUUID(), level, cells(MIRROR_MIN), PortalType.PORTAL, new Vec3(0, 0, -1));
        mirror.setMirrorMode(true);
        mirror.setAmbientStyle(AmbientParticleStyle.OFF);
        runtime.portals().save(mirror);
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().mayfly = true;
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
        return mirror.getId();
    }

    private static void place(ClientGameTestContext context, TestServerContext server, ServerPlayer player, Vec3 eye) {
        double dx = CENTER.x - eye.x;
        double dy = CENTER.y - eye.y;
        double dz = CENTER.z - eye.z;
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

    private static void coat(ClientGameTestContext context, TestServerContext server, ServerPlayer player, UUID mirror, ApertureCoating coating) {
        boolean updated = server.computeOnServer(minecraftServer -> runtime(minecraftServer).portals().update(player, mirror,
            portal -> portal.setCoating(coating)));
        assertTrue(updated, "coating update refused");
        ApertureCoating sent = coating.isNone(true) ? ApertureCoating.NONE : coating;
        context.waitFor(client -> sent.equals(clientPortal().coating()), TIMEOUT_TICKS);
        context.waitTicks(SETTLE_TICKS);
    }

    private static void shape(ClientGameTestContext context, TestServerContext server, ServerPlayer player, UUID mirror, ShapeDescriptor shape) {
        boolean[] accepted = new boolean[1];
        boolean updated = server.computeOnServer(minecraftServer -> runtime(minecraftServer).portals().update(player, mirror,
            portal -> accepted[0] = portal.setApertureShape(shape)));
        assertTrue(updated && accepted[0], "shape " + shape + " refused");
        context.waitFor(client -> clientPortal() != null && clientPortal().geometry().shape().equals(shape)
            && NativeClientViewAssertions.ready(clientPortal().portalKey()), TIMEOUT_TICKS);
        context.waitTicks(SETTLE_TICKS);
    }

    private static ClientPortal clientPortal() {
        int key = NativeClientViewAssertions.portalKey(MIRROR_MIN);
        return key == 0 ? null : WormholesClient.instance().session().portal(key);
    }

    private static Probe capture(ClientGameTestContext context) {
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        int[][] points = context.computeOnClient(client -> new int[][] {FramebufferProbe.screen(client, CENTER), FramebufferProbe.screen(client, OUTSIDE),
            FramebufferProbe.screen(client, SHAPE_CORNER), FramebufferProbe.screen(client, new Vec3(40.0D, 73.0D, 20.5D)),
            FramebufferProbe.screen(client, new Vec3(43.0D, 70.0D, 20.5D))});
        for (int[] point : points) {
            assertTrue(point != null, "a mirror sample point is off screen");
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

    private static int channels(int rgb) {
        return ((rgb >> 16) & 255) + ((rgb >> 8) & 255) + (rgb & 255);
    }

    private static String hex(int rgb) {
        return String.format(java.util.Locale.ROOT, "#%06X", rgb & 0xFFFFFF);
    }

    private static void check(List<String> failures, String name, boolean passed, String detail) {
        LOGGER.info("WORMHOLES_COATING_CHECK {} {} {}", name, passed ? "PASS" : "FAIL", detail);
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
