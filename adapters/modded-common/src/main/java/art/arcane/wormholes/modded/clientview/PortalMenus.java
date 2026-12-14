package art.arcane.wormholes.modded.clientview;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import art.arcane.wormholes.network.client.TravelMessage;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ContainerUser;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ContainerOpenersCounter;
import net.minecraft.world.level.block.state.properties.ChestType;

/** Only players with an open remote menu participate in periodic container rechecks. */
final class PortalMenus {
    private final Map<UUID, RemoteMenu> active = new HashMap<>();

    void open(ServerPlayer player, ServerLevel level, TravelMessage.PortalUse target) {
        active.put(player.getUUID(), new RemoteMenu(player.containerMenu, level, target));
    }

    TravelMessage.PortalUse target(ServerPlayer player) {
        RemoteMenu menu = active.get(player.getUUID());
        if (menu == null) return null;
        if (player.containerMenu != menu.container()) {
            forget(player.getUUID());
            return null;
        }
        return menu.target();
    }

    void forget(UUID player) {
        active.remove(player);
    }

    void clear() {
        active.clear();
    }

    boolean inRange(ServerPlayer player, ServerLevel level, BlockPos pos) {
        RemoteMenu menu = active.get(player.getUUID());
        return menu != null && player.containerMenu == menu.container() && menu.level() == level && menu.includes(pos);
    }

    List<ContainerUser> openers(List<ContainerUser> local, ServerLevel level, BlockPos pos, ContainerOpenersCounter counter) {
        if (active.isEmpty()) return local;
        List<ContainerUser> result = local;
        for (var entry : active.entrySet()) {
            RemoteMenu menu = entry.getValue();
            if (menu.level() != level || !menu.includes(pos)) continue;
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(entry.getKey());
            if (player != null && player.containerMenu == menu.container() && !player.isSpectator()
                && !local.contains(player) && counter.isOwnContainer(player)) {
                if (result == local) result = new ArrayList<>(local);
                result.add(player);
            }
        }
        return result;
    }

    private record RemoteMenu(AbstractContainerMenu container, ServerLevel level, TravelMessage.PortalUse target) {
        boolean includes(BlockPos pos) {
            BlockPos clicked = BlockPos.of(target.target());
            if (clicked.equals(pos)) {
                return true;
            }
            if (clicked.distManhattan(pos) != 1 || !level.hasChunkAt(clicked)) {
                return false;
            }
            var state = level.getBlockState(clicked);
            return state.getBlock() instanceof ChestBlock
                && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                && clicked.relative(ChestBlock.getConnectedDirection(state)).equals(pos);
        }
    }
}
