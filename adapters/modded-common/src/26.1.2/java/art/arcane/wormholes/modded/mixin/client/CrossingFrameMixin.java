package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.world.FogScope;
import art.arcane.wormholes.modded.client.world.LevelScenes;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class CrossingFrameMixin {
    @Unique private static final boolean WORMHOLES$SODIUM = WormholesRenderers.installed(WormholesRenderers.SODIUM);
    @Shadow @Final private Camera mainCamera;
    @Shadow @Final private Minecraft minecraft;

    @Shadow public abstract float getBossOverlayWorldDarkening(float partialTick);

    @Inject(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;update(Lnet/minecraft/client/DeltaTracker;)V",
        shift = At.Shift.AFTER))
    private void wormholes$moveCamera(DeltaTracker tracker, boolean advanceGameTime, CallbackInfo callback) {
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            client.seamlessTravel().frame(mainCamera, tracker);
        }
    }

    @WrapOperation(method = "update", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/LevelRenderer;update(Lnet/minecraft/client/Camera;)V"))
    private void wormholes$updateCrossing(LevelRenderer renderer, Camera camera, Operation<Void> original,
                                          @Local(argsOnly = true) DeltaTracker tracker) {
        WormholesClient client = WormholesClient.instance();
        if (client == null) {
            original.call(renderer, camera);
            return;
        }
        client.seamlessTravel().view().within(() -> {
            if (WORMHOLES$SODIUM) {
                wormholes$terrainFog(tracker);
            }
            original.call(minecraft.levelRenderer, camera);
        });
    }

    @WrapMethod(method = "extract")
    private void wormholes$extractCrossing(DeltaTracker tracker, boolean advanceGameTime, Operation<Void> original) {
        WormholesClient client = WormholesClient.instance();
        if (client == null) {
            original.call(tracker, advanceGameTime);
        } else {
            client.seamlessTravel().view().within(() -> original.call(tracker, advanceGameTime));
        }
    }

    @WrapMethod(method = "render")
    private void wormholes$renderCrossing(DeltaTracker tracker, boolean advanceGameTime, Operation<Void> original) {
        WormholesClient client = WormholesClient.instance();
        if (client == null) {
            original.call(tracker, advanceGameTime);
            return;
        }
        try {
            client.seamlessTravel().view().within(() -> original.call(tracker, advanceGameTime));
        } finally {
            client.seamlessTravel().view().finish(mainCamera);
        }
    }

    // Sodium culls with the last fog that was set up, which is that of a portal view drawn in the frame before.
    @Unique
    private void wormholes$terrainFog(DeltaTracker tracker) {
        // The scope keeps this extra pass from easing the rain fog a second time.
        try (FogScope scope = LevelScenes.openFog(minecraft.level)) {
            ((PortalGameRendererAccess) this).wormholes$fogRenderer().setupFog(mainCamera, minecraft.options.getEffectiveRenderDistance(),
                tracker, getBossOverlayWorldDarkening(tracker.getGameTimeDeltaPartialTick(false)), minecraft.level);
        }
    }
}
