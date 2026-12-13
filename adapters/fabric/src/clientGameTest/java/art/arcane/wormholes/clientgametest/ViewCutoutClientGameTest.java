package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.Pose;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Camera;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.EDGE_PIXELS;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.NETHER;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.OTHER;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.OVERWORLD;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.SAME;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.TIMEOUT_TICKS;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.capture;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.drawn;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.inside;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.place;
import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * The ViewIntegrity pair of views with near-side things between the camera and the apertures: campfire smoke, flames, glass
 * panes, glass, stained glass, water, the held item, and rain, with clouds on behind. Ticking is frozen and particles are
 * spawned from a fixed seed, so each thing draws identically with the views on screen and with the portals removed. Each
 * thing is captured four ways: views with and without it, no portals with and without it. Inside an aperture, wherever the
 * thing leaves the no-portal frame unchanged (its transparent texels, the empty part of a particle quad) the view must be
 * there as without the thing; wherever the thing shows, it must also show over the view; and through a translucent thing
 * the view must still show under its tint. First, before ticking is frozen, a live campfire smokes in front of the Nether
 * aperture for hundreds of consecutive frames. Run by name: gametest.py ViewCutout.
 */
public final class ViewCutoutClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "WORMHOLES_VIEW_CUTOUT";
    private static final int SETTLE_TICKS = 30;
    private static final int CHANGED = 24;
    /** Particles two blocks in front of the aperture plane, blocks in the cells just in front of that. */
    private static final double NEAR_Z = 42.5D;
    private static final int NEAR_BLOCK_Z = 42;
    /** Facing the pair from the front, both apertures whole on screen, the Nether view on the right as in the reported frame. */
    private static final Pose FRONT = ViewIntegrityClientGameTest.FRONT;
    /**
     * Close to the Nether aperture, which fills the lower right of the frame where the held item draws. The item is a gold
     * block, bright against the dark frame behind it, so its pixels are told from the no-portal frame everywhere.
     */
    private static final Pose HAND = new Pose(new Vec3(105.2D, 101.62D, 42.0D), 180.0F, 12.0F);
    /** Where a thing shows in the no-portal frame, at least this share of those pixels must also change over the view. */
    private static final double SHOWN_OVER = 0.5D;
    private static final int MIN_THING_PIXELS = 20;
    private static final Map<ParticleOptions, List<Particle>> SPAWNED = new HashMap<>();
    /** Five metres in front of the Nether aperture, square on, as in the playtest. */
    private static final Pose CAMPFIRE_POSE = new Pose(new Vec3(105.5D, 101.62D, 45.5D), 180.0F, 0.0F);
    /** Two metres in front of the camera, on the floor, so its smoke rises across the aperture. */
    private static final BlockPos CAMPFIRE = new BlockPos(105, 100, 43);
    private static final int FLOOR_Y = 99;
    /** A magenta wall and floor in the main level behind both apertures, filling them from every pose here. */
    private static final BlockPos BEHIND_FROM = new BlockPos(96, FLOOR_Y, 37);
    private static final BlockPos BEHIND_TO = new BlockPos(111, 106, 37);
    private static final BlockPos BEHIND_FLOOR_TO = new BlockPos(111, FLOOR_Y, 39);
    /** Rain in front of the Nether view must change at least this share of its pixels. */
    private static final double RAIN_OVER = 0.002D;
    /** Long enough for the smoke column to reach its steady density. */
    private static final int CAMPFIRE_SETTLE_TICKS = 400;
    private static final int CAMPFIRE_FRAMES = 240;
    /** Smoke pixels over the view that count as a puff showing; well above the crosshair's. */
    private static final int PUFF_PIXELS = 400;
    /** Pixels of the wall a frame may show at the aperture's edge. */
    private static final int LOST_ALLOWANCE = 4;
    /** The hotbar's height in GUI pixels, with its margin. */
    private static final int HOTBAR_ROWS = 24;

    /**
     * Each thing with the share of the view's contrast against the no-portal background that must still show through it;
     * zero where it is not judged. A block of water keeps about a tenth of it even with no pack; campfire smoke hides nearly
     * all of it.
     */
    enum Thing {
        RAIN(0.0D),
        SMOKE(0.0D),
        FLAME(0.0D),
        GLASS_PANE(0.0D),
        GLASS(0.0D),
        STAINED_GLASS(0.15D),
        WATER(0.05D),
        HAND(0.0D);

        private final double seenThrough;

        Thing(double seenThrough) {
            this.seenThrough = seenThrough;
        }
    }

    /** Particles, weather and the held item; translucent terrain is ViewCutoutTerrain. */
    static final List<Thing> PARTICLES = List.of(Thing.RAIN, Thing.SMOKE, Thing.FLAME, Thing.HAND);
    static final List<Thing> TERRAIN = List.of(Thing.GLASS_PANE, Thing.GLASS, Thing.STAINED_GLASS, Thing.WATER);

    @Override
    public void runTest(ClientGameTestContext context) {
        run(context, PARTICLES, true, "WORMHOLES_VIEW_CUTOUT_PASS");
    }

    /** The scene, then the live campfire when asked, then {@code things} captured four ways each and judged. */
    static void run(ClientGameTestContext context, List<Thing> things, boolean campfire, String pass) {
        ClientViewTestConfig.enable();
        List<String> failures = new ArrayList<>();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            FabricConnection.of(world).waitForChunksDownload();
            context.waitFor(client -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            ViewIntegrityClientGameTest.options(context);
            context.runOnClient(client -> {
                client.options.particles().set(ParticleStatus.ALL);
                client.options.cloudStatus().set(CloudStatus.FANCY);
            });
            ServerPlayer player = world.getServer().computeOnServer(server -> FabricConnection.of(world).getServerPlayer());
            world.getServer().runOnServer(server -> {
                ViewIntegrityClientGameTest.build(server, player);
                wall(server.overworld());
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GOLD_BLOCK));
            });
            Path output = context.computeOnClient(client -> client.gameDirectory.toPath().resolve("screenshots").resolve("view-cutout"));
            LOGGER.info("{} environment path={}", LINE, context.computeOnClient(client -> PortalBackends.decision().describe()));

            List<UUID> pairs = world.getServer().computeOnServer(server -> ViewIntegrityClientGameTest.pairs(server, player));
            place(context, world, FRONT);
            FabricConnection.of(world).waitForChunksRender();
            context.waitFor(client -> drawn(client, OVERWORLD, SAME) && drawn(client, NETHER, OTHER), TIMEOUT_TICKS);
            context.waitTicks(ViewIntegrityClientGameTest.SETTLE_TICKS);

            List<int[][]> frontApertures = context.computeOnClient(client -> List.of(apertureOutline(client, SAME), apertureOutline(client, OTHER)));
            if (campfire) {
                failures.addAll(campfire(context, world));
            }

            command(world, "tick freeze");
            context.waitFor(client -> client.level != null && client.level.tickRateManager().isFrozen(), TIMEOUT_TICKS);
            context.runOnClient(client -> client.particleEngine.clearParticles());
            context.waitTicks(SETTLE_TICKS);
            List<int[][]> handApertures = new ArrayList<>();
            // The hotbar toggles with the hand; its dark slots match the dark frame below the aperture, so its rows are left out.
            int hotbarTop = context.computeOnClient(client -> client.getWindow().getHeight() - HOTBAR_ROWS * client.getWindow().getGuiScale());

            List<Frames> frames = new ArrayList<>();
            for (Thing thing : things) {
                Pose pose = thing == Thing.HAND ? HAND : FRONT;
                place(context, world, pose);
                Frames captured = new Frames(thing);
                show(context, world, thing, true);
                captured.viewWith = capture(context, pose, output.resolve(name(thing) + "-view-with.png"));
                show(context, world, thing, false);
                captured.viewWithout = capture(context, pose, output.resolve(name(thing) + "-view-without.png"));
                captured.viewWithoutLater = capture(context, pose, output.resolve(name(thing) + "-view-without-later.png"));
                if (thing == Thing.HAND) {
                    handApertures.addAll(context.computeOnClient(client -> List.of(apertureOutline(client, SAME), apertureOutline(client, OTHER))));
                }
                frames.add(captured);
            }

            world.getServer().runOnServer(server -> {
                WormholesModRuntime runtime = runtime(server);
                for (UUID id : pairs) {
                    runtime.portals().remove(player, id);
                }
            });
            context.waitFor(client -> !drawn(client, OVERWORLD, SAME) && !drawn(client, NETHER, OTHER), TIMEOUT_TICKS);
            context.waitTicks(SETTLE_TICKS);

            for (Frames captured : frames) {
                Pose pose = captured.thing == Thing.HAND ? HAND : FRONT;
                place(context, world, pose);
                show(context, world, captured.thing, true);
                captured.absentWith = capture(context, pose, output.resolve(name(captured.thing) + "-absent-with.png"));
                show(context, world, captured.thing, false);
                captured.absentWithout = capture(context, pose, output.resolve(name(captured.thing) + "-absent-without.png"));
                failures.addAll(captured.thing == Thing.RAIN ? rain(captured, frontApertures.get(1))
                    : judge(captured, captured.thing == Thing.HAND ? handApertures : frontApertures,
                    captured.thing == Thing.HAND ? hotbarTop : Integer.MAX_VALUE));
            }
            command(world, "tick unfreeze");
        }
        if (!failures.isEmpty()) {
            throw new AssertionError("near-side things cut the views: " + String.join("; ", failures));
        }
        System.out.println(pass);
    }

    /**
     * The playtest case: a lit campfire two metres in front of the camera, the Nether aperture five metres away, its smoke
     * column rising across the view, and the magenta wall in the main level behind the aperture. For {@link #CAMPFIRE_FRAMES}
     * consecutive frames no aperture pixel may show the wall (a lost view shows what is behind it) and the puffs must show over
     * the view.
     */
    private static List<String> campfire(ClientGameTestContext context, TestSingleplayerContext world) {
        lightCampfire(context, world);
        List<String> failures = watch(context, "campfire");
        world.getServer().runOnServer(server -> {
            server.overworld().setBlock(CAMPFIRE, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        });
        context.waitFor(client -> client.level != null && client.level.getBlockState(CAMPFIRE).isAir(), TIMEOUT_TICKS);
        context.runOnClient(client -> client.particleEngine.clearParticles());
        return failures;
    }

    /** The magenta wall behind the Nether aperture and a lit campfire in front of it, the camera at the playtest's pose, the smoke settled. */
    /** Magenta concrete in the main level behind both apertures, so a lost view shows as magenta. */
    static void wall(ServerLevel level) {
        ViewIntegrityClientGameTest.fill(level, BEHIND_FROM, BEHIND_TO, MinecraftDyedItems.concreteBlock(DyeColor.MAGENTA).defaultBlockState());
        ViewIntegrityClientGameTest.fill(level, BEHIND_FROM, BEHIND_FLOOR_TO, MinecraftDyedItems.concreteBlock(DyeColor.MAGENTA).defaultBlockState());
    }

    static void lightCampfire(ClientGameTestContext context, TestSingleplayerContext world) {
        world.getServer().runOnServer(server -> server.overworld().setBlock(CAMPFIRE, Blocks.CAMPFIRE.defaultBlockState(), Block.UPDATE_CLIENTS));
        place(context, world, CAMPFIRE_POSE);
        FabricConnection.of(world).waitForChunksRender();
        context.waitFor(client -> drawn(client, NETHER, OTHER), TIMEOUT_TICKS);
        context.waitTicks(CAMPFIRE_SETTLE_TICKS);
    }

    /** Judges {@link #CAMPFIRE_FRAMES} consecutive presented frames at the campfire pose. */
    static List<String> watch(ClientGameTestContext context, String label) {
        int[][] aperture = context.computeOnClient(client -> apertureOutline(client, OTHER));
        int[] lostFrames = new int[1];
        int[] worstLost = new int[1];
        int[] puffFrames = new int[1];
        int[] judged = new int[1];
        FramebufferProbe[] worst = new FramebufferProbe[1];
        for (int frame = 0; frame < CAMPFIRE_FRAMES; frame++) {
            context.runOnClient(client -> FramebufferProbe.capture(client, probe -> {
                int lost = 0;
                int puff = 0;
                for (int y = 0; y < probe.height(); y++) {
                    for (int x = 0; x < probe.width(); x++) {
                        if (!inside(aperture, x, y, -EDGE_PIXELS)) {
                            continue;
                        }
                        int colour = probe.read(x, y);
                        lost += behind(colour) ? 1 : 0;
                        puff += smoke(colour) ? 1 : 0;
                    }
                }
                synchronized (judged) {
                    judged[0]++;
                    lostFrames[0] += lost > LOST_ALLOWANCE ? 1 : 0;
                    if (lost > worstLost[0]) {
                        worstLost[0] = lost;
                        worst[0] = probe;
                    }
                    puffFrames[0] += puff >= PUFF_PIXELS ? 1 : 0;
                }
            }));
            context.waitTick();
        }
        context.waitFor(client -> {
            synchronized (judged) {
                return judged[0] == CAMPFIRE_FRAMES;
            }
        }, TIMEOUT_TICKS);
        LOGGER.info(String.format(Locale.ROOT, "%s thing=%s frames=%d lostFrames=%d worstLost=%d puffFrames=%d",
            LINE, label, judged[0], lostFrames[0], worstLost[0], puffFrames[0]));
        List<String> failures = new ArrayList<>();
        if (worst[0] != null) {
            Path file = context.computeOnClient(client -> client.gameDirectory.toPath().resolve("screenshots").resolve("view-cutout")
                .resolve(label + "-worst.png"));
            write(worst[0], file);
        }
        if (lostFrames[0] > 0) {
            failures.add(String.format(Locale.ROOT, "%s: %d of %d frames show what is behind the aperture (worst %d pixels)",
                label, lostFrames[0], judged[0], worstLost[0]));
        }
        if (puffFrames[0] * 10 < judged[0]) {
            failures.add(String.format(Locale.ROOT, "%s: smoke shows over the view in only %d of %d frames", label, puffFrames[0], judged[0]));
        }
        return failures;
    }

    private static void write(FramebufferProbe probe, Path file) {
        BufferedImage image = new BufferedImage(probe.width(), probe.height(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < probe.height(); y++) {
            for (int x = 0; x < probe.width(); x++) {
                image.setRGB(x, y, probe.read(x, y));
            }
        }
        try {
            Files.createDirectories(file.getParent());
            ImageIO.write(image, "png", file.toFile());
        } catch (IOException failure) {
            throw new UncheckedIOException("could not write " + file, failure);
        }
    }

    /**
     * Rain falls on both sides of the aperture plane and its streaks move with the frame clock even with ticking frozen, so it
     * is not matched pixel for pixel. In the Nether view, which has no rain of its own, the rain in front of the aperture must
     * change the view, and the view must never give way to the magenta behind it.
     */
    private static List<String> rain(Frames frames, int[][] aperture) {
        FramebufferProbe a = frames.viewWithout;
        FramebufferProbe b = frames.viewWith;
        int samples = 0;
        int over = 0;
        int lost = 0;
        for (int y = 0; y < a.height(); y++) {
            for (int x = 0; x < a.width(); x++) {
                if (!inside(aperture, x, y, -EDGE_PIXELS)) {
                    continue;
                }
                samples++;
                over += differs(b.read(x, y), a.read(x, y)) ? 1 : 0;
                lost += behind(b.read(x, y)) ? 1 : 0;
            }
        }
        LOGGER.info(String.format(Locale.ROOT, "%s thing=rain samples=%d over=%d lost=%d", LINE, samples, over, lost));
        List<String> failures = new ArrayList<>();
        if (lost > LOST_ALLOWANCE) {
            failures.add("rain: the Nether view gives way to what is behind it on " + lost + " pixels");
        }
        if (over < samples * RAIN_OVER) {
            failures.add("rain: rain shows over the Nether view on only " + over + " of " + samples + " pixels");
        }
        return failures;
    }

    /** The magenta wall behind the aperture; the Nether view's yellow, green, orange and cyan never read as it. */
    private static boolean behind(int colour) {
        int red = colour >> 16 & 255;
        int green = colour >> 8 & 255;
        int blue = colour & 255;
        return red > green + 60 && blue > green + 60;
    }

    /** A bright, nearly grey smoke texel. */
    private static boolean smoke(int colour) {
        int red = colour >> 16 & 255;
        int green = colour >> 8 & 255;
        int blue = colour & 255;
        return Math.min(red, Math.min(green, blue)) > 110 && Math.max(red, Math.max(green, blue)) - Math.min(red, Math.min(green, blue)) < 60;
    }

    private static final class Frames {
        private final Thing thing;
        private FramebufferProbe viewWith;
        private FramebufferProbe viewWithout;
        private FramebufferProbe viewWithoutLater;
        private FramebufferProbe absentWith;
        private FramebufferProbe absentWithout;

        private Frames(Thing thing) {
            this.thing = thing;
        }
    }

    /**
     * Per aperture pixel: {@code informative} where the view differs from the no-portal background, {@code shown} where the
     * thing changes the no-portal frame. A pixel is lost when the frame with the view and the thing shows the no-portal
     * frame although the thing does not show there.
     */
    private static List<String> judge(Frames frames, List<int[][]> apertures, int bottom) {
        List<String> failures = new ArrayList<>();
        FramebufferProbe a = frames.viewWithout;
        FramebufferProbe b = frames.viewWith;
        FramebufferProbe c = frames.absentWithout;
        FramebufferProbe d = frames.absentWith;
        int samples = 0;
        int informative = 0;
        int lost = 0;
        int noise = 0;
        int shown = 0;
        int shownOver = 0;
        double through = 0.0D;
        double contrast = 0.0D;
        int lostMinX = Integer.MAX_VALUE;
        int lostMinY = Integer.MAX_VALUE;
        int lostMaxX = -1;
        int lostMaxY = -1;
        for (int y = 0; y < Math.min(a.height(), bottom); y++) {
            for (int x = 0; x < a.width(); x++) {
                if (!insideAny(apertures, x, y)) {
                    continue;
                }
                samples++;
                noise += differs(a.read(x, y), frames.viewWithoutLater.read(x, y)) ? 1 : 0;
                boolean view = differs(a.read(x, y), c.read(x, y));
                boolean thing = differs(d.read(x, y), c.read(x, y));
                informative += view ? 1 : 0;
                if (thing) {
                    shown++;
                    shownOver += differs(b.read(x, y), a.read(x, y)) ? 1 : 0;
                    if (view) {
                        for (int channel = 0; channel < 3; channel++) {
                            double viewContrast = channel(a.read(x, y), channel) - channel(c.read(x, y), channel);
                            through += (channel(b.read(x, y), channel) - channel(d.read(x, y), channel)) * viewContrast;
                            contrast += viewContrast * viewContrast;
                        }
                    }
                } else if (view && differs(b.read(x, y), a.read(x, y)) && !differs(b.read(x, y), d.read(x, y))) {
                    lost++;
                    lostMinX = Math.min(lostMinX, x);
                    lostMinY = Math.min(lostMinY, y);
                    lostMaxX = Math.max(lostMaxX, x);
                    lostMaxY = Math.max(lostMaxY, y);
                }
            }
        }
        double seenThrough = contrast == 0.0D ? 0.0D : through / contrast;
        String thing = name(frames.thing);
        LOGGER.info(String.format(Locale.ROOT, "%s thing=%s samples=%d informative=%d lost=%d lostBox=%d,%d..%d,%d noise=%d shown=%d shownOver=%d seenThrough=%.3f",
            LINE, thing, samples, informative, lost, lostMinX, lostMinY, lostMaxX, lostMaxY, noise, shown, shownOver, seenThrough));
        if (informative * 4 < samples) {
            failures.add(thing + ": the views are not told apart from the no-portal frame (" + informative + " of " + samples + ")");
        }
        if (shown < MIN_THING_PIXELS) {
            failures.add(thing + ": the thing does not show in front of an aperture (" + shown + " pixels)");
            return failures;
        }
        if (lost > noise * 2 + informative / 200 + 8) {
            failures.add(String.format(Locale.ROOT, "%s: %d view pixels lost where the thing does not show, box %d,%d..%d,%d (noise %d)",
                thing, lost, lostMinX, lostMinY, lostMaxX, lostMaxY, noise));
        }
        if (shownOver < shown * SHOWN_OVER) {
            failures.add(String.format(Locale.ROOT, "%s: the thing shows over the view on %d of its %d pixels", thing, shownOver, shown));
        }
        if (frames.thing.seenThrough > 0.0D && seenThrough < frames.thing.seenThrough) {
            failures.add(String.format(Locale.ROOT, "%s: the view does not show through the thing (%.3f of its contrast, at least %.2f)",
                thing, seenThrough, frames.thing.seenThrough));
        }
        return failures;
    }

    private static void show(ClientGameTestContext context, TestSingleplayerContext world, Thing thing, boolean shown) {
        switch (thing) {
            case RAIN -> {
                // Ticking is frozen, so the level's rain stays where it is set and its columns stand still.
                context.runOnClient(client -> client.level.setRainLevel(shown ? 1.0F : 0.0F));
                context.waitTicks(SETTLE_TICKS);
            }
            case SMOKE -> particles(context, shown, ParticleTypes.CAMPFIRE_COSY_SMOKE, new Vec3[] {
                new Vec3(104.6D, 102.15D, NEAR_Z), new Vec3(105.5D, 101.2D, NEAR_Z), new Vec3(102.0D, 102.0D, NEAR_Z)});
            case FLAME -> particles(context, shown, ParticleTypes.FLAME, new Vec3[] {
                new Vec3(104.9D, 101.3D, NEAR_Z), new Vec3(105.0D, 101.4D, NEAR_Z), new Vec3(104.8D, 101.45D, NEAR_Z),
                new Vec3(102.3D, 101.0D, NEAR_Z), new Vec3(102.4D, 101.1D, NEAR_Z), new Vec3(105.6D, 102.1D, NEAR_Z)});
            case GLASS_PANE -> blocks(context, world, shown, Blocks.GLASS_PANE.defaultBlockState(), new BlockPos(104, 101, NEAR_BLOCK_Z),
                new BlockPos(105, 101, NEAR_BLOCK_Z), new BlockPos(106, 101, NEAR_BLOCK_Z), new BlockPos(101, 102, NEAR_BLOCK_Z),
                new BlockPos(102, 102, NEAR_BLOCK_Z));
            case GLASS -> blocks(context, world, shown, Blocks.GLASS.defaultBlockState(), new BlockPos(105, 101, NEAR_BLOCK_Z),
                new BlockPos(101, 102, NEAR_BLOCK_Z));
            case STAINED_GLASS -> blocks(context, world, shown, MinecraftDyedItems.glassBlock(DyeColor.LIGHT_BLUE).defaultBlockState(),
                new BlockPos(104, 102, NEAR_BLOCK_Z), new BlockPos(102, 101, NEAR_BLOCK_Z));
            case WATER -> blocks(context, world, shown, Blocks.WATER.defaultBlockState(), new BlockPos(104, 101, NEAR_BLOCK_Z),
                new BlockPos(102, 102, NEAR_BLOCK_Z));
            case HAND -> {
                context.runOnClient(client -> {
                    if (ClientGui.hudHidden(client) == shown) {
                        ClientGui.toggleHud(client);
                    }
                });
                context.waitTicks(SETTLE_TICKS);
            }
        }
    }

    /**
     * The same particles every time: spawned once, then the same instances put back. Each particle draws its own size and
     * sprite from a random of its own, so spawning again would give different puffs. Queued particles move into their groups
     * on the engine's next tick, which ticks only the groups already there, so they never move.
     */
    private static void particles(ClientGameTestContext context, boolean shown, ParticleOptions type, Vec3[] positions) {
        context.runOnClient(client -> {
            ParticleEngine engine = client.particleEngine;
            engine.clearParticles();
            if (shown) {
                List<Particle> spawned = SPAWNED.get(type);
                if (spawned == null) {
                    spawned = new ArrayList<>(positions.length);
                    for (Vec3 position : positions) {
                        Particle particle = engine.createParticle(type, position.x, position.y, position.z, 0.0D, 0.0D, 0.0D);
                        if (particle == null) {
                            throw new AssertionError("particle " + type + " was not created");
                        }
                        spawned.add(particle);
                    }
                    SPAWNED.put(type, spawned);
                    engine.clearParticles();
                }
                for (Particle particle : spawned) {
                    engine.add(particle);
                }
                engine.tick();
            }
        });
        context.waitTicks(SETTLE_TICKS);
    }

    private static void blocks(ClientGameTestContext context, TestSingleplayerContext world, boolean shown, BlockState state, BlockPos... positions) {
        world.getServer().runOnServer(server -> {
            ServerLevel level = server.overworld();
            for (BlockPos position : positions) {
                level.setBlock(position, shown ? state : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        });
        context.waitFor(client -> client.level != null && placed(client, shown ? state : Blocks.AIR.defaultBlockState(), positions), TIMEOUT_TICKS);
        FabricConnection.of(world).waitForChunksRender();
        context.waitTicks(SETTLE_TICKS);
    }

    private static boolean placed(Minecraft client, BlockState state, BlockPos[] positions) {
        for (BlockPos position : positions) {
            if (client.level.getBlockState(position).getBlock() != state.getBlock()) {
                return false;
            }
        }
        return true;
    }

    private static void command(TestSingleplayerContext world, String command) {
        world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command));
    }

    /** The projected corners of a 3x3 aperture, kept where they fall off screen so a close aperture still has an outline. */
    private static int[][] apertureOutline(Minecraft client, BlockPos min) {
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
            if (clip.w <= 0.0F) {
                throw new AssertionError("an aperture corner is behind the camera");
            }
            outline[index] = new int[] {(int) Math.floor((clip.x / clip.w + 1.0F) * 0.5F * target.width),
                (int) Math.floor((1.0F - clip.y / clip.w) * 0.5F * target.height)};
        }
        return outline;
    }

    private static String name(Thing thing) {
        return thing.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static boolean insideAny(List<int[][]> apertures, int x, int y) {
        return anyWithin(apertures, x, y, -EDGE_PIXELS);
    }

    private static boolean anyWithin(List<int[][]> apertures, int x, int y, int margin) {
        for (int[][] aperture : apertures) {
            if (aperture != null && inside(aperture, x, y, margin)) {
                return true;
            }
        }
        return false;
    }

    private static int channel(int colour, int channel) {
        return colour >> (16 - channel * 8) & 255;
    }

    private static boolean differs(int first, int second) {
        return Math.abs((first >> 16 & 255) - (second >> 16 & 255)) > CHANGED || Math.abs((first >> 8 & 255) - (second >> 8 & 255)) > CHANGED
            || Math.abs((first & 255) - (second & 255)) > CHANGED;
    }
}
