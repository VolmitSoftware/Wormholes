package art.arcane.optics.gravity.forge;

import art.arcane.optics.gravity.GravityPayload;
import art.arcane.optics.gravity.GravityPlatform;
import art.arcane.optics.gravity.GravityRuntime;
import art.arcane.optics.gravity.GravitySync;
import art.arcane.optics.gravity.client.GravityClient;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.event.EventNetworkChannel;

public final class GravityForge {
    private static final String PROTOCOL = String.valueOf(GravityRuntime.PROTOCOL);

    private GravityForge() {
    }

    public static void initialize() {
        if (!GravityRuntime.owner()) {
            return;
        }
        EventNetworkChannel channel = NetworkRegistry.newEventChannel(GravityPayload.ID, () -> PROTOCOL,
            NetworkRegistry.acceptMissingOr(PROTOCOL), NetworkRegistry.acceptMissingOr(PROTOCOL));
        channel.addListener(GravityForge::receive);
        GravitySync.platform(new GravityPlatform() {
            @Override
            public boolean modLoaded(String namespace) {
                return ModList.get().isLoaded(namespace);
            }

            @Override
            public boolean canSend(ServerPlayer player) {
                return player.connection != null && channel.isRemotePresent(player.connection.connection);
            }

            @Override
            public Packet<? super ClientGamePacketListener> packet(byte[] data) {
                return new ClientboundCustomPayloadPacket(GravityPayload.ID, new FriendlyByteBuf(Unpooled.wrappedBuffer(data)));
            }
        });
    }

    private static void receive(NetworkEvent event) {
        if (!(event instanceof NetworkEvent.ServerCustomPayloadEvent) || event instanceof NetworkEvent.ServerCustomPayloadLoginEvent
            || event.getPayload() == null) {
            return;
        }
        NetworkEvent.Context context = event.getSource().get();
        context.setPacketHandled(true);
        if (context.getDirection().getReceptionSide().isClient()) {
            byte[] data = new byte[event.getPayload().readableBytes()];
            event.getPayload().readBytes(data);
            GravityClient.receive(data);
        }
    }
}
