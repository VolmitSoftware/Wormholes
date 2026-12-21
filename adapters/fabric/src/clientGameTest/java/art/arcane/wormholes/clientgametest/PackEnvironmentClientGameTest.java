package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.transit.OrientationPolicy;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.EYE_HEIGHT;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.NETHER;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.OVERWORLD;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.SETTLE_TICKS;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.TIMEOUT_TICKS;

/**
 * Pack-shaded views show their destination's world, not the camera's: an Overworld view seen from the Nether and from the
 * End under the Overworld's weather and time of day, and a basalt-delta Nether hall seen from the Overworld with its haze and ash. Each
 * view, read back, must match the destination drawn directly from the mapped camera under the same world state, where the
 * camera's own world has none of it (no weather or day in the Nether and the End). Run by name with a shader pack:
 * gametest.py PackEnvironment.
 */
public final class PackEnvironmentClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "WORMHOLES_PACK_ENVIRONMENT";
    private static final String END = "minecraft:the_end";
    /** Mean per-channel difference the whole aperture may show between the view and the direct render. */
    private static final double MEAN_TOLERANCE = 10.0D;
    /** The same for the aperture's upper third, the sky. */
    private static final double SKY_TOLERANCE = 14.0D;
    /** Ticks for the level's rain and thunder to ramp to a new weather and for the pack's wetness to follow it. */
    private static final int WEATHER_TICKS = 400;
    private static final int TIME_TICKS = 80;
    /** An open Overworld field under the sky; the views leave its exit looking north along it. */
    private static final BlockPos FIELD = new BlockPos(5000, 100, 5000);
    private static final BlockPos NETHER_SOURCE = new BlockPos(600, 90, 600);
    private static final BlockPos END_SOURCE = new BlockPos(500, 90, 500);
    /** An Overworld wall whose view leads into a long Nether hall. */
    private static final BlockPos HALL_SOURCE = new BlockPos(200, 100, 200);
    private static final BlockPos HALL = new BlockPos(900, 90, 900);

    private record Weather(String name, String time, String weather, int settle, boolean fromEnd) {
    }

    /**
     * Every clear sky, from the Nether and from the End, before any rain: a view's pipeline and the camera's own pipeline are
     * created at different moments, and one created in the rain stays wet for a while after the sky clears. Rain and thunder
     * follow.
     */
    private static final List<Weather> CASES = List.of(
        new Weather("noon-clear", "6000", "clear", TIME_TICKS, false),
        new Weather("sunset", "12500", "clear", TIME_TICKS, false),
        new Weather("night", "18000", "clear", TIME_TICKS, false),
        new Weather("sunrise", "23300", "clear", TIME_TICKS, false),
        new Weather("end-noon-clear", "6000", "clear", TIME_TICKS, true),
        new Weather("noon-rain", "6000", "rain", WEATHER_TICKS, false),
        new Weather("noon-thunder", "6000", "thunder", WEATHER_TICKS, false),
        new Weather("end-noon-thunder", "6000", "thunder", TIME_TICKS, true));

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!PackViewTap.supported()) {
            System.out.println("WORMHOLES_PACK_ENVIRONMENT_SKIPPED pack-shaded views exist on Minecraft 26.4.1 only");
            return;
        }
        ClientViewTestConfig.enable();
        context.runOnClient(client -> PackViewTap.enable(true));
        List<String> failures = new ArrayList<>();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            FabricConnection.of(world).waitForChunksDownload();
            context.waitFor(client -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            ViewIntegrityClientGameTest.options(context);
            ServerPlayer player = world.getServer().computeOnServer(server -> FabricConnection.of(world).getServerPlayer());
            world.getServer().runOnServer(server -> {
                ViewIntegrityClientGameTest.build(server, player);
                build(server);
                pairs(server, player);
            });
            Path output = context.computeOnClient(client -> client.gameDirectory.toPath().resolve("screenshots").resolve("pack-environment"));
            ViewIntegrityClientGameTest.Pose netherPose = facing(NETHER_SOURCE);
            ViewIntegrityClientGameTest.Pose endPose = facing(END_SOURCE);
            ViewIntegrityClientGameTest.Pose hallPose = facing(HALL_SOURCE);

            weather(context, world, CASES.getFirst());
            placeIn(context, world, Level.NETHER, netherPose);
            context.waitFor(client -> ViewIntegrityClientGameTest.drawn(client, OVERWORLD, NETHER_SOURCE), TIMEOUT_TICKS);
            ViewGeometry.Mapping fieldMapping = context.computeOnClient(client -> ViewGeometry.Mapping.of(
                ViewGeometry.view(client, OVERWORLD, ViewIntegrityClientGameTest.center(NETHER_SOURCE))));
            int[][] netherAperture = context.computeOnClient(client -> ViewIntegrityClientGameTest.outline(client, NETHER_SOURCE));
            ViewIntegrityClientGameTest.Pose fieldDirect = ViewIntegrityClientGameTest.through(fieldMapping, netherPose);
            placeIn(context, world, Level.END, endPose);
            context.waitFor(client -> ViewIntegrityClientGameTest.drawn(client, OVERWORLD, END_SOURCE), TIMEOUT_TICKS);
            ViewGeometry.Mapping endMapping = context.computeOnClient(client -> ViewGeometry.Mapping.of(
                ViewGeometry.view(client, OVERWORLD, ViewIntegrityClientGameTest.center(END_SOURCE))));
            int[][] endAperture = context.computeOnClient(client -> ViewIntegrityClientGameTest.outline(client, END_SOURCE));
            ViewIntegrityClientGameTest.Pose endDirect = ViewIntegrityClientGameTest.through(endMapping, endPose);
            for (Weather state : CASES) {
                failures.addAll(state.fromEnd()
                    ? pair(context, world, state, Level.END, endPose, END_SOURCE, endDirect, endAperture, output)
                    : pair(context, world, state, Level.NETHER, netherPose, NETHER_SOURCE, fieldDirect, netherAperture, output));
            }

            placeIn(context, world, Level.OVERWORLD, hallPose);
            context.waitFor(client -> ViewIntegrityClientGameTest.drawn(client, NETHER, HALL_SOURCE), TIMEOUT_TICKS);
            context.waitTicks(SETTLE_TICKS);
            ViewGeometry.Mapping hallMapping = context.computeOnClient(client -> ViewGeometry.Mapping.of(
                ViewGeometry.view(client, NETHER, ViewIntegrityClientGameTest.center(HALL_SOURCE))));
            int[][] hallAperture = context.computeOnClient(client -> ViewIntegrityClientGameTest.outline(client, HALL_SOURCE));
            FramebufferProbe hallView = ViewIntegrityClientGameTest.capture(context, hallPose, output.resolve("hall-view.png"));
            LOGGER.info("{} pipelines {}", LINE, context.computeOnClient(client -> PackViewTap.diagnostics()));

            ViewIntegrityClientGameTest.Pose hallDirect = ViewIntegrityClientGameTest.through(hallMapping, hallPose);
            placeIn(context, world, Level.NETHER, hallDirect);
            FabricConnection.of(world).waitForChunksRender();
            context.waitTicks(SETTLE_TICKS * 2);
            FramebufferProbe hallFrame = ViewIntegrityClientGameTest.capture(context, hallDirect, output.resolve("hall-direct.png"));
            failures.addAll(compare("hall", hallView, hallFrame, hallAperture));
        } finally {
            context.runOnClient(client -> PackViewTap.enable(false));
        }
        if (!failures.isEmpty()) {
            throw new AssertionError("pack-shaded views do not show their destination's world: " + String.join("; ", failures));
        }
        System.out.println("WORMHOLES_PACK_ENVIRONMENT_PASS");
    }

    /** The eye seven blocks in front of a source wall, looking through its aperture and a little up, so the sky fills its top. */
    static ViewIntegrityClientGameTest.Pose facing(BlockPos source) {
        return new ViewIntegrityClientGameTest.Pose(new Vec3(source.getX() + 1.5D, source.getY() + EYE_HEIGHT, source.getZ() + 7.0D), 180.0F, -8.0F);
    }

    /**
     * One world state seen both ways with the same history: the view from {@code viewPose} after the state settles, then direct
     * sight from {@code direct} after the same settle, so the view's pipeline and the camera's own pipeline each render the
     * new state for as long before their capture.
     */
    private static List<String> pair(ClientGameTestContext context, TestSingleplayerContext world, Weather state, ResourceKey<Level> viewLevel,
                                     ViewIntegrityClientGameTest.Pose viewPose, BlockPos source, ViewIntegrityClientGameTest.Pose direct,
                                     int[][] aperture, Path output) {
        placeIn(context, world, viewLevel, viewPose);
        context.waitFor(client -> ViewIntegrityClientGameTest.drawn(client, OVERWORLD, source), TIMEOUT_TICKS);
        weather(context, world, state);
        FramebufferProbe view = ViewIntegrityClientGameTest.capture(context, viewPose, output.resolve(state.name() + "-view.png"));
        placeIn(context, world, Level.OVERWORLD, direct);
        FabricConnection.of(world).waitForChunksRender();
        context.waitTicks(state.settle());
        FramebufferProbe seen = ViewIntegrityClientGameTest.capture(context, direct, output.resolve(state.name() + "-direct.png"));
        return compare(state.name(), view, seen, aperture);
    }

    private static void weather(ClientGameTestContext context, TestSingleplayerContext world, Weather state) {
        world.getServer().runOnServer(server -> {
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set " + state.time());
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather " + state.weather());
        });
        context.waitTicks(state.settle());
    }

    private static void build(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        ServerLevel nether = server.getLevel(Level.NETHER);
        ServerLevel end = server.getLevel(Level.END);
        ViewIntegrityClientGameTest.forceload(server, OVERWORLD, FIELD.offset(-32, 0, -72), FIELD.offset(32, 0, 10));
        ViewIntegrityClientGameTest.fill(overworld, FIELD.offset(-30, 0, -70), FIELD.offset(30, 40, 8), Blocks.AIR.defaultBlockState());
        ViewIntegrityClientGameTest.fill(overworld, FIELD.offset(-30, -1, -70), FIELD.offset(30, -1, 8), Blocks.GRASS_BLOCK.defaultBlockState());
        for (int z = -60; z <= -10; z += 10) {
            ViewIntegrityClientGameTest.fill(overworld, FIELD.offset(-6, 0, z), FIELD.offset(-6, 3 + z / -10, z), MinecraftDyedItems.concreteBlock(DyeColor.WHITE).defaultBlockState());
            ViewIntegrityClientGameTest.fill(overworld, FIELD.offset(8, 0, z), FIELD.offset(8, 3 + z / -10, z), Blocks.STONE_BRICKS.defaultBlockState());
        }

        ViewIntegrityClientGameTest.forceload(server, NETHER, NETHER_SOURCE.offset(-8, 0, -4), NETHER_SOURCE.offset(10, 0, 12));
        ViewIntegrityClientGameTest.fill(nether, NETHER_SOURCE.offset(-6, 0, -1), NETHER_SOURCE.offset(8, 6, 10), Blocks.AIR.defaultBlockState());
        ViewIntegrityClientGameTest.fill(nether, NETHER_SOURCE.offset(-6, -1, -1), NETHER_SOURCE.offset(8, -1, 10), Blocks.NETHERRACK.defaultBlockState());
        wall(nether, NETHER_SOURCE);

        ViewIntegrityClientGameTest.forceload(server, END, END_SOURCE.offset(-8, 0, -4), END_SOURCE.offset(10, 0, 12));
        ViewIntegrityClientGameTest.fill(end, END_SOURCE.offset(-6, -1, -1), END_SOURCE.offset(8, -1, 10), Blocks.END_STONE.defaultBlockState());
        wall(end, END_SOURCE);

        ViewIntegrityClientGameTest.fill(overworld, HALL_SOURCE.offset(-6, -1, -1), HALL_SOURCE.offset(8, -1, 10), Blocks.STONE.defaultBlockState());
        wall(overworld, HALL_SOURCE);
        ViewIntegrityClientGameTest.forceload(server, NETHER, HALL.offset(-14, 0, -84), HALL.offset(16, 0, 6));
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "execute in " + NETHER + " run fillbiome "
            + (HALL.getX() - 12) + " " + (HALL.getY() - 1) + " " + (HALL.getZ() - 80) + " " + (HALL.getX() + 14) + " " + (HALL.getY() + 10) + " "
            + (HALL.getZ() + 10) + " minecraft:basalt_deltas");
        if (!nether.getBiome(HALL).is(Biomes.BASALT_DELTAS)) {
            throw new AssertionError("the Nether hall is not a basalt delta");
        }
        ViewIntegrityClientGameTest.fill(nether, HALL.offset(-12, 0, -80), HALL.offset(14, 14, 10), Blocks.AIR.defaultBlockState());
        ViewIntegrityClientGameTest.fill(nether, HALL.offset(-12, -1, -80), HALL.offset(14, -1, 10), Blocks.NETHERRACK.defaultBlockState());
        for (int z = -70; z <= -10; z += 12) {
            ViewIntegrityClientGameTest.fill(nether, HALL.offset(-4, 0, z), HALL.offset(-4, 10, z), Blocks.BASALT.defaultBlockState());
            ViewIntegrityClientGameTest.fill(nether, HALL.offset(6, 0, z), HALL.offset(6, 10, z), Blocks.GLOWSTONE.defaultBlockState());
        }
    }

    /** An obsidian wall around a three-by-three aperture at {@code min}. */
    static void wall(ServerLevel level, BlockPos min) {
        ViewIntegrityClientGameTest.fill(level, min.offset(-1, -1, 0), min.offset(3, 3, 0), Blocks.OBSIDIAN.defaultBlockState());
        ViewIntegrityClientGameTest.fill(level, min, min.offset(2, 2, 0), Blocks.AIR.defaultBlockState());
    }

    private static void pairs(MinecraftServer server, ServerPlayer player) {
        WormholesModRuntime runtime = runtime(server);
        link(runtime, player, portal(runtime, player, server.getLevel(Level.NETHER), NETHER_SOURCE),
            portal(runtime, player, server.overworld(), FIELD));
        link(runtime, player, portal(runtime, player, server.getLevel(Level.END), END_SOURCE),
            portal(runtime, player, server.overworld(), FIELD.offset(4, 0, 0)));
        link(runtime, player, portal(runtime, player, server.overworld(), HALL_SOURCE), portal(runtime, player, server.getLevel(Level.NETHER), HALL));
    }

    static void link(WormholesModRuntime runtime, ServerPlayer player, MinecraftPortal source, MinecraftPortal exit) {
        if (!runtime.portals().link(player, source.getId(), exit.getId())) {
            throw new AssertionError("portal link rejected");
        }
    }

    static MinecraftPortal portal(WormholesModRuntime runtime, ServerPlayer player, ServerLevel level, BlockPos min) {
        MinecraftPortal portal = runtime.portals().create(player.getUUID(), level, NativeClientViewAssertions.cells(min), PortalType.PORTAL,
            new Vec3(0.0D, 0.0D, -1.0D));
        if (portal == null) {
            throw new AssertionError("portal creation rejected at " + min);
        }
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        portal.setOrientation(OrientationPolicy.FRAME);
        runtime.portals().save(portal);
        return portal;
    }

    static void placeIn(ClientGameTestContext context, TestSingleplayerContext world, ResourceKey<Level> dimension,
                                ViewIntegrityClientGameTest.Pose pose) {
        world.getServer().runOnServer(server -> FabricConnection.of(world).getServerPlayer().teleportTo(server.getLevel(dimension), pose.eye().x,
            pose.eye().y - EYE_HEIGHT, pose.eye().z, Set.of(), pose.yaw(), pose.pitch(), false));
        context.waitFor(client -> client.level != null && client.level.dimension() == dimension && client.player != null
            && client.player.position().distanceTo(pose.eye().subtract(0.0D, EYE_HEIGHT, 0.0D)) < 0.05D, TIMEOUT_TICKS);
        context.runOnClient(client -> ViewIntegrityClientGameTest.apply(client, pose));
        context.getInput().lookAt(pose.yaw(), pose.pitch());
        context.waitTicks(SETTLE_TICKS);
    }

    /** Mean colour of the whole aperture and of its upper third, view against direct render, with no tone correction. */
    static List<String> compare(String name, FramebufferProbe view, FramebufferProbe direct, int[][] aperture) {
        int top = Integer.MAX_VALUE;
        int bottom = Integer.MIN_VALUE;
        for (int[] corner : aperture) {
            top = Math.min(top, corner[1]);
            bottom = Math.max(bottom, corner[1]);
        }
        int skyLimit = top + (bottom - top) / 3;
        double[] viewAll = new double[3];
        double[] directAll = new double[3];
        double[] viewSky = new double[3];
        double[] directSky = new double[3];
        long all = 0L;
        long sky = 0L;
        for (int y = 0; y < view.height(); y += 2) {
            for (int x = 0; x < view.width(); x += 2) {
                if (!ViewIntegrityClientGameTest.compared(aperture, null, x, y)) {
                    continue;
                }
                int seen = view.read(x, y);
                int expected = direct.read(x, y);
                for (int channel = 0; channel < 3; channel++) {
                    viewAll[channel] += ViewIntegrityClientGameTest.channel(seen, channel);
                    directAll[channel] += ViewIntegrityClientGameTest.channel(expected, channel);
                    if (y < skyLimit) {
                        viewSky[channel] += ViewIntegrityClientGameTest.channel(seen, channel);
                        directSky[channel] += ViewIntegrityClientGameTest.channel(expected, channel);
                    }
                }
                all++;
                if (y < skyLimit) {
                    sky++;
                }
            }
        }
        List<String> failures = new ArrayList<>();
        if (all == 0L || sky == 0L) {
            failures.add("the " + name + " aperture covers nothing on screen");
            return failures;
        }
        double meanDifference = 0.0D;
        double skyDifference = 0.0D;
        for (int channel = 0; channel < 3; channel++) {
            viewAll[channel] /= all;
            directAll[channel] /= all;
            viewSky[channel] /= sky;
            directSky[channel] /= sky;
            meanDifference = Math.max(meanDifference, Math.abs(viewAll[channel] - directAll[channel]));
            skyDifference = Math.max(skyDifference, Math.abs(viewSky[channel] - directSky[channel]));
        }
        LOGGER.info(String.format(Locale.ROOT, "%s compare %s view=%.1f,%.1f,%.1f direct=%.1f,%.1f,%.1f skyView=%.1f,%.1f,%.1f"
                + " skyDirect=%.1f,%.1f,%.1f worstMean=%.1f worstSky=%.1f", LINE, name, viewAll[0], viewAll[1], viewAll[2],
            directAll[0], directAll[1], directAll[2], viewSky[0], viewSky[1], viewSky[2], directSky[0], directSky[1], directSky[2],
            meanDifference, skyDifference));
        if (meanDifference > MEAN_TOLERANCE) {
            failures.add(String.format(Locale.ROOT, "the %s view's mean colour differs from the destination's by %.1f per channel (tolerance %.1f)",
                name, meanDifference, MEAN_TOLERANCE));
        }
        if (skyDifference > SKY_TOLERANCE) {
            failures.add(String.format(Locale.ROOT, "the %s view's sky differs from the destination's by %.1f per channel (tolerance %.1f)",
                name, skyDifference, SKY_TOLERANCE));
        }
        return failures;
    }
}
