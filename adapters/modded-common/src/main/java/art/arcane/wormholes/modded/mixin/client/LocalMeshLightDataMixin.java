package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.WormholesClient;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LayerLightSectionStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Light the server sends replaces whole client sections through queued section data, which the storage publishes without
 * calling onLightUpdate; local meshes hear of those sections once the new data is visible.
 */
@Mixin(LayerLightSectionStorage.class)
public abstract class LocalMeshLightDataMixin {
    @Shadow @Final protected LightChunkGetter chunkSource;
    @Shadow @Final protected Long2ObjectMap<DataLayer> queuedSections;
    @Shadow protected volatile boolean hasInconsistencies;
    @Unique private final LongOpenHashSet wormholes$received = new LongOpenHashSet();

    @Inject(method = "markNewInconsistencies", at = @At("HEAD"))
    private void wormholesReceiving(CallbackInfo callback) {
        if (hasInconsistencies && chunkSource instanceof ClientChunkCache) {
            synchronized (queuedSections) {
                wormholes$received.addAll(queuedSections.keySet());
            }
        }
    }

    @Inject(method = "swapSectionMap", at = @At("RETURN"))
    private void wormholesReceived(CallbackInfo callback) {
        if (wormholes$received.isEmpty() || !(chunkSource instanceof ClientChunkCache cache) || !(cache.getLevel() instanceof ClientLevel level)) {
            return;
        }
        for (LongIterator sections = wormholes$received.iterator(); sections.hasNext();) {
            WormholesClient.localLightChanged(level, SectionPos.of(sections.nextLong()));
        }
        wormholes$received.clear();
    }
}
