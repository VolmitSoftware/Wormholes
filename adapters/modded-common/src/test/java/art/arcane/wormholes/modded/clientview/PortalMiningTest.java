package art.arcane.wormholes.modded.clientview;

import java.util.UUID;

import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.seamless.RemoteRoute;
import art.arcane.wormholes.modded.seamless.RemoteViewerConnection;
import art.arcane.wormholes.modded.seamless.RouteWindow;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.render.client.session.ClientViewTravel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.Test;

import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.*;

public class PortalMiningTest extends MinecraftTestBase {
    private static final BlockPos BLOCK = new BlockPos(70, 64, 70);
    private final ServerLevel world = mock(ServerLevel.class);
    private final RemoteRoute route = new RemoteRoute(new RemoteRoute.Key(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        world, Vec3d.ZERO, new RouteWindow(4, 4, 2), 1);
    private final BlockState stone = mock(BlockState.class);
    private final TravelMessage.PortalUse target = new TravelMessage.PortalUse(UUID.randomUUID(), 1, false, BLOCK.asLong());
    private final PortalPick pick;
    private final MinecraftClientViewService.InteractionHook allow = (player, hand, hit, attack) -> InteractionResult.PASS;

    public PortalMiningTest() {
        route.opened(true);
        route.viewer(mock(RemoteViewerConnection.class));
        route.stream().markDelivered(net.minecraft.world.level.ChunkPos.pack(4, 4));
        when(world.isInWorldBounds(BLOCK)).thenReturn(true);
        when(world.hasChunkAt(BLOCK)).thenReturn(true);
        var arm = mock(TravelMessage.TravelBegin.class);
        when(arm.sourceToDestination()).thenReturn(Similarity.IDENTITY);
        pick = new PortalPick(arm, Vec3d.ZERO, new BlockHitResult(Vec3.atCenterOf(BLOCK), Direction.NORTH, BLOCK, false));
        var border = mock(WorldBorder.class);
        when(world.getWorldBorder()).thenReturn(border);
        when(border.isWithinBounds(BLOCK)).thenReturn(true);
        when(world.getBlockState(BLOCK)).thenReturn(stone);
        when(stone.getDestroyProgress(any(), eq(world), eq(BLOCK))).thenReturn(0.5F);
    }

    private final class Miner {
        final ServerPlayer actor = mock(ServerPlayer.class);
        final ServerPlayerGameMode mode = mock(ServerPlayerGameMode.class);
        final ClientViewTravel<?> session = mock(ClientViewTravel.class);
        final PortalMining mining = new PortalMining();
        final ServerLevel home = mock(ServerLevel.class);

        Miner() throws Exception {
            var field = ServerPlayer.class.getField("gameMode");
            field.setAccessible(true);
            field.set(actor, mode);
            when(mode.getGameModeForPlayer()).thenReturn(GameType.SURVIVAL);
            when(actor.getInventory()).thenReturn(mock(Inventory.class));
            when(actor.level()).thenReturn(home);
            when(actor.position()).thenReturn(Vec3.ZERO);
            when(actor.getEyePosition()).thenReturn(new Vec3(0, 1.62, 0));
            when(actor.getBoundingBox()).thenReturn(new net.minecraft.world.phys.AABB(0, 0, 0, 1, 2, 1));
            var tool = mock(ItemStack.class);
            when(tool.copy()).thenReturn(tool);
            when(tool.canDestroyBlock(stone, world, BLOCK, actor)).thenReturn(true);
            when(actor.getMainHandItem()).thenReturn(tool);
            when(mode.destroyBlock(BLOCK)).thenAnswer(call -> {
                when(world.getBlockState(BLOCK)).thenReturn(Blocks.AIR.defaultBlockState());
                return true;
            });
            mining.input(session, new TravelMessage.PortalAction(target, 1, 0, TravelMessage.Input.START), 0);
        }

        void hold(int tick, int sequence) {
            mining.input(session, new TravelMessage.PortalAction(target, 1, sequence, TravelMessage.Input.HOLD), tick);
        }

        void tick(int tick) {
            mining.tick(session, actor, tick, allow, ignored -> new PortalPick.Target(route, pick));
        }
    }

    @Test
    public void repeatedHoldsAndConcurrentMinersCannotDoubleBreak() throws Exception {
        Miner first = new Miner();
        Miner second = new Miner();
        first.tick(0);
        second.tick(0);
        first.hold(0, 1);
        first.hold(0, 2);
        first.tick(0);
        verify(first.mode, never()).destroyBlock(BLOCK);
        first.hold(1, 3);
        second.hold(1, 1);
        first.tick(1);
        second.tick(1);
        first.hold(2, 4);
        first.tick(2);
        verify(first.mode).destroyBlock(BLOCK);
        verify(route.viewer()).send(argThat(p -> p instanceof ClientboundBlockUpdatePacket update
            && update.getPos().equals(BLOCK) && update.getBlockState().isAir()));
        verify(second.mode, never()).destroyBlock(BLOCK);
        verify(first.session).sendTravel(isA(TravelMessage.BlockBroken.class));
        verify(second.session, never()).sendTravel(isA(TravelMessage.BlockBroken.class));
        verify(second.session).sendTravel(new TravelMessage.BreakProgress(1, -1));
    }

    @Test
    public void refusedBreakClearsProgressWithoutShattering() throws Exception {
        Miner denied = new Miner();
        doReturn(false).when(denied.mode).destroyBlock(BLOCK);
        denied.tick(0);
        denied.hold(1, 1);
        denied.tick(1);
        verify(denied.mode).destroyBlock(BLOCK);
        verify(route.viewer()).send(argThat(p -> p instanceof ClientboundBlockUpdatePacket update
            && update.getPos().equals(BLOCK) && update.getBlockState() == stone));
        verify(denied.session).sendTravel(new TravelMessage.BreakProgress(1, -1));
        verify(denied.session, never()).sendTravel(isA(TravelMessage.BlockBroken.class));
    }

    @Test
    public void missingRouteAndChangedToolStopProgress() throws Exception {
        Miner stale = new Miner();
        stale.tick(0);
        stale.hold(1, 1);
        stale.mining.tick(stale.session, stale.actor, 1, allow, ignored -> null);
        stale.hold(2, 2);
        stale.tick(2);
        verify(stale.mode, never()).destroyBlock(BLOCK);
        verify(stale.session).sendTravel(new TravelMessage.BreakProgress(1, -1));
        Miner switched = new Miner();
        switched.tick(0);
        when(switched.actor.getInventory().getSelectedSlot()).thenReturn(1);
        switched.hold(1, 1);
        switched.tick(1);
        verify(switched.mode, never()).destroyBlock(BLOCK);
        verify(switched.session).sendTravel(new TravelMessage.BreakProgress(1, -1));
    }

    @Test
    public void crossingAndTimeoutClearTheRemoteCracks() throws Exception {
        Miner crossed = new Miner();
        crossed.tick(0);
        crossed.mining.cancel(crossed.session);
        crossed.hold(1, 1);
        crossed.tick(1);
        verify(crossed.mode, never()).destroyBlock(BLOCK);
        verify(world).destroyBlockProgress(crossed.actor.getId(), BLOCK, -1);
        Miner expired = new Miner();
        expired.tick(0);
        expired.tick(6);
        expired.hold(7, 1);
        expired.tick(7);
        verify(expired.mode, never()).destroyBlock(BLOCK);
        verify(expired.session).sendTravel(new TravelMessage.BreakProgress(1, -1));
    }

    @Test
    public void callbackExceptionRestoresThePlayerContext() throws Exception {
        Miner miner = new Miner();
        assertThrows(IllegalStateException.class, () -> PortalInteractionContext.run(miner.actor, world, pick, () -> {
            org.junit.Assert.assertSame(world, PortalInteractionContext.current(miner.actor).view().world());
            throw new IllegalStateException();
        }));
        verify(miner.mode).setLevel(miner.home);
        org.junit.Assert.assertNull(PortalInteractionContext.current(miner.actor));
    }
}
