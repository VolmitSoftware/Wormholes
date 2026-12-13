package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.sodium.SodiumArrivalSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionFlags;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkBuildOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkSortOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkJob;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

import java.util.List;

@Pseudo
@Mixin(value = RenderSection.class, remap = false)
public abstract class SodiumArrivalSectionMixin implements SodiumArrivalSection {
    @Shadow @Final private List<ChunkJob> runningJobs;
    @Shadow private ChunkBuildOutput pendingBuildOutput;
    @Shadow private ChunkSortOutput pendingDynamicSortOutput;
    @Shadow private int pendingUpdateType;
    @Shadow @Final private RenderRegion region;
    @Shadow @Final private int sectionIndex;

    @Shadow
    public abstract boolean isBuilt();

    @Shadow
    public abstract boolean isDisposed();

    @Override
    public boolean wormholes$terrainComplete() {
        return !isDisposed() && isBuilt() && pendingUpdateType == 0 && !wormholes$buildsPending();
    }

    @Override
    public boolean wormholes$drawable() {
        return !isDisposed() && isBuilt() && (pendingUpdateType == 0 || (region.getSectionFlags(sectionIndex) & RenderSectionFlags.MASK_NEEDS_RENDER) != 0);
    }

    @Override
    public boolean wormholes$buildsPending() {
        return !runningJobs.isEmpty() || pendingBuildOutput != null || pendingDynamicSortOutput != null;
    }
}
