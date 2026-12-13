package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.Pose;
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
import art.arcane.wormholes.transit.OrientationPolicy;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntPredicate;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.EDGE_PIXELS;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.EYE_HEIGHT;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.TIMEOUT_TICKS;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.apply;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.capture;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.fill;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.forceload;

/**
 * Views whose destinations are mostly open: a Nether cavern with a ledge under the exit and fog beyond, the Overworld sky
 * high above the ground, and the End's void. Behind every source aperture stands a magenta wall, so wherever a view leaves
 * a pixel unfilled the camera's own frame shows there as magenta, a colour no destination here contains. Every aperture
 * pixel must be the destination's content or its fog or sky, never the wall: from the first frame a command-made portal
 * draws, once settled from the front and at an angle, for the Overworld seen from the Nether, and for a vanilla frame lit
 * with flint and steel from its first converted frame. Run by name: gametest.py ViewFill.
 */
public final class ViewFillClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "WORMHOLES_VIEW_FILL";
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";
    private static final String END = "minecraft:the_end";
    private static final int SETTLE_TICKS = 60;
    private static final int FIRST_FRAMES = 40;
    private static final int WEATHER_TICKS = 120;
    /**
     * Phase name, time of day and weather: the camera's sky behind the wall changes, the views must not. The camera's side
     * is desert, so no rain falls in front of the apertures, where its streaks over a red view read as the wall's hue.
     */
    private static final String[][] SKIES = {{"sunset", "12600", "clear"}, {"night", "18000", "clear"}, {"thunder", "noon", "thunder"}};
    /**
     * Leaked pixels an aperture may show, as a share of its pixels: obsidian's purple texels in the frame's reveal read as
     * the wall's hue. A real leak covers whole regions of the aperture.
     */
    private static final double LEAK_SHARE = 0.005D;
    /**
     * Share of an aperture's pixels that must read as the wall with no portal, or the probe could not see a leak. From the
     * front the wall fills about nine tenths (the rest is the frame's reveal); at an angle the reveal takes more.
     */
    private static final double WALL_COVERAGE = 0.35D;
    /**
     * A channel step within which a first-frame pixel still is the absent frame's wall: capture noise and TAA jitter stay
     * under 8, while the vanilla portal block's violet texels sit 32 or more from the wall.
     */
    private static final int UNCHANGED_TOLERANCE = 24;
    /** Leaks spanning fewer columns than this are a seam along the aperture's edge. */
    private static final int EDGE_COLUMN = 3;

    private static final BlockPos TO_NETHER = new BlockPos(96, 120, 40);
    private static final BlockPos TO_SKY = new BlockPos(100, 120, 40);
    private static final BlockPos TO_END = new BlockPos(104, 120, 40);
    private static final BlockPos NETHER_EXIT = new BlockPos(300, 70, 300);
    private static final BlockPos SKY_EXIT = new BlockPos(4100, 230, 4040);
    private static final BlockPos END_EXIT = new BlockPos(300, 80, 300);
    private static final BlockPos FROM_NETHER = new BlockPos(200, 70, 200);
    private static final BlockPos FROM_NETHER_EXIT = new BlockPos(-3000, 230, -3000);
    /** The vanilla frame's lowest interior cell; the frame is two cells wide and three tall. */
    private static final BlockPos VANILLA = new BlockPos(62, 120, 40);
    private static final int WALL_Z = 34;

    private static final Pose FRONT = new Pose(new Vec3(101.5D, 121.5D + EYE_HEIGHT - 1.12D, 50.0D), 180.0F, 0.0F);
    private static final Pose ANGLED = new Pose(new Vec3(93.0D, 121.0D, 47.0D), 210.0F, 4.0F);
    private static final Pose NETHER_FRONT = new Pose(new Vec3(201.5D, 72.0D, 207.0D), 180.0F, 0.0F);
    private static final Pose VANILLA_FRONT = new Pose(new Vec3(63.0D, 122.0D, 46.0D), 180.0F, 4.0F);

    /** {@code wall} reads the magenta wall as the camera's dimension shades it: the Nether's fog turns it crimson. */
    private record Aperture(String name, String destination, BlockPos min, int width, int height, IntPredicate wall) {
        Vec3 center() {
            return new Vec3(min.getX() + width / 2.0D, min.getY() + height / 2.0D, min.getZ() + 0.5D);
        }
    }

    private static final Aperture NETHER_VIEW = new Aperture("nether", NETHER, TO_NETHER, 3, 3, PresentedAperture::wall);
    private static final Aperture SKY_VIEW = new Aperture("sky", OVERWORLD, TO_SKY, 3, 3, PresentedAperture::wall);
    private static final Aperture END_VIEW = new Aperture("end", END, TO_END, 3, 3, PresentedAperture::wall);
    private static final Aperture BACK_VIEW = new Aperture("overworld-from-nether", OVERWORLD, FROM_NETHER, 3, 3,
        PresentedAperture::netherWall);
    private static final Aperture VANILLA_VIEW = new Aperture("vanilla-nether", NETHER, VANILLA, 2, 3, PresentedAperture::wall);

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enable();
        List<String> failures = new ArrayList<>();
        try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
            FabricConnection.of(world).waitForChunksDownload();
            context.waitFor(client -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            ViewIntegrityClientGameTest.options(context);
            context.runOnClient(client -> client.options.cloudStatus().set(CloudStatus.FANCY));
            ServerPlayer player = world.getServer().computeOnServer(server -> FabricConnection.of(world).getServerPlayer());
            world.getServer().runOnServer(server -> build(server, player));
            Path output = context.computeOnClient(client -> client.gameDirectory.toPath().resolve("screenshots").resolve("view-fill"));
            LOGGER.info("{} environment path={}", LINE, context.computeOnClient(client -> PortalBackends.decision().describe()));
            List<Aperture> front = List.of(NETHER_VIEW, SKY_VIEW, END_VIEW);

            place(context, world, Level.NETHER, NETHER_FRONT);
            FabricConnection.of(world).waitForChunksRender();
            context.waitTicks(SETTLE_TICKS);
            Frame netherAbsent = absent(context, NETHER_FRONT, List.of(BACK_VIEW), output.resolve("from-nether-absent.png"), failures);
            place(context, world, Level.OVERWORLD, ANGLED);
            FabricConnection.of(world).waitForChunksRender();
            context.waitTicks(SETTLE_TICKS);
            Frame angledAbsent = absent(context, ANGLED, front, output.resolve("angled-absent.png"), failures);
            place(context, world, Level.OVERWORLD, VANILLA_FRONT);
            context.waitTicks(SETTLE_TICKS);
            Frame vanillaAbsent = absent(context, VANILLA_FRONT, List.of(VANILLA_VIEW), output.resolve("vanilla-absent.png"), failures);
            place(context, world, Level.OVERWORLD, FRONT);
            context.waitTicks(SETTLE_TICKS);
            Frame frontAbsent = absent(context, FRONT, front, output.resolve("front-absent.png"), failures);

            List<UUID> portals = world.getServer().computeOnServer(server -> link(server, player));
            failures.addAll(firstFrames(context, frontAbsent, front, output.resolve("front-first")));
            context.waitFor(client -> drawn(client, NETHER_VIEW) && drawn(client, SKY_VIEW) && drawn(client, END_VIEW), TIMEOUT_TICKS);
            context.waitTicks(SETTLE_TICKS);
            failures.addAll(judge("front", capture(context, FRONT, output.resolve("front.png")), frontAbsent, front));
            place(context, world, Level.OVERWORLD, ANGLED);
            context.waitTicks(SETTLE_TICKS);
            failures.addAll(judge("angled", capture(context, ANGLED, output.resolve("angled.png")), angledAbsent, front));
            place(context, world, Level.OVERWORLD, FRONT);
            context.waitTicks(SETTLE_TICKS);
            for (String[] sky : SKIES) {
                command(world, "time set " + sky[1]);
                command(world, "weather " + sky[2]);
                context.waitTicks(WEATHER_TICKS);
                failures.addAll(judge(sky[0], capture(context, FRONT, output.resolve(sky[0] + ".png")), frontAbsent, front));
            }
            command(world, "time set noon");
            command(world, "weather clear");
            context.waitTicks(WEATHER_TICKS);

            place(context, world, Level.NETHER, NETHER_FRONT);
            FabricConnection.of(world).waitForChunksRender();
            context.waitFor(client -> drawn(client, BACK_VIEW), TIMEOUT_TICKS);
            context.waitTicks(SETTLE_TICKS);
            failures.addAll(judge("from-nether", capture(context, NETHER_FRONT, output.resolve("from-nether.png")), netherAbsent, List.of(BACK_VIEW)));

            place(context, world, Level.OVERWORLD, VANILLA_FRONT);
            FabricConnection.of(world).waitForChunksRender();
            context.waitTicks(SETTLE_TICKS);
            light(context, world);
            failures.addAll(firstFrames(context, vanillaAbsent, List.of(VANILLA_VIEW), output.resolve("vanilla-first")));
            context.waitFor(client -> drawn(client, VANILLA_VIEW), TIMEOUT_TICKS);
            context.waitTicks(SETTLE_TICKS);
            clearParticles(context);
            failures.addAll(judge("vanilla", capture(context, VANILLA_FRONT, output.resolve("vanilla.png")), vanillaAbsent, List.of(VANILLA_VIEW)));

            world.getServer().runOnServer(server -> {
                WormholesModRuntime runtime = runtime(server);
                for (UUID id : portals) {
                    runtime.portals().remove(player, id);
                }
            });
        }
        if (!failures.isEmpty()) {
            throw new AssertionError("views leave aperture pixels unfilled: " + String.join("; ", failures));
        }
        System.out.println("WORMHOLES_VIEW_FILL_PASS");
    }

    private static void build(MinecraftServer server, ServerPlayer player) {
        ViewIntegrityClientGameTest.build(server, player);
        ServerLevel overworld = server.overworld();
        ServerLevel nether = server.getLevel(Level.NETHER);
        PortalViewFixture.netherFrame(overworld, VANILLA);
        fill(overworld, new BlockPos(48, 98, 20), new BlockPos(124, 140, 39), Blocks.AIR.defaultBlockState());
        fill(overworld, new BlockPos(52, 120, 41), new BlockPos(112, 140, 54), Blocks.AIR.defaultBlockState());
        fill(overworld, new BlockPos(52, 119, 41), new BlockPos(112, 119, 54), Blocks.STONE.defaultBlockState());
        PortalViewFixture.netherFrame(overworld, VANILLA);
        fill(overworld, new BlockPos(48, 98, 20), new BlockPos(124, 140, 39), Blocks.AIR.defaultBlockState());
        fill(overworld, TO_NETHER.offset(-1, -1, 0), TO_END.offset(3, 3, 0), Blocks.OBSIDIAN.defaultBlockState());
        for (BlockPos min : List.of(TO_NETHER, TO_SKY, TO_END)) {
            fill(overworld, min, min.offset(2, 2, 0), Blocks.AIR.defaultBlockState());
        }
        fill(overworld, new BlockPos(48, 108, WALL_Z), new BlockPos(124, 140, WALL_Z), wall());
        ViewMotionClientGameTest.biome(server, new BlockPos(48, 0, 20), new BlockPos(124, 0, 56), "minecraft:desert");

        forceload(server, NETHER, NETHER_EXIT.offset(-24, 0, -44), NETHER_EXIT.offset(24, 0, 6));
        fill(nether, NETHER_EXIT.offset(-24, -20, -44), NETHER_EXIT.offset(24, 24, 4), Blocks.AIR.defaultBlockState());
        fill(nether, NETHER_EXIT.offset(-3, -1, -6), NETHER_EXIT.offset(5, -1, 3), Blocks.NETHERRACK.defaultBlockState());

        forceload(server, NETHER, FROM_NETHER.offset(-13, 0, -9), FROM_NETHER.offset(13, 0, 11));
        fill(nether, FROM_NETHER.offset(-13, -7, -9), FROM_NETHER.offset(13, 15, 11), Blocks.NETHERRACK.defaultBlockState());
        fill(nether, FROM_NETHER.offset(-12, -6, -8), FROM_NETHER.offset(12, 14, 10), Blocks.AIR.defaultBlockState());
        fill(nether, FROM_NETHER.offset(-12, -1, 1), FROM_NETHER.offset(12, -1, 10), Blocks.NETHERRACK.defaultBlockState());
        fill(nether, FROM_NETHER.offset(-1, -1, 0), FROM_NETHER.offset(3, 3, 0), Blocks.OBSIDIAN.defaultBlockState());
        fill(nether, FROM_NETHER, FROM_NETHER.offset(2, 2, 0), Blocks.AIR.defaultBlockState());
        fill(nether, FROM_NETHER.offset(-12, -6, -6), FROM_NETHER.offset(12, 14, -6), wall());
        fill(nether, FROM_NETHER.offset(-12, 0, -5), FROM_NETHER.offset(12, 14, -5), Blocks.LIGHT.defaultBlockState());

        forceload(server, OVERWORLD, SKY_EXIT.offset(-8, 0, -8), SKY_EXIT.offset(8, 0, 8));
        forceload(server, OVERWORLD, FROM_NETHER_EXIT.offset(-8, 0, -8), FROM_NETHER_EXIT.offset(8, 0, 8));
        forceload(server, END, END_EXIT.offset(-8, 0, -8), END_EXIT.offset(8, 0, 8));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FLINT_AND_STEEL));
    }

    private static List<UUID> link(MinecraftServer server, ServerPlayer player) {
        WormholesModRuntime runtime = runtime(server);
        ServerLevel overworld = server.overworld();
        ServerLevel nether = server.getLevel(Level.NETHER);
        ServerLevel end = server.getLevel(Level.END);
        List<UUID> ids = new ArrayList<>();
        ids.addAll(pair(runtime, player, overworld, TO_NETHER, nether, NETHER_EXIT));
        ids.addAll(pair(runtime, player, overworld, TO_SKY, overworld, SKY_EXIT));
        ids.addAll(pair(runtime, player, overworld, TO_END, end, END_EXIT));
        ids.addAll(pair(runtime, player, nether, FROM_NETHER, overworld, FROM_NETHER_EXIT));
        return ids;
    }

    private static List<UUID> pair(WormholesModRuntime runtime, ServerPlayer player, ServerLevel sourceLevel, BlockPos source,
                                   ServerLevel exitLevel, BlockPos exit) {
        MinecraftPortal from = portal(runtime, player, sourceLevel, source);
        MinecraftPortal to = portal(runtime, player, exitLevel, exit);
        if (!runtime.portals().link(player, from.getId(), to.getId())) {
            throw new AssertionError("portal link rejected " + source + " -> " + exit);
        }
        return List.of(from.getId(), to.getId());
    }

    private static MinecraftPortal portal(WormholesModRuntime runtime, ServerPlayer player, ServerLevel level, BlockPos min) {
        MinecraftPortal portal = runtime.portals().create(player.getUUID(), level, NativeClientViewAssertions.cells(min), PortalType.PORTAL,
            new Vec3(0.0D, 0.0D, -1.0D));
        if (portal == null) {
            throw new AssertionError("portal creation rejected at " + min + " in " + level.dimension().identifier());
        }
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        portal.setOrientation(OrientationPolicy.FRAME);
        runtime.portals().save(portal);
        return portal;
    }

    private static void light(ClientGameTestContext context, TestSingleplayerContext world) {
        world.getServer().runOnServer(server -> {
            ServerPlayer player = FabricConnection.of(world).getServerPlayer();
            BlockPos base = VANILLA.below();
            InteractionResult result = player.gameMode.useItemOn(player, server.overworld(), player.getItemInHand(InteractionHand.MAIN_HAND),
                InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(base).add(0.0D, 0.5D, 0.0D), Direction.UP, base, false));
            if (!result.consumesAction()) {
                throw new AssertionError("flint and steel was not used on the obsidian frame: " + result);
            }
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        });
        int waited = 0;
        while (!world.getServer().computeOnServer(server -> SeamlessWalkThrough.lit(server, VANILLA))) {
            if (waited++ >= TIMEOUT_TICKS) {
                throw new AssertionError("the ignited Nether frame was never converted");
            }
            context.waitTicks(1);
        }
    }

    /** A frame of a pose with no portals and the aperture outlines in it, where the wall must fill every aperture. */
    private record Frame(Pose pose, FramebufferProbe probe, List<int[][]> outlines) {
    }

    private static Frame absent(ClientGameTestContext context, Pose pose, List<Aperture> apertures, Path file, List<String> failures) {
        FramebufferProbe probe = capture(context, pose, file);
        Frame frame = new Frame(pose, probe, outlines(context, apertures));
        for (int index = 0; index < apertures.size(); index++) {
            int[] counts = leak(probe, null, frame.outlines().get(index), apertures.get(index));
            LOGGER.info(String.format(Locale.ROOT, "%s absent pose=%s view=%s samples=%d wall=%d", LINE, file.getFileName(),
                apertures.get(index).name(), counts[0], counts[1]));
            if (counts[0] == 0 || counts[1] < counts[0] * WALL_COVERAGE) {
                failures.add(String.format(Locale.ROOT, "%s %s: the wall fills %d of %d aperture pixels with no view", file.getFileName(),
                    apertures.get(index).name(), counts[1], counts[0]));
            }
        }
        return frame;
    }

    /**
     * Every frame from the moment the portals exist: the wall must not show inside an aperture once its view draws. Frames
     * before the view draws are logged with their leak, since until then the aperture is the camera's own world.
     */
    private static List<String> firstFrames(ClientGameTestContext context, Frame absent, List<Aperture> apertures, Path directory) {
        List<String> failures = new ArrayList<>();
        int[] firstDrawn = new int[apertures.size()];
        int[] firstFilled = new int[apertures.size()];
        Arrays.fill(firstDrawn, -1);
        Arrays.fill(firstFilled, -1);
        for (int frame = 0; frame < FIRST_FRAMES; frame++) {
            List<Boolean> drawn = context.computeOnClient(client -> {
                List<Boolean> states = new ArrayList<>();
                for (Aperture aperture : apertures) {
                    states.add(drawn(client, aperture));
                }
                return states;
            });
            clearParticles(context);
            FramebufferProbe probe = capture(context, absent.pose(), directory.resolve(String.format(Locale.ROOT, "%02d.png", frame)));
            for (int index = 0; index < apertures.size(); index++) {
                Aperture aperture = apertures.get(index);
                int[] counts = unchanged(probe, absent.probe(), absent.outlines().get(index), apertures.get(index));
                if (drawn.get(index) && firstDrawn[index] < 0) {
                    firstDrawn[index] = frame;
                }
                if (!leaked(counts) && firstFilled[index] < 0) {
                    firstFilled[index] = frame;
                }
                LOGGER.info(String.format(Locale.ROOT, "%s first view=%s frame=%d drawn=%s samples=%d leaked=%d box=%d,%d..%d,%d", LINE, aperture.name(),
                    frame, drawn.get(index), counts[0], counts[1], counts[2], counts[3], counts[4], counts[5]));
                if (drawn.get(index) && leaked(counts)) {
                    failures.add(String.format(Locale.ROOT, "%s first frame %d: %s", aperture.name(), frame, shown(counts)));
                }
            }
        }
        for (int index = 0; index < apertures.size(); index++) {
            LOGGER.info("{} first view={} firstDrawnCapture={} firstFilledCapture={}", LINE, apertures.get(index).name(), firstDrawn[index],
                firstFilled[index]);
        }
        return failures.size() > 6 ? failures.subList(0, 6) : failures;
    }

    private static List<String> judge(String phase, FramebufferProbe probe, Frame absent, List<Aperture> apertures) {
        List<String> failures = new ArrayList<>();
        for (int index = 0; index < apertures.size(); index++) {
            int[] counts = leak(probe, absent.probe(), absent.outlines().get(index), apertures.get(index));
            LOGGER.info(String.format(Locale.ROOT, "%s phase=%s view=%s samples=%d leaked=%d box=%d,%d..%d,%d", LINE, phase, apertures.get(index).name(),
                counts[0], counts[1], counts[2], counts[3], counts[4], counts[5]));
            if (counts[0] == 0) {
                failures.add(phase + " " + apertures.get(index).name() + ": the aperture is not on screen");
            } else if (leaked(counts)) {
                failures.add(String.format(Locale.ROOT, "%s %s: %s", phase, apertures.get(index).name(), shown(counts)));
            }
        }
        return failures;
    }

    /**
     * The leaked pixels and their box. A box at most {@link #EDGE_COLUMN} pixels wide is an aperture edge column where the
     * view stops short of its outline, not a lost fill.
     */
    private static String shown(int[] counts) {
        String region = counts[4] - counts[2] < EDGE_COLUMN ? "aperture edge column" : "pixels";
        return String.format(Locale.ROOT, "%d of %d %s show the camera's world, box %d,%d..%d,%d", counts[1], counts[0], region, counts[2],
            counts[3], counts[4], counts[5]);
    }

    private static boolean leaked(int[] counts) {
        return counts[1] > counts[0] * LEAK_SHARE;
    }

    /**
     * Aperture pixels inside the edge margin, how many show the wall, and the box they span; with an absent frame, only
     * the pixels where it shows the wall are sampled.
     */
    private static int[] leak(FramebufferProbe probe, FramebufferProbe absent, int[][] outline, Aperture aperture) {
        PresentedAperture.Count count = PresentedAperture.count(probe, absent, outline, EDGE_PIXELS, aperture.wall());
        return new int[] {count.samples(), count.matched(), count.minX(), count.minY(), count.maxX(), count.maxY()};
    }

    /**
     * As {@link #leak} against the absent frame, counting a pixel only while it keeps the absent frame's colour: the first
     * frames follow their absent frame under the same light, and until a lit frame's view draws its portal blocks show
     * their own purple texture, which is not the camera's world.
     */
    private static int[] unchanged(FramebufferProbe probe, FramebufferProbe absent, int[][] outline, Aperture aperture) {
        PresentedAperture.Count count = PresentedAperture.unchanged(probe, absent, outline, EDGE_PIXELS, aperture.wall(), UNCHANGED_TOLERANCE);
        return new int[] {count.samples(), count.matched(), count.minX(), count.minY(), count.maxX(), count.maxY()};
    }

    private static List<int[][]> outlines(ClientGameTestContext context, List<Aperture> apertures) {
        return context.computeOnClient(client -> {
            List<int[][]> outlines = new ArrayList<>();
            for (Aperture aperture : apertures) {
                outlines.add(outline(client, aperture));
            }
            return outlines;
        });
    }

    private static int[][] outline(Minecraft client, Aperture aperture) {
        return PresentedAperture.outline(client, PresentedAperture.corners(aperture.min().getX(), aperture.min().getY(),
            aperture.min().getZ() + 0.5D, aperture.width(), aperture.height()));
    }

    /**
     * The view is armed and the renderer draws views this frame. Its sections may still be arriving, so empty space is what
     * it shows. A view into another dimension whose level is not resident has no armed view; the streamed renderer draws
     * it from the source portal's streamed sections, so the renderer is asked whether that portal's view is available.
     */
    private static boolean drawn(Minecraft client, Aperture aperture) {
        PortalView view = ViewGeometry.view(client, aperture.destination(), aperture.center());
        boolean stencil = PortalBackends.decision().stencilViews();
        if (view != null) {
            return stencil ? PortalStencilRenderer.instance().claims(view.surface().geometry()) : ClientPortalRenderer.instance().drawnViews() > 0;
        }
        if (PortalStencilRenderer.instance().drawnViews() + ClientPortalRenderer.instance().drawnViews() == 0) {
            return false;
        }
        int key = NativeClientViewAssertions.portalKey(aperture.min());
        return key != 0 && ClientPortalRenderer.instance().available(key);
    }

    private static void place(ClientGameTestContext context, TestSingleplayerContext world, ResourceKey<Level> dimension, Pose pose) {
        world.getServer().runOnServer(server -> FabricConnection.of(world).getServerPlayer().teleportTo(server.getLevel(dimension), pose.eye().x,
            pose.eye().y - EYE_HEIGHT, pose.eye().z, Set.of(), pose.yaw(), pose.pitch(), false));
        context.waitFor(client -> client.player != null && client.level != null && client.level.dimension() == dimension
            && client.player.position().distanceTo(pose.eye().subtract(0.0D, EYE_HEIGHT, 0.0D)) < 0.05D, TIMEOUT_TICKS);
        context.runOnClient(client -> apply(client, pose));
        context.getInput().lookAt(pose.yaw(), pose.pitch());
    }

    /**
     * Drops the camera's particles before a capture: the lit frame's portal particles have the wall's very hue, and those
     * in front of the aperture are the camera's world, not a missing view.
     */
    private static void clearParticles(ClientGameTestContext context) {
        context.runOnClient(client -> client.particleEngine.clearParticles());
    }

    private static void command(TestSingleplayerContext world, String command) {
        world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command));
    }

    private static BlockState wall() {
        return MinecraftDyedItems.concreteBlock(DyeColor.MAGENTA).defaultBlockState();
    }
}
