package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.portal.DimensionalPortalKind;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.SETTLE_TICKS;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.TIMEOUT_TICKS;

/**
 * A vanilla End portal frame filled with eyes in the Overworld, converted to a Wormholes portal into the real End arrival and
 * seen from above through its horizontal aperture: the pack-shaded view must match direct sight in the End from the mapped
 * camera, at a near and a steep pose. Both views are captured before the arrival is removed for direct sight.
 */
public final class PackEndArrivalClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "WORMHOLES_PACK_END";
    private static final String END = "minecraft:the_end";
    private static final BlockPos MINIMUM = new BlockPos(40, 70, 40);
    private static final ViewIntegrityClientGameTest.Pose NEAR = new ViewIntegrityClientGameTest.Pose(new Vec3(41.5D, 74.0D, 46.5D), 180.0F, 35.0F);
    private static final ViewIntegrityClientGameTest.Pose STEEP = new ViewIntegrityClientGameTest.Pose(new Vec3(41.5D, 73.5D, 43.8D), 180.0F, 60.0F);

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!PackViewTap.supported()) {
            System.out.println(LINE + "_SKIPPED");
            return;
        }
        ClientViewTestConfig.enable();
        try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
            FabricConnection.of(world).waitForChunksDownload();
            context.waitFor(client -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            ViewIntegrityClientGameTest.options(context);
            Path output = context.computeOnClient(client -> client.gameDirectory.toPath().resolve("screenshots").resolve("pack-end"));
            world.getServer().runOnServer(server -> {
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 6000");
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "gamerule doDaylightCycle false");
                build(server);
            });
            String eye = world.getServer().computeOnServer(PackEndArrivalClientGameTest::insertLastEye);
            LOGGER.info("{} eye {}", LINE, eye);
            String conversion = null;
            for (int tick = 0; tick < TIMEOUT_TICKS && conversion == null; tick += 10) {
                context.waitTicks(10);
                conversion = world.getServer().computeOnServer(PackEndArrivalClientGameTest::converted);
            }
            if (conversion == null) {
                throw new AssertionError("the End portal was not converted");
            }
            LOGGER.info("{} conversion {}", LINE, conversion);
            ViewIntegrityClientGameTest.Pose[] poses = {NEAR, STEEP};
            String[] names = {"near", "steep"};
            FramebufferProbe[] views = new FramebufferProbe[poses.length];
            ViewIntegrityClientGameTest.Pose[] mapped = new ViewIntegrityClientGameTest.Pose[poses.length];
            int[][][] apertures = new int[poses.length][][];
            context.runOnClient(client -> PackViewTap.enable(true));
            for (int index = 0; index < poses.length; index++) {
                ViewIntegrityClientGameTest.Pose pose = poses[index];
                fly(context, world, Level.OVERWORLD, pose);
                FabricConnection.of(world).waitForChunksRender();
                context.waitFor(client -> ViewGeometry.view(client, END, centre()) != null, TIMEOUT_TICKS);
                context.waitTicks(SETTLE_TICKS * 2);
                ViewGeometry.Mapping mapping = context.computeOnClient(client -> ViewGeometry.Mapping.of(ViewGeometry.view(client, END, centre())));
                mapped[index] = ViewIntegrityClientGameTest.through(mapping, pose);
                apertures[index] = context.computeOnClient(PackEndArrivalClientGameTest::outline);
                views[index] = ViewIntegrityClientGameTest.capture(context, pose, output.resolve(names[index] + "-pack.png"));                LOGGER.info("{} {} pose={} mapped={} pack {} {}", LINE, names[index], pose, mapped[index], context.computeOnClient(client -> counters()),
                    context.computeOnClient(client -> PackViewTap.diagnostics()));
            }
            context.runOnClient(client -> PackViewTap.enable(false));
            if (!world.getServer().computeOnServer(PackEndArrivalClientGameTest::removeArrival)) {
                throw new AssertionError("the End arrival could not be removed for direct sight");
            }
            List<String> failures = new ArrayList<>();
            for (int index = 0; index < poses.length; index++) {
                fly(context, world, Level.END, mapped[index]);
                FabricConnection.of(world).waitForChunksRender();
                context.waitTicks(SETTLE_TICKS * 2);
                FramebufferProbe direct = ViewIntegrityClientGameTest.capture(context, mapped[index], output.resolve(names[index] + "-end-direct.png"));
                failures.addAll(PackEnvironmentClientGameTest.compare("end-" + names[index], views[index], direct, apertures[index]));
            }
            if (!failures.isEmpty()) {
                throw new AssertionError("the pack-shaded End view does not match direct sight: " + String.join("; ", failures));
            }
        } finally {
            context.runOnClient(client -> PackViewTap.enable(false));
        }
        System.out.println(LINE + "_PASS");
    }

    private static Vec3 centre() {
        return new Vec3(MINIMUM.getX() + 1.5D, MINIMUM.getY() + 0.75D, MINIMUM.getZ() + 1.5D);
    }

    /** The horizontal three-by-three aperture on screen, at the height of the portal plane. */
    private static int[][] outline(Minecraft client) {
        double y = centre().y;
        Vec3[] corners = {new Vec3(MINIMUM.getX(), y, MINIMUM.getZ()), new Vec3(MINIMUM.getX() + 3.0D, y, MINIMUM.getZ()),
            new Vec3(MINIMUM.getX() + 3.0D, y, MINIMUM.getZ() + 3.0D), new Vec3(MINIMUM.getX(), y, MINIMUM.getZ() + 3.0D)};
        int[][] outline = new int[corners.length][];
        for (int index = 0; index < corners.length; index++) {
            outline[index] = ViewGeometry.screen(client, corners[index]);
            if (outline[index] == null) {
                throw new AssertionError("the End aperture corner " + corners[index] + " is off screen");
            }
        }
        return outline;
    }

    /** Removes the End arrival, whose own view back to the Overworld would otherwise fill the aperture seen from the mapped pose. */
    private static boolean removeArrival(MinecraftServer server) {
        WormholesModRuntime runtime = runtime(server);
        MinecraftPortal source = runtime.portals().at(server.overworld(), MINIMUM);
        return source != null && source.getDestinationId() != null && runtime.portals().remove(source.getDestinationId());
    }

    private static String counters() {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        return renderer.debugLine() + " proof=" + renderer.nativeProof();
    }

    private static void build(MinecraftServer server) {
        ServerLevel level = server.overworld();
        ViewIntegrityClientGameTest.fill(level, MINIMUM.offset(-6, -1, -6), MINIMUM.offset(8, -1, 12), Blocks.STONE.defaultBlockState());
        ViewIntegrityClientGameTest.fill(level, MINIMUM.offset(-6, 0, -6), MINIMUM.offset(8, 12, 12), Blocks.AIR.defaultBlockState());
        for (int n = 0; n < 3; n++) {
            frame(level, MINIMUM.offset(n, 0, -1), Direction.SOUTH, true);
            frame(level, MINIMUM.offset(n, 0, 3), Direction.NORTH, true);
            frame(level, MINIMUM.offset(-1, 0, n), Direction.EAST, true);
            frame(level, MINIMUM.offset(3, 0, n), Direction.WEST, n != 1);
        }
    }

    private static void frame(ServerLevel level, BlockPos position, Direction facing, boolean eye) {
        level.setBlockAndUpdate(position, Blocks.END_PORTAL_FRAME.defaultBlockState().setValue(EndPortalFrameBlock.FACING, facing)
            .setValue(EndPortalFrameBlock.HAS_EYE, eye));
    }

    private static String insertLastEye(MinecraftServer server) {
        ServerPlayer player = server.getPlayerList().getPlayers().getFirst();
        player.setGameMode(GameType.CREATIVE);
        ServerLevel level = server.overworld();
        BlockPos last = MINIMUM.offset(3, 0, 1);
        player.teleportTo(level, MINIMUM.getX() + 5.5D, MINIMUM.getY(), MINIMUM.getZ() + 1.5D, Set.of(), 90.0F, 40.0F, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.ENDER_EYE));
        InteractionResult result = player.gameMode.useItemOn(player, level, player.getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND,
            new BlockHitResult(new Vec3(last.getX() + 0.5D, last.getY() + 0.8125D, last.getZ() + 0.5D), Direction.UP, last, false));
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        return "result=" + result + " interior=" + level.getBlockState(MINIMUM);
    }

    private static String converted(MinecraftServer server) {
        WormholesModRuntime runtime = runtime(server);
        MinecraftPortal source = runtime.portals().at(server.overworld(), MINIMUM);
        if (source == null || source.getDimensionalKind() != DimensionalPortalKind.END_SOURCE || source.getDestinationId() == null) {
            return null;
        }
        MinecraftPortal arrival = runtime.portals().get(source.getDestinationId());
        if (arrival == null) {
            return null;
        }
        return "source origin=" + source.getOrigin() + " normal=" + source.getFrame().getNormal() + " projection=" + source.getProjectionMode()
            + " | arrival origin=" + arrival.getOrigin() + " normal=" + arrival.getFrame().getNormal() + " kind=" + arrival.getDimensionalKind()
            + " projection=" + arrival.getProjectionMode() + " world=" + arrival.getWorldKey() + " cells=" + arrival.getBuiltGeometry().getBlockPositions()
            + " twoWay=" + runtime.configuration().settings().getMain().twoWayEndPortals;
    }

    private static void fly(ClientGameTestContext context, TestSingleplayerContext world, net.minecraft.resources.ResourceKey<Level> dimension,
                            ViewIntegrityClientGameTest.Pose pose) {
        world.getServer().runOnServer(server -> {
            ServerPlayer player = FabricConnection.of(world).getServerPlayer();
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
            player.teleportTo(server.getLevel(dimension), pose.eye().x, pose.eye().y - ViewIntegrityClientGameTest.EYE_HEIGHT, pose.eye().z, Set.of(),
                pose.yaw(), pose.pitch(), false);
        });
        context.waitFor(client -> client.level != null && client.level.dimension() == dimension && client.player != null
            && client.player.position().distanceTo(pose.eye().subtract(0.0D, ViewIntegrityClientGameTest.EYE_HEIGHT, 0.0D)) < 0.05D, TIMEOUT_TICKS);
        context.runOnClient(client -> {
            client.player.getAbilities().flying = true;
            ViewIntegrityClientGameTest.apply(client, pose);
        });
        context.getInput().lookAt(pose.yaw(), pose.pitch());
    }
}
