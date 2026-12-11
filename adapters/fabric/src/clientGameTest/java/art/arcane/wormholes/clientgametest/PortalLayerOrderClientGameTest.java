package art.arcane.wormholes.clientgametest;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;
import static art.arcane.wormholes.clientgametest.SeamlessScenario.assertTrue;

/**
 * Where the portal layer sits in the frame. Through the aperture the destination must replace the source terrain behind it, source
 * translucents between the camera and the aperture must still tint it, and destination translucents must tint what lies behind them
 * inside the view. A layer lost to the main-pass clear shows the clear colour or the source wall; a layer composited after the
 * translucent pass shows untinted destination behind the source glass.
 */
public final class PortalLayerOrderClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final int EDGE = 7;
    private static final BlockPos SOURCE_MIN = new BlockPos(1000, 81, 1000);
    private static final BlockPos DESTINATION_MIN = SOURCE_MIN.offset(0, 0, 60);
    private static final int FLOOR_Y = 75;
    private static final int WALL_OFFSET = 4;
    private static final int CLEARED_MARGIN = 12;
    private static final int WALL_X = SOURCE_MIN.getX() - CLEARED_MARGIN;
    private static final int CLEARED_LENGTH = 90;
    private static final int WALL_WIDTH = 32;
    private static final int WALL_HEIGHT = 25;
    private static final int FULL_SKY_LIGHT = 15;
    private static final double EYE_HEIGHT = 1.62D;
    private static final double VIEW_DISTANCE = 9.0D;
    private static final Vec3 VIEW_POSITION = new Vec3(SOURCE_MIN.getX() + EDGE / 2.0D, SOURCE_MIN.getY() + EDGE / 2.0D - EYE_HEIGHT,
        SOURCE_MIN.getZ() + 0.5D + VIEW_DISTANCE);
    private static final int SOURCE_GLASS_Z = SOURCE_MIN.getZ() + 3;
    private static final int SOURCE_GLASS_X = SOURCE_MIN.getX() - 4;
    private static final int SOURCE_GLASS_WIDTH = 7;
    private static final int DESTINATION_GLASS_Z = DESTINATION_MIN.getZ() - 2;
    private static final int DESTINATION_GLASS_X = DESTINATION_MIN.getX() + 5;
    private static final int DESTINATION_GLASS_WIDTH = 4;
    private static final double SAMPLE_Y = SOURCE_MIN.getY() + EDGE / 2.0D;
    private static final double PLANE_Z = SOURCE_MIN.getZ() + 0.5D;
    private static final double WALL_FACE_Z = SOURCE_MIN.getZ() - WALL_OFFSET + 1.0D;
    private static final Vec3 APERTURE_UNDER_SOURCE_GLASS = new Vec3(SOURCE_MIN.getX() + 1.0D, SAMPLE_Y, PLANE_Z);
    private static final Vec3 APERTURE_CLEAR = new Vec3(SOURCE_MIN.getX() + 4.0D, SAMPLE_Y, PLANE_Z);
    private static final Vec3 APERTURE_UNDER_DESTINATION_GLASS = new Vec3(SOURCE_MIN.getX() + 6.0D, SAMPLE_Y, PLANE_Z);
    private static final Vec3 WALL_UNDER_SOURCE_GLASS = new Vec3(SOURCE_MIN.getX() - 3.5D, SAMPLE_Y, WALL_FACE_Z);
    private static final Vec3 WALL_CLEAR = new Vec3(SOURCE_MIN.getX() + 12.5D, SAMPLE_Y, WALL_FACE_Z);
    private static final int TIMEOUT_TICKS = 600;
    private static final int SETTLE_TICKS = 20;
    private static final int CAPTURE_TIMEOUT_TICKS = 40;
    private static final int PROBE_ATTEMPTS = 30;
    private static final int PROBE_INTERVAL_TICKS = 5;
    private static final int SAMPLE_RADIUS = 2;
    private static final double DOMINANCE = 1.15D;
    private static final int TINT = 12;
    private static final BlockState LIME = MinecraftDyedItems.concreteBlock(DyeColor.LIME).defaultBlockState();
    private static final BlockState MAGENTA = MinecraftDyedItems.concreteBlock(DyeColor.MAGENTA).defaultBlockState();
    private static final BlockState BLUE_GLASS = MinecraftDyedItems.glassBlock(DyeColor.BLUE).defaultBlockState();
    private static final BlockState RED_GLASS = MinecraftDyedItems.glassBlock(DyeColor.RED).defaultBlockState();

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enable();
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            FabricConnection connection = FabricConnection.of(singleplayer);
            SeamlessClient client = new FabricSeamlessClient(context, connection);
            SeamlessScenario.join(client);
            SeamlessScenario.assertSeamlessNegotiated(client);
            List<UUID> portals = singleplayer.getServer().computeOnServer(server -> build(server, connection.getServerPlayer()));
            boolean hidden = context.computeOnClient(minecraft -> ClientGui.hudHidden(minecraft));
            CameraType camera = context.computeOnClient(minecraft -> minecraft.options.getCameraType());
            try {
                context.runOnClient(minecraft -> {
                    minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                    hud(minecraft, true);
                });
                view(client);
                verify(client);
            } finally {
                context.runOnClient(minecraft -> {
                    hud(minecraft, hidden);
                    minecraft.options.setCameraType(camera);
                });
                singleplayer.getServer().runOnServer(server -> {
                    for (UUID portal : portals) {
                        runtime(server).portals().remove(connection.getServerPlayer(), portal);
                    }
                });
            }
        }
    }

    private static List<UUID> build(MinecraftServer server, ServerPlayer actor) {
        WormholesModRuntime runtime = runtime(server);
        ServerLevel level = server.overworld();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        fill(level, new BlockPos(WALL_X, FLOOR_Y + 1, SOURCE_MIN.getZ() - CLEARED_MARGIN), WALL_WIDTH, WALL_HEIGHT + 1, CLEARED_LENGTH,
            Blocks.AIR.defaultBlockState());
        fill(level, new BlockPos(WALL_X, FLOOR_Y, SOURCE_MIN.getZ() - CLEARED_MARGIN), WALL_WIDTH, 1, CLEARED_LENGTH, Blocks.STONE.defaultBlockState());
        fill(level, new BlockPos(WALL_X, FLOOR_Y + 1, SOURCE_MIN.getZ() - WALL_OFFSET), WALL_WIDTH, WALL_HEIGHT, 1, MAGENTA);
        fill(level, new BlockPos(WALL_X, FLOOR_Y + 1, DESTINATION_MIN.getZ() - WALL_OFFSET), WALL_WIDTH, WALL_HEIGHT, 1, LIME);
        fill(level, new BlockPos(SOURCE_GLASS_X, SOURCE_MIN.getY() - 1, SOURCE_GLASS_Z), SOURCE_GLASS_WIDTH, EDGE + 2, 1,
            BLUE_GLASS);
        fill(level, new BlockPos(DESTINATION_GLASS_X, DESTINATION_MIN.getY() - 1, DESTINATION_GLASS_Z), DESTINATION_GLASS_WIDTH, EDGE + 2, 1,
            RED_GLASS);
        MinecraftPortal source = runtime.portals().create(actor.getUUID(), level, cells(SOURCE_MIN), PortalType.PORTAL, new Vec3(0, 0, -1));
        MinecraftPortal destination = runtime.portals().create(actor.getUUID(), level, cells(DESTINATION_MIN), PortalType.PORTAL, new Vec3(0, 0, -1));
        assertTrue(source != null && destination != null, "layer order portal creation rejected");
        source.setAmbientStyle(AmbientParticleStyle.OFF);
        destination.setAmbientStyle(AmbientParticleStyle.OFF);
        assertTrue(runtime.portals().link(actor, source.getId(), destination.getId()), "layer order source link rejected");
        assertTrue(runtime.portals().link(actor, destination.getId(), source.getId()), "layer order return link rejected");
        actor.setGameMode(GameType.CREATIVE);
        actor.teleportTo(level, VIEW_POSITION.x, VIEW_POSITION.y, VIEW_POSITION.z, Set.of(), 180.0F, 0.0F, false);
        actor.getAbilities().mayfly = true;
        actor.getAbilities().flying = true;
        actor.onUpdateAbilities();
        return List.of(source.getId(), destination.getId());
    }

    private static void view(SeamlessClient client) {
        client.waitFor(minecraft -> minecraft.player.position().distanceTo(VIEW_POSITION) < 0.05D && minecraft.player.getAbilities().flying,
            TIMEOUT_TICKS);
        client.lookAt(180.0F, 0.0F);
        client.waitFor(minecraft -> Math.abs(Math.IEEEremainder(minecraft.player.getYRot() - 180.0D, 360.0D)) < 0.1D
            && Math.abs(minecraft.player.getXRot()) < 0.1D, TIMEOUT_TICKS);
        client.waitForChunksRender();
        BlockPos wall = new BlockPos(DESTINATION_MIN.getX() + EDGE / 2, DESTINATION_MIN.getY() + EDGE / 2, DESTINATION_MIN.getZ() - WALL_OFFSET);
        BlockPos glass = new BlockPos(DESTINATION_GLASS_X, DESTINATION_MIN.getY() + EDGE / 2, DESTINATION_GLASS_Z);
        client.waitFor(minecraft -> {
            PortalView view = sourceView();
            return view != null && LIME.equals(view.destination().getBlockState(wall))
                && view.destination().getBlockState(glass).equals(RED_GLASS);
        }, TIMEOUT_TICKS);
        client.waitFor(minecraft -> {
            PortalView view = sourceView();
            return view != null && litWall(minecraft.level, SOURCE_MIN.getZ() - WALL_OFFSET + 1)
                && litWall(view.destination(), DESTINATION_MIN.getZ() - WALL_OFFSET + 1);
        }, TIMEOUT_TICKS);
        client.waitFor(minecraft -> drawnViews() > 0, TIMEOUT_TICKS);
        client.waitTicks(SETTLE_TICKS);
    }

    private static void verify(SeamlessClient client) {
        Path output = client.computeOnClient(minecraft -> minecraft.gameDirectory.toPath().resolve("screenshots/portal-layer-order.png"));
        String path = client.computeOnClient(minecraft -> PortalBackends.decision().describe() + " stencil "
            + PortalStencilRenderer.instance().drawnViews() + " streamed " + ClientPortalRenderer.instance().drawnViews());
        String failure = null;
        for (int attempt = 0; attempt < PROBE_ATTEMPTS; attempt++) {
            FramebufferProbe probe = capture(client, output);
            int[] colors = client.computeOnClient(minecraft -> samples(minecraft, probe));
            if (colors == null) {
                failure = "a sample point is off screen";
                break;
            }
            String reading = "aperture under source glass #" + hex(colors[0]) + ", aperture clear #" + hex(colors[1])
                + ", aperture under destination glass #" + hex(colors[2]) + ", wall under source glass #" + hex(colors[3])
                + ", wall clear #" + hex(colors[4]);
            LOGGER.info("[portal-layer-order] attempt {} path {}: {}", attempt, path, reading);
            failure = judge(colors, reading);
            if (failure == null) {
                break;
            }
            client.waitTicks(PROBE_INTERVAL_TICKS);
        }
        assertTrue(failure == null, "portal layer order: " + failure + " on " + path + " (capture " + output + ")");
        LOGGER.info("WORMHOLES_PORTAL_LAYER_ORDER_PASS path {} capture {}", path, output);
    }

    private static String judge(int[] colors, String reading) {
        int underSource = colors[0];
        int clear = colors[1];
        int underDestination = colors[2];
        int wallUnderGlass = colors[3];
        int wall = colors[4];
        if (!magenta(wall)) {
            return "the source wall beside the aperture is not magenta: " + reading;
        }
        if (distance(wallUnderGlass, wall) < TINT) {
            return "the source glass does not tint the source wall: " + reading;
        }
        if (!lime(clear)) {
            return "the destination does not replace the source wall through the aperture: " + reading;
        }
        if (blue(underSource) < blue(clear) + TINT || green(underSource) <= red(underSource)) {
            return "the source glass in front of the aperture does not tint the destination: " + reading;
        }
        if (red(underDestination) < red(clear) + TINT || green(underDestination) > green(clear) - TINT) {
            return "the destination glass does not tint the destination wall behind it: " + reading;
        }
        return null;
    }

    private static int[] samples(Minecraft minecraft, FramebufferProbe probe) {
        List<Vec3> points = List.of(APERTURE_UNDER_SOURCE_GLASS, APERTURE_CLEAR, APERTURE_UNDER_DESTINATION_GLASS, WALL_UNDER_SOURCE_GLASS, WALL_CLEAR);
        int[] colors = new int[points.size()];
        for (int index = 0; index < colors.length; index++) {
            int[] pixel = FramebufferProbe.screen(minecraft, points.get(index));
            if (pixel == null) {
                return null;
            }
            colors[index] = probe.average(pixel[0], pixel[1], SAMPLE_RADIUS);
        }
        return colors;
    }

    private static int drawnViews() {
        return PortalStencilRenderer.instance().drawnViews() + ClientPortalRenderer.instance().drawnViews();
    }

    private static PortalView sourceView() {
        for (PortalView view : WormholesClient.instance().portalViews().current()) {
            ApertureDescriptor geometry = view.surface().geometry();
            if (view.kind() == PortalView.Kind.ARM && geometry.originX() == SOURCE_MIN.getX()
                && geometry.originY() == SOURCE_MIN.getY() && geometry.originZ() == SOURCE_MIN.getZ()) {
                return view;
            }
        }
        return null;
    }

    private static boolean litWall(Level level, int z) {
        BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        for (int x = WALL_X; x < WALL_X + WALL_WIDTH; x++) {
            for (int y = FLOOR_Y + 1; y < FLOOR_Y + 1 + WALL_HEIGHT; y++) {
                if (level.getBrightness(LightLayer.SKY, position.set(x, y, z)) < FULL_SKY_LIGHT) {
                    return false;
                }
            }
        }
        return true;
    }

    private static FramebufferProbe capture(SeamlessClient client, Path output) {
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        client.runOnClient(minecraft -> FramebufferProbe.capture(minecraft, output, captured::set));
        client.waitFor(minecraft -> captured.get() != null, CAPTURE_TIMEOUT_TICKS);
        return captured.get();
    }

    private static void hud(Minecraft minecraft, boolean hidden) {
        if (ClientGui.hudHidden(minecraft) != hidden) {
            ClientGui.toggleHud(minecraft);
        }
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

    private static void fill(ServerLevel level, BlockPos min, int sizeX, int sizeY, int sizeZ, BlockState state) {
        for (int x = 0; x < sizeX; x++) {
            for (int y = 0; y < sizeY; y++) {
                for (int z = 0; z < sizeZ; z++) {
                    level.setBlockAndUpdate(min.offset(x, y, z), state);
                }
            }
        }
    }

    private static boolean lime(int color) {
        return green(color) > red(color) * DOMINANCE && green(color) > blue(color) * DOMINANCE;
    }

    private static boolean magenta(int color) {
        return red(color) > green(color) * DOMINANCE && blue(color) > green(color) * DOMINANCE;
    }

    private static int distance(int first, int second) {
        return Math.abs(red(first) - red(second)) + Math.abs(green(first) - green(second)) + Math.abs(blue(first) - blue(second));
    }

    private static String hex(int color) {
        return Integer.toHexString(color & 0xFFFFFF);
    }

    private static int red(int color) {
        return (color >> 16) & 0xFF;
    }

    private static int green(int color) {
        return (color >> 8) & 0xFF;
    }

    private static int blue(int color) {
        return color & 0xFF;
    }
}
