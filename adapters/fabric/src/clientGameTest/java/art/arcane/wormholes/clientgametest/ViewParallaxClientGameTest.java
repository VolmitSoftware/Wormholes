package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.Pose;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.NETHER;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.OTHER;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.OVERWORLD;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.SAME;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.TIMEOUT_TICKS;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.drawn;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.inside;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.place;

/**
 * Walks sideways past the Nether aperture at walking speed, one frame per tick, two and five metres from it, and compares
 * the presented frame at the end of the walk with the frame presented once the camera has held that pose long enough for
 * temporal accumulation to settle. Inside the aperture the difference is what temporal reprojection gets wrong for the
 * view; in a band of the main level around the aperture it is what it gets wrong for the level itself. Measures only.
 * Run by name: gametest.py ViewParallax.
 */
public final class ViewParallaxClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "WORMHOLES_VIEW_PARALLAX";
    /** Walking speed, 4.317 m/s, at 60 frames a second. */
    private static final double STEP = 4.317D / 60.0D;
    private static final int WALK_FRAMES = 28;
    private static final int HOLD_TICKS = 90;
    static final int CHANGED = 24;
    /** Width of the band of main level around the aperture that is measured as the level's own reprojection error. */
    private static final int BAND = 48;
    /** Pixels on both sides of an aperture's projected outline measured as its edge: where a view's edge trails. */
    private static final int EDGE = 12;
    private static final double[] DISTANCES = {2.0D, 5.0D};
    /** The far case puts the destination's checker wall this many blocks behind its exit plane instead of four. */
    private static final int FAR_WALL = 24;

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enable();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            FabricConnection.of(world).waitForChunksDownload();
            context.waitFor(client -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            ViewIntegrityClientGameTest.options(context);
            ServerPlayer player = world.getServer().computeOnServer(server -> FabricConnection.of(world).getServerPlayer());
            world.getServer().runOnServer(server -> {
                ViewIntegrityClientGameTest.build(server, player);
                ViewCutoutClientGameTest.wall(server.overworld());
            });
            world.getServer().computeOnServer(server -> ViewIntegrityClientGameTest.pairs(server, player));
            Path output = context.computeOnClient(client -> client.gameDirectory.toPath().resolve("screenshots").resolve("view-parallax"));
            LOGGER.info("{} environment path={}", LINE, context.computeOnClient(client -> PortalBackends.decision().describe()));
            place(context, world, ViewIntegrityClientGameTest.FRONT);
            FabricConnection.of(world).waitForChunksRender();
            context.waitFor(client -> drawn(client, OVERWORLD, SAME) && drawn(client, NETHER, OTHER), TIMEOUT_TICKS);
            context.waitTicks(ViewIntegrityClientGameTest.SETTLE_TICKS);
            world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "tick freeze"));
            context.waitFor(client -> client.level != null && client.level.tickRateManager().isFrozen(), TIMEOUT_TICKS);
            walks(context, world, output, "near");
            world.getServer().runOnServer(server -> farWall(server.getLevel(Level.NETHER)));
            context.waitTicks(HOLD_TICKS);
            walks(context, world, output, "far");
            world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "tick unfreeze"));
        }
        System.out.println("WORMHOLES_VIEW_PARALLAX_DONE");
    }

    /** Moves the Nether checker wall from four to {@link #FAR_WALL} blocks behind the exit plane. */
    private static void farWall(ServerLevel nether) {
        BlockPos exit = ViewIntegrityClientGameTest.NETHER_DESTINATION;
        ViewIntegrityClientGameTest.fill(nether, exit.offset(-10, -5, -FAR_WALL - 1), exit.offset(16, 9, -1), Blocks.AIR.defaultBlockState());
        DyeColor[] colours = {DyeColor.YELLOW, DyeColor.GREEN, DyeColor.ORANGE, DyeColor.CYAN};
        for (int x = -10; x <= 16; x++) {
            for (int y = -5; y <= 9; y++) {
                nether.setBlock(exit.offset(x, y, -FAR_WALL), MinecraftDyedItems.concreteBlock(colours[Math.floorMod(x + 2 * y, colours.length)])
                    .defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        ViewIntegrityClientGameTest.fill(nether, exit.offset(-10, -5, -FAR_WALL), exit.offset(16, -5, -1), Blocks.STONE.defaultBlockState());
    }

    private static void walks(ClientGameTestContext context, TestSingleplayerContext world, Path output, String wall) {
        double centre = OTHER.getX() + 1.5D;
        double plane = OTHER.getZ() + 0.5D;
        for (double distance : DISTANCES) {
            Pose end = new Pose(new Vec3(centre, 101.62D, plane + distance), 180.0F, 0.0F);
            Pose start = new Pose(new Vec3(centre - STEP * WALK_FRAMES, end.eye().y, end.eye().z), 180.0F, 0.0F);
            place(context, world, start);
            context.waitTicks(HOLD_TICKS);
            for (int frame = 1; frame <= WALK_FRAMES; frame++) {
                Pose pose = new Pose(new Vec3(start.eye().x + STEP * frame, end.eye().y, end.eye().z), 180.0F, 0.0F);
                context.runOnClient(client -> ViewIntegrityClientGameTest.apply(client, pose));
                context.waitTick();
            }
            String label = String.format(Locale.ROOT, "%s-%.0fm", wall, distance);
            FramebufferProbe moving = grab(context, output.resolve(label + "-moving.png"));
            context.runOnClient(client -> ViewIntegrityClientGameTest.apply(client, end));
            context.waitTicks(HOLD_TICKS);
            FramebufferProbe still = grab(context, output.resolve(label + "-still.png"));
            int[][] aperture = context.computeOnClient(client -> outline(client, OTHER));
            measure(label, moving, still, aperture, output.resolve(label + "-difference.png"));
        }
    }

    static FramebufferProbe grab(ClientGameTestContext context, Path file) {
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        context.runOnClient(client -> FramebufferProbe.capture(client, file, captured::set));
        context.waitFor(client -> captured.get() != null, TIMEOUT_TICKS);
        return captured.get();
    }

    static void measure(String label, FramebufferProbe moving, FramebufferProbe still, int[][] aperture, Path differenceFile) {
        long[] insideStats = new long[3];
        long[] edgeStats = new long[3];
        long[] bandStats = new long[3];
        BufferedImage difference = new BufferedImage(moving.width(), moving.height(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < moving.height(); y++) {
            for (int x = 0; x < moving.width(); x++) {
                int a = moving.read(x, y);
                int b = still.read(x, y);
                int worst = 0;
                long sum = 0L;
                for (int shift = 0; shift <= 16; shift += 8) {
                    int delta = Math.abs((a >> shift & 255) - (b >> shift & 255));
                    worst = Math.max(worst, delta);
                    sum += delta;
                }
                int shown = Math.min(255, worst * 4);
                difference.setRGB(x, y, shown << 16 | shown << 8 | shown);
                long[] stats = inside(aperture, x, y, -EDGE) ? insideStats
                    : inside(aperture, x, y, EDGE) ? edgeStats
                    : inside(aperture, x, y, EDGE + BAND) ? bandStats : null;
                if (stats == null) {
                    continue;
                }
                stats[0]++;
                stats[1] += sum;
                stats[2] += worst > CHANGED ? 1 : 0;
            }
        }
        try {
            Files.createDirectories(differenceFile.getParent());
            ImageIO.write(difference, "png", differenceFile.toFile());
        } catch (IOException failure) {
            throw new UncheckedIOException("could not write " + differenceFile, failure);
        }
        LOGGER.info(String.format(Locale.ROOT, "%s case=%s view pixels=%d meanAbs=%.2f changed=%d (%.3f) edge pixels=%d meanAbs=%.2f changed=%d (%.3f) level pixels=%d meanAbs=%.2f changed=%d (%.3f)",
            LINE, label, insideStats[0], mean(insideStats), insideStats[2], share(insideStats), edgeStats[0], mean(edgeStats), edgeStats[2], share(edgeStats),
            bandStats[0], mean(bandStats), bandStats[2], share(bandStats)));
    }

    private static double mean(long[] stats) {
        return stats[0] == 0L ? 0.0D : stats[1] / (3.0D * stats[0]);
    }

    private static double share(long[] stats) {
        return stats[0] == 0L ? 0.0D : (double) stats[2] / stats[0];
    }

    /** The projected corners of a 3x3 aperture. */
    static int[][] outline(Minecraft client, BlockPos min) {
        double z = min.getZ() + 0.5D;
        Vec3[] corners = {new Vec3(min.getX(), min.getY(), z), new Vec3(min.getX() + 3.0D, min.getY(), z),
            new Vec3(min.getX() + 3.0D, min.getY() + 3.0D, z), new Vec3(min.getX(), min.getY() + 3.0D, z)};
        Camera camera = ClientRenderAccess.mainCamera(client);
        Vec3 eye = camera.position();
        Matrix4f viewProjection = camera.getViewRotationProjectionMatrix(new Matrix4f());
        RenderTarget target = ClientRenderAccess.mainTarget(client);
        int[][] outline = new int[corners.length][];
        for (int index = 0; index < corners.length; index++) {
            Vector4f clip = viewProjection.transform(new Vector4f((float) (corners[index].x - eye.x), (float) (corners[index].y - eye.y),
                (float) (corners[index].z - eye.z), 1.0F));
            outline[index] = new int[] {(int) Math.floor((clip.x / clip.w + 1.0F) * 0.5F * target.width),
                (int) Math.floor((1.0F - clip.y / clip.w) * 0.5F * target.height)};
        }
        return outline;
    }
}
