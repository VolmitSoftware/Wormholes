package art.arcane.optics.gravity;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerPlayer;

/**
 * What the loader bootstrap gives the owning copy: mod presence for saved sources and the {@code optics:gravity}
 * channel.
 */
public interface GravityPlatform {
    boolean modLoaded(String namespace);

    boolean canSend(ServerPlayer player);

    Packet<? super ClientGamePacketListener> packet(byte[] data);
}
