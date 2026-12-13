package art.arcane.wormholes.clientgametest;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Records what the near side of a vanilla Nether pair does after the far frame is broken: portal state, presented aperture, walking in. */
public final class VanillaPairBreakClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "[pair-break]";
    private static final BlockPos FRAME = NetherCrossingScene.FRAME;
    private static final Vec3 POSE = new Vec3(FRAME.getX() + 1.0D, FRAME.getY(), FRAME.getZ() + 5.5D);
    private static final int TIMEOUT_TICKS = 1200;

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enableSeamless(true);
        try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
            FabricSeamlessClient client = new FabricSeamlessClient(context, FabricConnection.of(world));
            SeamlessScenario.join(client);
            SeamlessScenario.assertSeamlessNegotiated(client);
            NetherCrossingScene.options(context);
            NetherCrossingScene.build(client, world);
            world.getServer().runOnServer(server -> backdrop(server.overworld()));
            pose(client, world);
            client.waitFor(minecraft -> PortalViewFixture.drawsView(minecraft, NetherCrossingScene.NETHER), TIMEOUT_TICKS);
            client.waitTicks(40);
            record(client, world, "before");
            BlockPos broken = world.getServer().computeOnServer(VanillaPairBreakClientGameTest::breakFarFrame);
            LOGGER.info("{} far frame block {} set to netherrack", LINE, broken.toShortString());
            client.waitTicks(120);
            record(client, world, "after-break");
            client.waitTicks(200);
            record(client, world, "after-break-later");
            teleport(world, NetherCrossingScene.FRONT, 180.0F);
            client.waitTicks(10);
            client.holdForwardFor(40);
            client.waitTicks(200);
            String dimension = client.computeOnClient(minecraft -> minecraft.level.dimension().toString());
            String position = client.computeOnClient(minecraft -> minecraft.player.position().toString());
            LOGGER.info("{} walked into the near frame: dimension={} position={}", LINE, dimension, position);
        } finally {
            context.restoreDefaultGameOptions();
        }
        LOGGER.info("WORMHOLES_PAIR_BREAK_RECORDED");
    }

    private static BlockPos breakFarFrame(MinecraftServer server) {
        WormholesModRuntime runtime = NativeClientViewAssertions.runtime(server);
        MinecraftPortal source = runtime.portals().at(server.overworld(), FRAME);
        MinecraftPortal destination = runtime.portals().get(source.getDestinationId());
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        for (Vec3d cell : destination.getGeometry().getBlockPositions()) {
            minX = Math.min(minX, (int) Math.floor(cell.x()));
            minY = Math.min(minY, (int) Math.floor(cell.y()));
            minZ = Math.min(minZ, (int) Math.floor(cell.z()));
        }
        BlockPos below = new BlockPos(minX, minY - 1, minZ);
        server.getLevel(Level.NETHER).setBlockAndUpdate(below, Blocks.NETHERRACK.defaultBlockState());
        return below;
    }

    private void record(FabricSeamlessClient client, TestSingleplayerContext world, String phase) {
        String server = world.getServer().computeOnServer(VanillaPairBreakClientGameTest::serverState);
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        Path output = client.computeOnClient((Minecraft minecraft) -> minecraft.gameDirectory.toPath().resolve("screenshots/pair-break/" + phase + ".png"));
        client.runOnClient(minecraft -> {
            Consumer<FramebufferProbe> sink = captured::set;
            FramebufferProbe.capture(minecraft, output, sink);
        });
        client.waitFor(minecraft -> captured.get() != null, TIMEOUT_TICKS);
        int[][] outline = client.computeOnClient(minecraft -> PresentedAperture.outline(minecraft,
            PresentedAperture.corners(FRAME.getX(), FRAME.getY(), FRAME.getZ() + 0.5D, 2, 3)));
        String presented = outline == null ? "off-screen" : describe(PresentedAperture.count(captured.get(), outline, 4, NetherCrossingScene::magenta));
        boolean draws = client.computeOnClient(minecraft -> PortalViewFixture.drawsView(minecraft, NetherCrossingScene.NETHER));
        LOGGER.info("{} phase={} {} clientDrawsView={} apertureMagenta={} image={}", LINE, phase, server, draws, presented, output);
    }

    private static String describe(PresentedAperture.Count count) {
        return count.matched() + "/" + count.samples();
    }

    private static String serverState(MinecraftServer server) {
        WormholesModRuntime runtime = NativeClientViewAssertions.runtime(server);
        ServerLevel overworld = server.overworld();
        MinecraftPortal near = runtime.portals().at(overworld, FRAME);
        StringBuilder interior = new StringBuilder();
        for (BlockPos cell : List.of(FRAME, FRAME.above(), FRAME.above(2), FRAME.east(), FRAME.east().above(), FRAME.east().above(2))) {
            interior.append(overworld.getBlockState(cell).getBlock().getDescriptionId().replace("block.minecraft.", "")).append(',');
        }
        StringBuilder frame = new StringBuilder();
        for (BlockPos cell : List.of(FRAME.below(), FRAME.east().below(), FRAME.west(), FRAME.east(2), FRAME.above(3))) {
            frame.append(overworld.getBlockState(cell).getBlock().getDescriptionId().replace("block.minecraft.", "")).append(',');
        }
        return "nearPortal=" + (near != null) + " nearDestination=" + (near == null ? "-" : near.getDestinationId())
            + " nearInterior=" + interior + " nearFrame=" + frame;
    }

    private static void pose(FabricSeamlessClient client, TestSingleplayerContext world) {
        teleport(world, POSE, 180.0F);
        client.waitFor(minecraft -> minecraft.player != null && minecraft.player.position().distanceTo(POSE) < 0.1D, TIMEOUT_TICKS);
        client.lookAt(180.0F, 0.0F);
    }

    private static void teleport(TestSingleplayerContext world, Vec3 position, float yaw) {
        world.getServer().runOnServer(server -> {
            ServerPlayer player = FabricConnection.of(world).getServerPlayer();
            player.teleportTo(server.overworld(), position.x, position.y, position.z, Set.of(), yaw, 0.0F, false);
            player.setDeltaMovement(Vec3.ZERO);
        });
    }

    private static void backdrop(ServerLevel level) {
        BlockState wall = NetherCrossingScene.wallBlock();
        for (int x = FRAME.getX() - 12; x <= FRAME.getX() + 13; x++) {
            for (int y = FRAME.getY() - 1; y <= FRAME.getY() + 14; y++) {
                level.setBlock(new BlockPos(x, y, FRAME.getZ() - 6), wall, Block.UPDATE_CLIENTS);
            }
        }
    }
}
