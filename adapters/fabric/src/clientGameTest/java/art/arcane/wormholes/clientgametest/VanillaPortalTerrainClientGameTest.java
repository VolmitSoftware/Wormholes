package art.arcane.wormholes.clientgametest;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.MinecraftPortal;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;
import static art.arcane.wormholes.clientgametest.SeamlessScenario.assertTrue;

/**
 * Vanilla Nether frames built on generated Overworld terrain and lit by the player with flint and steel, then walked
 * through and back: one frame along X whose Nether exit is generated, one along Z whose exit is an existing lit portal.
 */
public final class VanillaPortalTerrainClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String SEED = "6604913775242311946";
    static final int WIDTH = 2;
    static final int HEIGHT = 3;
    private static final int SEARCH_RADIUS = 96;
    private static final int SEARCH_STEP = 8;
    private static final int SECOND_SITE_OFFSET = 320;
    private static final int NETHER_SCALE = 8;
    private static final double LIGHT_DISTANCE = 2.5D;
    private static final double WALK_DISTANCE = 4.0D;
    private static final int LIGHT_TIMEOUT_TICKS = 600;
    private static final int SETTLE_TICKS = 40;
    private static final int CROSS_TIMEOUT_TICKS = 200;
    private static final int TIMEOUT_TICKS = 1200;

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enableSeamless(true);
        try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false)
            .adjustSettings(settings -> {
                settings.setSeed(SEED);
                settings.setAllowCommands(true);
            }).create()) {
            FabricSeamlessClient client = new FabricSeamlessClient(context, FabricConnection.of(world));
            SeamlessScenario.join(client);
            SeamlessScenario.assertSeamlessNegotiated(client);
            client.runOnClient(minecraft -> {
                minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                minecraft.options.pauseOnLostFocus = false;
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
            Site fresh = world.getServer().computeOnServer(server -> site(server.overworld(), "fresh-exit-x", List.of(spawn), true));
            walkThrough(context, client, world, fresh, null);
            Site existing = world.getServer().computeOnServer(server -> site(server.overworld(), "existing-exit-z", List.of(fresh.minimum().offset(SECOND_SITE_OFFSET, 0, 0),
                fresh.minimum().offset(-SECOND_SITE_OFFSET, 0, 0), fresh.minimum().offset(0, 0, SECOND_SITE_OFFSET), fresh.minimum().offset(0, 0, -SECOND_SITE_OFFSET)), false));
            Set<BlockPos> existingExit = world.getServer().computeOnServer(server -> vanillaExit(Objects.requireNonNull(server.getLevel(Level.NETHER)), existing));
            walkThrough(context, client, world, existing, existingExit);
            LOGGER.info("WORMHOLES_VANILLA_TERRAIN_PASS fresh={} existing={}", fresh.minimum().toShortString(), existing.minimum().toShortString());
        } finally {
            context.getInput().releaseKey(options -> options.keyUp);
            context.restoreDefaultGameOptions();
        }
    }

    private static void walkThrough(ClientGameTestContext context, FabricSeamlessClient client, TestSingleplayerContext world, Site site, Set<BlockPos> expectedExit) {
        Vec3 lightFrom = site.point(1.0D, 0.0D, 1.0D + LIGHT_DISTANCE);
        Vec3 target = site.point(0.5D, 0.0D, 0.5D);
        world.getServer().runOnServer(server -> {
            ServerPlayer player = FabricConnection.of(world).getServerPlayer();
            player.teleportTo(server.overworld(), lightFrom.x, lightFrom.y, lightFrom.z, Set.of(), site.yaw(), 0.0F, false);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FLINT_AND_STEEL));
        });
        client.waitFor(minecraft -> minecraft.player != null && minecraft.player.position().distanceTo(lightFrom) < 0.05D
            && minecraft.player.getMainHandItem().is(Items.FLINT_AND_STEEL), TIMEOUT_TICKS);
        client.waitForChunksRender();
        Vec3 eye = lightFrom.add(0.0D, client.computeOnClient(minecraft -> (double) minecraft.player.getEyeHeight()), 0.0D);
        client.lookAt(yaw(target.subtract(eye)), pitch(target.subtract(eye)));
        BlockPos base = site.cell(0, -1, 0);
        client.waitFor(minecraft -> minecraft.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
            && hit.getBlockPos().equals(base) && hit.getDirection() == Direction.UP, TIMEOUT_TICKS);
        context.getInput().pressKey(options -> options.keyUse);
        int waited = 0;
        while (!world.getServer().computeOnServer(server -> lit(server, site))) {
            assertTrue(waited++ < LIGHT_TIMEOUT_TICKS, site.label() + ": the lit frame on generated terrain was never replaced; "
                + world.getServer().computeOnServer(server -> describe(server.overworld(), site)));
            client.waitTicks(1);
        }
        Set<BlockPos> exit = world.getServer().computeOnServer(server -> exitCells(server, site));
        if (expectedExit != null) {
            assertTrue(exit.equals(expectedExit), site.label() + ": paired with " + exit + " instead of the existing Nether portal " + expectedExit);
        }
        String blocked = world.getServer().computeOnServer(server -> blockedExit(server, site));
        assertTrue(blocked.isEmpty(), site.label() + ": the Nether exit has solid cells in front of or behind its aperture: " + blocked);
        client.waitTicks(SETTLE_TICKS);
        Vec3 start = site.point(1.0D, 0.0D, 1.0D + WALK_DISTANCE);
        world.getServer().runOnServer(server -> {
            ServerPlayer player = FabricConnection.of(world).getServerPlayer();
            player.teleportTo(server.overworld(), start.x, start.y, start.z, Set.of(), site.yaw(), 0.0F, false);
        });
        client.waitFor(minecraft -> minecraft.player.position().distanceTo(start) < 0.05D, TIMEOUT_TICKS);
        client.lookAt(site.yaw(), 0.0F);
        client.waitTicks(5);
        client.runOnClient(minecraft -> TravelTap.reset());
        int forward = cross(client, world, Level.NETHER, site.label() + " into the Nether");
        client.lookAt(client.computeOnClient(minecraft -> minecraft.player.getYRot() + 180.0F), 0.0F);
        client.waitTicks(5);
        int back = cross(client, world, Level.OVERWORLD, site.label() + " back to the Overworld");
        assertTrue(!TravelTap.loadingScreenShown() && !TravelTap.clientUnloaded(), site.label() + ": crossing showed a loading screen or unloaded the client");
        LOGGER.info("[vanilla-terrain {}] frame {} exit {} crossed in {} ticks, back in {} ticks", site.label(), site.minimum().toShortString(), exit, forward, back);
    }

    private static int cross(FabricSeamlessClient client, TestSingleplayerContext world, ResourceKey<Level> destination, String label) {
        int ticks = 0;
        client.holdForward();
        try {
            while (client.computeOnClient(minecraft -> minecraft.player.level().dimension()) != destination) {
                if (ticks++ >= CROSS_TIMEOUT_TICKS) {
                    String position = client.computeOnClient(minecraft -> minecraft.player.level().dimension().identifier() + " " + minecraft.player.position());
                    assertTrue(false, label + ": no crossing within " + CROSS_TIMEOUT_TICKS + " ticks of walking; player at " + position);
                }
                client.waitTicks(1);
            }
            client.waitTicks(3);
        } finally {
            client.releaseForward();
        }
        client.waitFor(minecraft -> minecraft.level == minecraft.player.level(), TIMEOUT_TICKS);
        int confirm = 0;
        while (!world.getServer().computeOnServer(server -> FabricConnection.of(world).getServerPlayer().level().dimension() == destination)) {
            assertTrue(confirm++ < TIMEOUT_TICKS, label + ": the server never moved the player");
            client.waitTicks(1);
        }
        return ticks;
    }

    /** A dry, roughly level spot near one of {@code origins}, with the frame's bottom row set into the ground the way a player builds it. */
    static Site site(ServerLevel level, String label, List<BlockPos> origins, boolean alongX) {
        for (BlockPos from : origins) {
            Site found = site(level, label, from, alongX);
            if (found != null) {
                build(level, found);
                return found;
            }
        }
        throw new AssertionError(label + ": no dry land within " + SEARCH_RADIUS + " blocks of " + origins);
    }

    private static Site site(ServerLevel level, String label, BlockPos from, boolean alongX) {
        for (int radius = 0; radius <= SEARCH_RADIUS; radius += SEARCH_STEP) {
            for (int dx = -radius; dx <= radius; dx += SEARCH_STEP) {
                for (int dz = -radius; dz <= radius; dz += SEARCH_STEP) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue;
                    }
                    int x = from.getX() + dx;
                    int z = from.getZ() + dz;
                    int y = surface(level, x, z);
                    Site site = new Site(label, new BlockPos(x, y, z), alongX);
                    if (suitable(level, site)) {
                        return site;
                    }
                }
            }
        }
        return null;
    }

    /** Generates the column's chunk first: the level reports the minimum height for a chunk that is not loaded. */
    private static int surface(ServerLevel level, int x, int z) {
        level.getChunk(x >> 4, z >> 4);
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
    }

    private static boolean suitable(ServerLevel level, Site site) {
        for (int along = -1; along <= WIDTH; along++) {
            for (int normal = -3; normal <= 6; normal++) {
                BlockPos ground = site.cell(along, -1, normal);
                int surface = surface(level, ground.getX(), ground.getZ());
                BlockState state = level.getBlockState(ground);
                if (Math.abs(surface - site.minimum().getY()) > 1 || !state.getFluidState().isEmpty() || !state.isCollisionShapeFullBlock(level, ground)) {
                    return false;
                }
            }
        }
        return true;
    }

    static void build(ServerLevel level, Site site) {
        BlockState ground = level.getBlockState(site.cell(0, -1, 2));
        for (int along = -1; along <= WIDTH; along++) {
            for (int normal = -3; normal <= 6; normal++) {
                BlockPos below = site.cell(along, -1, normal);
                if (!level.getBlockState(below).isCollisionShapeFullBlock(level, below)) {
                    level.setBlockAndUpdate(below, ground);
                }
                for (int up = 0; up <= HEIGHT; up++) {
                    level.setBlockAndUpdate(site.cell(along, up, normal), Blocks.AIR.defaultBlockState());
                }
            }
        }
        for (int along = -1; along <= WIDTH; along++) {
            level.setBlockAndUpdate(site.cell(along, -1, 0), Blocks.OBSIDIAN.defaultBlockState());
            level.setBlockAndUpdate(site.cell(along, HEIGHT, 0), Blocks.OBSIDIAN.defaultBlockState());
        }
        for (int up = 0; up < HEIGHT; up++) {
            level.setBlockAndUpdate(site.cell(-1, up, 0), Blocks.OBSIDIAN.defaultBlockState());
            level.setBlockAndUpdate(site.cell(WIDTH, up, 0), Blocks.OBSIDIAN.defaultBlockState());
        }
    }

    /** A lit vanilla portal in the Nether where the site maps, carved into the terrain the way vanilla generates one. */
    private static Set<BlockPos> vanillaExit(ServerLevel nether, Site site) {
        int y = Math.clamp(site.minimum().getY(), 40, 100);
        Site exit = new Site(site.label() + "-nether", new BlockPos(Math.floorDiv(site.minimum().getX(), NETHER_SCALE), y,
            Math.floorDiv(site.minimum().getZ(), NETHER_SCALE)), site.alongX());
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (int along = -2; along <= WIDTH + 1; along++) {
            for (int normal = -2; normal <= 2; normal++) {
                nether.setBlock(exit.cell(along, -1, normal), Blocks.NETHERRACK.defaultBlockState(), flags);
                for (int up = 0; up <= HEIGHT + 1; up++) {
                    nether.setBlock(exit.cell(along, up, normal), Blocks.AIR.defaultBlockState(), flags);
                }
            }
        }
        for (int along = -1; along <= WIDTH; along++) {
            nether.setBlock(exit.cell(along, -1, 0), Blocks.OBSIDIAN.defaultBlockState(), flags);
            nether.setBlock(exit.cell(along, HEIGHT, 0), Blocks.OBSIDIAN.defaultBlockState(), flags);
        }
        for (int up = 0; up < HEIGHT; up++) {
            nether.setBlock(exit.cell(-1, up, 0), Blocks.OBSIDIAN.defaultBlockState(), flags);
            nether.setBlock(exit.cell(WIDTH, up, 0), Blocks.OBSIDIAN.defaultBlockState(), flags);
        }
        BlockState portal = Blocks.NETHER_PORTAL.defaultBlockState().setValue(NetherPortalBlock.AXIS, site.alongX() ? Direction.Axis.X : Direction.Axis.Z);
        Set<BlockPos> cells = new HashSet<>();
        for (int along = 0; along < WIDTH; along++) {
            for (int up = 0; up < HEIGHT; up++) {
                BlockPos cell = exit.cell(along, up, 0);
                nether.setBlock(cell, portal, flags);
                cells.add(cell);
            }
        }
        return Set.copyOf(cells);
    }

    static boolean lit(MinecraftServer server, Site site) {
        MinecraftPortal portal = runtime(server).portals().at(server.overworld(), site.minimum());
        return portal != null && portal.isManaged() && portal.getDestinationId() != null;
    }

    private static MinecraftPortal exit(MinecraftServer server, Site site) {
        MinecraftPortal source = Objects.requireNonNull(runtime(server).portals().at(server.overworld(), site.minimum()));
        MinecraftPortal destination = Objects.requireNonNull(runtime(server).portals().get(source.getDestinationId()), site.label() + ": missing exit");
        assertTrue(Level.NETHER.identifier().toString().equals(destination.getWorldKey()), site.label() + ": exit is not in the Nether");
        return destination;
    }

    private static Set<BlockPos> exitCells(MinecraftServer server, Site site) {
        Set<BlockPos> cells = new HashSet<>();
        for (Vec3d cell : exit(server, site).getBuiltGeometry().getBlockPositions()) {
            cells.add(BlockPos.containing(cell.x(), cell.y(), cell.z()));
        }
        return Set.copyOf(cells);
    }

    private static String blockedExit(MinecraftServer server, Site site) {
        ServerLevel nether = Objects.requireNonNull(server.getLevel(Level.NETHER));
        Set<BlockPos> cells = exitCells(server, site);
        boolean alongX = cells.stream().map(BlockPos::getX).distinct().count() > 1;
        int bottom = cells.stream().mapToInt(BlockPos::getY).min().orElseThrow();
        StringBuilder blocked = new StringBuilder();
        for (BlockPos cell : cells) {
            if (cell.getY() > bottom + 1) {
                continue;
            }
            for (BlockPos side : List.of(alongX ? cell.north() : cell.west(), alongX ? cell.south() : cell.east())) {
                if (!cells.contains(side) && !nether.getBlockState(side).getCollisionShape(nether, side).isEmpty()) {
                    blocked.append(' ').append(side.toShortString()).append('=').append(nether.getBlockState(side).getBlock().getDescriptionId());
                }
            }
        }
        return blocked.toString().trim();
    }

    private static String describe(ServerLevel level, Site site) {
        StringBuilder state = new StringBuilder("frame " + site.minimum().toShortString() + " interior");
        for (int along = 0; along < WIDTH; along++) {
            for (int up = 0; up < HEIGHT; up++) {
                BlockPos cell = site.cell(along, up, 0);
                state.append(' ').append(cell.toShortString()).append('=').append(level.getBlockState(cell).getBlock().getDescriptionId());
            }
        }
        return state.toString();
    }

    private static float yaw(Vec3 direction) {
        return (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
    }

    private static float pitch(Vec3 direction) {
        return (float) -Math.toDegrees(Math.atan2(direction.y, Math.sqrt(direction.x * direction.x + direction.z * direction.z)));
    }

    /** Interior cells span along 0..WIDTH-1 and up 0..HEIGHT-1 in the plane normal = 0; the player approaches from normal > 0. */
    record Site(String label, BlockPos minimum, boolean alongX) {
        BlockPos cell(int along, int up, int normal) {
            return alongX ? minimum.offset(along, up, normal) : minimum.offset(normal, up, along);
        }

        Vec3 point(double along, double up, double normal) {
            return alongX ? Vec3.atLowerCornerOf(minimum).add(along, up, normal) : Vec3.atLowerCornerOf(minimum).add(normal, up, along);
        }

        float yaw() {
            return alongX ? 180.0F : 90.0F;
        }
    }
}
