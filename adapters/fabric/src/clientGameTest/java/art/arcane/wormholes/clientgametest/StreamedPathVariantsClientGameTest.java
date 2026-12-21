package art.arcane.wormholes.clientgametest;

import art.arcane.optics.crossing.ScaleRule;
import art.arcane.optics.render.counters.FrameSnapshot;
import art.arcane.optics.render.counters.FrameWindow;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.ClientPortal;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.transit.OrientationPolicy;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * One streamed scene that exercises every row field the table path reads, drawn with both streamed view paths and
 * compared pixel by pixel: a chain of portals nested three projections deep, a 3x3 portal scaled to a 9x9 one, a
 * mirror, a circular aperture with an edge feather, and a portal into the Nether, whose sky and fog differ from the
 * overworld's. Seamless travel is off, so views are streamed except where the world view renderer claims an aperture
 * anyway; the report names those. The player is invisible, so the mirror shows no idle
 * animation. Then the camera turns and sways through 64 poses once per path, and each pose is compared with the
 * per-projection frame of the same pose. Writes {@code streamed-bench/variants/variants.json} and the captures into the run directory. Run by name: gametest.py StreamedPathVariants.
 */
public final class StreamedPathVariantsClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "[streamed-variants]";
    private static final int SOURCE_Y = 100;
    private static final int SOURCE_Z = 40;
    private static final double EYE_HEIGHT = 1.62D;
    private static final Vec3 EYE = new Vec3(0.5D, SOURCE_Y + 1.5D, SOURCE_Z + 16.5D);
    private static final BlockPos SCALED_SOURCE = new BlockPos(-14, SOURCE_Y, SOURCE_Z);
    private static final BlockPos MIRROR = new BlockPos(-8, SOURCE_Y, SOURCE_Z);
    private static final BlockPos NESTED_SOURCE = new BlockPos(-1, SOURCE_Y, SOURCE_Z);
    private static final BlockPos SHAPED_SOURCE = new BlockPos(5, SOURCE_Y, SOURCE_Z);
    private static final BlockPos NETHER_SOURCE = new BlockPos(11, SOURCE_Y, SOURCE_Z);
    private static final List<BlockPos> NESTED_DESTINATIONS = List.of(new BlockPos(4096, SOURCE_Y, 4096), new BlockPos(4608, SOURCE_Y, 4096),
        new BlockPos(5120, SOURCE_Y, 4096));
    private static final BlockPos SCALED_DESTINATION = new BlockPos(4096, SOURCE_Y, 4608);
    private static final BlockPos SHAPED_DESTINATION = new BlockPos(4608, SOURCE_Y, 4608);
    private static final BlockPos NETHER_DESTINATION = new BlockPos(64, 64, 64);
    private static final int CHILD_OFFSET = 6;
    private static final int SCALED_EDGE = 9;
    private static final ScaleRule RATIO = ScaleRule.ratio(0.25D, 4.0D);
    private static final ShapeDescriptor CIRCLE = ShapeDescriptor.parse("circle");
    private static final double FEATHER = 0.75D;
    private static final int ROOTS = 5;
    private static final int DEEPEST = 2;
    private static final int STABLE_TICKS = 60;
    private static final int TIMEOUT_TICKS = 1200;
    private static final int SETTLE_TICKS = 6000;
    private static final int FRAMES = 60;
    private static final int STEADY_FRAMES = 20;
    private static final int STEADY_GAP_TICKS = 20;
    private static final int STEADY_ATTEMPTS = 120;
    private static final int MOTION_POSES = 64;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!context.computeOnClient(minecraft -> StreamedBenchTap.supported())) {
            throw new AssertionError("streamed view paths exist on Minecraft 26.4.1 only");
        }
        ClientViewTestConfig.enableSeamless(false);
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            FabricConnection connection = FabricConnection.of(singleplayer);
            connection.waitForChunksDownload();
            context.waitFor(minecraft -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            TestServerContext server = singleplayer.getServer();
            ServerPlayer player = server.computeOnServer(minecraftServer -> connection.getServerPlayer());
            double feather = context.computeOnClient(minecraft -> WormholesClient.instance().config().portalEdgeFeather);
            context.runOnClient(minecraft -> {
                WormholesClient.instance().config().portalEdgeFeather = FEATHER;
                minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                minecraft.options.bobView().set(false);
                minecraft.options.fov().set(70);
                if (!ClientGui.hudHidden(minecraft)) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            List<UUID> portals = server.computeOnServer(minecraftServer -> build(minecraftServer, player));
            server.runOnServer(minecraftServer -> {
                player.setGameMode(GameType.CREATIVE);
                player.getAbilities().mayfly = true;
                player.getAbilities().flying = true;
                player.onUpdateAbilities();
                player.teleportTo(minecraftServer.overworld(), EYE.x, EYE.y - EYE_HEIGHT, EYE.z, Set.of(), 180.0F, 0.0F, false);
                player.setDeltaMovement(Vec3.ZERO);
                minecraftServer.getCommands().performPrefixedCommand(minecraftServer.createCommandSourceStack(),
                    "effect give " + player.getGameProfile().name() + " minecraft:invisibility infinite 0 true");
            });
            context.waitFor(minecraft -> minecraft.player.position().distanceTo(new Vec3(EYE.x, EYE.y - EYE_HEIGHT, EYE.z)) < 0.05D, TIMEOUT_TICKS);
            context.getInput().lookAt(180.0F, 0.0F);
            connection.waitForChunksRender();
            Path output = context.computeOnClient(minecraft -> minecraft.gameDirectory.toPath().resolve("streamed-bench").resolve("variants"));
            JsonObject report = new JsonObject();
            List<String> failures = new ArrayList<>();
            boolean settled = settle(context) && steady(context);
            report.addProperty("settled", settled);
            String renderLine = context.computeOnClient(minecraft -> ClientPortalRenderer.instance().debugLine());
            int streamedRoots = context.computeOnClient(minecraft -> ClientPortalRenderer.instance().drawnViews());
            int worldViews = context.computeOnClient(minecraft -> PortalStencilRenderer.instance().drawnViews());
            report.addProperty("renderLine", renderLine);
            report.addProperty("streamedRoots", streamedRoots);
            report.addProperty("worldViews", worldViews);
            report.add("worldViewApertures", context.computeOnClient(minecraft -> worldViewApertures()));
            JsonObject paths = new JsonObject();
            for (String path : StreamedPathComparison.PATHS) {
                StreamedPathComparison.select(context, path);
                FrameWindow window = new FrameWindow(FRAMES);
                context.runOnClient(minecraft -> StreamedBenchTap.start(window, FRAMES, true));
                context.waitFor(minecraft -> StreamedBenchTap.recorded(), TIMEOUT_TICKS);
                context.runOnClient(minecraft -> StreamedBenchTap.stop());
                JsonObject counts = new JsonObject();
                counts.addProperty("projections", window.stat(FrameSnapshot::projections).median());
                JsonArray byDepth = new JsonArray();
                for (int depth = 0; depth <= DEEPEST; depth++) {
                    int level = depth;
                    byDepth.add(window.stat(frame -> frame.projections(level)).min());
                }
                counts.add("projectionsByDepthMin", byDepth);
                counts.addProperty("passes", window.stat(FrameSnapshot::passes).median());
                counts.addProperty("skyPasses", window.stat(FrameSnapshot::skyPasses).median());
                counts.addProperty("featurePasses", window.stat(FrameSnapshot::featurePasses).median());
                counts.addProperty("draws", window.stat(FrameSnapshot::draws).median());
                paths.add(path, counts);
                if (window.stat(frame -> frame.projections(DEEPEST)).min() == 0L) {
                    failures.add(path + " drew no projection at depth " + DEEPEST);
                }
            }
            report.add("paths", paths);
            boolean steadyBeforeCapture = steady(context);
            report.addProperty("steadyBeforeCapture", steadyBeforeCapture);
            if (!steadyBeforeCapture) {
                failures.add("the drawn scene changed between the counter windows and the capture");
            }
            JsonObject comparison = StreamedPathComparison.compare(context, output, "variants");
            report.add("comparison", comparison);
            JsonObject motion = StreamedPathComparison.motion(context, output, "variants", MOTION_POSES);
            report.add("motion", motion);
            for (String key : List.of("perProjectionRepeat", StreamedPathComparison.PROJECTION_TABLE + "VsPerProjection",
                StreamedPathComparison.MERGED + "VsPerProjection")) {
                if (motion.getAsJsonObject(key).get("posesBeyondTolerance").getAsInt() > 0) {
                    failures.add("moving camera: " + key + " differs: " + motion.getAsJsonObject(key));
                }
            }
            write(output, report);
            LOGGER.info("{} settled={} report={} comparison={}", LINE, settled, output.resolve("variants.json").toAbsolutePath(), comparison);
            context.runOnClient(minecraft -> WormholesClient.instance().config().portalEdgeFeather = feather);
            server.runOnServer(minecraftServer -> {
                WormholesModRuntime runtime = runtime(minecraftServer);
                for (UUID id : portals) {
                    runtime.portals().remove(player, id);
                }
            });
            if (!settled) {
                failures.add("the scene did not settle: " + renderLine);
            }
            if (StreamedPathComparison.differingPixels(comparison, "tableVsPerProjection") > 0L) {
                failures.add("table path differs from per-projection path: " + comparison);
            }
            if (StreamedPathComparison.beyondMergedTolerance(comparison, "mergedVsPerProjection")) {
                failures.add("merged path differs from per-projection path beyond its tolerance: " + comparison);
            }
            if (!failures.isEmpty()) {
                throw new AssertionError(String.join("; ", failures));
            }
        }
    }

    /** The apertures the world view renderer claims instead of the streamed renderer, by origin and kind. */
    private static JsonArray worldViewApertures() {
        JsonArray claimed = new JsonArray();
        for (ClientPortal portal : WormholesClient.instance().session().portals().values()) {
            if (PortalStencilRenderer.instance().claims(portal.geometry())) {
                claimed.add(portal.geometry().originX() + "," + portal.geometry().originY() + "," + portal.geometry().originZ()
                    + (portal.geometry().mirror() ? " mirror" : ""));
            }
        }
        return claimed;
    }

    /** Waits until every root view draws, no build is pending and the mesh count has held for a while. */
    private static boolean settle(ClientGameTestContext context) {
        long stableSince = -1L;
        String lastLine = "";
        for (int tick = 0; tick < SETTLE_TICKS; tick++) {
            String line = context.computeOnClient(minecraft -> ClientPortalRenderer.instance().debugLine());
            int drawn = context.computeOnClient(minecraft -> ClientPortalRenderer.instance().drawnViews()
                + PortalStencilRenderer.instance().drawnViews());
            boolean idle = line.contains(" pending=0 ") && drawn >= ROOTS && meshes(line).equals(meshes(lastLine));
            stableSince = idle ? stableSince < 0L ? tick : stableSince : -1L;
            if (idle && tick - stableSince >= STABLE_TICKS) {
                return true;
            }
            lastLine = line;
            context.waitTick();
        }
        return false;
    }

    /** Waits until two windows in a row draw the same median count and the deepest projection, so nothing still streams in. */
    private static boolean steady(ClientGameTestContext context) {
        long previous = -1L;
        for (int attempt = 0; attempt < STEADY_ATTEMPTS; attempt++) {
            FrameWindow window = new FrameWindow(STEADY_FRAMES);
            context.runOnClient(minecraft -> StreamedBenchTap.start(window, STEADY_FRAMES, false));
            context.waitFor(minecraft -> StreamedBenchTap.recorded(), TIMEOUT_TICKS);
            context.runOnClient(minecraft -> StreamedBenchTap.stop());
            long draws = window.stat(FrameSnapshot::draws).median();
            boolean held = window.stat(frame -> frame.projections(DEEPEST)).min() > 0L;
            if (held && draws == previous) {
                return true;
            }
            previous = held ? draws : -1L;
            context.waitTicks(STEADY_GAP_TICKS);
        }
        return false;
    }

    private static String meshes(String line) {
        int start = line.indexOf(" mesh=");
        return start < 0 ? "" : line.substring(start, line.indexOf(' ', start + 1));
    }

    private static List<UUID> build(MinecraftServer server, ServerPlayer player) {
        WormholesModRuntime runtime = runtime(server);
        ServerLevel level = server.overworld();
        level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        fill(level, -20, SOURCE_Y - 1, SOURCE_Z + 1, 20, SOURCE_Y - 1, SOURCE_Z + 24, Blocks.STONE.defaultBlockState());
        fill(level, -20, SOURCE_Y, SOURCE_Z + 24, 20, SOURCE_Y + 10, SOURCE_Z + 24, MinecraftDyedItems.concreteBlock(DyeColor.CYAN).defaultBlockState());
        fill(level, -12, SOURCE_Y, SOURCE_Z + 20, -10, SOURCE_Y + 2, SOURCE_Z + 20, MinecraftDyedItems.woolBlock(DyeColor.ORANGE).defaultBlockState());
        List<UUID> created = new ArrayList<>();
        for (int index = 0; index < NESTED_DESTINATIONS.size(); index++) {
            BlockPos destination = NESTED_DESTINATIONS.get(index);
            scene(level, destination, index);
            BlockPos source = index == 0 ? NESTED_SOURCE : NESTED_DESTINATIONS.get(index - 1).offset(0, 0, -CHILD_OFFSET);
            created.addAll(pair(runtime, player, level, source, level, cells(destination, 3)));
        }
        scene(level, SCALED_DESTINATION.offset(3, 0, 0), 5);
        created.addAll(pair(runtime, player, level, SCALED_SOURCE, level, cells(SCALED_DESTINATION, SCALED_EDGE)));
        if (!runtime.portals().update(player, created.get(created.size() - 2), target -> target.setScaleRule(RATIO))) {
            throw new AssertionError("scale rule rejected");
        }
        MinecraftPortal mirror = portal(runtime, player, level, cells(MIRROR, 3));
        mirror.setMirrorMode(true);
        runtime.portals().save(mirror);
        created.add(mirror.getId());
        scene(level, SHAPED_DESTINATION, 9);
        List<UUID> shaped = pair(runtime, player, level, SHAPED_SOURCE, level, cells(SHAPED_DESTINATION, 3));
        created.addAll(shaped);
        boolean[] accepted = new boolean[1];
        if (!runtime.portals().update(player, shaped.get(0), target -> accepted[0] = target.setApertureShape(CIRCLE)) || !accepted[0]) {
            throw new AssertionError("circle shape rejected");
        }
        ServerLevel nether = server.getLevel(Level.NETHER);
        netherScene(nether, NETHER_DESTINATION);
        created.addAll(pair(runtime, player, level, NETHER_SOURCE, nether, cells(NETHER_DESTINATION, 3)));
        return created;
    }

    private static List<UUID> pair(WormholesModRuntime runtime, ServerPlayer player, ServerLevel sourceLevel, BlockPos source,
                                   ServerLevel destinationLevel, List<BlockPos> destinationCells) {
        MinecraftPortal entry = portal(runtime, player, sourceLevel, cells(source, 3));
        MinecraftPortal exit = portal(runtime, player, destinationLevel, destinationCells);
        if (!runtime.portals().link(player, entry.getId(), exit.getId())) {
            throw new AssertionError("link rejected at " + source);
        }
        return List.of(entry.getId(), exit.getId());
    }

    private static MinecraftPortal portal(WormholesModRuntime runtime, ServerPlayer player, ServerLevel level, List<BlockPos> cells) {
        MinecraftPortal portal = runtime.portals().create(player.getUUID(), level, cells, PortalType.PORTAL, new Vec3(0, 0, -1));
        if (portal == null) {
            throw new AssertionError("portal creation rejected at " + cells.getFirst());
        }
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        portal.setOrientation(OrientationPolicy.FRAME);
        return portal;
    }

    private static List<BlockPos> cells(BlockPos min, int edge) {
        List<BlockPos> cells = new ArrayList<>(edge * edge);
        for (int x = 0; x < edge; x++) {
            for (int y = 0; y < edge; y++) {
                cells.add(min.offset(x, y, 0));
            }
        }
        return cells;
    }

    /** Looking from the destination along -z: a stone floor, a coloured back wall, a wool pillar and a water tank. */
    private static void scene(ServerLevel level, BlockPos min, int index) {
        int center = min.getX() + 1;
        int y = min.getY();
        int z = min.getZ();
        fill(level, center - 8, y - 1, z - 14, center + 8, y + 12, z + 2, Blocks.AIR.defaultBlockState());
        fill(level, center - 8, y - 1, z - 13, center + 8, y - 1, z - 1, Blocks.STONE.defaultBlockState());
        fill(level, center - 8, y, z - 13, center + 8, y + 10, z - 13, MinecraftDyedItems.concreteBlock(DyeColor.byId(index % 16)).defaultBlockState());
        fill(level, center - 3, y, z - 9, center - 3, y + 2, z - 9, MinecraftDyedItems.woolBlock(DyeColor.byId((index + 6) % 16)).defaultBlockState());
        fill(level, center + 2, y, z - 10, center + 4, y, z - 10, Blocks.GLASS.defaultBlockState());
        level.setBlockAndUpdate(new BlockPos(center + 3, y, z - 11), Blocks.GLASS.defaultBlockState());
        level.setBlockAndUpdate(new BlockPos(center + 3, y, z - 9), Blocks.GLASS.defaultBlockState());
        level.setBlockAndUpdate(new BlockPos(center + 3, y, z - 10), Blocks.WATER.defaultBlockState());
    }

    /** A netherrack room seen from the Nether portal along -z, lit by sea lanterns. */
    private static void netherScene(ServerLevel nether, BlockPos min) {
        int center = min.getX() + 1;
        int y = min.getY();
        int z = min.getZ();
        fill(nether, center - 8, y - 2, z - 16, center + 8, y + 12, z + 3, Blocks.AIR.defaultBlockState());
        fill(nether, center - 8, y - 2, z - 16, center + 8, y - 1, z - 1, Blocks.NETHERRACK.defaultBlockState());
        fill(nether, center - 8, y, z - 16, center + 8, y + 10, z - 16, Blocks.NETHER_BRICKS.defaultBlockState());
        fill(nether, center - 3, y, z - 8, center - 3, y + 3, z - 8, Blocks.SEA_LANTERN.defaultBlockState());
        fill(nether, center + 3, y, z - 12, center + 3, y + 3, z - 12, Blocks.SEA_LANTERN.defaultBlockState());
    }

    private static void write(Path output, JsonObject report) {
        try {
            Files.createDirectories(output);
            Files.writeString(output.resolve("variants.json"), new GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n");
        } catch (IOException failure) {
            throw new UncheckedIOException("streamed variants report could not be written to " + output, failure);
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
}
