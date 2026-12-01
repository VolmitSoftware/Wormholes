package art.arcane.optics.gravity;

import art.arcane.optics.crossing.GravityEase;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.gravity.mixin.GravityChunkMapAccess;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.world.entity.Entity;

/**
 * Sends the folded frame and its ease on {@code optics:gravity}: to watchers when it changes and when they start
 * tracking, and to the player itself once a tick when its last sent state is stale.
 */
public final class GravitySync {
    private static volatile GravityPlatform platform;

    private GravitySync() {
    }

    public static void platform(GravityPlatform installed) {
        platform = installed;
    }

    static GravityPlatform platform() {
        return platform;
    }

    static void changed(Entity entity, GravityEase ease, int flags) {
        GravityPlatform current = platform;
        if (current == null || !(entity.level() instanceof ServerLevel level)) {
            return;
        }
        Packet<? super ClientGamePacketListener> packet = current.packet(GravityWire.encode(entity.getId(), ease, flags));
        if (((GravityChunkMapAccess) level.getChunkSource().chunkMap).opticsEntityMap().get(entity.getId()) instanceof GravityTracked tracked) {
            for (ServerPlayerConnection connection : tracked.opticsSeenBy()) {
                if (current.canSend(connection.getPlayer())) {
                    connection.send(packet);
                }
            }
        }
        if (entity instanceof ServerPlayer player) {
            self(player, ease, flags);
        }
    }

    static void tracking(Entity entity, ServerPlayer viewer) {
        GravityPlatform current = platform;
        if (current == null || !(entity instanceof GravityHolder holder) || !current.canSend(viewer)) {
            return;
        }
        GravityEase ease = holder.opticsGravityEase();
        if (ease.to().equals(GravityFrame.WORLD) && ease.from().equals(GravityFrame.WORLD)) {
            return;
        }
        viewer.connection.send(current.packet(GravityWire.encode(entity.getId(), ease, 0)));
    }

    static void tick(ServerPlayer player) {
        if (player instanceof GravitySelf self && player instanceof GravityHolder holder && self.opticsSentGravity() != holder.opticsGravityEase()) {
            self(player, holder.opticsGravityEase(), 0);
        }
    }

    private static void self(ServerPlayer player, GravityEase ease, int flags) {
        GravityPlatform current = platform;
        if (current == null || player.connection == null || !(player instanceof GravitySelf self)) {
            return;
        }
        self.opticsSentGravity(ease);
        if (current.canSend(player)) {
            player.connection.send(current.packet(GravityWire.encode(player.getId(), ease, flags)));
        }
    }
}
