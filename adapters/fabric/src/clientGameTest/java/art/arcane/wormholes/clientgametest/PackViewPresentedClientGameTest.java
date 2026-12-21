package art.arcane.wormholes.clientgametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;

/**
 * Pack-shaded views as the player sees them over time: two vanilla Nether frames side by side on generated terrain, lit
 * with flint and steel, magenta concrete behind them, judged on every presented frame (the main target after the pack's
 * final pass and the views composited after it). Standing still at three distances, turning slowly, stepping back, and
 * then again with campfire smoke rising in front of the apertures, no frame may show the wall through an aperture. Run
 * by name with a shader pack: gametest.py PackViewPresented.
 */
public final class PackViewPresentedClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "WORMHOLES_PACK_PRESENTED";
    private static final String SEED = "6604913775242311946";
    private static final double[] DISTANCES = {2.0D, 5.0D, 10.0D};
    private static final double STEP_BACK = 2.5D;
    private static final int STILL_FRAMES = 600;
    private static final int TURN_FRAMES = 300;
    private static final float TURN_DEGREES = 12.0F;
    private static final int STEP_FRAMES = 300;
    /** Frames a view may take to appear when the scene first comes up; after that every frame must be complete. */
    private static final int FIRST_VIEW_FRAMES = 1200;
    private static final int EDGE_MARGIN = 4;
    /** Share of aperture pixels the wall may cover before a frame counts as see-through: portal particles are purple too. */
    private static final double WALL_SHARE = 0.01D;
    private static final int LIGHT_TIMEOUT_TICKS = 600;
    private static final int TIMEOUT_TICKS = 1200;
    private static final int WALL_BEHIND = 4;
    private static final double INSET_SIDE = 0.15D;
    private static final double INSET_BOTTOM = 0.6D;
    private static final double INSET_TOP = 0.6D;
    private static final int FLOOR_AHEAD = 13;
    /** Lit campfires (along, normal) whose smoke rises between the poses and the aperture, as in the playtest's smoke line. */
    private static final int[][] CAMPFIRES = {{0, 1}, {1, 4}};
    /** Distances watched again once the campfires smoke, after every pose has been watched without them. */
    private static final double[] SMOKE_DISTANCES = {2.0D, 5.0D};
    private static final int SMOKE_TICKS = 60;
    /** Along offset of a second lit frame beside the first: two views of the Nether pipeline in one frame, as in the playtest world. */
    private static final int SECOND_ALONG = VanillaPortalTerrainClientGameTest.WIDTH + 3;
    /** Poses from {@link #NEAR} on look at the point between the two apertures; closer ones look through the first. */
    private static final double CENTRE_ALONG = (SECOND_ALONG + VanillaPortalTerrainClientGameTest.WIDTH) / 2.0D;
    private static final double FIRST_ALONG = VanillaPortalTerrainClientGameTest.WIDTH / 2.0D;
    private static final double NEAR = 4.0D;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!PackViewTap.supported()) {
            System.out.println("WORMHOLES_PACK_PRESENTED_SKIPPED pack-shaded views exist on Minecraft 26.4.1 only");
            return;
        }
        ClientViewTestConfig.enableSeamless(true);
        context.runOnClient(client -> PackViewTap.enable(true));
        List<String> failures = new ArrayList<>();
        try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false)
            .adjustSettings(settings -> {
                settings.setSeed(SEED);
                settings.setAllowCommands(true);
            }).create()) {
            FabricSeamlessClient client = new FabricSeamlessClient(context, FabricConnection.of(world));
            SeamlessScenario.join(client);
            client.runOnClient(minecraft -> {
                minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                minecraft.options.pauseOnLostFocus = false;
                minecraft.options.bobView().set(false);
                if (!ClientGui.hudHidden(minecraft)) {
                    ClientGui.toggleHud(minecraft);
                }
                ClientGui.clearToasts(minecraft);
            });
            BlockPos spawn = world.getServer().computeOnServer(server -> {
                ServerPlayer player = FabricConnection.of(world).getServerPlayer();
                player.setGameMode(GameType.SURVIVAL);
                server.setDifficulty(Difficulty.PEACEFUL, true);
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "gamerule advance_time false");
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "gamerule advance_weather false");
                return player.blockPosition();
            });
            VanillaPortalTerrainClientGameTest.Site site = world.getServer().computeOnServer(server ->
                VanillaPortalTerrainClientGameTest.site(server.overworld(), "presented", List.of(spawn), true));
            VanillaPortalTerrainClientGameTest.Site second = new VanillaPortalTerrainClientGameTest.Site("presented-second",
                site.cell(SECOND_ALONG, 0, 0), site.alongX());
            world.getServer().runOnServer(server -> {
                VanillaPortalTerrainClientGameTest.build(server.overworld(), second);
                stage(server.overworld(), site);
            });
            List<VanillaPortalTerrainClientGameTest.Site> sites = List.of(site, second);
            light(context, client, world, site);
            light(context, client, world, second);
            Path output = context.computeOnClient(minecraft -> minecraft.gameDirectory.toPath().resolve("screenshots").resolve("pack-presented"));
            LOGGER.info("{} site {} pipelines {}", LINE, site.minimum().toShortString(), context.computeOnClient(minecraft -> PackViewTap.diagnostics()));
            for (double distance : DISTANCES) {
                stand(context, client, world, site, distance);
                String label = String.format(Locale.ROOT, "still-%.0fm", distance);
                if (!firstView(context, sites, label, output)) {
                    failures.add(label + ": the view never came up within " + FIRST_VIEW_FRAMES + " frames");
                    continue;
                }
                failures.addAll(watch(context, sites, label, STILL_FRAMES, frame -> { }, output));
            }
            stand(context, client, world, site, DISTANCES[1]);
            if (firstView(context, sites, "turn", output)) {
                float yaw = site.yaw();
                failures.addAll(watch(context, sites, "turn", TURN_FRAMES, frame -> {
                    float offset = TURN_DEGREES * (float) Math.sin(frame * 2.0D * Math.PI / TURN_FRAMES);
                    client.runOnClient(minecraft -> minecraft.player.setYRot(yaw + offset));
                }, output));
            } else {
                failures.add("turn: the view never came up within " + FIRST_VIEW_FRAMES + " frames");
            }
            stand(context, client, world, site, DISTANCES[1]);
            if (firstView(context, sites, "step", output)) {
                Vec3 back = site.point(CENTRE_ALONG, 0.0D, 0.5D + DISTANCES[1] + STEP_BACK);
                world.getServer().runOnServer(server -> FabricConnection.of(world).getServerPlayer()
                    .teleportTo(server.overworld(), back.x, back.y, back.z, Set.of(), site.yaw(), 0.0F, false));
                client.waitFor(minecraft -> minecraft.player.position().distanceTo(back) < 0.05D, TIMEOUT_TICKS);
                failures.addAll(watch(context, sites, "step-back", STEP_FRAMES, frame -> { }, output));
            } else {
                failures.add("step: the view never came up within " + FIRST_VIEW_FRAMES + " frames");
            }
            world.getServer().runOnServer(server -> campfires(server.overworld(), site));
            context.waitTicks(SMOKE_TICKS);
            for (double distance : SMOKE_DISTANCES) {
                stand(context, client, world, site, distance);
                String label = String.format(Locale.ROOT, "smoke-%.0fm", distance);
                if (!firstView(context, sites, label, output)) {
                    failures.add(label + ": the view never came up within " + FIRST_VIEW_FRAMES + " frames");
                    continue;
                }
                failures.addAll(watch(context, sites, label, STILL_FRAMES, frame -> { }, output));
            }
            LOGGER.info("{} end {}", LINE, context.computeOnClient(minecraft -> PackViewTap.frame()));
        } finally {
            context.runOnClient(client -> PackViewTap.enable(false));
        }
        if (!failures.isEmpty()) {
            throw new AssertionError("pack-shaded view not complete on presented frames: " + String.join("; ", failures));
        }
        System.out.println("WORMHOLES_PACK_PRESENTED_PASS");
    }

    /** Ground out to the far pose and a magenta concrete wall behind the frame, so any frame the view misses shows the wall. */
    private static void stage(ServerLevel level, VanillaPortalTerrainClientGameTest.Site site) {
        BlockState ground = level.getBlockState(site.cell(0, -1, 2));
        for (int along = -WALL_BEHIND; along <= SECOND_ALONG + VanillaPortalTerrainClientGameTest.WIDTH + WALL_BEHIND - 1; along++) {
            for (int normal = -WALL_BEHIND; normal <= FLOOR_AHEAD; normal++) {
                if (normal == 0 && (along >= -1 && along <= VanillaPortalTerrainClientGameTest.WIDTH
                    || along >= SECOND_ALONG - 1 && along <= SECOND_ALONG + VanillaPortalTerrainClientGameTest.WIDTH)) {
                    continue;
                }
                level.setBlockAndUpdate(site.cell(along, -1, normal), ground);
                for (int up = 0; up <= VanillaPortalTerrainClientGameTest.HEIGHT + 3; up++) {
                    level.setBlockAndUpdate(site.cell(along, up, normal), normal == -WALL_BEHIND
                        ? PackViewTap.wall() : Blocks.AIR.defaultBlockState());
                }
            }
        }
    }

    /** Placed once the smokeless poses are done; the near campfire would also stand between the lighting pose and the frame's base. */
    private static void campfires(ServerLevel level, VanillaPortalTerrainClientGameTest.Site site) {
        for (int[] fire : CAMPFIRES) {
            level.setBlockAndUpdate(site.cell(fire[0], 0, fire[1]), Blocks.CAMPFIRE.defaultBlockState());
        }
    }

    private static void light(ClientGameTestContext context, FabricSeamlessClient client, TestSingleplayerContext world,
                              VanillaPortalTerrainClientGameTest.Site site) {
        Vec3 from = site.point(1.0D, 0.0D, 3.5D);
        Vec3 target = site.point(0.5D, 0.0D, 0.5D);
        world.getServer().runOnServer(server -> {
            ServerPlayer player = FabricConnection.of(world).getServerPlayer();
            player.teleportTo(server.overworld(), from.x, from.y, from.z, Set.of(), site.yaw(), 0.0F, false);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FLINT_AND_STEEL));
        });
        client.waitFor(minecraft -> minecraft.player != null && minecraft.player.position().distanceTo(from) < 0.05D
            && minecraft.player.getMainHandItem().is(Items.FLINT_AND_STEEL), TIMEOUT_TICKS);
        client.waitForChunksRender();
        Vec3 eye = from.add(0.0D, client.computeOnClient(minecraft -> (double) minecraft.player.getEyeHeight()), 0.0D);
        Vec3 direction = target.subtract(eye);
        client.lookAt((float) Math.toDegrees(Math.atan2(-direction.x, direction.z)),
            (float) -Math.toDegrees(Math.atan2(direction.y, Math.sqrt(direction.x * direction.x + direction.z * direction.z))));
        BlockPos base = site.cell(0, -1, 0);
        client.waitFor(minecraft -> minecraft.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
            && hit.getBlockPos().equals(base) && hit.getDirection() == Direction.UP, TIMEOUT_TICKS);
        context.getInput().pressKey(options -> options.keyUse);
        int waited = 0;
        while (!world.getServer().computeOnServer(server -> VanillaPortalTerrainClientGameTest.lit(server, site))) {
            if (waited++ >= LIGHT_TIMEOUT_TICKS) {
                throw new AssertionError("the frame on generated terrain was never lit and replaced");
            }
            client.waitTicks(1);
        }
        world.getServer().runOnServer(server -> FabricConnection.of(world).getServerPlayer().setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY));
    }

    /** Eye {@code distance} blocks in front of the aperture plane, looking straight ahead between the apertures, or through the first when near. */
    private static void stand(ClientGameTestContext context, FabricSeamlessClient client, TestSingleplayerContext world,
                              VanillaPortalTerrainClientGameTest.Site site, double distance) {
        double along = distance < NEAR ? FIRST_ALONG : CENTRE_ALONG;
        Vec3 feet = site.point(along, 0.0D, 0.5D + distance);
        world.getServer().runOnServer(server -> FabricConnection.of(world).getServerPlayer()
            .teleportTo(server.overworld(), feet.x, feet.y, feet.z, Set.of(), site.yaw(), 0.0F, false));
        client.waitFor(minecraft -> minecraft.player.position().distanceTo(feet) < 0.05D, TIMEOUT_TICKS);
        double eyeHeight = client.computeOnClient(minecraft -> (double) minecraft.player.getEyeHeight());
        Vec3 centre = site.point(along, VanillaPortalTerrainClientGameTest.HEIGHT / 2.0D, 0.5D);
        double pitch = -Math.toDegrees(Math.atan2(centre.y - (feet.y + eyeHeight), distance));
        client.lookAt(site.yaw(), (float) pitch);
        context.waitTicks(2);
    }

    /** Frames until the first complete one, at most {@link #FIRST_VIEW_FRAMES}; true when it came. */
    private static boolean firstView(ClientGameTestContext context, List<VanillaPortalTerrainClientGameTest.Site> site, String label, Path output) {
        for (int frame = 0; frame < FIRST_VIEW_FRAMES; frame++) {
            Sample sample = sample(context, site);
            if (sample.complete()) {
                LOGGER.info("{} {} first complete frame after {} samples: {}", LINE, label, frame, sample.proof());
                return true;
            }
        }
        sampleToFile(context, output.resolve(label + "-never.png"));
        return false;
    }

    /** Samples {@code frames} consecutive presented frames, running {@code step} before each; one failure line per run of bad frames. */
    private static List<String> watch(ClientGameTestContext context, List<VanillaPortalTerrainClientGameTest.Site> site, String label, int frames,
                                      IntConsumer step, Path output) {
        int bad = 0;
        int worstRun = 0;
        int run = 0;
        int offScreen = 0;
        double worstShare = 0.0D;
        String firstBad = null;
        for (int frame = 0; frame < frames; frame++) {
            step.accept(frame);
            Sample sample = sample(context, site);
            if (sample.samples() == 0) {
                offScreen++;
                run = 0;
                continue;
            }
            if (sample.complete()) {
                run = 0;
                continue;
            }
            bad++;
            run++;
            worstRun = Math.max(worstRun, run);
            worstShare = Math.max(worstShare, sample.share());
            LOGGER.info("{} {} frame {} wall {}/{} at {} {}", LINE, label, frame, sample.matched(), sample.samples(), sample.box(), sample.proof());
            if (firstBad == null) {
                firstBad = "frame " + frame;
                sampleToFile(context, output.resolve(label + "-first-bad.png"));
            }
        }
        LOGGER.info(String.format(Locale.ROOT, "%s %s frames=%d incomplete=%d worstRun=%d worstWall=%.3f offScreen=%d", LINE, label, frames, bad, worstRun,
            worstShare, offScreen));
        sampleToFile(context, output.resolve(label + "-last.png"));
        return bad == 0 ? List.of() : List.of(String.format(Locale.ROOT, "%s: %d of %d frames showed the wall (first %s, longest run %d, worst share %.3f)",
            label, bad, frames, firstBad, worstRun, worstShare));
    }

    /** One presented frame, the wall counted over every aperture on screen. */
    private static Sample sample(ClientGameTestContext context, List<VanillaPortalTerrainClientGameTest.Site> sites) {
        context.waitTick();
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        AtomicReference<String> proof = new AtomicReference<>();
        List<int[][]> outlines = new ArrayList<>();
        context.runOnClient(client -> {
            proof.set(PackViewTap.frame());
            for (VanillaPortalTerrainClientGameTest.Site site : sites) {
                int[][] outline = outline(client, site);
                if (outline != null) {
                    outlines.add(outline);
                }
            }
            FramebufferProbe.capture(client, captured::set);
        });
        context.waitFor(client -> captured.get() != null, TIMEOUT_TICKS);
        int samples = 0;
        int matched = 0;
        StringBuilder boxes = new StringBuilder();
        for (int[][] outline : outlines) {
            PresentedAperture.Count count = PresentedAperture.count(captured.get(), outline, EDGE_MARGIN, PresentedAperture::wall);
            samples += count.samples();
            matched += count.matched();
            boxes.append(boxes.isEmpty() ? "" : " ").append(count.matched()).append('/').append(count.samples()).append('@').append(count.box());
        }
        return new Sample(samples, matched, boxes.toString(), proof.get());
    }

    /** The aperture's screen outline, or at close range, where its corners leave the screen, the inner part that stays on it. */
    private static int[][] outline(Minecraft client, VanillaPortalTerrainClientGameTest.Site site) {
        double plane = site.minimum().getZ() + 0.5D;
        int[][] full = PresentedAperture.outline(client, PresentedAperture.corners(site.minimum().getX(), site.minimum().getY(), plane,
            VanillaPortalTerrainClientGameTest.WIDTH, VanillaPortalTerrainClientGameTest.HEIGHT));
        if (full != null) {
            return full;
        }
        Vec3 low = new Vec3(site.minimum().getX() + INSET_SIDE, site.minimum().getY() + INSET_BOTTOM, plane);
        Vec3 high = new Vec3(site.minimum().getX() + VanillaPortalTerrainClientGameTest.WIDTH - INSET_SIDE,
            site.minimum().getY() + VanillaPortalTerrainClientGameTest.HEIGHT - INSET_TOP, plane);
        return PresentedAperture.outline(client, low, new Vec3(high.x, low.y, plane), high, new Vec3(low.x, high.y, plane));
    }

    private static void sampleToFile(ClientGameTestContext context, Path file) {
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        context.runOnClient(client -> FramebufferProbe.capture(client, file, captured::set));
        context.waitFor(client -> captured.get() != null, TIMEOUT_TICKS);
    }

    private record Sample(int samples, int matched, String box, String proof) {
        double share() {
            return samples == 0 ? 0.0D : matched / (double) samples;
        }

        boolean complete() {
            return samples > 0 && share() <= WALL_SHARE;
        }
    }
}
