package art.arcane.wormholes.clientgametest;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.stream.ViewStreamSession;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.ClientViewSession;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.clientview.MinecraftClientViewPeer;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static art.arcane.wormholes.clientgametest.SeamlessScenario.assertTrue;

/**
 * The view through a lit Nether frame, judged on the presented frame, while the Nether side changes and the view is
 * re-begun: a magenta wall stands behind the frame in the Overworld, so wherever the view draws nothing the wall shows.
 * From five metres the view must show the Nether, then after each event (walls placed and removed right behind the far
 * portal, single blocks, a light source, a door, a section-sized fill and clear, a crossing round trip, render distance
 * changes, a resource reload, and a shader toggle where a pack is loaded) it must come back within
 * {@link #RECOVER_FRAMES} frames and stay for {@link #HOLD_FRAMES} frames. On the first lost frame the renderer's view
 * state is logged ({@code [view-lost]} lines) and the frame saved.
 */
public final class FarSideEditViewClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "[view-lost]";
    private static final BlockPos FRAME = NetherCrossingScene.FRAME;
    private static final Vec3 POSE = new Vec3(FRAME.getX() + 1.0D, FRAME.getY(), FRAME.getZ() + 5.5D);
    private static final int BACKDROP_Z = FRAME.getZ() - 6;
    private static final int TIMEOUT_TICKS = 1200;
    private static final int RECOVER_FRAMES = 120;
    private static final int HOLD_FRAMES = 600;
    private static final int HOLD_TIMEOUT_TICKS = 2400;
    private static final int SHOW_TICKS = 40;
    private static final int DROP_SETTLE_TICKS = 3;
    private static final int MARGIN = 4;
    private static final double LOST_SHARE = 0.35D;
    private static final int STALE_CHANNEL = 10;
    private static final int FAULT_TICKS = 100;
    /** The environment capture's longest retry backoff (200 ticks), one session poll (20) and a capture's margin. */
    private static final int ENVIRONMENT_RECOVER_TICKS = 260;

    private final List<String> failures = new ArrayList<>();
    private int captures;
    private Sample reference;
    private boolean dumped;

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enableSeamless(true);
        boolean hidden = context.computeOnClient(minecraft -> ClientGui.hudHidden(minecraft));
        try (RendererErrorTap errors = RendererErrorTap.install();
             TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
            FabricSeamlessClient client = new FabricSeamlessClient(context, FabricConnection.of(world));
            SeamlessScenario.join(client);
            SeamlessScenario.assertSeamlessNegotiated(client);
            NetherCrossingScene.options(context);
            NetherCrossingScene.build(client, world);
            world.getServer().runOnServer(server -> backdrop(server.overworld()));
            FarPortal far = world.getServer().computeOnServer(FarSideEditViewClientGameTest::farPortal);
            LOGGER.info("{} far portal min={} axis={} normal={}", LINE, far.min().toShortString(), far.axis(), far.normal());
            scenario(context, client, world, far);
            LOGGER.info("{} errors={} failedDraws={} failedBuilds={} {}", LINE, errors.errors().size(),
                context.computeOnClient(minecraft -> ClientPortalRenderer.instance().sectionDrawFailures()),
                context.computeOnClient(minecraft -> ClientPortalRenderer.instance().sectionBuildFailures()),
                context.computeOnClient(minecraft -> ClientPortalRenderer.instance().debugLine()));
            if (!errors.errors().isEmpty()) {
                failures.add(errors.errors().size() + " renderer errors logged, first: " + errors.errors().getFirst());
            }
        } finally {
            context.runOnClient(minecraft -> {
                if (ClientGui.hudHidden(minecraft) != hidden) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            context.restoreDefaultGameOptions();
        }
        LOGGER.info("{} result failures={} {}", LINE, failures.size(), String.join("; ", failures));
        assertTrue(failures.isEmpty(), "the view was lost: " + String.join("; ", failures));
        LOGGER.info("WORMHOLES_FAR_SIDE_EDIT_PASS");
    }

    private void scenario(ClientGameTestContext context, FabricSeamlessClient client, TestSingleplayerContext world, FarPortal far) {
        pose(client, world);
        expect(client, "steady", true);
        roundTrip(context, client, world, "after-crossing");
        teleportTrip(client, world, "after-teleport-return");
        dropped(client, world, "server-reset-teleport", session -> session.reset(ViewStreamMessage.ResetReason.TELEPORT));
        dropped(client, world, "server-reset-dimension", session -> session.reset(ViewStreamMessage.ResetReason.DIMENSION));
        dropped(client, world, "server-end-protocol", session -> session.end(ViewStreamMessage.ResetReason.PROTOCOL));
        client.runOnClient(minecraft -> ClientAbandon.abandon());
        client.waitTicks(DROP_SETTLE_TICKS);
        expect(client, "client-abandoned", true);
        environmentFailed(client, world, "environment-capture-failed");
        edit(client, world, "wall", far, true, (nether, offset) -> wall(nether, far, offset, Blocks.GOLD_BLOCK.defaultBlockState()),
            (nether, offset) -> wall(nether, far, offset, Blocks.AIR.defaultBlockState()));
        edit(client, world, "single-block", far, true, (nether, offset) -> nether.setBlockAndUpdate(far.at(1, 1, offset), Blocks.NETHERRACK.defaultBlockState()),
            (nether, offset) -> nether.setBlockAndUpdate(far.at(1, 1, offset), Blocks.AIR.defaultBlockState()));
        edit(client, world, "glowstone", far, true, (nether, offset) -> nether.setBlockAndUpdate(far.at(0, 2, offset), Blocks.GLOWSTONE.defaultBlockState()),
            (nether, offset) -> nether.setBlockAndUpdate(far.at(0, 2, offset), Blocks.AIR.defaultBlockState()));
        edit(client, world, "door", far, false, (nether, offset) -> door(nether, far, offset, true), (nether, offset) -> door(nether, far, offset, false));
        edit(client, world, "section-fill", far, false, (nether, offset) -> cube(nether, far, offset, Blocks.STONE.defaultBlockState()),
            (nether, offset) -> cube(nether, far, offset, Blocks.AIR.defaultBlockState()));

        roundTrip(context, client, world, "after-second-crossing");

        for (int distance : new int[] {8, 4, NetherCrossingScene.RENDER_DISTANCE}) {
            context.runOnClient(minecraft -> {
                minecraft.options.renderDistance().set(distance);
                minecraft.options.broadcastOptions();
            });
            expect(client, "render-distance-" + distance, false);
        }

        CompletableFuture<?> reload = context.computeOnClient(minecraft -> minecraft.reloadResourcePacks());
        client.waitFor(minecraft -> reload.isDone(), TIMEOUT_TICKS);
        client.waitTicks(SHOW_TICKS);
        expect(client, "resource-reload", false);

        if (FabricLoader.getInstance().isModLoaded("iris") && client.computeOnClient(minecraft -> IrisToggle.enabled())) {
            client.runOnClient(minecraft -> IrisToggle.set(false));
            client.waitTicks(SHOW_TICKS);
            client.runOnClient(minecraft -> IrisToggle.set(true));
            client.waitTicks(SHOW_TICKS);
            expect(client, "shader-toggle", false);
        }
    }

    /** Walks into the Nether through the frame and back out, then returns to the pose. */
    private void roundTrip(ClientGameTestContext context, FabricSeamlessClient client, TestSingleplayerContext world, String phase) {
        teleport(world, NetherCrossingScene.FRONT, 0.0F);
        client.lookAt(0.0F, 0.0F);
        client.waitTicks(8);
        NetherCrossingScene.cross(context, client, options -> options.keyDown, Level.NETHER);
        client.waitTicks(SHOW_TICKS);
        NetherCrossingScene.cross(context, client, options -> options.keyUp, Level.OVERWORLD);
        client.waitTicks(SHOW_TICKS);
        pose(client, world);
        expect(client, phase, true);
    }

    /**
     * Teleports into the Nether near the far portal and back to the Overworld, each a dimension change through the
     * respawn path, as a console teleport does.
     */
    private void teleportTrip(FabricSeamlessClient client, TestSingleplayerContext world, String phase) {
        world.getServer().runOnServer(server -> {
            ServerPlayer player = FabricConnection.of(world).getServerPlayer();
            player.teleportTo(server.getLevel(Level.NETHER), FRAME.getX() + 0.5D, FRAME.getY(), FRAME.getZ() - 3.5D, Set.of(), 0.0F, 0.0F, false);
            player.setDeltaMovement(Vec3.ZERO);
        });
        client.waitFor(minecraft -> minecraft.level != null && minecraft.level.dimension() == Level.NETHER, TIMEOUT_TICKS);
        client.waitTicks(SHOW_TICKS * 2);
        teleport(world, POSE, 180.0F);
        client.waitFor(minecraft -> minecraft.level != null && minecraft.level.dimension() == Level.OVERWORLD, TIMEOUT_TICKS);
        pose(client, world);
        expect(client, phase, true);
    }

    /** Ends or resets the player's view stream on the server with both portals intact, and expects the views back. */
    private void dropped(FabricSeamlessClient client, TestSingleplayerContext world, String phase,
                         Consumer<ViewStreamSession<MinecraftClientViewPeer, BlockState>> drop) {
        world.getServer().runOnServer(server -> {
            ServerPlayer player = FabricConnection.of(world).getServerPlayer();
            ViewStreamSession<MinecraftClientViewPeer, BlockState> session = WormholesModRuntime.forServer(server).clientViews().registry()
                .session(player.getUUID());
            assertTrue(session != null, "no view stream session for the player");
            drop.accept(session);
        });
        client.waitTicks(DROP_SETTLE_TICKS);
        expect(client, phase, true);
    }

    /**
     * For {@link #FAULT_TICKS} ticks every destination environment capture of the server fails and loses its snapshot,
     * as a view's first capture that times out under load does, and expects the view back once captures succeed again.
     */
    private void environmentFailed(FabricSeamlessClient client, TestSingleplayerContext world, String phase) {
        int failed = 0;
        for (int tick = 0; tick < FAULT_TICKS; tick++) {
            failed += world.getServer().computeOnServer(EnvironmentFault::fail);
            client.waitTicks(1);
        }
        LOGGER.info("{} phase={} failedCaptures={}", LINE, phase, failed);
        if (failed == 0) {
            failures.add(phase + ": no environment capture was in flight to fail in " + FAULT_TICKS + " ticks");
        }
        expect(client, phase, true, ENVIRONMENT_RECOVER_TICKS);
    }

    private interface Change {
        void apply(ServerLevel nether, int offset);
    }

    /** Applies {@code place} on both sides of the far portal, waits, applies {@code clear}, and expects the view back. */
    private void edit(FabricSeamlessClient client, TestSingleplayerContext world, String name, FarPortal far, boolean restored, Change place, Change clear) {
        world.getServer().runOnServer(server -> {
            ServerLevel nether = server.getLevel(Level.NETHER);
            place.apply(nether, 2);
            place.apply(nether, -2);
        });
        client.waitTicks(SHOW_TICKS);
        log(client, name + "-placed");
        world.getServer().runOnServer(server -> {
            ServerLevel nether = server.getLevel(Level.NETHER);
            clear.apply(nether, 2);
            clear.apply(nether, -2);
        });
        expect(client, name + "-cleared", restored);
    }

    /**
     * Captures every tick until the aperture shows the view again, failing past {@link #RECOVER_FRAMES} frames, then
     * requires every capture over the next {@link #HOLD_FRAMES} frames to show it.
     */
    private void expect(FabricSeamlessClient client, String phase, boolean restored) {
        expect(client, phase, restored, 0);
    }

    /** As {@link #expect(FabricSeamlessClient, String, boolean)}, also allowing {@code recoverTicks} game ticks to recover. */
    private void expect(FabricSeamlessClient client, String phase, boolean restored, int recoverTicks) {
        long start = frame(client);
        long startTick = gameTime(client);
        Sample sample = capture(client, phase, false);
        while (sample.lost()) {
            if (frame(client) - start > RECOVER_FRAMES && gameTime(client) - startTick > recoverTicks) {
                dump(client, phase, sample);
                failures.add(phase + ": not back after " + (frame(client) - start) + " frames (" + sample + ")");
                return;
            }
            sample = capture(client, phase, false);
        }
        long recovered = frame(client) - start;
        long holdStart = frame(client);
        int samples = 0;
        int lost = 0;
        int ticks = 0;
        Sample firstLost = null;
        while (frame(client) - holdStart < HOLD_FRAMES && ticks++ < HOLD_TIMEOUT_TICKS) {
            Sample held = capture(client, phase, false);
            samples++;
            if (held.lost()) {
                lost++;
                if (firstLost == null) {
                    firstLost = held;
                    dump(client, phase, held);
                }
            }
        }
        Sample last = capture(client, phase + "-end", true);
        if (reference == null) {
            reference = last;
        }
        boolean stale = restored && reference.differs(last);
        LOGGER.info("{} phase={} recoveredFrames={} heldFrames={} samples={} lost={} stale={} end {} reference {} {}", LINE, phase, recovered,
            frame(client) - holdStart, samples, lost, stale, last, reference, firstLost == null ? "" : "firstLost " + firstLost);
        if (lost > 0) {
            failures.add(phase + ": lost on " + lost + " of " + samples + " samples after recovering (" + firstLost + ")");
        }
        if (stale) {
            failures.add(phase + ": the view does not show the restored destination after " + HOLD_FRAMES + " frames (" + last + " against " + reference + ")");
            LOGGER.info("{} phase={} stale; renderer {}", LINE, phase, client.computeOnClient(minecraft -> ViewState.describe()));
        }
    }

    private void log(FabricSeamlessClient client, String phase) {
        LOGGER.info("{} phase={} {}", LINE, phase, capture(client, phase, true));
    }

    private static long gameTime(FabricSeamlessClient client) {
        return client.computeOnClient(minecraft -> minecraft.level.getGameTime());
    }

    private long frame(FabricSeamlessClient client) {
        return client.computeOnClient(minecraft -> ClientPortalRenderer.instance().nativeProof().preparedFrame());
    }

    private Sample capture(FabricSeamlessClient client, String phase, boolean save) {
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        int index = captures++;
        Path output = client.computeOnClient((Minecraft minecraft) -> minecraft.gameDirectory.toPath()
            .resolve("screenshots/view-lost/" + String.format("%04d", index) + "-" + phase + ".png"));
        client.runOnClient(minecraft -> {
            Consumer<FramebufferProbe> sink = captured::set;
            if (save) {
                FramebufferProbe.capture(minecraft, output, sink);
            } else {
                FramebufferProbe.capture(minecraft, sink);
            }
        });
        client.waitFor(minecraft -> captured.get() != null, TIMEOUT_TICKS);
        int[][] outline = client.computeOnClient(minecraft -> outline(minecraft));
        return sample(captured.get(), outline, index);
    }

    private void dump(FabricSeamlessClient client, String phase, Sample sample) {
        capture(client, phase + "-lost", true);
        if (dumped) {
            return;
        }
        dumped = true;
        LOGGER.info("{} phase={} first loss {}; renderer {}", LINE, phase, sample, client.computeOnClient(minecraft -> ViewState.describe()));
        for (int tick = 0; tick < 5; tick++) {
            client.waitTicks(1);
            LOGGER.info("{} phase={} after-loss+{} {}", LINE, phase, tick + 1, client.computeOnClient(minecraft -> ViewState.describe()));
        }
    }

    /** The aperture's screen outline: the frame's two by three cells on the portal block's middle plane. */
    private static int[][] outline(Minecraft minecraft) {
        double z = FRAME.getZ() + 0.5D;
        int[][] outline = new int[4][];
        Vec3[] corners = {new Vec3(FRAME.getX(), FRAME.getY(), z), new Vec3(FRAME.getX() + 2, FRAME.getY(), z),
            new Vec3(FRAME.getX() + 2, FRAME.getY() + 3, z), new Vec3(FRAME.getX(), FRAME.getY() + 3, z)};
        for (int index = 0; index < corners.length; index++) {
            outline[index] = FramebufferProbe.screen(minecraft, corners[index]);
            if (outline[index] == null) {
                return null;
            }
        }
        return outline;
    }

    private static Sample sample(FramebufferProbe frame, int[][] outline, int index) {
        if (outline == null) {
            return new Sample(index, 0, 0, 0);
        }
        int samples = 0;
        int magenta = 0;
        long red = 0L;
        long green = 0L;
        long blue = 0L;
        for (int y = 0; y < frame.height(); y += 2) {
            for (int x = 0; x < frame.width(); x += 2) {
                if (!inside(outline, x, y)) {
                    continue;
                }
                int argb = frame.read(x, y);
                samples++;
                red += argb >> 16 & 0xFF;
                green += argb >> 8 & 0xFF;
                blue += argb & 0xFF;
                if (NetherCrossingScene.magenta(argb)) {
                    magenta++;
                }
            }
        }
        int mean = samples == 0 ? 0 : (int) (red / samples) << 16 | (int) (green / samples) << 8 | (int) (blue / samples);
        return new Sample(index, samples, magenta, mean);
    }

    private static boolean inside(int[][] outline, int x, int y) {
        double area = 0.0D;
        for (int index = 0; index < outline.length; index++) {
            int[] a = outline[index];
            int[] b = outline[(index + 1) % outline.length];
            area += (double) a[0] * b[1] - (double) b[0] * a[1];
        }
        double sign = Math.signum(area);
        for (int index = 0; index < outline.length; index++) {
            int[] a = outline[index];
            int[] b = outline[(index + 1) % outline.length];
            double cross = (double) (b[0] - a[0]) * (y - a[1]) - (double) (b[1] - a[1]) * (x - a[0]);
            if (cross * sign / Math.max(Math.hypot(b[0] - a[0], b[1] - a[1]), 1.0D) < MARGIN) {
                return false;
            }
        }
        return true;
    }

    private record Sample(int capture, int samples, int magenta, int mean) {
        boolean lost() {
            return samples == 0 || magenta > samples * LOST_SHARE;
        }

        /** Whether the aperture's mean colour moved more than {@link #STALE_CHANNEL} on any channel. */
        boolean differs(Sample other) {
            for (int shift = 0; shift <= 16; shift += 8) {
                if (Math.abs((mean >> shift & 0xFF) - (other.mean >> shift & 0xFF)) > STALE_CHANNEL) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public String toString() {
            return "capture=" + capture + " samples=" + samples + " magenta=" + magenta + " mean=#" + String.format("%06x", mean);
        }
    }

    private void pose(FabricSeamlessClient client, TestSingleplayerContext world) {
        teleport(world, POSE, 180.0F);
        client.waitFor(minecraft -> minecraft.player != null && minecraft.level != null && minecraft.level.dimension() == Level.OVERWORLD
            && minecraft.player.position().distanceTo(POSE) < 0.1D, TIMEOUT_TICKS);
        client.lookAt(180.0F, 0.0F);
        client.waitFor(minecraft -> PortalViewFixture.drawsView(minecraft, NetherCrossingScene.NETHER), TIMEOUT_TICKS);
        client.waitTicks(SHOW_TICKS);
    }

    private static void teleport(TestSingleplayerContext world, Vec3 position, float yaw) {
        world.getServer().runOnServer(server -> {
            ServerPlayer player = FabricConnection.of(world).getServerPlayer();
            player.getAbilities().flying = false;
            player.onUpdateAbilities();
            player.teleportTo(server.overworld(), position.x, position.y, position.z, Set.of(), yaw, 0.0F, false);
            player.setDeltaMovement(Vec3.ZERO);
        });
    }

    /** Magenta concrete north of the frame, filling everything the aperture can show from the pose. */
    private static void backdrop(ServerLevel level) {
        BlockState wall = NetherCrossingScene.wallBlock();
        for (int x = FRAME.getX() - 12; x <= FRAME.getX() + 13; x++) {
            for (int y = FRAME.getY() - 1; y <= FRAME.getY() + 14; y++) {
                level.setBlock(new BlockPos(x, y, BACKDROP_Z), wall, Block.UPDATE_CLIENTS);
            }
        }
    }

    /** The far portal's lowest cell, its axis, and the horizontal normal of its plane. */
    private record FarPortal(BlockPos min, Direction.Axis axis, Direction normal) {
        /** A block {@code lateral} cells along the portal and {@code up} above its lowest cell, {@code offset} cells off its plane. */
        BlockPos at(int lateral, int up, int offset) {
            Direction along = axis == Direction.Axis.X ? Direction.EAST : Direction.SOUTH;
            return min.relative(along, lateral).above(up).relative(normal, offset);
        }
    }

    private static FarPortal farPortal(MinecraftServer server) {
        WormholesModRuntime runtime = NativeClientViewAssertions.runtime(server);
        MinecraftPortal source = runtime.portals().at(server.overworld(), FRAME);
        assertTrue(source != null && source.getDestinationId() != null, "the lit frame has no destination portal");
        MinecraftPortal destination = runtime.portals().get(source.getDestinationId());
        assertTrue(destination != null, "the lit frame's destination portal is unknown");
        List<Vec3d> cells = destination.getGeometry().getBlockPositions();
        ServerLevel nether = server.getLevel(Level.NETHER);
        StringBuilder described = new StringBuilder();
        for (Vec3d cell : cells) {
            BlockPos block = BlockPos.containing(cell.x(), cell.y(), cell.z());
            described.append(' ').append(cell).append('=').append(nether.getBlockState(block).getBlock().getDescriptionId());
        }
        LOGGER.info("{} destination world={} origin={} cells{}", LINE, destination.getWorldKey(), destination.getOrigin(), described);
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        for (Vec3d cell : cells) {
            minX = Math.min(minX, (int) Math.floor(cell.x()));
            minY = Math.min(minY, (int) Math.floor(cell.y()));
            minZ = Math.min(minZ, (int) Math.floor(cell.z()));
            maxX = Math.max(maxX, (int) Math.floor(cell.x()));
        }
        Direction.Axis axis = maxX > minX ? Direction.Axis.X : Direction.Axis.Z;
        return new FarPortal(new BlockPos(minX, minY, minZ), axis, axis == Direction.Axis.X ? Direction.SOUTH : Direction.EAST);
    }

    private static void wall(ServerLevel nether, FarPortal far, int offset, BlockState state) {
        for (int lateral = -1; lateral <= 2; lateral++) {
            for (int up = 0; up <= 2; up++) {
                nether.setBlockAndUpdate(far.at(lateral, up, offset), state);
            }
        }
    }

    private static void door(ServerLevel nether, FarPortal far, int offset, boolean open) {
        BlockPos base = far.at(0, 0, offset + Integer.signum(offset));
        if (!nether.getBlockState(base).is(Blocks.OAK_DOOR)) {
            nether.setBlockAndUpdate(base.below(), Blocks.OBSIDIAN.defaultBlockState());
            BlockState lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, far.normal());
            nether.setBlock(base, lower, Block.UPDATE_ALL);
            nether.setBlock(base.above(), lower.setValue(DoorBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER),
                Block.UPDATE_ALL);
        }
        BlockState lower = nether.getBlockState(base);
        nether.setBlock(base, lower.setValue(DoorBlock.OPEN, open), Block.UPDATE_ALL);
        nether.setBlock(base.above(), nether.getBlockState(base.above()).setValue(DoorBlock.OPEN, open), Block.UPDATE_ALL);
        if (!open) {
            nether.setBlock(base.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            nether.setBlock(base, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
    }

    /** A sixteen-block cube off the portal plane, from three to eighteen cells out. */
    private static void cube(ServerLevel nether, FarPortal far, int offset, BlockState state) {
        int sign = Integer.signum(offset);
        for (int out = 3; out <= 18; out++) {
            for (int lateral = -7; lateral <= 8; lateral++) {
                for (int up = -2; up <= 13; up++) {
                    nether.setBlock(far.at(lateral, up, out * sign), state, Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    /** Abandons the client's view session the way a frame it cannot apply does, through its own tick as the sink. */
    private static final class ClientAbandon {
        private ClientAbandon() {
        }

        static void abandon() {
            try {
                WormholesClient owner = WormholesClient.instance();
                Field field = WormholesClient.class.getDeclaredField("tick");
                field.setAccessible(true);
                owner.session().abandon((ClientViewSession.Sink) field.get(owner));
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("could not reach the client view tick", failure);
            }
        }
    }

    /**
     * Fails every destination environment capture of the server's view scene, read reflectively: an in-flight one
     * completes exceptionally, an idle one goes through the capture's own failure path with its snapshot dropped.
     */
    private static final class EnvironmentFault {
        private EnvironmentFault() {
        }

        static int fail(MinecraftServer server) {
            try {
                Object service = WormholesModRuntime.forServer(server).clientViews();
                Object scene = invoke(field(service, "portals"), "scene");
                Object capture = field(scene, "environments");
                Method fail = null;
                for (Method method : capture.getClass().getDeclaredMethods()) {
                    if (method.getName().equals("fail") && method.getParameterCount() == 3) {
                        fail = method;
                    }
                }
                if (fail == null) {
                    throw new NoSuchMethodException("fail");
                }
                fail.setAccessible(true);
                int failed = 0;
                Constructor<?> request = fail.getParameterTypes()[0].getDeclaredConstructors()[0];
                request.setAccessible(true);
                synchronized (capture) {
                    for (Map.Entry<?, ?> entry : ((Map<?, ?>) field(capture, "states")).entrySet()) {
                        Object key = entry.getKey();
                        Object state = entry.getValue();
                        synchronized (state) {
                            CompletableFuture<?> pending = (CompletableFuture<?>) field(state, "pending");
                            IllegalStateException failure = new IllegalStateException("destination environment capture failed");
                            if (pending != null) {
                                pending.completeExceptionally(failure);
                            } else {
                                set(state, "snapshot", null);
                                Vec3d eye = new Vec3d(((Integer) field(state, "chunkX")) * 16 + 8, 64, ((Integer) field(state, "chunkZ")) * 16 + 8);
                                fail.invoke(capture, request.newInstance(field(key, "observer"), field(key, "parent"), field(key, "portal"),
                                    field(state, "world"), eye, field(state, "transform"), 0L), state, failure);
                            }
                            failed++;
                        }
                    }
                }
                return failed;
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("could not reach the environment capture", failure);
            }
        }

        private static Object field(Object owner, String name) throws ReflectiveOperationException {
            Field field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        }

        private static void set(Object owner, String name, Object value) throws ReflectiveOperationException {
            Field field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(owner, value);
        }

        private static Object invoke(Object owner, String name) throws ReflectiveOperationException {
            Method method = owner.getClass().getDeclaredMethod(name);
            method.setAccessible(true);
            return method.invoke(owner);
        }
    }

    private static final class IrisToggle {
        private IrisToggle() {
        }

        static boolean enabled() {
            try {
                Object config = Class.forName("net.irisshaders.iris.Iris").getMethod("getIrisConfig").invoke(null);
                return (Boolean) config.getClass().getMethod("areShadersEnabled").invoke(config);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException(failure);
            }
        }

        static void set(boolean enabled) {
            try {
                Class<?> iris = Class.forName("net.irisshaders.iris.Iris");
                Object config = iris.getMethod("getIrisConfig").invoke(null);
                config.getClass().getMethod("setShadersEnabled", boolean.class).invoke(config, enabled);
                iris.getMethod("reload").invoke(null);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException(failure);
            }
        }
    }

    /** The streamed renderer's per-view state, read reflectively: what decides whether a view draws. */
    static final class ViewState {
        private ViewState() {
        }

        static String describe() {
            try {
                ClientPortalRenderer renderer = ClientPortalRenderer.instance();
                StringBuilder out = new StringBuilder();
                out.append("frame=").append(get(renderer, "preparedFrame")).append(" path=").append(get(renderer, "streamedViewPath"))
                    .append(" shadingActive=").append(get(renderer, "shadingActive")).append(" shadedMaterials=").append(get(renderer, "shadedMaterials") != null)
                    .append(" visible=").append(((java.util.Collection<?>) get(renderer, "visible")).size())
                    .append(" retired=").append(invoke(get(renderer, "retiredMeshes"), "size"))
                    .append(" pendingBuilds=").append(get(renderer, "pendingBuilds"))
                    .append(" drawFailures=").append(get(renderer, "sectionDrawFailures"))
                    .append(" buildFailures=").append(get(renderer, "sectionBuildFailures"));
                Map<?, ?> portals = (Map<?, ?>) get(renderer, "portals");
                for (Object portal : portals.values()) {
                    Object scene = get(portal, "scene");
                    java.util.Collection<?> sections = ((Map<?, ?>) get(portal, "sections")).values();
                    int meshed = 0;
                    int failed = 0;
                    for (Object section : sections) {
                        if (!((Map<?, ?>) get(section, "layers")).isEmpty()) {
                            meshed++;
                        }
                        if ((Boolean) get(section, "failed")) {
                            failed++;
                        }
                    }
                    out.append(" | portal ").append(get(portal, "key")).append(" active=").append(get(portal, "active"))
                        .append(" failure=").append(get(portal, "failure")).append(" generation=").append(get(portal, "generation"))
                        .append(" rendered=").append(get(portal, "rendered")).append(" lastDraw=").append(get(portal, "lastDrawFrame"))
                        .append(" lastComposite=").append(get(portal, "lastCompositeFrame"))
                        .append(" sceneEnv=").append(invoke(scene, "environment") != null).append(" envRenderer=").append(get(portal, "environment") != null)
                        .append(" target=").append(get(portal, "target") != null).append(" aperture=").append(get(portal, "apertureMesh") != null)
                        .append(" sections=").append(sections.size()).append(" meshed=").append(meshed).append(" failed=").append(failed)
                        .append(" draw=").append(((List<?>) get(portal, "drawSections")).size())
                        .append(" dirty=").append(((java.util.Collection<?>) get(portal, "dirty")).size())
                        .append(" building=").append(((java.util.Collection<?>) get(portal, "building")).size())
                        .append(" sectionsVersion=").append(get(portal, "sectionsVersion")).append(" residency=").append(get(portal, "residency"))
                        .append(" styled=").append(get(portal, "styled")).append(" sceneClass=").append(scene.getClass().getSimpleName())
                        .append(" sceneSections=").append(invoke(scene, "sectionKeys") instanceof java.util.Collection<?> keys ? keys.size() : -1);
                }
                return out.toString();
            } catch (ReflectiveOperationException | RuntimeException failure) {
                return "state unreadable: " + failure;
            }
        }

        private static Object get(Object owner, String name) throws ReflectiveOperationException {
            Class<?> type = owner.getClass();
            while (type != null) {
                try {
                    Field field = type.getDeclaredField(name);
                    field.setAccessible(true);
                    return field.get(owner);
                } catch (NoSuchFieldException missing) {
                    type = type.getSuperclass();
                }
            }
            throw new NoSuchFieldException(name);
        }

        private static Object invoke(Object owner, String name) throws ReflectiveOperationException {
            Class<?> type = owner.getClass();
            while (type != null) {
                for (Method method : type.getDeclaredMethods()) {
                    if (method.getName().equals(name) && method.getParameterCount() == 0) {
                        method.setAccessible(true);
                        return method.invoke(owner);
                    }
                }
                type = type.getSuperclass();
            }
            for (Class<?> face : owner.getClass().getInterfaces()) {
                for (Method method : face.getMethods()) {
                    if (method.getName().equals(name) && method.getParameterCount() == 0) {
                        return method.invoke(owner);
                    }
                }
            }
            throw new NoSuchMethodException(name);
        }
    }
}
