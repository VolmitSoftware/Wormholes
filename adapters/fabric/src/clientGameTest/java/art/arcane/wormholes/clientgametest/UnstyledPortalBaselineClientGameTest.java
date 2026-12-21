package art.arcane.wormholes.clientgametest;

import art.arcane.optics.render.counters.FractionStat;
import art.arcane.optics.render.counters.FrameSnapshot;
import art.arcane.optics.render.counters.FrameWindow;
import art.arcane.optics.render.counters.WindowStat;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.WormholesClientConfig;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.cells;
import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * Reference frames and frame counters of portals with no coating: a rectangular and a circular portal into the nether,
 * a nether portal that holds a second portal in its view, a same-dimension portal and a mirror, one wall of them facing
 * the camera. Once without seamless travel and once with it and only the last two, per streamed view path and fixed camera pose, it records the
 * SHA-256 of the captured pixels and the range of every frame counter over a window of frames into
 * {@code screenshots/unstyled-baseline/baseline.json}, and fails unless two captures of one pose and the counter ranges of
 * two windows agree exactly, so the scene is proven static. Later runs compare against that file. Run by name on 26.4.1:
 * gametest.py UnstyledPortalBaseline.
 */
public final class UnstyledPortalBaselineClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesUnstyledBaseline");
    private static final int TIMEOUT_TICKS = 1200;
    private static final int SETTLE_TIMEOUT_TICKS = 6000;
    private static final int STABLE_TICKS = 60;
    private static final int POSE_TICKS = 20;
    private static final int COUNTED_FRAMES = 60;
    /** Windows counted before a pose's counters must hold: resident levels behind armed views can still be meshing. */
    private static final int SETTLE_WINDOWS = 8;
    private static final int FOV = 70;
    private static final double EYE_HEIGHT = 1.62D;
    private static final int ROW_Y = 100;
    private static final int ROW_Z = 40;
    private static final BlockPos RECT = new BlockPos(-10, ROW_Y, ROW_Z);
    private static final BlockPos CIRCLE = new BlockPos(-6, ROW_Y, ROW_Z);
    private static final BlockPos NESTED = new BlockPos(-2, ROW_Y, ROW_Z);
    private static final BlockPos SAME = new BlockPos(2, ROW_Y, ROW_Z);
    private static final BlockPos MIRROR = new BlockPos(6, ROW_Y, ROW_Z);
    private static final BlockPos RECT_DESTINATION = new BlockPos(4096, ROW_Y, 4096);
    private static final BlockPos CIRCLE_DESTINATION = new BlockPos(4160, ROW_Y, 4096);
    private static final BlockPos NESTED_DESTINATION = new BlockPos(4224, ROW_Y, 4096);
    /** In the nether scene of the nested portal, five blocks in front of its destination portal. */
    private static final BlockPos CHILD = new BlockPos(4224, ROW_Y, 4091);
    private static final BlockPos CHILD_DESTINATION = new BlockPos(2048, ROW_Y, 2048);
    /** Behind the camera, inside the client's render distance. */
    private static final BlockPos SAME_DESTINATION = new BlockPos(2, ROW_Y, 100);
    private static final int VIEWS = 5;
    private static final int NEAR_VIEWS = 2;
    private static final String STREAMED = "streamed";
    private static final String SEAMLESS = "seamless";
    private static final Pattern RENDER_LINE = Pattern.compile("gpu=(\\d+)/(\\d+) mesh=(\\d+) pending=(\\d+)");
    private static final int BIOME_REACH = 40;
    private static final int BIOME_SLICE = 4;
    private static final ShapeDescriptor CIRCLE_SHAPE = ShapeDescriptor.parse("circle");
    private static final List<Pose> POSES = List.of(
        new Pose("front", new Vec3(-0.5D, 101.5D, 53.5D), new Vec3(-0.5D, 101.5D, 40.5D)),
        new Pose("left", new Vec3(-9.0D, 101.5D, 49.0D), new Vec3(-0.5D, 101.5D, 40.5D)),
        new Pose("close", new Vec3(-1.5D, 101.0D, 45.5D), new Vec3(-0.5D, 101.5D, 40.5D)));

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!context.computeOnClient(minecraft -> StreamedBenchTap.supported())) {
            throw new AssertionError("streamed projection counters exist on Minecraft 26.4.1 only");
        }
        Path output = context.computeOnClient(minecraft -> minecraft.gameDirectory.toPath().resolve("screenshots").resolve("unstyled-baseline"));
        JsonObject report = new JsonObject();
        report.addProperty("minecraft", "26.4.1");
        JsonObject device = new JsonObject();
        context.computeOnClient(minecraft -> StreamedBenchTap.device()).forEach(device::addProperty);
        report.add("device", device);
        boolean stencilViews = context.computeOnClient(minecraft -> PortalBackends.decision().stencilViews());
        report.addProperty("stencilViews", stencilViews);
        List<String> failures = new ArrayList<>();
        JsonObject phases = new JsonObject();
        report.add("phases", phases);
        try {
            phases.add(STREAMED, phase(context, output.resolve(STREAMED), false, failures));
            phases.add(SEAMLESS, phase(context, output.resolve(SEAMLESS), true, failures));
        } finally {
            write(output.resolve("baseline.json"), report);
        }
        LOGGER.info("WORMHOLES_UNSTYLED_BASELINE report={}", output.resolve("baseline.json").toAbsolutePath());
        if (!failures.isEmpty()) {
            throw new AssertionError("Unstyled baseline is not static: " + String.join("; ", failures));
        }
    }

    /**
     * One world with the scene. Without seamless travel every view is streamed. With it only the same-dimension portal and
     * the mirror stand, armed, so a device with native stencil views draws both through them; portals into other
     * dimensions would show resident levels whose chunk loading differs from one launch to the next.
     */
    private static JsonObject phase(ClientGameTestContext context, Path output, boolean seamless, List<String> failures) {
        ClientViewTestConfig.enableSeamless(seamless);
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            FabricConnection connection = FabricConnection.of(singleplayer);
            connection.waitForChunksDownload();
            context.waitFor(minecraft -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            TestServerContext server = singleplayer.getServer();
            ServerPlayer player = server.computeOnServer(minecraftServer -> connection.getServerPlayer());
            server.runOnServer(minecraftServer -> build(minecraftServer, player, seamless));
            CloudStatus clouds = context.computeOnClient(minecraft -> minecraft.options.cloudStatus().get());
            context.runOnClient(minecraft -> {
                WormholesClient.instance().config().selfReflection = false;
                minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                minecraft.options.bobView().set(false);
                minecraft.options.fov().set(FOV);
                minecraft.options.cloudStatus().set(CloudStatus.OFF);
                StreamedBenchTap.freeze(true);
                if (!ClientGui.hudHidden(minecraft)) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            try {
                place(context, server, player, POSES.getFirst());
                connection.waitForChunksRender();
                settle(context, seamless ? NEAR_VIEWS : VIEWS);
                JsonObject paths = new JsonObject();
                for (String path : StreamedPathComparison.PATHS) {
                    StreamedPathComparison.select(context, path);
                    JsonObject poses = new JsonObject();
                    for (Pose pose : POSES) {
                        place(context, server, player, pose);
                        settle(context, 1);
                        poses.add(pose.name(), record(context, output, (seamless ? SEAMLESS : STREAMED) + "-" + path, pose, failures));
                    }
                    paths.add(path, poses);
                }
                return paths;
            } finally {
                context.runOnClient(minecraft -> {
                    StreamedBenchTap.freeze(false);
                    minecraft.options.cloudStatus().set(clouds);
                    WormholesClient.instance().config().selfReflection = true;
                    WormholesClient.instance().config().streamedViewPath = WormholesClientConfig.DEFAULT_STREAMED_VIEW_PATH.key();
                    if (ClientGui.hudHidden(minecraft)) {
                        ClientGui.toggleHud(minecraft);
                    }
                });
            }
        } finally {
            ClientViewTestConfig.enable();
        }
    }

    /**
     * Counts windows of frames until two in a row agree, then two captures and one more window; the captures and the last
     * two windows' counter ranges must match.
     */
    private static JsonObject record(ClientGameTestContext context, Path output, String phasePath, Pose pose, List<String> failures) {
        String label = phasePath + "-" + pose.name();
        String path = phasePath.substring(phasePath.indexOf('-') + 1);
        JsonObject counters = counters(count(context));
        int windows = 1;
        for (; windows < SETTLE_WINDOWS; windows++) {
            JsonObject next = counters(count(context));
            if (next.equals(counters)) {
                break;
            }
            counters = next;
        }
        FramebufferProbe frame = capture(context, output.resolve(label + ".png"));
        context.waitTicks(POSE_TICKS);
        FramebufferProbe again = capture(context, output.resolve(label + "-repeat.png"));
        JsonObject repeated = counters(count(context));
        String drawn = context.computeOnClient(minecraft -> StreamedBenchTap.path());
        String views = context.computeOnClient(minecraft -> "streamedDrawn=" + ClientPortalRenderer.instance().drawnViews()
            + " stencilDrawn=" + PortalStencilRenderer.instance().drawnViews());
        boolean countersStatic = counters.equals(repeated);
        JsonObject difference = StreamedPathComparison.difference(frame, again);
        long differing = difference.get("differingPixels").getAsLong();
        if (differing > 0L) {
            failures.add(label + " repeated capture differs: " + difference);
        }
        if (!countersStatic) {
            failures.add(label + " counters differ between two windows: " + counters + " then " + repeated);
        }
        if (!drawn.equals(path)) {
            failures.add(label + " drew with " + drawn);
        }
        JsonObject result = new JsonObject();
        result.addProperty("width", frame.width());
        result.addProperty("height", frame.height());
        result.addProperty("sha256", sha256(frame, false));
        result.addProperty("rgbSha256", sha256(frame, true));
        result.addProperty("drawnPath", drawn);
        result.addProperty("views", views);
        result.addProperty("repeatDifferingPixels", differing);
        result.addProperty("repeatMaxChannelDifference", difference.get("maxChannelDifference").getAsLong());
        result.addProperty("countersStatic", countersStatic);
        result.addProperty("countedWindows", windows + 1);
        result.add("counters", counters);
        LOGGER.info("WORMHOLES_UNSTYLED_BASELINE {} sha256={} repeatDiffering={} countersStatic={} {} counters={}", label,
            result.get("sha256").getAsString(), differing, countersStatic, views, counters);
        return result;
    }

    private static FrameWindow count(ClientGameTestContext context) {
        FrameWindow window = new FrameWindow(COUNTED_FRAMES);
        context.runOnClient(minecraft -> StreamedBenchTap.start(window, COUNTED_FRAMES, true));
        context.waitFor(minecraft -> StreamedBenchTap.recorded(), TIMEOUT_TICKS);
        context.runOnClient(minecraft -> StreamedBenchTap.stop());
        return window;
    }

    /**
     * The smallest and largest value of every frame counter that does not measure time, over a window long enough to span
     * several game ticks: frames that refresh a destination's lightmap draw a pass more per view than the frames between them.
     */
    private static JsonObject counters(FrameWindow window) {
        JsonObject counters = new JsonObject();
        range(counters, "passes", window.stat(FrameSnapshot::passes));
        range(counters, "skyPasses", window.stat(FrameSnapshot::skyPasses));
        range(counters, "featurePasses", window.stat(FrameSnapshot::featurePasses));
        range(counters, "draws", window.stat(FrameSnapshot::draws));
        range(counters, "elements", window.stat(FrameSnapshot::elements));
        range(counters, "instances", window.stat(FrameSnapshot::instances));
        range(counters, "uploads", window.stat(FrameSnapshot::uploads));
        range(counters, "uploadBytes", window.stat(FrameSnapshot::uploadBytes));
        range(counters, "sections", window.stat(FrameSnapshot::sections));
        range(counters, "projections", window.stat(FrameSnapshot::projections));
        int depths = (int) window.stat(FrameSnapshot::depths).max();
        JsonArray byDepth = new JsonArray();
        JsonArray coverage = new JsonArray();
        for (int depth = 0; depth < depths; depth++) {
            int level = depth;
            WindowStat projections = window.stat(frame -> frame.projections(level));
            FractionStat covered = window.fractionStat(frame -> frame.coverage(level));
            JsonArray projectionRange = new JsonArray();
            projectionRange.add(projections.min());
            projectionRange.add(projections.max());
            byDepth.add(projectionRange);
            JsonArray coverageRange = new JsonArray();
            coverageRange.add(covered.min());
            coverageRange.add(covered.max());
            coverage.add(coverageRange);
        }
        counters.add("projectionsByDepth", byDepth);
        counters.add("coverageByDepth", coverage);
        return counters;
    }

    private static void range(JsonObject counters, String name, WindowStat stat) {
        JsonArray range = new JsonArray();
        range.add(stat.min());
        range.add(stat.max());
        counters.add(name, range);
    }

    private static String sha256(FramebufferProbe frame, boolean rgbOnly) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] row = new byte[frame.width() * 4];
            for (int y = 0; y < frame.height(); y++) {
                for (int x = 0; x < frame.width(); x++) {
                    int pixel = frame.read(x, y);
                    row[x * 4] = (byte) (pixel >> 16);
                    row[x * 4 + 1] = (byte) (pixel >> 8);
                    row[x * 4 + 2] = (byte) pixel;
                    row[x * 4 + 3] = rgbOnly ? 0 : (byte) (pixel >>> 24);
                }
                digest.update(row);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** Waits until at least {@code views} views draw, no mesh build is pending and the mesh count has held for a while. */
    private static void settle(ClientGameTestContext context, int views) {
        long stableSince = -1L;
        int lastMeshes = -1;
        String line = "";
        for (int tick = 0; tick < SETTLE_TIMEOUT_TICKS; tick++) {
            int[] state = context.computeOnClient(minecraft -> state());
            line = context.computeOnClient(minecraft -> ClientPortalRenderer.instance().debugLine());
            if (state[0] >= views && state[2] == 0 && state[1] == lastMeshes && state[1] >= 0) {
                if (stableSince < 0L) {
                    stableSince = tick;
                }
                if (tick - stableSince >= STABLE_TICKS) {
                    LOGGER.info("WORMHOLES_UNSTYLED_BASELINE settled ticks={} drawn={} meshes={} line={}", tick, state[0], state[1], line);
                    return;
                }
            } else {
                stableSince = -1L;
            }
            lastMeshes = state[1];
            context.waitTick();
        }
        throw new AssertionError("baseline scene did not settle in " + SETTLE_TIMEOUT_TICKS + " ticks: " + line);
    }

    private static int[] state() {
        String line = ClientPortalRenderer.instance().debugLine();
        Matcher matcher = RENDER_LINE.matcher(line);
        boolean found = matcher.find();
        int meshes = found ? Integer.parseInt(matcher.group(3)) : -1;
        int pending = found ? Integer.parseInt(matcher.group(4)) : -1;
        return new int[] {ClientPortalRenderer.instance().drawnViews() + PortalStencilRenderer.instance().drawnViews(), meshes, pending};
    }

    /** The whole wall, or with {@code nearOnly} just the same-dimension portal and the mirror, which need no resident level. */
    private static void build(MinecraftServer server, ServerPlayer player, boolean nearOnly) {
        ServerLevel overworld = server.overworld();
        ServerLevel nether = Objects.requireNonNull(server.getLevel(Level.NETHER));
        overworld.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
        overworld.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        fill(overworld, -24, ROW_Y - 2, 20, 23, ROW_Y + 22, 112, Blocks.AIR.defaultBlockState());
        fill(overworld, -24, ROW_Y - 2, 20, 23, ROW_Y - 2, 112, MinecraftDyedItems.concreteBlock(DyeColor.WHITE).defaultBlockState());
        fill(overworld, -24, ROW_Y - 1, 30, 23, ROW_Y + 20, 30, MinecraftDyedItems.concreteBlock(DyeColor.LIGHT_BLUE).defaultBlockState());
        fill(overworld, -24, ROW_Y - 1, 110, 23, ROW_Y + 20, 110, MinecraftDyedItems.concreteBlock(DyeColor.LIME).defaultBlockState());
        scene(overworld, SAME_DESTINATION, DyeColor.ORANGE, DyeColor.BLUE, false);
        scene(overworld, CHILD_DESTINATION, DyeColor.MAGENTA, DyeColor.YELLOW, false);
        scene(nether, RECT_DESTINATION, DyeColor.RED, DyeColor.CYAN, true);
        scene(nether, CIRCLE_DESTINATION, DyeColor.GREEN, DyeColor.PINK, true);
        scene(nether, NESTED_DESTINATION, DyeColor.PURPLE, DyeColor.WHITE, true);
        WormholesModRuntime runtime = runtime(server);
        MinecraftPortal same = portal(runtime, player, overworld, SAME);
        MinecraftPortal mirror = portal(runtime, player, overworld, MIRROR);
        mirror.setMirrorMode(true);
        runtime.portals().save(mirror);
        link(runtime, player, same, portal(runtime, player, overworld, SAME_DESTINATION));
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().mayfly = true;
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
        if (nearOnly) {
            return;
        }
        MinecraftPortal rect = portal(runtime, player, overworld, RECT);
        MinecraftPortal circle = portal(runtime, player, overworld, CIRCLE);
        if (!circle.setApertureShape(CIRCLE_SHAPE)) {
            throw new AssertionError("circle shape refused");
        }
        runtime.portals().save(circle);
        MinecraftPortal nested = portal(runtime, player, overworld, NESTED);
        link(runtime, player, rect, portal(runtime, player, nether, RECT_DESTINATION));
        link(runtime, player, circle, portal(runtime, player, nether, CIRCLE_DESTINATION));
        link(runtime, player, nested, portal(runtime, player, nether, NESTED_DESTINATION));
        link(runtime, player, portal(runtime, player, nether, CHILD), portal(runtime, player, overworld, CHILD_DESTINATION));
    }

    private static MinecraftPortal portal(WormholesModRuntime runtime, ServerPlayer player, ServerLevel level, BlockPos min) {
        MinecraftPortal portal = runtime.portals().create(player.getUUID(), level, cells(min), PortalType.PORTAL, new Vec3(0, 0, -1));
        if (portal == null) {
            throw new AssertionError("portal at " + min + " refused");
        }
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        runtime.portals().save(portal);
        return portal;
    }

    private static void link(WormholesModRuntime runtime, ServerPlayer player, MinecraftPortal source, MinecraftPortal destination) {
        UUID sourceId = source.getId();
        if (!runtime.portals().link(player, sourceId, destination.getId())) {
            throw new AssertionError("link from " + sourceId + " refused");
        }
    }

    /**
     * Looking from a destination portal along -z: floor, a concrete back wall and a wool pillar. In the nether the room
     * is walled in stone, so no lava or fog from elsewhere reaches it, and lit only by the dimension's ambient light: block
     * light flickers, and a lightmap with a different flicker from one launch to the next changes the image.
     */
    private static void scene(ServerLevel level, BlockPos min, DyeColor wall, DyeColor pillar, boolean enclosed) {
        int center = min.getX() + 1;
        int y = min.getY();
        int z = min.getZ();
        if (enclosed) {
            uniformBiome(level, center - BIOME_REACH, y - BIOME_REACH, z - 20, center + BIOME_REACH, y + BIOME_REACH, z + BIOME_REACH);
            fill(level, center - 7, y - 3, z - 12, center + 7, y + 11, z + 4, Blocks.STONE.defaultBlockState());
            fill(level, center - 5, y - 1, z - 10, center + 5, y + 9, z + 2, Blocks.AIR.defaultBlockState());
        } else {
            fill(level, center - 5, y - 1, z - 10, center + 5, y + 9, z + 2, Blocks.AIR.defaultBlockState());
        }
        fill(level, center - 5, y - 1, z - 9, center + 5, y - 1, z - 1, Blocks.STONE.defaultBlockState());
        fill(level, center - 5, y, z - 9, center + 5, y + 7, z - 9, MinecraftDyedItems.concreteBlock(wall).defaultBlockState());
        fill(level, center - 3, y, z - 7, center - 3, y + 2, z - 7, MinecraftDyedItems.woolBlock(pillar).defaultBlockState());
    }

    /** Nether fog follows the biome around the view's camera, so one biome around each nether scene keeps it fixed. */
    private static void uniformBiome(ServerLevel level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        for (int chunkX = minX >> 4; chunkX <= maxX >> 4; chunkX++) {
            for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; chunkZ++) {
                level.getChunk(chunkX, chunkZ);
            }
        }
        for (int sliceZ = minZ; sliceZ <= maxZ; sliceZ += BIOME_SLICE) {
            String command = "execute in minecraft:the_nether run fillbiome " + minX + " " + minY + " " + sliceZ + " " + maxX + " " + maxY + " "
                + Math.min(maxZ, sliceZ + BIOME_SLICE - 1) + " minecraft:nether_wastes";
            level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(), command);
        }
    }

    private static void place(ClientGameTestContext context, TestServerContext server, ServerPlayer player, Pose pose) {
        Vec3 eye = pose.eye();
        double dx = pose.target().x - eye.x;
        double dy = pose.target().y - eye.y;
        double dz = pose.target().z - eye.z;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        Vec3 feet = new Vec3(eye.x, eye.y - EYE_HEIGHT, eye.z);
        server.runOnServer(minecraftServer -> {
            player.teleportTo(player.level(), feet.x, feet.y, feet.z, Set.of(), yaw, pitch, false);
            player.setDeltaMovement(Vec3.ZERO);
        });
        context.waitFor(minecraft -> minecraft.player.position().distanceTo(feet) < 0.01D, TIMEOUT_TICKS);
        context.getInput().lookAt(yaw, pitch);
        context.waitTicks(POSE_TICKS);
    }

    private static FramebufferProbe capture(ClientGameTestContext context, Path file) {
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        context.runOnClient(minecraft -> FramebufferProbe.capture(minecraft, file, captured::set));
        context.waitFor(minecraft -> captured.get() != null, TIMEOUT_TICKS);
        return captured.get();
    }

    private static void write(Path file, JsonObject report) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, new GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n");
        } catch (IOException failure) {
            throw new UncheckedIOException("baseline report could not be written to " + file, failure);
        }
    }

    private static void fill(ServerLevel level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ, BlockState state) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    level.setBlockAndUpdate(cursor.set(x, y, z), state);
                }
            }
        }
    }

    private record Pose(String name, Vec3 eye, Vec3 target) {
    }
}
