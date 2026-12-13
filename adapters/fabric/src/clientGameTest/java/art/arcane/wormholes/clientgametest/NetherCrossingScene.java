package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.MinecraftDyedItems;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Set;
import java.util.function.Function;

import static art.arcane.wormholes.clientgametest.SeamlessScenario.assertTrue;

/**
 * A lit vanilla Nether frame on a floating stone platform in the Overworld and, ten chunks south of it, a magenta wall
 * the client loads at the owner's render distance before any crossing. Standing south of the frame looking south shows
 * the wall directly; standing in the Nether looking back through the linked frame shows it through the view.
 */
final class NetherCrossingScene {
    static final int RENDER_DISTANCE = 19;
    static final BlockPos FRAME = new BlockPos(0, 90, 0);
    static final int WALL_Z = 160;
    static final int WALL_MIN_X = -150;
    static final int WALL_MAX_X = 150;
    static final int WALL_MIN_Y = 95;
    static final int WALL_MAX_Y = 160;
    static final Vec3 FRONT = new Vec3(FRAME.getX() + 1.0D, FRAME.getY(), FRAME.getZ() + 3.5D);
    static final String OVERWORLD = "minecraft:overworld";
    static final String NETHER = "minecraft:the_nether";
    private static final int TIMEOUT_TICKS = 1200;
    private static final int CHUNK_TIMEOUT_TICKS = 3600;
    private static final int SETTLE_TICKS = 40;

    private NetherCrossingScene() {
    }

    static void options(ClientGameTestContext context) {
        context.runOnClient(minecraft -> {
            minecraft.options.setCameraType(CameraType.FIRST_PERSON);
            minecraft.options.fov().set(70);
            minecraft.options.bobView().set(false);
            minecraft.options.fovEffectScale().set(0.0D);
            minecraft.options.particles().set(ParticleStatus.MINIMAL);
            minecraft.options.cloudStatus().set(CloudStatus.OFF);
            minecraft.options.renderDistance().set(RENDER_DISTANCE);
            minecraft.options.broadcastOptions();
            if (!ClientGui.hudHidden(minecraft)) {
                ClientGui.toggleHud(minecraft);
            }
            ClientGui.clearToasts(minecraft);
        });
    }

