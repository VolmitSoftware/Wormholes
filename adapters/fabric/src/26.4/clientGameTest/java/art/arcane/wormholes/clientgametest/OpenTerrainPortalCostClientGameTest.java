package art.arcane.wormholes.clientgametest;

import art.arcane.optics.render.counters.FramePhase;
import art.arcane.optics.render.counters.GpuSpan;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToLongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Portal view cost in a scene like the owner's: generated terrain at render distance 19, one obsidian frame on a cleared
 * pad holding two apertures side by side, one showing open overworld terrain far away and one a room in the Nether. In
 * the quiet variant nothing animates; in the lit variant a campfire and a lava pool sit in front of the frame and in front
 * of each destination portal, so the views tick and draw particles and animated sprites. Every variant is recorded with
 * the views drawn and again with the renderer's frame discarded at the same camera, so the difference is what the views
 * cost on the render thread and the GPU. Windows alternate their order every round. Writes
 * {@code portal-cost/report.json} into the run directory. Run by name: gametest.py OpenTerrainPortalCost.
 */
public final class OpenTerrainPortalCostClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "[portal-cost]";
    private static final int RENDER_DISTANCE = 19;
    private static final int FOV = 90;
    private static final int TIMEOUT_TICKS = 1200;
    private static final int STABLE_TICKS = 100;
    private static final int FIRST_STABLE_TICKS = 600;
    private static final int LOADED_STABLE_TICKS = 200;
    private static final int OVERWORLD_DESTINATION_X = 4096;
    private static final Pattern RENDER_LINE = Pattern.compile("gpu=(\\d+)/(\\d+) mesh=(\\d+) pending=(\\d+)");
    private static final double EYE_HEIGHT = 1.62D;
    private static final double CAMERA_DISTANCE = 8.0D;

    @Override
    public void runTest(ClientGameTestContext context) {
        int frames = Integer.getInteger("wormholes.portalCost.frames", 240);
        int rounds = Integer.getInteger("wormholes.portalCost.rounds", 3);
        int settleTicks = Integer.getInteger("wormholes.portalCost.settleTicks", 12000);
        long seed = Long.getLong("wormholes.portalCost.seed", 20261213L);
        int apertures = Integer.getInteger("wormholes.portalCost.apertures", 2);
        context.runOnClient(minecraft -> {
            minecraft.options.setCameraType(CameraType.FIRST_PERSON);
            minecraft.options.fov().set(FOV);
            minecraft.options.bobView().set(false);
            minecraft.options.particles().set(ParticleStatus.DECREASED);
            minecraft.options.cloudStatus().set(CloudStatus.FAST);
            minecraft.options.biomeBlendRadius().set(7);
            minecraft.options.mipmapLevels().set(2);
            minecraft.options.entityDistanceScaling().set(0.75D);
            minecraft.options.simulationDistance().set(9);
        });
        try (TestSingleplayerContext singleplayer = context.worldBuilder().setUseConsistentSettings(false)
            .adjustSettings(state -> generated(state, seed)).create()) {
            FabricConnection connection = FabricConnection.of(singleplayer);
            connection.waitForChunksDownload();
            context.waitFor(minecraft -> WormholesClient.instance() != null
                && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            String path = System.getProperty("wormholes.portalCost.path");
            if (path != null) {
                context.runOnClient(minecraft -> WormholesClient.instance().config().streamedViewPath = path);
            }
            TestServerContext server = singleplayer.getServer();
            ServerPlayer player = server.computeOnServer(minecraftServer -> connection.getServerPlayer());
            Scene scene = server.computeOnServer(minecraftServer -> Scene.build(minecraftServer, player));
            context.runOnClient(minecraft -> {
                minecraft.options.renderDistance().set(RENDER_DISTANCE);
                minecraft.options.broadcastOptions();
                if (!ClientGui.hudHidden(minecraft)) {
                    ClientGui.toggleHud(minecraft);
                }
                ClientGui.clearToasts(minecraft);
            });
            Vec3 eye = scene.eye();
            server.runOnServer(minecraftServer -> {
                player.setGameMode(GameType.CREATIVE);
                player.getAbilities().mayfly = true;
                player.getAbilities().flying = true;
                player.onUpdateAbilities();
                player.teleportTo(minecraftServer.overworld(), eye.x, eye.y - EYE_HEIGHT, eye.z, Set.of(), 180.0F, 6.0F, false);
                player.setDeltaMovement(Vec3.ZERO);
            });
            context.waitFor(minecraft -> minecraft.player.position().distanceTo(new Vec3(eye.x, eye.y - EYE_HEIGHT, eye.z)) < 0.05D, TIMEOUT_TICKS);
            context.getInput().lookAt(180.0F, 6.0F);
            int waited = 0;
            while (server.computeOnServer(minecraftServer -> minecraftServer.getPlayerList().getViewDistance()) != RENDER_DISTANCE && waited++ < TIMEOUT_TICKS) {
                context.waitTick();
            }
            loaded(context, settleTicks);
            List<UUID> portals = server.computeOnServer(minecraftServer -> scene.portals(minecraftServer, player, apertures));
            Path output = context.computeOnClient(minecraft -> minecraft.gameDirectory.toPath().resolve("portal-cost"));
            JsonObject report = new JsonObject();
            report.addProperty("renderDistance", RENDER_DISTANCE);
            report.addProperty("frames", frames);
            report.addProperty("rounds", rounds);
            report.addProperty("seed", seed);
            report.addProperty("apertures", apertures);
            String viewPath = context.computeOnClient(minecraft -> WormholesClient.instance().config().streamedViewPath);
            report.addProperty("path", viewPath);
            report.addProperty("origin", scene.origin().toShortString());
            String device = context.computeOnClient(minecraft -> RenderSystem.getDevice().getDeviceInfo().backendName()
                + " " + RenderSystem.getDevice().getDeviceInfo().driverInfo());
            report.addProperty("device", device);
            boolean shaderPack = context.computeOnClient(minecraft -> PortalShaderScope.shaders());
            report.addProperty("shaderPack", shaderPack);
            JsonArray windows = new JsonArray();
            report.add("windows", windows);
            List<String> failures = new ArrayList<>();
            String[] variants = {"quiet", "lit"};
            for (int round = 0; round < rounds; round++) {
                for (int step = 0; step < variants.length; step++) {
                    String variant = variants[round % 2 == 0 ? step : variants.length - 1 - step];
                    boolean lit = variant.equals("lit");
                    server.runOnServer(minecraftServer -> scene.light(minecraftServer, lit));
                    Settle settle = settle(context, apertures, settleTicks, round == 0 && step == 0 ? FIRST_STABLE_TICKS : STABLE_TICKS);
                    LOGGER.info("{} round={} variant={} settled={} ticks={} drawn={} line={}", LINE, round, variant, settle.settled(), settle.ticks(),
                        settle.drawn(), settle.line());
                    if (!settle.settled()) {
                        failures.add(variant + " round " + round + " did not settle: " + settle.line());
                    }
                    boolean[] order = round % 2 == 0 ? new boolean[] {false, true} : new boolean[] {true, false};
                    for (boolean suppressed : order) {
                        String mode = suppressed ? "off" : "views";
                        context.runOnClient(minecraft -> PortalCostTap.suppress(suppressed));
                        context.waitTicks(10);
                        if (round == 0) {
                            context.takeScreenshot("portal-cost-" + variant + "-" + mode);
                        }
                        context.runOnClient(minecraft -> PortalCostTap.start(frames));
                        context.waitFor(minecraft -> PortalCostTap.recorded(), Math.max(TIMEOUT_TICKS, frames * 40));
                        List<PortalCostTap.Frame> recorded = context.computeOnClient(minecraft -> PortalCostTap.stop());
                        JsonObject window = summary(recorded);
                        if (PortalCostTap.TICK_PARTS) {
                            long[] parts = context.computeOnClient(minecraft -> PortalCostTap.tickParts());
                            JsonObject tickParts = new JsonObject();
                            for (int part = 0; part < parts.length; part++) {
                                tickParts.addProperty(PortalCostTap.TICK_PART_NAMES[part], parts[part]);
                            }
                            window.add("wormholesTickParts", tickParts);
                            long[] steps = context.computeOnClient(minecraft -> PortalCostTap.frameParts());
                            JsonObject frameParts = new JsonObject();
                            for (int part = 0; part < steps.length; part++) {
                                frameParts.addProperty(PortalCostTap.FRAME_PART_NAMES[part], steps[part]);
                            }
                            window.add("frameParts", frameParts);
                        }
                        window.addProperty("round", round);
                        window.addProperty("variant", variant);
                        window.addProperty("mode", mode);
                        window.addProperty("renderLine", settle.line());
                        window.addProperty("settled", settle.settled());
                        window.add("gpuMemory", context.computeOnClient(minecraft -> GpuMemoryReport.read()));
                        windows.add(window);
                        LOGGER.info("{} round={} variant={} mode={} {}", LINE, round, variant, mode, window);
                    }
                    context.runOnClient(minecraft -> PortalCostTap.suppress(false));
                }
                write(output, report);
            }
            server.runOnServer(minecraftServer -> scene.remove(minecraftServer, player, portals));
            write(output, report);
            LOGGER.info("{} report={}", LINE, output.resolve("report.json").toAbsolutePath());
            if (!failures.isEmpty()) {
                throw new AssertionError(String.join("; ", failures));
            }
        }
    }

    /** Waits until the client's loaded chunk count has held still for {@link #LOADED_STABLE_TICKS} ticks. */
    private static void loaded(ClientGameTestContext context, int timeoutTicks) {
        int last = -1;
        int still = 0;
        for (int tick = 0; tick < timeoutTicks && still < LOADED_STABLE_TICKS; tick++) {
            int chunks = context.computeOnClient(minecraft -> minecraft.level == null ? 0 : minecraft.level.getChunkSource().getLoadedChunksCount());
            still = chunks == last ? still + 1 : 0;
            last = chunks;
            context.waitTick();
        }
        LOGGER.info("{} loaded chunks={}", LINE, last);
    }

    private static void generated(WorldCreationUiState state, long seed) {
        Holder<WorldPreset> normal = state.getSettings().worldgenLoadContext().lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.NORMAL);
        state.setWorldType(new WorldCreationUiState.WorldTypeEntry(normal));
        state.setSeed(Long.toString(seed));
        state.setGenerateStructures(false);
        state.setAllowCommands(true);
        state.getGameRules().set(GameRules.ADVANCE_TIME, false, null);
        state.getGameRules().set(GameRules.ADVANCE_WEATHER, false, null);
        state.getGameRules().set(GameRules.SPAWN_MOBS, false, null);
    }

    /** Waits until both views draw, nothing builds and the mesh count has held for {@code stableTicks}; the stream trickles in, so the first wait is long. */
    private static Settle settle(ClientGameTestContext context, int count, int timeoutTicks, int stableTicks) {
        long stableSince = -1L;
        int lastMeshes = -1;
        for (int tick = 0; tick < timeoutTicks; tick++) {
            Settle state = context.computeOnClient(minecraft -> state());
            if (state.drawn() >= count && state.pending() == 0 && state.meshes() == lastMeshes && state.meshes() > 0) {
                if (stableSince < 0L) {
                    stableSince = tick;
                }
                if (tick - stableSince >= stableTicks) {
                    return new Settle(true, tick, state.drawn(), state.meshes(), state.pending(), state.line());
                }
            } else {
                stableSince = -1L;
            }
            lastMeshes = state.meshes();
            context.waitTick();
        }
        Settle last = context.computeOnClient(minecraft -> state());
        return new Settle(false, timeoutTicks, last.drawn(), last.meshes(), last.pending(), last.line());
    }

    private static Settle state() {
        String line = ClientPortalRenderer.instance().debugLine();
        Matcher matcher = RENDER_LINE.matcher(line);
        boolean found = matcher.find();
        int meshes = found ? Integer.parseInt(matcher.group(3)) : -1;
        int pending = found ? Integer.parseInt(matcher.group(4)) : -1;
        int drawn = ClientPortalRenderer.instance().drawnViews() + PortalStencilRenderer.instance().drawnViews();
        return new Settle(false, 0, drawn, meshes, pending, line);
    }

    private static JsonObject summary(List<PortalCostTap.Frame> frames) {
        JsonObject json = new JsonObject();
        json.addProperty("frames", frames.size());
        json.add("cpu", stat(frames, PortalCostTap.Frame::cpuNanos));
        json.add("level", stat(frames, PortalCostTap.Frame::levelNanos));
        json.add("tickPerFrame", stat(frames, PortalCostTap.Frame::tickNanos));
        long ticks = 0L;
        long tickCpu = 0L;
        long wormholesCpu = 0L;
        for (PortalCostTap.Frame frame : frames) {
            ticks += frame.ticks();
            tickCpu += frame.tickNanos();
            wormholesCpu += frame.wormholesTickNanos();
        }
        json.addProperty("ticks", ticks);
        json.addProperty("tickCpuPerTick", ticks == 0L ? 0L : tickCpu / ticks);
        json.addProperty("wormholesTickCpuPerTick", ticks == 0L ? 0L : wormholesCpu / ticks);
        List<PortalCostTap.Frame> gpuFrames = frames.stream().filter(frame -> frame.gpu() >= 0L).toList();
        json.add("gpu", stat(gpuFrames, PortalCostTap.Frame::gpu));
        json.add("portalCpu", stat(frames, PortalCostTap.Frame::portalCpu));
        JsonObject phases = new JsonObject();
        for (FramePhase phase : FramePhase.values()) {
            phases.add(phase.name(), stat(frames, frame -> frame.portalPhase(phase)));
        }
        json.add("portalPhases", phases);
        List<PortalCostTap.Frame> portalGpu = frames.stream().filter(frame -> frame.portalGpu() >= 0L).toList();
        json.add("portalGpu", stat(portalGpu, PortalCostTap.Frame::portalGpu));
        JsonObject spans = new JsonObject();
        for (GpuSpan span : GpuSpan.values()) {
            spans.add(span.name(), stat(portalGpu, frame -> frame.portalSpan(span)));
        }
        json.add("portalGpuSpans", spans);
        List<PortalCostTap.Frame> drawn = frames.stream().filter(frame -> frame.portal() != null).toList();
        json.addProperty("portalFrames", drawn.size());
        json.add("passes", stat(drawn, frame -> frame.portal().passes()));
        json.add("draws", stat(drawn, frame -> frame.portal().draws()));
        json.add("elements", stat(drawn, frame -> frame.portal().elements()));
        json.add("sections", stat(drawn, frame -> frame.portal().sections()));
        json.add("pipelineBinds", stat(drawn, frame -> frame.portal().pipelineBinds()));
        json.add("projections", stat(drawn, frame -> frame.portal().projections()));
        json.add("uploadBytes", stat(drawn, frame -> frame.portal().uploadBytes()));
        json.add("clockReads", stat(drawn, frame -> frame.portal().clockReads()));
        return json;
    }

    private static JsonObject stat(List<PortalCostTap.Frame> frames, ToLongFunction<PortalCostTap.Frame> value) {
        long[] values = frames.stream().mapToLong(value).sorted().toArray();
        JsonObject json = new JsonObject();
        json.addProperty("count", values.length);
        if (values.length == 0) {
            return json;
        }
        long total = 0L;
        for (long entry : values) {
            total += entry;
        }
        json.addProperty("mean", total / values.length);
        json.addProperty("median", values[values.length / 2]);
        json.addProperty("p90", values[Math.min(values.length - 1, values.length * 9 / 10)]);
        json.addProperty("max", values[values.length - 1]);
        return json;
    }

    private static void write(Path output, JsonObject report) {
        try {
            Files.createDirectories(output);
            Files.writeString(output.resolve("report.json"), new GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n");
        } catch (IOException failure) {
            throw new UncheckedIOException("portal cost report could not be written to " + output, failure);
        }
    }

    /**
     * The frame stands on a pad cleared at the surface of the spawn column; the camera stands {@link #CAMERA_DISTANCE}
     * blocks south of it looking north. The overworld destination stands at the surface {@link #OVERWORLD_DESTINATION_X}
     * blocks east, the Nether destination in a room carved at y 70 under the origin.
     */
    private record Scene(BlockPos origin, BlockPos overworld, BlockPos nether) {
        static Scene build(MinecraftServer server, ServerPlayer player) {
            ServerLevel level = server.overworld();
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 1000");
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
            BlockPos origin = surface(level, 0, 0);
            BlockPos overworld = surface(level, OVERWORLD_DESTINATION_X, 0);
            BlockPos nether = new BlockPos(0, 70, 0);
            Scene scene = new Scene(origin, overworld, nether);
            scene.pad(level, origin, -6, 6, -3, 12, Blocks.GRASS_BLOCK.defaultBlockState(), 10);
            scene.pad(level, overworld.offset(1, 0, 0), -5, 5, -10, 2, Blocks.GRASS_BLOCK.defaultBlockState(), 8);
            ServerLevel netherLevel = Objects.requireNonNull(server.getLevel(Level.NETHER));
            fill(netherLevel, nether.getX() - 6, nether.getY() - 2, nether.getZ() - 14, nether.getX() + 8, nether.getY() + 9, nether.getZ() + 3,
                Blocks.NETHERRACK.defaultBlockState());
            scene.pad(netherLevel, nether.offset(1, 0, 0), -5, 5, -12, 2, Blocks.NETHERRACK.defaultBlockState(), 7);
            BlockState obsidian = Blocks.OBSIDIAN.defaultBlockState();
            int x = origin.getX();
            int y = origin.getY();
            int z = origin.getZ();
            fill(level, x - 4, y - 1, z, x + 4, y - 1, z, obsidian);
            fill(level, x - 4, y + 3, z, x + 4, y + 3, z, obsidian);
            fill(level, x - 4, y, z, x - 4, y + 2, z, obsidian);
            fill(level, x, y, z, x, y + 2, z, obsidian);
            fill(level, x + 4, y, z, x + 4, y + 2, z, obsidian);
            return scene;
        }

        Vec3 eye() {
            return new Vec3(origin.getX() + 0.5D, origin.getY() + 2.2D, origin.getZ() + 0.5D + CAMERA_DISTANCE);
        }

        List<UUID> portals(MinecraftServer server, ServerPlayer player, int apertures) {
            WormholesModRuntime runtime = NativeClientViewAssertions.runtime(server);
            ServerLevel nether = Objects.requireNonNull(server.getLevel(Level.NETHER));
            List<UUID> created = new ArrayList<>(4);
            link(runtime, player, server.overworld(), origin.offset(-3, 0, 0), server.overworld(), overworld, created);
            if (apertures > 1) {
                link(runtime, player, server.overworld(), origin.offset(1, 0, 0), nether, this.nether, created);
            }
            return created;
        }

        private static void link(WormholesModRuntime runtime, ServerPlayer player, ServerLevel sourceLevel, BlockPos source, ServerLevel destinationLevel,
                                 BlockPos destination, List<UUID> created) {
            MinecraftPortal from = runtime.portals().create(player.getUUID(), sourceLevel, NativeClientViewAssertions.cells(source), PortalType.PORTAL,
                new Vec3(0, 0, -1));
            MinecraftPortal to = runtime.portals().create(player.getUUID(), destinationLevel, NativeClientViewAssertions.cells(destination), PortalType.PORTAL,
                new Vec3(0, 0, -1));
            if (from == null || to == null) {
                throw new AssertionError("portal cost scene portal creation rejected at " + source.toShortString());
            }
            from.setAmbientStyle(AmbientParticleStyle.OFF);
            to.setAmbientStyle(AmbientParticleStyle.OFF);
            created.add(from.getId());
            created.add(to.getId());
            if (!runtime.portals().link(player, from.getId(), to.getId())) {
                throw new AssertionError("portal cost scene link rejected at " + source.toShortString());
            }
        }

        void remove(MinecraftServer server, ServerPlayer player, List<UUID> portals) {
            WormholesModRuntime runtime = NativeClientViewAssertions.runtime(server);
            for (UUID id : portals) {
                runtime.portals().remove(player, id);
            }
        }

        /** Places or clears the campfire and lava pool in front of the frame and in front of each destination portal. */
        void light(MinecraftServer server, boolean lit) {
            ServerLevel nether = Objects.requireNonNull(server.getLevel(Level.NETHER));
            hearth(server.overworld(), origin.offset(1, 0, 3), lit, Blocks.GRASS_BLOCK.defaultBlockState());
            hearth(server.overworld(), overworld.offset(1, 0, -3), lit, Blocks.GRASS_BLOCK.defaultBlockState());
            hearth(nether, this.nether.offset(1, 0, -3), lit, Blocks.NETHERRACK.defaultBlockState());
        }

        private static void hearth(ServerLevel level, BlockPos campfire, boolean lit, BlockState ground) {
            level.setBlockAndUpdate(campfire, lit ? Blocks.CAMPFIRE.defaultBlockState() : Blocks.AIR.defaultBlockState());
            BlockState pool = lit ? Blocks.LAVA.defaultBlockState() : ground;
            fill(level, campfire.getX() - 3, campfire.getY() - 1, campfire.getZ(), campfire.getX() - 2, campfire.getY() - 1, campfire.getZ() + 1, pool);
        }

        private void pad(ServerLevel level, BlockPos center, int minX, int maxX, int minZ, int maxZ, BlockState ground, int height) {
            fill(level, center.getX() + minX, center.getY() - 3, center.getZ() + minZ, center.getX() + maxX, center.getY() - 1, center.getZ() + maxZ,
                Blocks.DIRT.defaultBlockState());
            fill(level, center.getX() + minX, center.getY() - 1, center.getZ() + minZ, center.getX() + maxX, center.getY() - 1, center.getZ() + maxZ, ground);
            fill(level, center.getX() + minX, center.getY(), center.getZ() + minZ, center.getX() + maxX, center.getY() + height, center.getZ() + maxZ,
                Blocks.AIR.defaultBlockState());
        }

        private static BlockPos surface(ServerLevel level, int x, int z) {
            level.getChunk(x >> 4, z >> 4);
            return new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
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

    private record Settle(boolean settled, int ticks, int drawn, int meshes, int pending, String line) {
    }
}
