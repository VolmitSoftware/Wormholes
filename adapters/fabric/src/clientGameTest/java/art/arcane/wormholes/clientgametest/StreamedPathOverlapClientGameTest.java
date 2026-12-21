package art.arcane.wormholes.clientgametest;

import art.arcane.optics.render.counters.FrameSnapshot;
import art.arcane.optics.render.counters.FrameWindow;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftEntityTypes;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.transit.OrientationPolicy;
import com.google.gson.GsonBuilder;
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
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameType;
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
 * Two root apertures whose rectangles overlap on screen, the far one partly behind the near one, each showing a
 * destination with an armour stand at a fixed yaw and a chest, so both projections draw entities and block entities
 * into the same pixels' neighbourhood. Draws the scene with every streamed view path and compares the frames pixel by
 * pixel. Writes {@code streamed-bench/overlap/overlap.json} and the captures into the run directory. Run by name:
 * gametest.py StreamedPathOverlap.
 */
public final class StreamedPathOverlapClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "[streamed-overlap]";
    private static final int SOURCE_Y = 100;
    private static final double EYE_HEIGHT = 1.62D;
    private static final Vec3 EYE = new Vec3(0.5D, SOURCE_Y + 1.5D, 48.5D);
    private static final List<BlockPos> SOURCES = List.of(new BlockPos(-2, SOURCE_Y, 40), new BlockPos(0, SOURCE_Y, 34));
    private static final List<BlockPos> DESTINATIONS = List.of(new BlockPos(4096, SOURCE_Y, 4096), new BlockPos(4608, SOURCE_Y, 4096));
    private static final int EDGE = 3;
    private static final int ROOTS = 2;
    private static final int STABLE_TICKS = 60;
    private static final int TIMEOUT_TICKS = 1200;
    private static final int SETTLE_TICKS = 6000;
    private static final int FRAMES = 60;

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
            context.runOnClient(minecraft -> {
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
            });
            context.waitFor(minecraft -> minecraft.player.position().distanceTo(new Vec3(EYE.x, EYE.y - EYE_HEIGHT, EYE.z)) < 0.05D, TIMEOUT_TICKS);
            context.getInput().lookAt(180.0F, 0.0F);
            connection.waitForChunksRender();
            Path output = context.computeOnClient(minecraft -> minecraft.gameDirectory.toPath().resolve("streamed-bench").resolve("overlap"));
            JsonObject report = new JsonObject();
            List<String> failures = new ArrayList<>();
            boolean settled = settle(context);
            String renderLine = context.computeOnClient(minecraft -> ClientPortalRenderer.instance().debugLine());
            report.addProperty("settled", settled);
            report.addProperty("renderLine", renderLine);
            JsonObject paths = new JsonObject();
            for (String path : StreamedPathComparison.PATHS) {
                StreamedPathComparison.select(context, path);
                FrameWindow window = new FrameWindow(FRAMES);
                context.runOnClient(minecraft -> StreamedBenchTap.start(window, FRAMES, true));
                context.waitFor(minecraft -> StreamedBenchTap.recorded(), TIMEOUT_TICKS);
                context.runOnClient(minecraft -> StreamedBenchTap.stop());
                JsonObject counts = new JsonObject();
                counts.addProperty("projections", window.stat(FrameSnapshot::projections).median());
                counts.addProperty("passes", window.stat(FrameSnapshot::passes).median());
                counts.addProperty("skyPasses", window.stat(FrameSnapshot::skyPasses).median());
                counts.addProperty("featurePasses", window.stat(FrameSnapshot::featurePasses).median());
                counts.addProperty("draws", window.stat(FrameSnapshot::draws).median());
                paths.add(path, counts);
                if (window.stat(FrameSnapshot::projections).min() < ROOTS) {
                    failures.add(path + " drew fewer than " + ROOTS + " projections");
                }
                if (path.startsWith(StreamedPathComparison.MERGED) && window.stat(FrameSnapshot::featurePasses).min() == 0L) {
                    failures.add(path + " drew no feature pass");
                }
            }
            report.add("paths", paths);
            JsonObject comparison = StreamedPathComparison.compare(context, output, "overlap");
            report.add("comparison", comparison);
            write(output, report);
            LOGGER.info("{} settled={} report={} comparison={}", LINE, settled, output.resolve("overlap.json").toAbsolutePath(), comparison);
            server.runOnServer(minecraftServer -> {
                WormholesModRuntime runtime = runtime(minecraftServer);
                for (UUID id : portals) {
                    runtime.portals().remove(player, id);
                }
                minecraftServer.getCommands().performPrefixedCommand(minecraftServer.createCommandSourceStack(), "forceload remove all");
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

    /** Waits until both root views draw, no build is pending and the mesh count has held for a while. */
    private static boolean settle(ClientGameTestContext context) {
        long stableSince = -1L;
        String lastLine = "";
        for (int tick = 0; tick < SETTLE_TICKS; tick++) {
            String line = context.computeOnClient(minecraft -> ClientPortalRenderer.instance().debugLine());
            int drawn = context.computeOnClient(minecraft -> ClientPortalRenderer.instance().drawnViews());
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
        fill(level, -10, SOURCE_Y - 1, 30, 10, SOURCE_Y - 1, 60, Blocks.STONE.defaultBlockState());
        List<UUID> created = new ArrayList<>();
        for (int index = 0; index < SOURCES.size(); index++) {
            BlockPos destination = DESTINATIONS.get(index);
            scene(level, destination, index);
            MinecraftPortal entry = portal(runtime, player, level, SOURCES.get(index));
            MinecraftPortal exit = portal(runtime, player, level, destination);
            if (!runtime.portals().link(player, entry.getId(), exit.getId())) {
                throw new AssertionError("link rejected at " + SOURCES.get(index));
            }
            created.add(entry.getId());
            created.add(exit.getId());
        }
        return created;
    }

    private static MinecraftPortal portal(WormholesModRuntime runtime, ServerPlayer player, ServerLevel level, BlockPos min) {
        List<BlockPos> cells = new ArrayList<>(EDGE * EDGE);
        for (int x = 0; x < EDGE; x++) {
            for (int y = 0; y < EDGE; y++) {
                cells.add(min.offset(x, y, 0));
            }
        }
        MinecraftPortal portal = runtime.portals().create(player.getUUID(), level, cells, PortalType.PORTAL, new Vec3(0, 0, -1));
        if (portal == null) {
            throw new AssertionError("portal creation rejected at " + min);
        }
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        portal.setOrientation(OrientationPolicy.FRAME);
        return portal;
    }

    /**
     * Looking from the destination along -z: a stone floor, a coloured back wall, an armour stand facing the portal and a
     * chest beside it.
     */
    private static void scene(ServerLevel level, BlockPos min, int index) {
        int center = min.getX() + 1;
        int y = min.getY();
        int z = min.getZ();
        level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(),
            "forceload add " + (center - 6) + " " + (z - 10) + " " + (center + 6) + " " + (z + 2));
        fill(level, center - 6, y - 1, z - 10, center + 6, y + 8, z + 2, Blocks.AIR.defaultBlockState());
        fill(level, center - 6, y - 1, z - 9, center + 6, y - 1, z - 1, Blocks.STONE.defaultBlockState());
        fill(level, center - 6, y, z - 9, center + 6, y + 7, z - 9, MinecraftDyedItems.concreteBlock(DyeColor.byId(index * 5 + 3)).defaultBlockState());
        level.setBlockAndUpdate(new BlockPos(center + 2, y, z - 5), Blocks.CHEST.defaultBlockState());
        ArmorStand stand = MinecraftEntityTypes.ARMOR_STAND.create(level, EntitySpawnReason.COMMAND);
        if (stand == null) {
            throw new AssertionError("armour stand could not be created");
        }
        stand.snapTo(center + 0.5D, y, z - 3.5D, 0.0F, 0.0F);
        stand.setNoGravity(true);
        level.addFreshEntity(stand);
    }

    private static void write(Path output, JsonObject report) {
        try {
            Files.createDirectories(output);
            Files.writeString(output.resolve("overlap.json"), new GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n");
        } catch (IOException failure) {
            throw new UncheckedIOException("streamed overlap report could not be written to " + output, failure);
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
