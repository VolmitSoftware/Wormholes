package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.seamless.HeldChunkSender;
import art.arcane.wormholes.modded.seamless.HeldChunks;
import art.arcane.wormholes.modded.seamless.LightSettledColumn;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

@Mixin(PlayerChunkSender.class)
public abstract class SeamlessChunkSenderMixin implements HeldChunkSender {
    @Unique
    private final HeldChunks wormholes$held = new HeldChunks();

    @Shadow
    @Final
    private LongSet pendingChunks;

    @Override
    public HeldChunks wormholesHeldChunks() {
        return wormholes$held;
    }

    @Inject(method = "sendChunk", at = @At("RETURN"))
    private static void wormholesRecordSentChunk(ServerGamePacketListenerImpl connection, ServerLevel level, LevelChunk chunk,
                                                 CallbackInfo callback) {
        ((HeldChunkSender) connection.chunkSender).wormholesHeldChunks().sent(chunk.getPos().pack());
    }

    @Inject(method = "dropChunk", at = @At("HEAD"))
    private void wormholesReleaseHeldChunk(ServerPlayer player, ChunkPos pos, CallbackInfo callback) {
        wormholes$held.release(pos.pack());
    }

    /** Keeps a column pending while light from a block change in it or a neighbour is still being computed. */
    @ModifyReturnValue(method = "collectChunksToSend", at = @At("RETURN"))
    private List<LevelChunk> wormholesSendSettledLight(List<LevelChunk> chunks, @Local(argsOnly = true) ChunkMap chunkMap) {
        List<LevelChunk> settled = null;
        for (int index = 0; index < chunks.size(); index++) {
            LevelChunk chunk = chunks.get(index);
            if (wormholesLightSettled(chunkMap, ((ServerLevel) chunk.getLevel()).getChunkSource().getLightEngine(), chunk.getPos())) {
                if (settled != null) {
                    settled.add(chunk);
                }
            } else {
                if (settled == null) {
                    settled = new ArrayList<>(chunks.subList(0, index));
                }
                pendingChunks.add(chunk.getPos().pack());
            }
        }
        return settled == null ? chunks : settled;
    }

    @Unique
    private static boolean wormholesLightSettled(ChunkMap chunkMap, ThreadedLevelLightEngine light, ChunkPos pos) {
        boolean settled = true;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int x = pos.x() + dx;
                int z = pos.z() + dz;
                ChunkHolder holder = ((SeamlessChunkMapAccess) chunkMap).wormholesVisibleChunk(ChunkPos.pack(x, z));
                if (holder != null && !((LightSettledColumn) holder).wormholesLightSettle().settled(() -> light.waitForPendingTasks(x, z))) {
                    settled = false;
                }
            }
        }
        return settled;
    }
}
