package art.arcane.optics.gravity.forge;

import art.arcane.optics.gravity.GravityPayload;
import art.arcane.optics.gravity.GravityPlatform;
import art.arcane.optics.gravity.GravityRuntime;
import art.arcane.optics.gravity.GravitySync;
import art.arcane.optics.gravity.client.GravityClient;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.network.CustomPayloadEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.network.Channel;
import net.minecraftforge.network.ChannelBuilder;
import net.minecraftforge.network.NetworkProtocol;

public final class GravityForge {
    private GravityForge() {
    }

    public static void initialize() {
        if (!GravityRuntime.owner()) {
            return;
        }
        Channel<CustomPacketPayload> channel = ChannelBuilder.named(GravityPayload.ID).optional().payloadChannel().play()
            .bidirectional().add(GravityPayload.TYPE, GravityPayload.CODEC.cast(), GravityForge::receive)
            .build();
        GravitySync.platform(new GravityPlatform() {
            @Override
            public boolean modLoaded(String namespace) {
                return ModList.get().isLoaded(namespace);
            }

            @Override
            public boolean canSend(ServerPlayer player) {
                return player.connection != null && channel.isRemotePresent(player.connection.getConnection());
            }

            @Override
            @SuppressWarnings("unchecked")
            public Packet<? super ClientGamePacketListener> packet(byte[] data) {
                return (Packet<? super ClientGamePacketListener>) NetworkProtocol.PLAY.buildPacket(PacketFlow.CLIENTBOUND, channel, new GravityPayload(data));
            }
        });
    }

    private static void receive(GravityPayload payload, CustomPayloadEvent.Context context) {
        context.setPacketHandled(true);
        if (context.isClientSide()) {
            GravityClient.receive(payload.data());
        }
    }
}
