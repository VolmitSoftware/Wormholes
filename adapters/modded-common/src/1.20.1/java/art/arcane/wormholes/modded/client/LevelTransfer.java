package art.arcane.wormholes.modded.client;

import art.arcane.optics.crossing.Pose;
import art.arcane.wormholes.modded.client.world.LevelScenes;
import art.arcane.wormholes.modded.mixin.client.CrossingEntityAccess;
import art.arcane.wormholes.modded.mixin.client.CrossingPacketAccess;
import art.arcane.wormholes.modded.mixin.client.ParticleEngineAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;

/** Moves the player into a level that is already loaded, without the respawn a dimension change takes. */
final class LevelTransfer {
    private LevelTransfer() {
    }

    static void activate(ClientLevel destination, Pose pose, ClientTravelMotion.Carry carry) {
        LevelScenes.trackCurrent();
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        moveConnection(minecraft.getConnection(), destination);
        movePlayer(player, minecraft.level, destination, pose, carry);
        moveClient(minecraft, WormholesClient.instance(), destination, player);
    }

    private static void moveConnection(ClientPacketListener connection, ClientLevel destination) {
        CrossingPacketAccess access = (CrossingPacketAccess) connection;
        access.wormholes$crossingLevel(destination);
        access.wormholes$crossingData(destination.getLevelData());
        destination.getChunkSource().updateViewRadius(access.wormholes$crossingChunkRadius());
    }

    private static void movePlayer(LocalPlayer player, ClientLevel source, ClientLevel destination, Pose pose, ClientTravelMotion.Carry carry) {
        source.removeEntity(player.getId(), Entity.RemovalReason.CHANGED_DIMENSION);
        CrossingEntityAccess access = (CrossingEntityAccess) player;
        access.wormholes$crossingLevel(destination);
        access.wormholes$crossingRestore();
        ClientTravelMotion.apply(player, pose);
        carry.restore(player);
    }

    private static void moveClient(Minecraft minecraft, WormholesClient client, ClientLevel destination, LocalPlayer player) {
        minecraft.level = destination;
        LevelScenes.enter(destination, player.getEyePosition());
        client.seamlessTravel().residents().particles().swap((ParticleEngineAccess) minecraft.particleEngine, destination);
        ((PreparedChunkColumns) destination.getChunkSource()).wormholes$announceColumns();
        destination.addPlayer(player.getId(), player);
        minecraft.setCameraEntity(player);
        client.attach(destination);
    }
}
