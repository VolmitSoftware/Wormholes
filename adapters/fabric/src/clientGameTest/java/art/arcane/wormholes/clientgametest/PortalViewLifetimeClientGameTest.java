package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.wormholes.modded.client.ClientPortal;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.menu.ClientScreens;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.portal.PortalType;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.cells;
import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;
import static art.arcane.wormholes.clientgametest.SeamlessScenario.assertTrue;

/**
 * Keeps portal views alive while their sections come and go: a lit Nether frame seen while the render distance shrinks
 * and grows and while the camera leaves its range and comes back, a reciprocal hallway whose views show themselves
 * nested, strafing inside it, its first portal replaced by one a block narrower, a return from another dimension, a
 * resource reload, and repeated crossings through the Nether frame. No renderer or mesher error may be logged, no portal
 * may become unavailable on any tick, no section may fail to build or draw, and while the camera faces a portal every frame
 * must draw its view. Facing the Nether frame, the view must also reach the presented frame on every tick: a magenta wall
 * stands behind the frame ({@link NetherFrameWall}), and the aperture may not show it.
 */
public final class PortalViewLifetimeClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final BlockPos HALL_FIRST = new BlockPos(32, 100, 32);
    private static final BlockPos HALL_SECOND = new BlockPos(32, 100, 44);
    private static final Vec3 HALL_POSITION = new Vec3(33.5D, 100.0D, 38.0D);
    private static final int[] RENDER_DISTANCES = {8, NetherCrossingScene.RENDER_DISTANCE, 5, NetherCrossingScene.RENDER_DISTANCE};
    private static final int TIMEOUT_TICKS = 1200;
    private static final int WATCH_TICKS = 60;
    private static final int STEP_TICKS = 8;
    private static final int AWAY_BLOCKS = 352;
    private static final int STEP_BLOCKS = 32;
    private static final int CROSSINGS = 3;
    /** Steps that cross a section boundary every time, staying inside the default 48-block projection range. */
    private static final int RETREAT_STEP = 6;
    private static final int RETREAT_BLOCKS = 36;
    private static final Vec3 AWAY_IN_NETHER = new Vec3(200.5D, 100.0D, 200.5D);

    private long unavailableTicks;
    private long presentedLost;

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enableSeamless(true);
        boolean hidden = context.computeOnClient(minecraft -> ClientGui.hudHidden(minecraft));
        List<String> failures = new ArrayList<>();
        unavailableTicks = 0L;
        presentedLost = 0L;
        try (RendererErrorTap errors = RendererErrorTap.install();
             TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
            FabricSeamlessClient client = new FabricSeamlessClient(context, FabricConnection.of(world));
            SeamlessScenario.join(client);
            SeamlessScenario.assertSeamlessNegotiated(client);
            NetherCrossingScene.options(context);
            NetherCrossingScene.build(client, world);
            world.getServer().runOnServer(server -> NetherFrameWall.build(server.overworld()));
            long drawFailures = context.computeOnClient(minecraft -> ClientPortalRenderer.instance().sectionDrawFailures());
            long buildFailures = context.computeOnClient(minecraft -> ClientPortalRenderer.instance().sectionBuildFailures());
            try {
                scenario(context, client, world, failures);
            } finally {
                gate(context, errors, drawFailures, buildFailures, failures);
            }
        } finally {
            context.runOnClient(minecraft -> {
                if (ClientGui.hudHidden(minecraft) != hidden) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            context.restoreDefaultGameOptions();
        }
        assertTrue(failures.isEmpty(), "portal views blinked or failed: " + String.join("; ", failures));
        LOGGER.info("WORMHOLES_VIEW_LIFETIME_PASS");
    }

    private void scenario(ClientGameTestContext context, FabricSeamlessClient client, TestSingleplayerContext world, List<String> failures) {
        List<UUID> hallway = world.getServer().computeOnServer(server -> hallway(server));
        client.waitFor(minecraft -> armed(hallway), TIMEOUT_TICKS);

        teleport(world, NetherCrossingScene.FRONT, 180.0F, false);
        client.lookAt(180.0F, 0.0F);
        client.waitFor(minecraft -> PortalViewFixture.drawsView(minecraft, NetherCrossingScene.NETHER), TIMEOUT_TICKS);
        awaitViews(client, 1);
        watch(client, "frame-steady", WATCH_TICKS, 1, true, failures);
        for (int distance : RENDER_DISTANCES) {
            context.runOnClient(minecraft -> {
                minecraft.options.renderDistance().set(distance);
                minecraft.options.broadcastOptions();
            });
            watch(client, "frame-render-distance-" + distance, WATCH_TICKS, 1, true, failures);
            if (distance < NetherCrossingScene.RENDER_DISTANCE) {
                for (int back = RETREAT_STEP; back <= RETREAT_BLOCKS; back += RETREAT_STEP) {
                    teleport(world, NetherCrossingScene.FRONT.add(0.0D, 0.0D, back), 180.0F, true);
                    watch(client, "frame-retreat-" + distance + "-" + back, STEP_TICKS, 1, true, failures);
                }
                for (int back = RETREAT_BLOCKS - RETREAT_STEP; back >= 0; back -= RETREAT_STEP) {
                    teleport(world, NetherCrossingScene.FRONT.add(0.0D, 0.0D, back), 180.0F, back != 0);
                    watch(client, "frame-approach-" + distance + "-" + back, STEP_TICKS, 1, true, failures);
                }
            }
        }

        for (int offset = STEP_BLOCKS; offset <= AWAY_BLOCKS; offset += STEP_BLOCKS) {
            teleport(world, NetherCrossingScene.FRONT.add(0.0D, 4.0D, offset), 180.0F, true);
            sample(client, "away-" + offset, STEP_TICKS, failures);
        }
        for (int offset = AWAY_BLOCKS; offset >= 0; offset -= STEP_BLOCKS) {
            teleport(world, NetherCrossingScene.FRONT.add(0.0D, offset == 0 ? 0.0D : 4.0D, offset), 180.0F, offset != 0);
            sample(client, "back-" + offset, STEP_TICKS, failures);
        }
        client.waitFor(minecraft -> PortalViewFixture.drawsView(minecraft, NetherCrossingScene.NETHER), TIMEOUT_TICKS);
        awaitViews(client, 1);
        watch(client, "frame-returned", WATCH_TICKS, 1, true, failures);

        teleport(world, HALL_POSITION, 180.0F, false);
        client.lookAt(180.0F, 0.0F);
        awaitViews(client, 2);
        watch(client, "hallway-nested", WATCH_TICKS, 2, failures);
        for (int round = 0; round < 3; round++) {
            context.getInput().holdKey(options -> options.keyLeft);
            try {
                watch(client, "hallway-strafe-left-" + round, STEP_TICKS, 1, failures);
            } finally {
                context.getInput().releaseKey(options -> options.keyLeft);
            }
            context.getInput().holdKey(options -> options.keyRight);
            try {
                watch(client, "hallway-strafe-right-" + round, STEP_TICKS, 1, failures);
            } finally {
                context.getInput().releaseKey(options -> options.keyRight);
            }
        }
        teleport(world, HALL_POSITION, 180.0F, false);
        client.lookAt(180.0F, 0.0F);
        awaitViews(client, 2);
        int narrowed = client.computeOnClient(minecraft -> narrowPortals());
        world.getServer().runOnServer(server -> narrowHallway(server, hallway));
        watch(client, "aperture-narrowed", WATCH_TICKS * 2, 2, failures);
        assertTrue(client.computeOnClient(minecraft -> narrowPortals()) > narrowed, "the narrowed hallway portal never reached the client");

        teleport(world, NetherCrossingScene.FRONT, 180.0F, false);
        client.lookAt(180.0F, 0.0F);
        awaitViews(client, 1);
        world.getServer().runOnServer(server -> {
            ServerLevel nether = server.getLevel(Level.NETHER);
            BlockPos floor = BlockPos.containing(AWAY_IN_NETHER).below();
            for (BlockPos cell : BlockPos.betweenClosed(floor.offset(-1, 0, -1), floor.offset(1, 3, 1))) {
                nether.setBlockAndUpdate(cell, cell.getY() == floor.getY() ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
            }
        });
        teleport(world, Level.NETHER, AWAY_IN_NETHER, 180.0F, false);
        client.waitFor(minecraft -> minecraft.level != null && minecraft.level.dimension() == Level.NETHER, TIMEOUT_TICKS);
        client.waitTicks(WATCH_TICKS / 2);
        teleport(world, Level.OVERWORLD, NetherCrossingScene.FRONT, 180.0F, false);
        measure(client, "dimension-arrival", minecraft -> minecraft.level != null && minecraft.level.dimension() == Level.OVERWORLD
            && ClientScreens.current() == null, failures);
        watch(client, "dimension-return", WATCH_TICKS * 2, 1, true, failures);

        awaitViews(client, 1);
        CompletableFuture<?> reload = context.computeOnClient(minecraft -> minecraft.reloadResourcePacks());
        measure(client, "resource-reload", minecraft -> reload.isDone(), failures);
        watch(client, "after-resource-reload", WATCH_TICKS, 1, true, failures);

        teleport(world, NetherCrossingScene.FRONT, 0.0F, false);
        client.lookAt(0.0F, 0.0F);
        client.waitTicks(STEP_TICKS);
        for (int round = 0; round < CROSSINGS; round++) {
            NetherCrossingScene.cross(context, client, options -> options.keyDown, Level.NETHER);
            sample(client, "after-cross-nether-" + round, WATCH_TICKS / 2, failures);
            NetherCrossingScene.cross(context, client, options -> options.keyUp, Level.OVERWORLD);
            sample(client, "after-cross-overworld-" + round, WATCH_TICKS / 2, failures);
        }
    }

    /**
     * Logs the error line for every run, passing or not: logged renderer errors, failed section draws and builds, and
     * ticks with an unavailable portal.
     */
    private void gate(ClientGameTestContext context, RendererErrorTap errors, long drawFailures, long buildFailures, List<String> failures) {
        long failedDraws = context.computeOnClient(minecraft -> ClientPortalRenderer.instance().sectionDrawFailures()) - drawFailures;
        if (failedDraws != 0L) {
            failures.add(failedDraws + " section draws failed");
        }
        long failedBuilds = context.computeOnClient(minecraft -> ClientPortalRenderer.instance().sectionBuildFailures()) - buildFailures;
        if (failedBuilds != 0L) {
            failures.add(failedBuilds + " section builds failed");
        }
        List<String> logged = errors.errors();
        if (!logged.isEmpty()) {
            failures.add(logged.size() + " renderer or mesher errors logged, first: " + logged.getFirst());
        }
        LOGGER.info("WORMHOLES_VIEW_LIFETIME errors={} failedDraws={} failedBuilds={} unavailable={} presentedLost={} failures={} {}", logged.size(),
            failedDraws, failedBuilds, unavailableTicks, presentedLost, failures.size(),
            context.computeOnClient(minecraft -> ClientPortalRenderer.instance().debugLine()));
    }

    private static List<UUID> hallway(MinecraftServer server) {
        ServerLevel level = server.overworld();
        ServerPlayer player = server.getPlayerList().getPlayers().getFirst();
        for (int x = 27; x <= 40; x++) {
            for (int z = 25; z <= 51; z++) {
                level.setBlockAndUpdate(new BlockPos(x, 99, z), Blocks.SEA_LANTERN.defaultBlockState());
                for (int y = 100; y <= 105; y++) {
                    level.setBlockAndUpdate(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
                }
            }
        }
        for (int z = HALL_FIRST.getZ(); z <= HALL_SECOND.getZ(); z++) {
            for (int y = 100; y <= 103; y++) {
                level.setBlockAndUpdate(new BlockPos(31, y, z), Blocks.POLISHED_DEEPSLATE.defaultBlockState());
                level.setBlockAndUpdate(new BlockPos(35, y, z), Blocks.POLISHED_DEEPSLATE.defaultBlockState());
            }
            for (int x = 32; x <= 34; x++) {
                level.setBlockAndUpdate(new BlockPos(x, 103, z), Blocks.SEA_LANTERN.defaultBlockState());
            }
        }
        WormholesModRuntime runtime = runtime(server);
        MinecraftPortal first = runtime.portals().create(player.getUUID(), level, cells(HALL_FIRST), PortalType.PORTAL, new Vec3(0, 0, 1));
        MinecraftPortal second = runtime.portals().create(player.getUUID(), level, cells(HALL_SECOND), PortalType.PORTAL, new Vec3(0, 0, 1));
        runtime.nexus().pair(player, first, second, true);
        assertTrue(second.getId().equals(first.getDestinationId()) && first.getId().equals(second.getDestinationId()),
            "hallway portals are not reciprocal");
        return List.of(first.getId(), second.getId());
    }

    /** Replaces the hallway's first portal with one a block narrower, paired to the same second portal. */
    private static void narrowHallway(MinecraftServer server, List<UUID> hallway) {
        ServerLevel level = server.overworld();
        ServerPlayer player = server.getPlayerList().getPlayers().getFirst();
        WormholesModRuntime runtime = runtime(server);
        runtime.portals().remove(player, hallway.getFirst());
        List<BlockPos> narrow = new ArrayList<>(cells(HALL_FIRST));
        narrow.removeIf(cell -> cell.getX() == HALL_FIRST.getX() + 2);
        MinecraftPortal first = runtime.portals().create(player.getUUID(), level, narrow, PortalType.PORTAL, new Vec3(0, 0, 1));
        runtime.nexus().pair(player, first, runtime.portals().get(hallway.get(1)), true);
    }

    /** Client portals two cells wide, as the narrowed hallway portal is. */
    private static int narrowPortals() {
        int count = 0;
        for (ClientPortal portal : WormholesClient.instance().session().portals().values()) {
            ApertureDescriptor geometry = portal.geometry();
            if (Math.min(geometry.apertureWidth(), geometry.apertureHeight()) == 2) {
                count++;
            }
        }
        return count;
    }

    private static boolean armed(List<UUID> portals) {
        return WormholesClient.instance().seamlessTravel().armed(portals.getFirst())
            && WormholesClient.instance().seamlessTravel().armed(portals.get(1));
    }

    private static void teleport(TestSingleplayerContext world, Vec3 position, float yaw, boolean flying) {
        teleport(world, Level.OVERWORLD, position, yaw, flying);
    }

    private static void teleport(TestSingleplayerContext world, ResourceKey<Level> dimension, Vec3 position, float yaw, boolean flying) {
        world.getServer().runOnServer(server -> {
            ServerPlayer player = FabricConnection.of(world).getServerPlayer();
            player.getAbilities().flying = flying;
            player.onUpdateAbilities();
            player.teleportTo(server.getLevel(dimension), position.x, position.y, position.z, Set.of(), yaw, 0.0F, false);
            player.setDeltaMovement(Vec3.ZERO);
        });
    }

    /**
     * Over the ticks until {@code done} holds on the client, logs how many frames drew no portal view and when the first
     * and last of them fell. Measures phases whose frames may legitimately lack a view, such as a loading screen.
     */
    private void measure(FabricSeamlessClient client, String phase, Predicate<Minecraft> done, List<String> failures) {
        client.runOnClient(minecraft -> FrameHitchTap.start());
        FrameHitchTap.Report report;
        int ticks = 0;
        try {
            while (!client.computeOnClient(done::test)) {
                assertTrue(ticks++ < TIMEOUT_TICKS, phase + " did not finish");
                sample(client, phase, 1, failures);
            }
        } finally {
            report = client.computeOnClient(minecraft -> FrameHitchTap.stop(phase));
        }
        logThin(phase, report);
    }

    private static void logThin(String phase, FrameHitchTap.Report report) {
        int thin = 0;
        int first = -1;
        int last = -1;
        for (FrameHitchTap.Frame frame : report.frames()) {
            if (frame.views() < 1) {
                thin++;
                first = first < 0 ? frame.index() : first;
                last = frame.index();
            }
        }
        LOGGER.info("WORMHOLES_VIEW_LIFETIME_MEASURE phase={} frames={} thin={} firstThin={} lastThin={}", phase, report.frames().size(),
            thin, first, last);
    }

    /** Waits until a frame draws at least {@code views} portal views. */
    private static void awaitViews(FabricSeamlessClient client, int views) {
        client.runOnClient(minecraft -> FrameHitchTap.start());
        int ticks = 0;
        try {
            while (true) {
                FrameHitchTap.Report report = client.computeOnClient(minecraft -> FrameHitchTap.stop("await"));
                if (!report.frames().isEmpty() && report.frames().getLast().views() >= views) {
                    return;
                }
                assertTrue(ticks++ < TIMEOUT_TICKS, "no frame drew " + views + " portal views");
                client.runOnClient(minecraft -> FrameHitchTap.start());
                client.waitTicks(1);
            }
        } finally {
            client.runOnClient(minecraft -> FrameHitchTap.stop("await"));
        }
    }

    private void watch(FabricSeamlessClient client, String phase, int ticks, int views, List<String> failures) {
        watch(client, phase, ticks, views, false, failures);
    }

    /**
     * Samples every tick, and requires every frame of the phase to draw at least {@code views} portal views; with
     * {@code presented}, the Nether frame's view must also cover its aperture on the presented frame of every tick.
     */
    private void watch(FabricSeamlessClient client, String phase, int ticks, int views, boolean presented, List<String> failures) {
        client.runOnClient(minecraft -> FrameHitchTap.start());
        FrameHitchTap.Report report;
        String trace;
        try {
            trace = sample(client, phase, ticks, presented, failures);
        } finally {
            report = client.computeOnClient(minecraft -> FrameHitchTap.stop(phase));
        }
        int thin = 0;
        List<Integer> thinFrames = new ArrayList<>();
        for (FrameHitchTap.Frame frame : report.frames()) {
            if (frame.views() < views) {
                thin++;
                if (thinFrames.size() < 8) {
                    thinFrames.add(frame.index());
                }
            }
        }
        if (report.frames().isEmpty()) {
            failures.add(phase + ": no frames recorded");
        } else if (thin > 0) {
            failures.add(phase + ": " + thin + " of " + report.frames().size() + " frames drew fewer than " + views + " portal views (frames " + thinFrames + ", ticks " + trace + ")");
        }
    }

    /**
     * Waits the ticks one at a time, recording each tick on which a portal was unavailable. Returns the renderer's state
     * at each tick, runs of equal states folded, for the failure message of a phase that missed views.
     */
    private String sample(FabricSeamlessClient client, String phase, int ticks, List<String> failures) {
        return sample(client, phase, ticks, false, failures);
    }

    /**
     * As {@link #sample(FabricSeamlessClient, String, int, List)}; with {@code presented}, also reads back the presented
     * frame of every tick and counts the ticks on which the Nether frame's aperture shows the wall behind it, keeping the
     * presented frame of the tick after the phase's first such tick as an image under {@code screenshots/portal-view-lifetime}.
     */
    private String sample(FabricSeamlessClient client, String phase, int ticks, boolean presented, List<String> failures) {
        int unavailable = 0;
        int lost = 0;
        int offScreen = 0;
        PresentedAperture.Count worst = null;
        StringBuilder trace = new StringBuilder();
        String last = null;
        int repeats = 0;
        for (int tick = 0; tick < ticks; tick++) {
            client.waitTicks(1);
            if (presented) {
                PresentedAperture.Count count = NetherFrameWall.presented(client);
                if (count.samples() == 0) {
                    offScreen++;
                } else if (NetherFrameWall.lost(count)) {
                    if (lost == 0) {
                        NetherFrameWall.presented(client, phase + "-lost-" + tick);
                    }
                    lost++;
                    if (worst == null || count.matched() > worst.matched()) {
                        worst = count;
                    }
                }
            }
            ClientPortalRenderer.NativeProof proof = client.computeOnClient(minecraft -> ClientPortalRenderer.instance().nativeProof());
            if (proof.unavailablePortals() > 0) {
                unavailable++;
            }
            String state = client.computeOnClient(minecraft -> "visible=" + proof.visiblePortals() + " sections=" + proof.meshSections()
                + " attached=" + WormholesClient.instance().viewsAttachedTo(minecraft.level)
                + " arm=" + PortalViewFixture.drawsView(minecraft, NetherCrossingScene.NETHER)
                + " travel=" + WormholesClient.instance().seamlessTravel().view().active()
                + " chunk=" + minecraft.level.getChunkSource().hasChunk(NetherCrossingScene.FRAME.getX() >> 4, NetherCrossingScene.FRAME.getZ() >> 4));
            if (state.equals(last)) {
                repeats++;
            } else {
                if (last != null) {
                    trace.append(last).append(" x").append(repeats).append("; ");
                }
                last = state;
                repeats = 1;
            }
        }
        if (last != null) {
            trace.append(last).append(" x").append(repeats);
        }
        unavailableTicks += unavailable;
        if (unavailable > 0) {
            failures.add(phase + ": a portal was unavailable on " + unavailable + " of " + ticks + " ticks");
        }
        if (presented) {
            LOGGER.info("WORMHOLES_VIEW_LIFETIME_PRESENTED phase={} ticks={} lost={} offScreen={} worst={}", phase, ticks, lost, offScreen,
                worst == null ? "none" : worst.matched() + "/" + worst.samples() + " box " + worst.box());
            presentedLost += lost;
            if (lost > 0) {
                failures.add(phase + ": the presented frame showed the wall through the Nether frame on " + lost + " of " + ticks
                    + " ticks (worst " + worst.matched() + " of " + worst.samples() + " aperture pixels, box " + worst.box() + ")");
            }
            if (offScreen > 0) {
                failures.add(phase + ": the Nether frame's aperture was off screen on " + offScreen + " of " + ticks + " ticks");
            }
        }
        return trace.toString();
    }
}
