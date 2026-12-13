package art.arcane.wormholes.modded.mixin;

import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.world.entity.player.Player;
import art.arcane.wormholes.modded.WormholesModRuntime;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerList.class)
public abstract class RemoteViewerBroadcastMixin {
    @Shadow @Final private MinecraftServer server;

    // Lid animation and other block events use the local broadcast, not the dimension broadcast.
    @Inject(method = "broadcast", at = @At("HEAD"))
    private void wormholes$blockEvent(Player except, double x, double y, double z, double range,
                                       ResourceKey<Level> dimension, Packet<?> packet, CallbackInfo callback) {
        if (!(packet instanceof ClientboundBlockEventPacket event) || !server.isSameThread()) {
            return;
        }
        var level = server.getLevel(dimension);
        var runtime = WormholesModRuntime.forServer(server);
        if (level == null || runtime == null) {
            return;
        }
        var pos = event.getPos();
        for (var route : runtime.remoteRoutes().covering(level, pos.getX() >> 4, pos.getZ() >> 4, false)) {
            var anchor = route.anchor();
            if (route.viewer() != null && route.viewer().getPlayer() != except
                && pos.distToCenterSqr(anchor.x(), anchor.y(), anchor.z()) <= range * range) {
                route.viewer().send(event);
            }
        }
    }

    @Inject(method = "broadcastAll(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/resources/ResourceKey;)V", at = @At("HEAD"))
    @SuppressWarnings("unchecked")
    private void wormholesRemoteDimension(Packet<?> packet, ResourceKey<Level> dimension, CallbackInfo callback) {
        WormholesModRuntime runtime = WormholesModRuntime.forServer(server);
        if (runtime != null && server.isSameThread()) {
            runtime.remoteRoutes().broadcast(dimension, (Packet<? super ClientGamePacketListener>) packet);
        }
    }
}
