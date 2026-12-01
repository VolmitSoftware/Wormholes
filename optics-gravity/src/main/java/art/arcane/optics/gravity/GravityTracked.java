package art.arcane.optics.gravity;

import net.minecraft.server.network.ServerPlayerConnection;

import java.util.Set;

/**
 * The players a tracked entity is sent to. Mixed into {@code ChunkMap.TrackedEntity} by the owning copy.
 */
public interface GravityTracked {
    Set<ServerPlayerConnection> opticsSeenBy();
}
