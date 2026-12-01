package art.arcane.optics.gravity.neoforge;

import art.arcane.optics.gravity.GravityPayload;
import art.arcane.optics.gravity.GravityPlatform;
import art.arcane.optics.gravity.GravityRuntime;
import art.arcane.optics.gravity.GravitySync;
import art.arcane.optics.gravity.client.GravityClient;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class GravityNeoForge {
    private GravityNeoForge() {
    }

    public static void initialize(IEventBus modBus) {
        if (!GravityRuntime.owner()) {
            return;
        }
        modBus.addListener(RegisterPayloadHandlersEvent.class, event -> event.registrar(String.valueOf(GravityRuntime.PROTOCOL)).optional()
            .playToClient(GravityPayload.TYPE, GravityPayload.CODEC, (payload, context) -> GravityClient.receive(payload.data())));
        GravitySync.platform(new GravityPlatform() {
            @Override
            public boolean modLoaded(String namespace) {
                return ModList.get().isLoaded(namespace);
            }

            @Override
            public boolean canSend(ServerPlayer player) {
                return player.connection != null && player.connection.hasChannel(GravityPayload.TYPE);
            }

            @Override
            public Packet<? super ClientGamePacketListener> packet(byte[] data) {
                return new ClientboundCustomPayloadPacket(new GravityPayload(data));
            }
        });
    }
}
