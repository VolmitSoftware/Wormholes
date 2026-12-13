package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.CrossingHitchTap;
import art.arcane.wormholes.modded.client.render.PortalScene;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Counts the section meshes the streamed renderer compiles for the first time for a view rooted in the current level. */
@Mixin(targets = "art.arcane.wormholes.modded.client.render.ClientPortalRenderer", remap = false)
public abstract class CrossingHitchBuildTap {
    @Inject(method = "schedule", at = @At(value = "INVOKE",
        target = "Ljava/util/concurrent/CompletableFuture;supplyAsync(Ljava/util/function/Supplier;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"),
        require = 1, allow = 1)
    private void wormholesTest$hitchBuild(@Coerce Object portal, long key, CallbackInfo callback) {
        PortalAccess access = (PortalAccess) portal;
        PortalScene scene = access.wormholesTest$hitchScene();
        ClientLevel source = scene.sourceLevel();
        if (!access.wormholesTest$hitchSections().containsKey(key) && (source == null || source == Minecraft.getInstance().level)) {
            CrossingHitchTap.localFirstBuild(scene.revision(key));
        }
    }

    @Mixin(targets = "art.arcane.wormholes.modded.client.render.ClientPortalRenderer$Portal", remap = false)
    public interface PortalAccess {
        @Accessor("scene")
        PortalScene wormholesTest$hitchScene();

        @Accessor("sections")
        Long2ObjectOpenHashMap<?> wormholesTest$hitchSections();
    }
}
