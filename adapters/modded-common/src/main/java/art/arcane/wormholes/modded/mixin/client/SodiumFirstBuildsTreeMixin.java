package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.sodium.SodiumFirstBuilds;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkUpdateTypes;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.TaskCollectingTree;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(value = TaskCollectingTree.class, remap = false)
public abstract class SodiumFirstBuildsTreeMixin implements SodiumFirstBuilds {
    @Unique private boolean wormholes$firstBuildsFirst;
    @Unique private int wormholes$firstBuilds;

    @Inject(method = "addPendingSection", at = @At("HEAD"), require = 1)
    private void wormholes$countFirstBuild(RenderSection section, int type, boolean inFrustum, CallbackInfo callback) {
        if (ChunkUpdateTypes.isInitialBuild(type)) {
            wormholes$firstBuilds++;
        }
    }

    @Inject(method = "getSectionPriority", at = @At("RETURN"), cancellable = true, require = 1)
    private void wormholes$deferRebuilds(RenderSection section, int type, boolean inFrustum, CallbackInfoReturnable<Float> callback) {
        if (wormholes$firstBuildsFirst) {
            callback.setReturnValue(SodiumFirstBuilds.priority(callback.getReturnValueF(), type));
        }
    }

    @Override
    public void wormholes$firstBuildsFirst(boolean first) {
        wormholes$firstBuildsFirst = first;
    }

    @Override
    public boolean wormholes$firstBuildsFirst() {
        return wormholes$firstBuildsFirst;
    }

    @Override
    public int wormholes$firstBuilds() {
        return wormholes$firstBuilds;
    }
}
