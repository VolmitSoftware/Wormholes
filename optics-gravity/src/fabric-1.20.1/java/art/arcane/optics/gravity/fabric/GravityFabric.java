package art.arcane.optics.gravity.fabric;

import art.arcane.optics.gravity.GravityPayload;
import art.arcane.optics.gravity.GravityPlatform;
import art.arcane.optics.gravity.GravityRuntime;
import art.arcane.optics.gravity.GravitySync;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerPlayer;

public final class GravityFabric {
    private GravityFabric() {
    }

    public static void initialize() {
        if (!GravityRuntime.owner()) {
            return;
        }
        GravitySync.platform(new GravityPlatform() {
            @Override
            public boolean modLoaded(String namespace) {
                return FabricLoader.getInstance().isModLoaded(namespace);
            }

            @Override
            public boolean canSend(ServerPlayer player) {
                return ServerPlayNetworking.canSend(player, GravityPayload.ID);
            }

            @Override
            public Packet<? super ClientGamePacketListener> packet(byte[] data) {
                FriendlyByteBuf buffer = PacketByteBufs.create();
                buffer.writeBytes(data);
                return ServerPlayNetworking.createS2CPacket(GravityPayload.ID, buffer);
            }
        });
    }
}
