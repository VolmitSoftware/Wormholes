package art.arcane.wormholes.modded.mixin.client;

import art.arcane.optics.render.RenderRole;
import art.arcane.wormholes.modded.client.PreparedChunkColumns;
import art.arcane.wormholes.modded.client.PreparedChunkStorage;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.atomic.AtomicReferenceArray;

import static net.minecraft.world.level.chunk.status.ChunkStatus.FULL;

@Mixin(targets = "net.minecraft.client.multiplayer.ClientChunkCache$Storage")
public abstract class PreparedChunkStorageMixin implements PreparedChunkStorage {
    @Shadow
    @Final
    private AtomicReferenceArray<LevelChunk> chunks;

    @Shadow
    @Final
    private LongOpenHashSet[] addedLoadedChunks;

    @Shadow
    private int updatingSetsIndex;

    @Shadow
    protected abstract void onChunkAdded(LevelChunk chunk);

    @Shadow
    protected abstract boolean inRange(int x, int z);

    @Shadow
    protected abstract int getIndex(int x, int z);

    @Shadow
    protected abstract void replace(int index, LevelChunk chunk);

    @Override
    public boolean wormholes$retain(LevelChunk chunk) {
        int x = chunk.getPos().x();
        int z = chunk.getPos().z();
        if (!inRange(x, z)) {
            return false;
        }
        int index = getIndex(x, z);
        if (chunks.get(index) != null) {
            return false;
        }
        replace(index, chunk);
        return true;
    }

    @Override
    public void wormholes$announce() {
        // This replay seeds vanilla's occlusion graph. Sodium discovers chunks through its own tracker.
        if (WormholesRenderers.owns(RenderRole.TERRAIN, WormholesRenderers.SODIUM)) {
            return;
        }
        // Retained and newly delivered columns already carry their section edits in the current buffer.
        LongOpenHashSet pending = addedLoadedChunks[updatingSetsIndex];
        boolean replayAll = pending.isEmpty();
        for (int index = 0; index < chunks.length(); index++) {
            LevelChunk chunk = chunks.get(index);
            if (chunk != null && (replayAll || !pending.contains(chunk.getPos().pack()))) {
                onChunkAdded(chunk);
            }
        }
    }

    @WrapOperation(method = {"replace", "drop"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;unload(Lnet/minecraft/world/level/chunk/LevelChunk;)V"))
    private void wormholes$unloaded(ClientLevel level, LevelChunk chunk, Operation<Void> original) {
        original.call(level, chunk);
        int x = chunk.getPos().x();
        int z = chunk.getPos().z();
        if (level.getChunkSource().getChunk(x, z, FULL, false) != chunk) {
            WormholesClient.localChunkChanged(level, x, z);
        }
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void wormholes$storage(ClientChunkCache cache, int radius, CallbackInfo callback) {
        ((PreparedChunkColumns) cache).wormholes$storage(this, chunks, radius);
    }
}
