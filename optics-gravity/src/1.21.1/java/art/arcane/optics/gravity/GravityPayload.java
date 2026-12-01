package art.arcane.optics.gravity;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

public record GravityPayload(byte[] data) implements CustomPacketPayload {
    public static final ResourceLocation ID = ResourceLocation.parse(GravityWire.CHANNEL);
    public static final Type<GravityPayload> TYPE = new Type<>(ID);
    public static final StreamCodec<FriendlyByteBuf, GravityPayload> CODEC = CustomPacketPayload.codec(
        (payload, buffer) -> buffer.writeBytes(payload.data()), GravityPayload::read);
    private static final int MAX_BYTES = 64;

    public GravityPayload {
        Objects.requireNonNull(data, "data");
    }

    public static GravityPayload read(FriendlyByteBuf buffer) {
        int length = buffer.readableBytes();
        if (length > MAX_BYTES) {
            throw new IllegalArgumentException("Gravity payload of " + length + " bytes exceeds " + MAX_BYTES);
        }
        byte[] bytes = new byte[length];
        buffer.readBytes(bytes);
        return new GravityPayload(bytes);
    }

    @Override
    public Type<GravityPayload> type() {
        return TYPE;
    }
}
