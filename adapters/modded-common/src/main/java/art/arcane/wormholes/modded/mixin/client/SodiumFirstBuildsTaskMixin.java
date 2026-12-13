package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.sodium.SodiumFirstBuilds;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.caffeinemc.mods.sodium.client.render.chunk.async.CullTask;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.TaskCollectingTree;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Carries the first-builds ordering of the renderer that scheduled the cull to the task tree it collects on its own thread. */
@Pseudo
@Mixin(value = CullTask.class, remap = false)
public abstract class SodiumFirstBuildsTaskMixin implements SodiumFirstBuilds {
    @Unique private boolean wormholes$firstBuildsFirst;
    @Unique private SodiumFirstBuilds wormholes$tasks;

    @ModifyExpressionValue(method = "runTask()Lnet/caffeinemc/mods/sodium/client/render/chunk/async/CullResult;",
        at = @At(value = "NEW", target = "net/caffeinemc/mods/sodium/client/render/chunk/lists/TaskCollectingTree"), require = 1)
    private TaskCollectingTree wormholes$orderTasks(TaskCollectingTree tree) {
        SodiumFirstBuilds tasks = (SodiumFirstBuilds) tree;
        tasks.wormholes$firstBuildsFirst(wormholes$firstBuildsFirst);
        wormholes$tasks = tasks;
        return tree;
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
        return wormholes$tasks == null ? -1 : wormholes$tasks.wormholes$firstBuilds();
    }
}
