package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.network.MinecraftStatusBridge;
import com.mojang.datafixers.util.Function4;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.protocol.handshake.ClientIntent;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(ClientIntentionPacket.class)
public abstract class ClientIntentionMixin {
    @Shadow @Final private static int MAX_HOST_LENGTH;

    @ModifyArg(method = "<clinit>",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/network/codec/ByteBufCodecs;stringUtf8(I)Lnet/minecraft/network/codec/StreamCodec;"), index = 0)
    private static int wormholesHostLimit(int limit) {
        return MinecraftStatusBridge.MAX_HOST_LENGTH;
    }

    // The factory only runs when a handshake is decoded, so status bridge addresses may exceed the vanilla limit and nothing else may.
    @ModifyArg(method = "<clinit>", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/codec/StreamCodec;composite("
        + "Lnet/minecraft/network/codec/StreamCodec;Ljava/util/function/Function;Lnet/minecraft/network/codec/StreamCodec;Ljava/util/function/Function;"
        + "Lnet/minecraft/network/codec/StreamCodec;Ljava/util/function/Function;Lnet/minecraft/network/codec/StreamCodec;Ljava/util/function/Function;"
        + "Lcom/mojang/datafixers/util/Function4;)Lnet/minecraft/network/codec/StreamCodec;"), index = 8)
    private static Function4<Integer, String, Integer, ClientIntent, ClientIntentionPacket> wormholesValidateHost(
        Function4<Integer, String, Integer, ClientIntent, ClientIntentionPacket> factory) {
        return (Integer protocol, String host, Integer port, ClientIntent intention) -> {
            if (host.length() > MAX_HOST_LENGTH && (intention != ClientIntent.STATUS || !MinecraftStatusBridge.isStatusAddress(host))) {
                throw new DecoderException("Handshake hostname exceeds " + MAX_HOST_LENGTH + " characters");
            }
            return factory.apply(protocol, host, port, intention);
        };
    }
}
