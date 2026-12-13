package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.Pose;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.transit.OrientationPolicy;
import art.arcane.wormholes.portal.PortalType;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.EYE_HEIGHT;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.OVERWORLD;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.TIMEOUT_TICKS;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.drawn;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.fill;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.place;

/**
 * The parallax measurement of {@link ViewParallaxClientGameTest} with generated terrain behind the exit instead of a wall:
 * the exit floats twelve blocks over a generated landscape, so the view holds ground from a few blocks to hundreds of
 * blocks deep. Walks sideways past the aperture and turns in place, two and five metres from it, sprints past it as close
 * as its rims stay on screen, and compares the frame presented at the end of each motion with the frame presented once
 * that pose has held still. A cube of real leaves in the camera's world, to the right of the aperture about as far away
 * as the view's nearest trees, is measured the same way, so the view's foliage can be held against foliage the shader
 * pack draws itself. Fails only on a seam: a column inside the view whose motion error stands out from its neighbours
 * more than the picture's own edges there explain.
 * Run by name: gametest.py ViewParallaxTerrain.
 */
public final class ViewParallaxTerrainClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String SEED = "-8937524544511030531";
    /** Walking speed, 4.317 m/s, at 60 frames a second. */
    private static final double STEP = 4.317D / 60.0D;
    /** Sprinting speed, 5.612 m/s, at 60 frames a second: past the aperture at {@link #CLOSE}, the widest reveal the test makes. */
    private static final double SPRINT = 5.612D / 60.0D;
    /** The nearest distance, in metres, at which both side rims of the 3x3 aperture stay on screen at the test's field of view. */
    private static final double CLOSE = 1.5D;
    /** Turning at 90 degrees a second, at 60 frames a second. */
    private static final float TURN = 1.5F;
    private static final int MOTION_FRAMES = 28;
    private static final int HOLD_TICKS = 90;
    private static final int SETTLE_TICKS = 200;
    private static final int LIFT = 12;
    private static final double[] DISTANCES = {2.0D, 5.0D};
    /** The leaf cube's lowest corner from the source aperture's, and its edge in blocks. */
    private static final BlockPos LEAVES = new BlockPos(10, 0, -10);
    private static final int LEAF_SIZE = 3;
    /** Pixels left out along the leaf cube's outline, so only its inside, not the sky beside it, is measured. */
    private static final int LEAF_INSET = 6;
    /** Columns on each side of a column whose median motion error it is held against. */
    private static final int SEAM_NEIGHBOURS = 8;
    /**
     * Largest seam score, a column's motion error above its neighbours' median over the still frame's horizontal contrast in
     * that column. Under Photon a 1 px seam where the view's revealed texels met true depth scored 0.72 and 0.91 in walk 2 m,
     * while tree silhouettes against the sky scored up to 0.55 in views without one.
     */
    private static final double SEAM = 0.65D;
    private static final int RIM = 12;

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enable();
        try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false)
            .adjustSettings(settings -> settings.setSeed(SEED)).create()) {
            FabricConnection.of(world).waitForChunksDownload();
            context.waitFor(client -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            ViewIntegrityClientGameTest.options(context);
            ServerPlayer player = world.getServer().computeOnServer(server -> FabricConnection.of(world).getServerPlayer());
            BlockPos source = world.getServer().computeOnServer(server -> build(server, player));
            Path output = context.computeOnClient(client -> client.gameDirectory.toPath().resolve("screenshots").resolve("view-parallax-terrain"));
            LOGGER.info("WORMHOLES_VIEW_PARALLAX environment path={} source={}", context.computeOnClient(client -> PortalBackends.decision().describe()), source);
            double centre = source.getX() + 1.5D;
            double plane = source.getZ() + 0.5D;
            double eyeY = source.getY() + EYE_HEIGHT;
            place(context, world, new Pose(new Vec3(centre, eyeY, plane + 3.0D), 180.0F, 0.0F));
            FabricConnection.of(world).waitForChunksRender();
            context.waitFor(client -> drawn(client, OVERWORLD, source), TIMEOUT_TICKS);
            context.waitTicks(SETTLE_TICKS);
            world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "tick freeze"));
            context.waitFor(client -> client.level != null && client.level.tickRateManager().isFrozen(), TIMEOUT_TICKS);
            List<String> seams = new ArrayList<>();
            List<String> scores = new ArrayList<>();
            for (double distance : DISTANCES) {
                Pose end = new Pose(new Vec3(centre, eyeY, plane + distance), 180.0F, 0.0F);
                motion(context, world, output, source, String.format(Locale.ROOT, "terrain-walk-%.0fm", distance), end,
                    frame -> new Pose(new Vec3(centre - STEP * (MOTION_FRAMES - frame), eyeY, plane + distance), 180.0F, 0.0F), seams, scores);
                motion(context, world, output, source, String.format(Locale.ROOT, "terrain-turn-%.0fm", distance), end,
                    frame -> new Pose(end.eye(), 180.0F - TURN * (MOTION_FRAMES - frame), 0.0F), seams, scores);
            }
            Pose close = new Pose(new Vec3(centre, eyeY, plane + CLOSE), 180.0F, 0.0F);
            motion(context, world, output, source, String.format(Locale.ROOT, "terrain-sprint-%.1fm", CLOSE), close,
                frame -> new Pose(new Vec3(centre - SPRINT * (MOTION_FRAMES - frame), eyeY, plane + CLOSE), 180.0F, 0.0F), seams, scores);
            world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "tick unfreeze"));
            System.out.println("WORMHOLES_VIEW_PARALLAX_SEAMS " + String.join(" ", scores));
            if (!seams.isEmpty()) {
                throw new AssertionError("a column inside the view stands out in motion: " + String.join("; ", seams));
            }
        }
        System.out.println("WORMHOLES_VIEW_PARALLAX_TERRAIN_DONE");
    }

    private interface Motion {
        Pose at(int frame);
    }

    /** Holds the pose of frame 0, moves one frame per tick to {@code end}, and measures the presented frame against it held still. */
    private static void motion(ClientGameTestContext context, TestSingleplayerContext world, Path output, BlockPos source, String label, Pose end,
                               Motion motion, List<String> seams, List<String> scores) {
        place(context, world, motion.at(0));
        context.waitTicks(HOLD_TICKS);
        for (int frame = 1; frame <= MOTION_FRAMES; frame++) {
            Pose pose = motion.at(frame);
            context.runOnClient(client -> ViewIntegrityClientGameTest.apply(client, pose));
            context.waitTick();
        }
        FramebufferProbe moving = ViewParallaxClientGameTest.grab(context, output.resolve(label + "-moving.png"));
        context.runOnClient(client -> ViewIntegrityClientGameTest.apply(client, end));
        context.waitTicks(HOLD_TICKS);
        FramebufferProbe still = ViewParallaxClientGameTest.grab(context, output.resolve(label + "-still.png"));
        int[][] aperture = context.computeOnClient(client -> ViewParallaxClientGameTest.outline(client, source));
        ViewParallaxClientGameTest.measure(label, moving, still, aperture, output.resolve(label + "-difference.png"));
        scores.add(String.format(Locale.ROOT, "%s=%.2f", label, seam(label, moving, still, aperture, seams)));
        BlockPos leaves = source.offset(LEAVES);
        int[][] cube = context.computeOnClient(client -> PresentedAperture.outline(client,
            PresentedAperture.corners(leaves.getX(), leaves.getY(), leaves.getZ() + LEAF_SIZE, LEAF_SIZE, LEAF_SIZE)));
        leaves(label, moving, still, cube);
    }

    /** Logs the column inside the view that stands out most in motion and its score, recorded when it passes {@link #SEAM}. */
    private static double seam(String label, FramebufferProbe moving, FramebufferProbe still, int[][] aperture, List<String> seams) {
        int width = moving.width();
        double[] error = new double[width];
        double[] contrast = new double[width];
        int[] rows = new int[width];
        for (int y = 0; y < moving.height(); y++) {
            for (int x = 1; x < width - 1; x++) {
                if (!ViewIntegrityClientGameTest.inside(aperture, x, y, -RIM)) {
                    continue;
                }
                int a = moving.read(x, y);
                int b = still.read(x, y);
                int left = still.read(x - 1, y);
                int right = still.read(x + 1, y);
                for (int shift = 0; shift <= 16; shift += 8) {
                    int channel = b >> shift & 255;
                    error[x] += Math.abs((a >> shift & 255) - channel);
                    contrast[x] += Math.max(Math.abs(channel - (left >> shift & 255)), Math.abs(channel - (right >> shift & 255)));
                }
                rows[x]++;
            }
        }
        double best = 0.0D;
        int column = -1;
        double[] neighbours = new double[2 * SEAM_NEIGHBOURS];
        for (int x = SEAM_NEIGHBOURS; x < width - SEAM_NEIGHBOURS; x++) {
            if (rows[x] == 0) {
                continue;
            }
            int count = 0;
            for (int offset = -SEAM_NEIGHBOURS; offset <= SEAM_NEIGHBOURS; offset++) {
                if (offset != 0 && rows[x + offset] > 0) {
                    neighbours[count++] = error[x + offset] / (3.0D * rows[x + offset]);
                }
            }
            if (count < neighbours.length) {
                continue;
            }
            Arrays.sort(neighbours);
            double median = (neighbours[SEAM_NEIGHBOURS - 1] + neighbours[SEAM_NEIGHBOURS]) / 2.0D;
            double score = (error[x] / (3.0D * rows[x]) - median) / Math.max(contrast[x] / (3.0D * rows[x]), 1.0D);
            if (score > best) {
                best = score;
                column = x;
            }
        }
        LOGGER.info(String.format(Locale.ROOT, "WORMHOLES_VIEW_PARALLAX case=%s seam column=%d score=%.2f", label, column, best));
        if (best > SEAM) {
            seams.add(String.format(Locale.ROOT, "%s column %d score %.2f", label, column, best));
        }
        return best;
    }

    /** The same difference statistics as the aperture's, over the inside of the real leaf cube's face. */
    private static void leaves(String label, FramebufferProbe moving, FramebufferProbe still, int[][] cube) {
        if (cube == null) {
            LOGGER.info("WORMHOLES_VIEW_PARALLAX case={} leaves offscreen", label);
            return;
        }
        long pixels = 0L;
        long sum = 0L;
        long changed = 0L;
        for (int y = 0; y < moving.height(); y++) {
            for (int x = 0; x < moving.width(); x++) {
                if (!PresentedAperture.inside(cube, x, y, LEAF_INSET)) {
                    continue;
                }
                int a = moving.read(x, y);
                int b = still.read(x, y);
                int worst = 0;
                for (int shift = 0; shift <= 16; shift += 8) {
                    int delta = Math.abs((a >> shift & 255) - (b >> shift & 255));
                    worst = Math.max(worst, delta);
                    sum += delta;
                }
                pixels++;
                changed += worst > ViewParallaxClientGameTest.CHANGED ? 1 : 0;
            }
        }
        LOGGER.info(String.format(Locale.ROOT, "WORMHOLES_VIEW_PARALLAX case=%s leaves pixels=%d meanAbs=%.2f changed=%d (%.3f)", label, pixels,
            pixels == 0L ? 0.0D : sum / (3.0D * pixels), changed, pixels == 0L ? 0.0D : (double) changed / pixels));
    }

    /** A 3x3 aperture on a stone deck at the surface near spawn, linked to an exit floating {@link #LIFT} blocks over dry land to the east. */
    private static BlockPos build(MinecraftServer server, ServerPlayer player) {
        ServerLevel level = server.overworld();
        level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().mayfly = true;
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
        BlockPos source = new BlockPos(0, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 1, 0) + 1, 0);
        fill(level, source.offset(-12, 0, -4), source.offset(14, 8, 12), Blocks.AIR.defaultBlockState());
        fill(level, source.offset(-12, -1, -4), source.offset(14, -1, 12), Blocks.STONE.defaultBlockState());
        fill(level, source.offset(LEAVES), source.offset(LEAVES).offset(LEAF_SIZE - 1, LEAF_SIZE - 1, LEAF_SIZE - 1),
            Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
        BlockPos exit = landing(level);
        ViewIntegrityClientGameTest.forceload(server, "minecraft:overworld", exit.offset(-24, 0, -64), exit.offset(24, 0, 16));
        fill(level, exit.offset(-4, -3, -4), exit.offset(6, 5, 4), Blocks.AIR.defaultBlockState());
        MinecraftPortal entry = portal(server, player, level, source);
        MinecraftPortal destination = portal(server, player, level, exit);
        LOGGER.info("WORMHOLES_VIEW_PARALLAX terrain exit={}", exit);
        if (!runtime(server).portals().link(player, entry.getId(), destination.getId())) {
            throw new AssertionError("terrain portal link rejected");
        }
        return source;
    }

    /**
     * The first exit, scanning east of x 512 in rows 256 blocks apart, that floats {@link #LIFT} blocks over dry land with dry
     * land 16, 64 and 160 blocks ahead of it (north, where the view looks), so the view holds ground at every depth instead of
     * open sea. Dryness is read from the generator's noise heights, which needs no chunk generated.
     */
    private static BlockPos landing(ServerLevel level) {
        for (int z = 0; z <= 4096; z += 256) {
            for (int x = 512; x <= 8192; x += 64) {
                if (dry(level, x + 1, z) && dry(level, x + 1, z - 16) && dry(level, x + 1, z - 64) && dry(level, x + 1, z - 160)) {
                    level.getChunk((x + 1) >> 4, z >> 4);
                    return new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x + 1, z) + LIFT, z);
                }
            }
        }
        throw new AssertionError("no dry land for the terrain exit between x 512..8192, z 0..4096");
    }

    private static boolean dry(ServerLevel level, int x, int z) {
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        RandomState random = level.getChunkSource().randomState();
        int surface = generator.getFirstFreeHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level, random);
        return surface == generator.getFirstFreeHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random) && surface > level.getSeaLevel() + 2;
    }

    private static MinecraftPortal portal(MinecraftServer server, ServerPlayer player, ServerLevel level, BlockPos min) {
        MinecraftPortal portal = runtime(server).portals().create(player.getUUID(), level, NativeClientViewAssertions.cells(min), PortalType.PORTAL,
            new Vec3(0.0D, 0.0D, -1.0D));
        if (portal == null) {
            throw new AssertionError("portal creation rejected at " + min);
        }
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        portal.setOrientation(OrientationPolicy.FRAME);
        runtime(server).portals().save(portal);
        return portal;
    }
}
