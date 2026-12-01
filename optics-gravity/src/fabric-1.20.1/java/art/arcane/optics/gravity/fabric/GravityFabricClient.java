package art.arcane.optics.gravity.fabric;

import art.arcane.optics.gravity.GravityPayload;
import art.arcane.optics.gravity.GravityRuntime;
import art.arcane.optics.gravity.client.GravityClient;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class GravityFabricClient {
    private GravityFabricClient() {
    }

    public static void initialize() {
        if (GravityRuntime.owner()) {
            ClientPlayNetworking.registerGlobalReceiver(GravityPayload.ID, (minecraft, handler, buffer, sender) -> {
                byte[] data = new byte[buffer.readableBytes()];
                buffer.readBytes(data);
                GravityClient.receive(data);
            });
        }
    }
}
