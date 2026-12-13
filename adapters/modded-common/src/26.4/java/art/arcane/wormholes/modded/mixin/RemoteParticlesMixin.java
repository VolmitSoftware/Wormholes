package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.seamless.ResidentRoutesHolder;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Forward only the public world broadcast, never particles addressed to an individual player. */
@Mixin(ServerLevel.class)
public abstract class RemoteParticlesMixin {
    @ModifyExpressionValue(method = "sendParticles(Lnet/minecraft/core/particles/ParticleOptions;ZZDDDIDDDDDDLnet/minecraft/network/protocol/game/ClientboundLevelParticlesPacket$RandomizationType;)I",
        at = @At(value = "NEW", target = "net/minecraft/network/protocol/game/ClientboundLevelParticlesPacket"))
    private ClientboundLevelParticlesPacket wormholes$broadcast(ClientboundLevelParticlesPacket packet) {
        ServerLevel level = (ServerLevel) (Object) this;
        if (((ResidentRoutesHolder) level).wormholesResidentRoutes() && level.getServer().isSameThread()) {
            WormholesModRuntime runtime = WormholesModRuntime.forServer(level.getServer());
            if (runtime != null) {
                int x = SectionPos.blockToSectionCoord(packet.x());
                int z = SectionPos.blockToSectionCoord(packet.z());
                for (var route : runtime.remoteRoutes().covering(level, x, z, false)) {
                    // Allow for the mapped camera standing back from the portal anchor.
                    var anchor = route.anchor();
                    double dx = packet.x() - anchor.x();
                    double dy = packet.y() - anchor.y();
                    double dz = packet.z() - anchor.z();
                    double range = packet.overrideLimiter() ? 512 : 48;
                    if (route.viewer() != null && dx * dx + dy * dy + dz * dz <= range * range) {
                        route.viewer().send(packet);
                    }
                }
            }
        }
        return packet;
    }
}
