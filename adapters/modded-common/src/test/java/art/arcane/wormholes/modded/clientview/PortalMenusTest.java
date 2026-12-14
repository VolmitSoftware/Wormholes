package art.arcane.wormholes.modded.clientview;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.network.client.TravelMessage;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.entity.ContainerOpenersCounter;
import org.junit.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class PortalMenusTest extends MinecraftTestBase {
    private final PortalMenus menus = new PortalMenus();
    private final ServerPlayer player = mock(ServerPlayer.class);
    private final ServerLevel level = mock(ServerLevel.class, RETURNS_DEEP_STUBS);
    private final BlockPos pos = new BlockPos(6, 64, 20);
    private final TravelMessage.PortalUse target = new TravelMessage.PortalUse(UUID.randomUUID(), 1, false, pos.asLong());

    public PortalMenusTest() {
        when(player.getUUID()).thenReturn(UUID.randomUUID());
        player.containerMenu = mock(AbstractContainerMenu.class);
        menus.open(player, level, target);
    }

    @Test
    public void rangeIsLimitedToTheOriginalMenuAndWorld() {
        assertSame(target, menus.target(player));
        assertTrue(menus.inRange(player, level, pos));
        assertFalse(menus.inRange(player, mock(ServerLevel.class), pos));
        assertFalse(menus.inRange(player, level, pos.above(2)));
        var previous = player.containerMenu;
        player.containerMenu = mock(AbstractContainerMenu.class);
        assertFalse(menus.inRange(player, level, pos));
        assertNull(menus.target(player));
        player.containerMenu = previous;
        assertNull(menus.target(player));
    }

    @Test
    public void countsAnOpenerOnlyOnceAndForgetsDisconnectedPlayers() {
        var counter = mock(ContainerOpenersCounter.class);
        when(level.getServer().getPlayerList().getPlayer(player.getUUID())).thenReturn(player);
        when(counter.isOwnContainer(player)).thenReturn(true);
        var result = menus.openers(List.of(), level, pos, counter);
        assertEquals(List.of(player), result);
        assertSame(result, menus.openers(result, level, pos, counter));
        menus.forget(player.getUUID());
        assertNull(menus.target(player));
        assertTrue(menus.openers(List.of(), level, pos, counter).isEmpty());
    }
}