    static void build(FabricSeamlessClient client, TestSingleplayerContext world) {
        world.getServer().runOnServer(server -> prepare(server, FabricConnection.of(world).getServerPlayer()));
        client.waitFor(minecraft -> minecraft.player != null && minecraft.player.position().distanceTo(FRONT) < 0.5D, TIMEOUT_TICKS);
        int waited = 0;
        while (world.getServer().computeOnServer(server -> server.getPlayerList().getViewDistance()) != RENDER_DISTANCE) {
            assertTrue(waited++ < TIMEOUT_TICKS, "the integrated server never took the client render distance " + RENDER_DISTANCE);
            client.waitTicks(1);
        }
        world.getServer().runOnServer(server -> wall(server.overworld()));
        waited = 0;
        while (!client.computeOnClient(NetherCrossingScene::wallReceived)) {
            if (waited++ >= CHUNK_TIMEOUT_TICKS) {
                String clientState = client.computeOnClient(NetherCrossingScene::clientWall);
                String serverState = world.getServer().computeOnServer(NetherCrossingScene::serverWall);
                assertTrue(false, "the client never received the far wall; client " + clientState + "; server " + serverState);
            }
            client.waitTicks(1);
        }
        FabricConnection.of(world).waitForChunksRender(false, CHUNK_TIMEOUT_TICKS);
        client.lookAt(180.0F, 0.0F);
        client.waitTicks(SETTLE_TICKS);
        world.getServer().runOnServer(server -> {
            ServerPlayer player = FabricConnection.of(world).getServerPlayer();
            BlockPos base = FRAME.below();
            InteractionResult result = player.gameMode.useItemOn(player, server.overworld(), player.getItemInHand(InteractionHand.MAIN_HAND),
                InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(base).add(0.0D, 0.5D, 0.0D), Direction.UP, base, false));
            assertTrue(result.consumesAction(), "flint and steel was not used on the obsidian frame: " + result);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        });
        waited = 0;
        while (!world.getServer().computeOnServer(server -> SeamlessWalkThrough.lit(server, FRAME))) {
            assertTrue(waited++ < TIMEOUT_TICKS, "the ignited Nether frame was never converted");
            client.waitTicks(1);
        }
        client.waitFor(minecraft -> PortalViewFixture.drawsView(minecraft, NETHER), TIMEOUT_TICKS);
        client.waitTicks(SETTLE_TICKS);
    }

    static boolean wallReceived(Minecraft minecraft) {
        if (minecraft.level == null) {
            return false;
        }
        BlockState wall = wallBlock();
        for (int x = WALL_MIN_X; x <= WALL_MAX_X; x += 30) {
            if (minecraft.level.getBlockState(new BlockPos(x, WALL_MAX_Y, WALL_Z)) != wall
                || minecraft.level.getBlockState(new BlockPos(x, WALL_MIN_Y, WALL_Z)) != wall) {
                return false;
            }
        }
        return true;
    }

    private static String clientWall(Minecraft minecraft) {
        if (minecraft.level == null || minecraft.player == null) {
            return "no level";
        }
        StringBuilder state = new StringBuilder("chunks=" + minecraft.level.getChunkSource().getLoadedChunksCount() + " player="
            + minecraft.player.blockPosition().toShortString() + " render=" + minecraft.options.getEffectiveRenderDistance());
        for (int x = WALL_MIN_X; x <= WALL_MAX_X; x += 30) {
            BlockPos top = new BlockPos(x, WALL_MAX_Y, WALL_Z);
            state.append(' ').append(x).append(':').append(minecraft.level.getChunkSource().hasChunk(top.getX() >> 4, top.getZ() >> 4) ? "loaded" : "absent")
                .append('/').append(minecraft.level.getBlockState(top).getBlock().getDescriptionId());
        }
        return state.toString();
    }

    private static String serverWall(MinecraftServer server) {
        ServerLevel level = server.overworld();
        StringBuilder state = new StringBuilder("viewDistance=" + server.getPlayerList().getViewDistance());
        for (int x = WALL_MIN_X; x <= WALL_MAX_X; x += 30) {
            BlockPos top = new BlockPos(x, WALL_MAX_Y, WALL_Z);
            state.append(' ').append(x).append(':').append(level.hasChunk(top.getX() >> 4, top.getZ() >> 4) ? "loaded" : "absent")
                .append('/').append(level.getBlockState(top).getBlock().getDescriptionId());
        }
        return state.toString();
    }

    /** Holds {@code key} until the player's client level changes to {@code destination}, then a few ticks more. */
    static int cross(ClientGameTestContext context, FabricSeamlessClient client, Function<Options, KeyMapping> key, ResourceKey<Level> destination) {
        int departure = client.computeOnClient(minecraft -> System.identityHashCode(minecraft.level));
        context.getInput().holdKey(key::apply);
        int ticks = 0;
        try {
            while (client.computeOnClient(minecraft -> System.identityHashCode(minecraft.level)) == departure) {
                assertTrue(ticks++ < TIMEOUT_TICKS, "the player never crossed into " + destination.identifier());
                client.waitTicks(1);
            }
            client.waitTicks(3);
        } finally {
            context.getInput().releaseKey(key::apply);
        }
        assertTrue(client.computeOnClient(minecraft -> minecraft.player.level().dimension() == destination && minecraft.level == minecraft.player.level()),
            "the crossing did not arrive in " + destination.identifier());
        client.runOnClient(minecraft -> minecraft.player.setDeltaMovement(Vec3.ZERO));
        return ticks;
    }

    static BlockState wallBlock() {
        return MinecraftDyedItems.concreteBlock(DyeColor.MAGENTA).defaultBlockState();
    }

    /** The wall's hue under any shading or exposure: blue well above green and red above it, where sky has red below green. */
    static boolean magenta(int argb) {
        int red = argb >> 16 & 0xFF;
        int green = argb >> 8 & 0xFF;
        int blue = argb & 0xFF;
        return red > green && blue > green + 30;
    }

    private static void prepare(MinecraftServer server, ServerPlayer player) {
        ServerLevel level = server.overworld();
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().flying = false;
        player.onUpdateAbilities();
        level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        PortalViewFixture.netherFrame(level, FRAME);
        player.teleportTo(level, FRONT.x, FRONT.y, FRONT.z, Set.of(), 180.0F, 0.0F, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FLINT_AND_STEEL));
    }

    private static void wall(ServerLevel level) {
        BlockState wall = wallBlock();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = WALL_MIN_X; x <= WALL_MAX_X; x++) {
            for (int y = WALL_MIN_Y; y <= WALL_MAX_Y; y++) {
                level.setBlock(cursor.set(x, y, WALL_Z), wall, Block.UPDATE_CLIENTS);
            }
        }
    }
}
