package art.arcane.wormholes.modded.client;

import art.arcane.optics.crossing.Pose;
import art.arcane.wormholes.modded.client.world.LevelScenes;
import art.arcane.wormholes.modded.mixin.client.ParticleEngineAccess;
import art.arcane.wormholes.modded.mixin.client.PreparedEntityAccess;
import art.arcane.wormholes.modded.mixin.client.PreparedPacketAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;

/** Moves the player into a level that is already loaded, without the respawn a dimension change takes. */
final class LevelTransfer {
    private LevelTransfer() {
    }

    /** Loads what a later transfer needs, so the crossing itself does not have to. */
    static void prepare(ResidentLevels residents) {
        LevelScenes.trackCurrent();
        residents.particles().prepare((ParticleEngineAccess) Minecraft.getInstance().particleEngine);
    }

    static void activate(ResidentLevels residents, ClientLevel destination, Pose pose, ClientTravelMotion.Carry carry) {
        LevelScenes.trackCurrent();
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        moveConnection(minecraft.getConnection(), destination);
        movePlayer(player, minecraft.level, destination, pose, carry);
        moveClient(minecraft, residents, destination, player);
    }

    private static void moveConnection(ClientPacketListener connection, ClientLevel destination) {
        PreparedPacketAccess access = (PreparedPacketAccess) connection;
        access.wormholes$level(destination);
        access.wormholes$data(destination.getLevelData());
        destination.getChunkSource().updateViewRadius(access.wormholes$chunkRadius());
    }

    private static void movePlayer(LocalPlayer player, ClientLevel source, ClientLevel destination, Pose pose, ClientTravelMotion.Carry carry) {
        source.removeEntity(player.getId(), Entity.RemovalReason.CHANGED_DIMENSION);
        PreparedEntityAccess access = (PreparedEntityAccess) player;
        access.wormholes$level(destination);
        access.wormholes$restore();
        ClientTravelMotion.apply(player, pose);
        carry.restore(player);
    }

    private static void moveClient(Minecraft minecraft, ResidentLevels residents, ClientLevel destination, LocalPlayer player) {
        minecraft.level = destination;
        LevelScenes.enter(destination, player.getEyePosition());
        residents.particles().swap((ParticleEngineAccess) minecraft.particleEngine, destination);
        minecraft.gameRenderer.setLevel(destination);
        ((PreparedChunkColumns) destination.getChunkSource()).wormholes$announceColumns();
        destination.addEntity(player);
        minecraft.setCameraEntity(player);
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            client.attach(destination);
        }
    }
}
