package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.CrossingHitchTap;
import art.arcane.wormholes.clientgametest.FrameReadbackTap;
import net.minecraft.client.FramerateLimiter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.BooleanSupplier;

@Mixin(Minecraft.class)
public abstract class CrossingHitchFrameTap {
    @Inject(method = "runTick", at = @At("HEAD"))
    private void wormholesCrossingHitch$frameStarted(boolean advanceGameTime, CallbackInfo callback) {
        CrossingHitchTap.frameStarted();
    }

    @Inject(method = "runTick", at = @At("RETURN"))
    private void wormholesCrossingHitch$frameEnded(boolean advanceGameTime, CallbackInfo callback) {
        CrossingHitchTap.frameEnded();
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void wormholesCrossingHitch$tickStarted(CallbackInfo callback) {
        CrossingHitchTap.tickStarted();
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void wormholesCrossingHitch$tickEnded(CallbackInfo callback) {
        CrossingHitchTap.tickEnded();
    }

    @Mixin(FramerateLimiter.class)
    public abstract static class Limiter {
        @Inject(method = "limitDisplayFPS", at = @At("HEAD"))
        private static void wormholesCrossingHitch$limitStarted(int framerateLimit, CallbackInfo callback) {
            CrossingHitchTap.limiterStarted();
        }

        @Inject(method = "limitDisplayFPS", at = @At("RETURN"))
        private static void wormholesCrossingHitch$limitEnded(int framerateLimit, CallbackInfo callback) {
            CrossingHitchTap.limiterEnded();
        }
    }

    @Mixin(GameRenderer.class)
    public abstract static class Render {
        @Inject(method = "render", at = @At("HEAD"))
        private void wormholesCrossingHitch$renderStarted(CallbackInfo callback) {
            CrossingHitchTap.renderStarted();
        }

        @Inject(method = "render", at = @At("TAIL"))
        private void wormholesCrossingHitch$renderEnded(CallbackInfo callback) {
            CrossingHitchTap.renderEnded();
            FrameReadbackTap.frameEnded();
        }

        @Inject(method = "renderLevel", at = @At("HEAD"))
        private void wormholesCrossingHitch$levelStarted(CallbackInfo callback) {
            CrossingHitchTap.levelStarted();
        }

        @Inject(method = "renderLevel", at = @At("TAIL"))
        private void wormholesCrossingHitch$levelEnded(CallbackInfo callback) {
            CrossingHitchTap.levelEnded();
        }
    }

    @Pseudo
    @Mixin(targets = "net.minecraft.client.renderer.extract.LevelExtractor")
    public abstract static class Extract {
        @Inject(method = "extract", at = @At("HEAD"))
        private void wormholesCrossingHitch$extractStarted(CallbackInfo callback) {
            CrossingHitchTap.extractStarted();
        }

        @Inject(method = "extract", at = @At("RETURN"))
        private void wormholesCrossingHitch$extractEnded(CallbackInfo callback) {
            CrossingHitchTap.extractEnded();
        }
    }

    @Mixin(LevelLightEngine.class)
    public abstract static class Light {
        @Inject(method = "runLightUpdates", at = @At("HEAD"))
        private void wormholesCrossingHitch$lightStarted(CallbackInfoReturnable<Integer> callback) {
            CrossingHitchTap.lightStarted();
        }

        @Inject(method = "runLightUpdates", at = @At("RETURN"))
        private void wormholesCrossingHitch$lightEnded(CallbackInfoReturnable<Integer> callback) {
            CrossingHitchTap.lightEnded(callback.getReturnValueI());
        }
    }

    @Mixin(MinecraftServer.class)
    public abstract static class Server {
        @Inject(method = "tickServer", at = @At("HEAD"))
        private void wormholesCrossingHitch$tickStarted(BooleanSupplier haveTime, CallbackInfo callback) {
            CrossingHitchTap.serverTickStarted();
        }

        @Inject(method = "tickServer", at = @At("RETURN"))
        private void wormholesCrossingHitch$tickEnded(BooleanSupplier haveTime, CallbackInfo callback) {
            CrossingHitchTap.serverTickEnded();
        }
    }
}
