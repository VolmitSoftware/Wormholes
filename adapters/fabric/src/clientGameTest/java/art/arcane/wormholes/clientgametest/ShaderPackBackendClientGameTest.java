package art.arcane.wormholes.clientgametest;

import art.arcane.optics.render.RenderPathDecision;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.wormholes.modded.mixin.client.IrisPortalPipelineAccess;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.transit.OrientationPolicy;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.irisshaders.iris.shaderpack.DimensionId;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.minecraft.client.CameraType;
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
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * A shader pack on whichever graphics backend the client runs: joining prepares every dimension's Iris pipeline on the
 * loading screen, a portal view shows its destination through the aperture, the pack switches at runtime, a portal crossing
 * changes dimension, and a plain dimension change runs the loading screen preparation again. Run with --shader-pack and
 * optionally --switch-shader-pack, once per --graphics-backend.
 */
public final class ShaderPackBackendClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String SWITCH_PACK = "wormholes.test.switchShaderPack";
    private static final int EDGE = 3;
    private static final BlockPos SOURCE = new BlockPos(-108, 64, 192);
    private static final BlockPos DESTINATION = new BlockPos(-12, 76, 173);
    private static final BlockPos ROUTE_SOURCE = new BlockPos(40, 70, 20);
    private static final BlockPos ROUTE_DESTINATION = new BlockPos(40, 70, 220);
    private static final int WALL_DISTANCE = 6;
    private static final int WALL_RADIUS = 6;
    private static final int TIMEOUT_TICKS = 600;
    private static final int SETTLE_TICKS = 20;
    private static final double EYE_HEIGHT = 1.62D;
    private static final double VIEW_DISTANCE = 8.0D;
    private static final int PROBE_ATTEMPTS = 40;
    private static final int PROBE_INTERVAL_TICKS = 5;
    private static final double DOMINANCE = 1.2D;
    private static final double MIN_FRAME_DEVIATION = 6.0D;
    private static final int[] QUADRANT_COLORS = {0xFF0000, 0x0000FF, 0xFFFF00};
    private static final double[][] APERTURE_SAMPLES = {{-0.9D, -0.9D}, {0.9D, -0.9D}, {-0.9D, 0.9D}, {0.9D, 0.9D}, {0.0D, 0.9D}};

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enable();
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            FabricConnection connection = FabricConnection.of(singleplayer);
            FabricSeamlessClient client = new FabricSeamlessClient(context, connection);
            FabricSeamlessServer server = new FabricSeamlessServer(singleplayer.getServer(), connection);
            SeamlessScenario.join(client);
            String backend = client.computeOnClient(minecraft -> WormholesRenderers.device().name());
            LOGGER.info("Shader pack backend test device={} pack={}", backend, client.computeOnClient(minecraft -> Iris.getCurrentPackName()));
            client.runOnClient(minecraft -> dimensionsPrepared("join"));
            client.runOnClient(minecraft -> {
                minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                if (!ClientGui.hudHidden(minecraft)) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            List<UUID> portals = server.computeOnServer(minecraftServer -> buildView(minecraftServer, connection.getServerPlayer()));
            List<String> failures = new ArrayList<>();
            view(client, server, connection);
            renderPath(client);
            probe(client, "view-" + backend.toLowerCase(), failures);
            switchPack(client);
            client.runOnClient(minecraft -> dimensionsPrepared("pack switch"));
            view(client, server, connection);
            probe(client, "view-after-switch-" + backend.toLowerCase(), failures);
            server.removePortals(portals);
            SeamlessScenario.assertTrue(failures.isEmpty(), String.join("; ", failures));
            cross(client, server, connection);
            changeDimension(client, server, connection);
            System.out.println("WORMHOLES_SHADER_PACK_BACKEND_PASS device=" + backend + " pack="
                + client.computeOnClient(minecraft -> Iris.getCurrentPackName()));
        }
    }

    /** Every dimension the server has must own an Iris rendering pipeline once the loading screen or a reload finished. */
    private static void dimensionsPrepared(String moment) {
        SeamlessScenario.assertTrue(Iris.isPackInUseQuick() && Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline,
            moment + ": the shader pack is not rendering the world");
        Map<NamespacedId, WorldRenderingPipeline> pipelines = ((IrisPortalPipelineAccess) Iris.getPipelineManager()).wormholes$pipelines();
        for (NamespacedId dimension : List.of(DimensionId.OVERWORLD, DimensionId.NETHER, DimensionId.END)) {
            SeamlessScenario.assertTrue(pipelines.get(dimension) instanceof IrisRenderingPipeline,
                moment + ": no Iris pipeline was prepared for " + dimension);
        }
    }

    private static List<UUID> buildView(MinecraftServer server, ServerPlayer actor) {
        WormholesModRuntime runtime = runtime(server);
        ServerLevel level = server.overworld();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        BlockState magenta = MinecraftDyedItems.concreteBlock(DyeColor.MAGENTA).defaultBlockState();
        scene(level, SOURCE, magenta, magenta, magenta);
        scene(level, DESTINATION, MinecraftDyedItems.concreteBlock(DyeColor.RED).defaultBlockState(),
            MinecraftDyedItems.concreteBlock(DyeColor.BLUE).defaultBlockState(), MinecraftDyedItems.concreteBlock(DyeColor.YELLOW).defaultBlockState());
        MinecraftPortal source = runtime.portals().create(actor.getUUID(), level, cells(SOURCE), PortalType.WORMHOLE, new Vec3(0, 0, -1));
        MinecraftPortal destination = runtime.portals().create(actor.getUUID(), level, cells(DESTINATION), PortalType.WORMHOLE, new Vec3(0, 0, -1));
        SeamlessScenario.assertTrue(source != null && destination != null, "shader view portal creation rejected");
        source.setAmbientStyle(AmbientParticleStyle.OFF);
        destination.setAmbientStyle(AmbientParticleStyle.OFF);
        SeamlessScenario.assertTrue(runtime.portals().link(actor, source.getId(), destination.getId()), "shader view source link rejected");
        SeamlessScenario.assertTrue(runtime.portals().link(actor, destination.getId(), source.getId()), "shader view return link rejected");
        actor.setGameMode(GameType.CREATIVE);
        actor.getAbilities().mayfly = true;
        actor.getAbilities().flying = true;
        actor.onUpdateAbilities();
        return List.of(source.getId(), destination.getId());
    }

    /** A wall behind the portal: red lower left, blue lower right, yellow on the upper half. */
    private static void scene(ServerLevel level, BlockPos min, BlockState lowerLeft, BlockState lowerRight, BlockState upper) {
        int wallZ = min.getZ() - WALL_DISTANCE;
        int centerX = min.getX() + EDGE / 2;
        int centerY = min.getY() + EDGE / 2;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = -WALL_RADIUS; x <= WALL_RADIUS; x++) {
            for (int y = -WALL_RADIUS; y <= WALL_RADIUS; y++) {
                for (int z = wallZ - 1; z <= min.getZ() + 16; z++) {
                    level.setBlockAndUpdate(cursor.set(centerX + x, centerY + y, z), Blocks.AIR.defaultBlockState());
                }
                BlockState color = y < 0 ? (x < 0 ? lowerLeft : lowerRight) : upper;
                level.setBlockAndUpdate(cursor.set(centerX + x, centerY + y, wallZ), color);
            }
        }
    }

    private static void view(FabricSeamlessClient client, FabricSeamlessServer server, FabricConnection connection) {
        Vec3 eye = new Vec3(SOURCE.getX() + EDGE / 2.0D, SOURCE.getY() + EDGE / 2.0D, SOURCE.getZ() + 0.5D + VIEW_DISTANCE);
        server.computeOnServer(minecraftServer -> {
            ServerLevel level = minecraftServer.overworld();
            ServerPlayer player = connection.getServerPlayer();
            level.setBlockAndUpdate(BlockPos.containing(eye.x, eye.y - EYE_HEIGHT - 0.5D, eye.z), Blocks.BARRIER.defaultBlockState());
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
            return player.teleportTo(level, eye.x, eye.y - EYE_HEIGHT, eye.z, Set.of(), 180.0F, 0.0F, false);
        });
        client.waitFor(minecraft -> minecraft.player.position().distanceTo(new Vec3(eye.x, eye.y - EYE_HEIGHT, eye.z)) < 0.05D, TIMEOUT_TICKS);
        client.lookAt(180.0F, 0.0F);
        client.waitForChunksRender();
        client.waitFor(minecraft -> PortalStencilRenderer.instance().drawnViews() + ClientPortalRenderer.instance().drawnViews() > 0, TIMEOUT_TICKS);
        client.waitTicks(SETTLE_TICKS);
    }

    private static void renderPath(FabricSeamlessClient client) {
        RenderPathDecision decision = client.computeOnClient(minecraft -> PortalBackends.decision());
        int stencil = client.computeOnClient(minecraft -> PortalStencilRenderer.instance().drawnViews());
        int mesh = client.computeOnClient(minecraft -> ClientPortalRenderer.instance().drawnViews());
        LOGGER.info("{} path={} decided={} backends={} stencilViews={} meshViews={} reasons={}", MeshBackendViewClientGameTest.PATH_LINE,
            stencil > 0 ? "stencil" : "mesh", decision.stencilViews() ? "stencil" : "mesh",
            client.computeOnClient(minecraft -> PortalBackends.describe()), stencil, mesh,
            decision.reasons().isEmpty() ? "-" : String.join("; ", decision.reasons()));
        SeamlessScenario.assertTrue(decision.stencilViews() == stencil > 0, "the portal view was not drawn by the decided path: " + decision.describe());
    }

    /** The aperture must show the destination wall's quadrants where the portal transform puts them. */
    private static void probe(FabricSeamlessClient client, String name, List<String> failures) {
        Path output = output(client, name);
        List<String> attempt = new ArrayList<>();
        for (int tries = 0; tries < PROBE_ATTEMPTS; tries++) {
            attempt.clear();
            FramebufferProbe frame = capture(client, output);
            Vec3 eye = client.computeOnClient(minecraft -> ClientRenderAccess.mainCamera(minecraft).position());
            int sampled = 0;
            for (double[] offset : APERTURE_SAMPLES) {
                Vec3 throughAperture = new Vec3(SOURCE.getX() + EDGE / 2.0D + offset[0], SOURCE.getY() + EDGE / 2.0D + offset[1], SOURCE.getZ() + 0.5D);
                int expected = wallColor(eye, throughAperture);
                if (expected < 0) {
                    continue;
                }
                sampled++;
                int[] pixel = client.computeOnClient(minecraft -> FramebufferProbe.screen(minecraft, throughAperture));
                int color = pixel == null ? 0 : frame.average(pixel[0], pixel[1], 2);
                if (pixel == null || !matches(color, expected)) {
                    attempt.add(name + " aperture " + offset[0] + "," + offset[1] + " read #" + Integer.toHexString(color & 0xFFFFFF)
                        + " instead of #" + Integer.toHexString(expected));
                }
            }
            if (sampled < 2) {
                attempt.add(name + " only " + sampled + " aperture samples land clear of the wall's colour edges from " + eye);
            }
            if (attempt.isEmpty()) {
                LOGGER.info("[{}] the aperture shows the destination wall from {}", name, eye);
                return;
            }
            LOGGER.info("[{}] try {}: {}", name, tries, attempt);
            client.waitTicks(PROBE_INTERVAL_TICKS);
        }
        failures.addAll(attempt);
    }

    /**
     * The destination wall colour the ray from the eye through an aperture point must show, or -1 when the ray lands within
     * half a block of a colour edge or off the wall. Both portals face the same way, so the wall offset carries over unchanged.
     */
    private static int wallColor(Vec3 eye, Vec3 throughAperture) {
        double wallFace = SOURCE.getZ() - WALL_DISTANCE + 1.0D;
        Vec3 hit = eye.add(throughAperture.subtract(eye).scale((wallFace - eye.z) / (throughAperture.z - eye.z)));
        double x = hit.x - (SOURCE.getX() + EDGE / 2);
        double y = hit.y - (SOURCE.getY() + EDGE / 2);
        double near = -WALL_RADIUS + 0.5D;
        double far = WALL_RADIUS + 0.5D;
        if (Math.abs(x) < 0.5D || Math.abs(y) < 0.5D || x < near || x > far || y < near || y > far) {
            return -1;
        }
        return y < 0.0D ? (x < 0.0D ? QUADRANT_COLORS[0] : QUADRANT_COLORS[1]) : QUADRANT_COLORS[2];
    }

    private static boolean matches(int color, int expected) {
        int red = (color >> 16) & 0xFF;
        int green = (color >> 8) & 0xFF;
        int blue = color & 0xFF;
        return switch (expected) {
            case 0xFF0000 -> red > green * DOMINANCE && red > blue * DOMINANCE;
            case 0x0000FF -> blue > red * DOMINANCE && blue > green * DOMINANCE;
            default -> red > blue * DOMINANCE && green > blue * DOMINANCE;
        };
    }

    /** Switches packs the way the shader pack screen applies a choice; without a second pack it reloads the current one. */
    private static void switchPack(FabricSeamlessClient client) {
        String target = System.getProperty(SWITCH_PACK, "");
        String previous = client.computeOnClient(minecraft -> Iris.getCurrentPackName());
        client.runOnClient(minecraft -> {
            try {
                if (!target.isEmpty()) {
                    Iris.getIrisConfig().setShaderPackName(target);
                    Iris.getIrisConfig().save();
                }
                Iris.reload();
            } catch (IOException failure) {
                throw new UncheckedIOException("Iris could not switch to shader pack " + target, failure);
            }
        });
        client.waitFor(minecraft -> Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline, TIMEOUT_TICKS);
        client.waitTicks(SETTLE_TICKS);
        String current = client.computeOnClient(minecraft -> Iris.getCurrentPackName());
        SeamlessScenario.assertTrue(target.isEmpty() ? current.equals(previous) : current.equals(target),
            "the runtime pack switch left " + current + " active instead of " + (target.isEmpty() ? previous : target));
        LOGGER.info("Shader pack switched at runtime from {} to {}", previous, current);
    }

    /** Walks through an overworld portal into the Nether; the arrival must draw a frame with content. */
    private static void cross(FabricSeamlessClient client, FabricSeamlessServer server, FabricConnection connection) {
        SeamlessScenario.Route route = server.build(new SeamlessScenario.RouteSpec(Level.OVERWORLD, ROUTE_SOURCE, Level.NETHER,
            ROUTE_DESTINATION, OrientationPolicy.FRAME, false));
        server.computeOnServer(minecraftServer -> {
            ServerPlayer player = connection.getServerPlayer();
            player.getAbilities().flying = false;
            player.onUpdateAbilities();
            return player;
        });
        server.approach(route);
        SeamlessScenario.awaitPrepared(client);
        SeamlessScenario.walkThrough(client, "shader-pack-crossing");
        client.waitFor(minecraft -> minecraft.level != null && Level.NETHER.equals(minecraft.level.dimension()), TIMEOUT_TICKS);
        client.waitTicks(SETTLE_TICKS);
        drawsContent(client, "crossed-into-nether");
        server.remove(route);
    }

    /** A plain dimension change shows the loading screen, which prepares the Iris pipelines of every dimension again. */
    private static void changeDimension(FabricSeamlessClient client, FabricSeamlessServer server, FabricConnection connection) {
        server.computeOnServer(minecraftServer -> {
            ServerLevel overworld = minecraftServer.overworld();
            BlockPos floor = new BlockPos(0, 120, 0);
            overworld.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
            return connection.getServerPlayer().teleportTo(overworld, 0.5D, 121.0D, 0.5D, Set.of(), 0.0F, 30.0F, false);
        });
        client.waitFor(minecraft -> minecraft.level != null && Level.OVERWORLD.equals(minecraft.level.dimension()) && ClientGui.screen(minecraft) == null,
            TIMEOUT_TICKS);
        client.waitForChunksRender();
        client.waitTicks(SETTLE_TICKS);
        client.runOnClient(minecraft -> dimensionsPrepared("dimension change"));
        drawsContent(client, "returned-to-overworld");
    }

    /** A blank or failed frame is one flat color; the world drawn through a shader pack never is. */
    private static void drawsContent(FabricSeamlessClient client, String name) {
        FramebufferProbe frame = capture(client, output(client, name));
        double sum = 0.0D;
        double squares = 0.0D;
        int samples = 0;
        for (int y = 0; y < frame.height(); y += 8) {
            for (int x = 0; x < frame.width(); x += 8) {
                int color = frame.read(x, y);
                double luminance = 0.2126D * ((color >> 16) & 0xFF) + 0.7152D * ((color >> 8) & 0xFF) + 0.0722D * (color & 0xFF);
                sum += luminance;
                squares += luminance * luminance;
                samples++;
            }
        }
        double mean = sum / samples;
        double deviation = Math.sqrt(Math.max(0.0D, squares / samples - mean * mean));
        LOGGER.info("[{}] frame luminance mean={} deviation={}", name, mean, deviation);
        SeamlessScenario.assertTrue(deviation >= MIN_FRAME_DEVIATION, name + ": the frame is blank (luminance deviation " + deviation + ")");
    }

    private static List<BlockPos> cells(BlockPos min) {
        List<BlockPos> cells = new ArrayList<>(EDGE * EDGE);
        for (int x = 0; x < EDGE; x++) {
            for (int y = 0; y < EDGE; y++) {
                cells.add(min.offset(x, y, 0));
            }
        }
        return cells;
    }

    private static Path output(FabricSeamlessClient client, String name) {
        return client.computeOnClient((Minecraft minecraft) -> minecraft.gameDirectory.toPath().resolve("screenshots/shader-pack-backend/" + name + ".png"));
    }

    private static FramebufferProbe capture(FabricSeamlessClient client, Path output) {
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        client.runOnClient(minecraft -> FramebufferProbe.capture(minecraft, output, captured::set));
        client.waitFor(minecraft -> captured.get() != null, TIMEOUT_TICKS);
        return captured.get();
    }
}
