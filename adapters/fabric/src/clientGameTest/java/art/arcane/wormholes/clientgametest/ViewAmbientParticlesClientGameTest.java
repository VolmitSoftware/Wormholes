package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.NETHER;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.OVERWORLD;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.SETTLE_TICKS;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.TIMEOUT_TICKS;

/**
 * A view from an Overworld plain into a basalt delta shows the delta's ash: the view's own particle engine takes white ash
 * from the destination biome, and the player's engine, under a sky with no ambient particles, takes none. Logs the animate
 * samples per view per tick. Skipped where views are stencil views, as only streamed views have their own particles. Run by
 * name: gametest.py ViewAmbientParticles.
 */
public final class ViewAmbientParticlesClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "WORMHOLES_VIEW_AMBIENT";
    private static final BlockPos SOURCE = new BlockPos(300, 100, 300);
    private static final BlockPos DELTA = new BlockPos(1200, 80, 1200);
    private static final int WINDOW_TICKS = 200;
    private static final String ASH = "WhiteAsh";

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enable();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            FabricConnection.of(world).waitForChunksDownload();
            context.waitFor(client -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            ViewIntegrityClientGameTest.options(context);
            context.runOnClient(client -> client.options.particles().set(ParticleStatus.ALL));
            ServerPlayer player = world.getServer().computeOnServer(server -> FabricConnection.of(world).getServerPlayer());
            world.getServer().runOnServer(server -> build(server, player));
            ViewIntegrityClientGameTest.Pose pose = PackEnvironmentClientGameTest.facing(SOURCE);
            PackEnvironmentClientGameTest.placeIn(context, world, Level.OVERWORLD, pose);
            context.waitFor(client -> ViewIntegrityClientGameTest.drawn(client, NETHER, SOURCE), TIMEOUT_TICKS);
            context.waitTicks(SETTLE_TICKS);
            boolean stencilViews = context.computeOnClient(client -> PortalBackends.decision().stencilViews());
            if (stencilViews) {
                LOGGER.info(LINE + "_SKIP views are stencil views on this backend; view particles exist only for streamed views");
                return;
            }
            context.runOnClient(client -> ParticleEmissions.start());
            context.waitTicks(WINDOW_TICKS);
            context.runOnClient(client -> ParticleEmissions.stop());
            long viewAsh = context.computeOnClient(client -> ParticleEmissions.count(true, ASH, null));
            long levelAsh = context.computeOnClient(client -> ParticleEmissions.count(false, ASH, null));
            long viewParticles = context.computeOnClient(client -> ParticleEmissions.count(true, "", null));
            int engines = context.computeOnClient(client -> ParticleEmissions.viewEngines());
            long viewSamples = context.computeOnClient(client -> ParticleEmissions.viewSamples());
            long levelSamples = context.computeOnClient(client -> ParticleEmissions.levelSamples());
            LOGGER.info(String.format(Locale.ROOT, "%s ticks=%d viewEngines=%d viewAsh=%d viewParticles=%d levelAsh=%d viewSamplesPerTick=%.1f"
                    + " levelSamplesPerTick=%.1f", LINE, WINDOW_TICKS, engines, viewAsh, viewParticles, levelAsh,
                viewSamples / (double) WINDOW_TICKS, levelSamples / (double) WINDOW_TICKS));
            if (viewAsh == 0L) {
                throw new AssertionError("the view into a basalt delta emitted no white ash in " + WINDOW_TICKS + " ticks");
            }
            if (levelAsh != 0L) {
                throw new AssertionError("the player's engine took " + levelAsh + " white ash under an Overworld sky");
            }
        }
        System.out.println(LINE + "_PASS");
    }

    private static void build(MinecraftServer server, ServerPlayer player) {
        ServerLevel overworld = server.overworld();
        ServerLevel nether = server.getLevel(Level.NETHER);
        ViewIntegrityClientGameTest.forceload(server, OVERWORLD, SOURCE.offset(-8, 0, -4), SOURCE.offset(10, 0, 12));
        ViewIntegrityClientGameTest.fill(overworld, SOURCE.offset(-6, 0, -1), SOURCE.offset(8, 8, 10), Blocks.AIR.defaultBlockState());
        ViewIntegrityClientGameTest.fill(overworld, SOURCE.offset(-6, -1, -1), SOURCE.offset(8, -1, 10), Blocks.GRASS_BLOCK.defaultBlockState());
        PackEnvironmentClientGameTest.wall(overworld, SOURCE);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "execute in " + OVERWORLD + " run fillbiome "
            + (SOURCE.getX() - 6) + " " + (SOURCE.getY() - 1) + " " + (SOURCE.getZ() - 1) + " " + (SOURCE.getX() + 8) + " "
            + (SOURCE.getY() + 8) + " " + (SOURCE.getZ() + 10) + " minecraft:plains");

        ViewIntegrityClientGameTest.forceload(server, NETHER, DELTA.offset(-16, 0, -40), DELTA.offset(16, 0, 8));
        ViewIntegrityClientGameTest.fill(nether, DELTA.offset(-12, 0, -32), DELTA.offset(14, 12, 6), Blocks.AIR.defaultBlockState());
        ViewIntegrityClientGameTest.fill(nether, DELTA.offset(-12, -1, -32), DELTA.offset(14, -1, 6), Blocks.BASALT.defaultBlockState());
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "execute in " + NETHER + " run fillbiome "
            + (DELTA.getX() - 12) + " " + (DELTA.getY() - 1) + " " + (DELTA.getZ() - 32) + " " + (DELTA.getX() + 14) + " "
            + (DELTA.getY() + 12) + " " + (DELTA.getZ() + 6) + " minecraft:basalt_deltas");
        if (!nether.getBiome(DELTA).is(Biomes.BASALT_DELTAS)) {
            throw new AssertionError("the destination is not a basalt delta");
        }
        if (!overworld.getBiome(SOURCE).is(Biomes.PLAINS)) {
            throw new AssertionError("the source is not a plain");
        }
        WormholesModRuntime runtime = runtime(server);
        PackEnvironmentClientGameTest.link(runtime, player, PackEnvironmentClientGameTest.portal(runtime, player, overworld, SOURCE),
            PackEnvironmentClientGameTest.portal(runtime, player, nether, DELTA));
    }
}
