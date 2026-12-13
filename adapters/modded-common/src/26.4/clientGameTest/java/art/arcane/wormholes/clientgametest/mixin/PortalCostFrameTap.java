package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.optics.render.counters.FrameSnapshot;
import art.arcane.wormholes.clientgametest.PortalCostTap;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public abstract class PortalCostFrameTap {
    @Inject(method = "runTick", at = @At("HEAD"))
    private void wormholesPortalCost$frameStarted(boolean advanceGameTime, CallbackInfo callback) {
        PortalCostTap.frameStarted();
    }

    @Inject(method = "runTick", at = @At("RETURN"))
    private void wormholesPortalCost$frameEnded(boolean advanceGameTime, CallbackInfo callback) {
        PortalCostTap.frameEnded();
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void wormholesPortalCost$tickStarted(CallbackInfo callback) {
        PortalCostTap.tickStarted();
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void wormholesPortalCost$tickEnded(CallbackInfo callback) {
        PortalCostTap.tickEnded();
    }

    @Mixin(GameRenderer.class)
    public abstract static class Level {
        @Inject(method = "renderLevel", at = @At("HEAD"))
        private void wormholesPortalCost$levelStarted(CallbackInfo callback) {
            PortalCostTap.levelStarted();
        }

        @Inject(method = "renderLevel", at = @At("TAIL"))
        private void wormholesPortalCost$levelEnded(CallbackInfo callback) {
            PortalCostTap.levelEnded();
        }
    }

    @Mixin(targets = "art.arcane.wormholes.modded.client.WormholesClient", remap = false)
    public abstract static class WormholesTick {
        @Inject(method = "tick", at = @At("HEAD"))
        private void wormholesPortalCost$tickStarted(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.wormholesTickStarted();
        }

        @Inject(method = "tick", at = @At("RETURN"))
        private void wormholesPortalCost$tickEnded(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.wormholesTickEnded();
        }
    }

    /** Times the frame's main steps; inert unless {@code wormholes.portalCost.parts} is set. */
    @Mixin(Minecraft.class)
    public abstract static class FrameParts {
        @Inject(method = "renderFrame", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;extract(Lnet/minecraft/client/DeltaTracker;Z)V"))
        private void wormholesPortalCost$extractStarted(boolean advanceGameTime, CallbackInfo callback) {
            PortalCostTap.framePartStarted();
        }

        @Inject(method = "renderFrame", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;extract(Lnet/minecraft/client/DeltaTracker;Z)V", shift = At.Shift.AFTER))
        private void wormholesPortalCost$extractEnded(boolean advanceGameTime, CallbackInfo callback) {
            PortalCostTap.framePartEnded(0);
        }

        @Inject(method = "renderFrame", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;render()V"))
        private void wormholesPortalCost$renderStarted(boolean advanceGameTime, CallbackInfo callback) {
            PortalCostTap.framePartStarted();
        }

        @Inject(method = "renderFrame", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;render()V", shift = At.Shift.AFTER))
        private void wormholesPortalCost$renderEnded(boolean advanceGameTime, CallbackInfo callback) {
            PortalCostTap.framePartEnded(1);
        }

        @Inject(method = "renderFrame", require = 0, at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;submit()V"))
        private void wormholesPortalCost$submitStarted(boolean advanceGameTime, CallbackInfo callback) {
            PortalCostTap.framePartStarted();
        }

        @Inject(method = "renderFrame", require = 0, at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;submit()V", shift = At.Shift.AFTER))
        private void wormholesPortalCost$submitEnded(boolean advanceGameTime, CallbackInfo callback) {
            PortalCostTap.framePartEnded(2);
        }

        @Inject(method = "renderFrame", require = 0, at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V"))
        private void wormholesPortalCost$presentStarted(boolean advanceGameTime, CallbackInfo callback) {
            PortalCostTap.framePartStarted();
        }

        @Inject(method = "renderFrame", require = 0, at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V", shift = At.Shift.AFTER))
        private void wormholesPortalCost$presentEnded(boolean advanceGameTime, CallbackInfo callback) {
            PortalCostTap.framePartEnded(3);
        }

        @Inject(method = "renderFrame", require = 0, at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;acquireNextTexture()V"))
        private void wormholesPortalCost$acquireStarted(boolean advanceGameTime, CallbackInfo callback) {
            PortalCostTap.framePartStarted();
        }

        @Inject(method = "renderFrame", require = 0, at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;acquireNextTexture()V", shift = At.Shift.AFTER))
        private void wormholesPortalCost$acquireEnded(boolean advanceGameTime, CallbackInfo callback) {
            PortalCostTap.framePartEnded(4);
        }

        @Inject(method = "renderFrame", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/FramerateLimiter;limitDisplayFPS(I)V"))
        private void wormholesPortalCost$limiterStarted(boolean advanceGameTime, CallbackInfo callback) {
            PortalCostTap.framePartStarted();
        }

        @Inject(method = "renderFrame", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/FramerateLimiter;limitDisplayFPS(I)V", shift = At.Shift.AFTER))
        private void wormholesPortalCost$limiterEnded(boolean advanceGameTime, CallbackInfo callback) {
            PortalCostTap.framePartEnded(5);
        }
    }

    /** Times each call of the Wormholes client tick; inert unless {@code wormholes.portalCost.parts} is set, and a call the tick does not make is not timed. */
    @Mixin(targets = "art.arcane.wormholes.modded.client.WormholesClient", remap = false)
    public abstract static class TickParts {
        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientViewOutbound;flush"))
        private void wormholesPortalCost$outboundStarted(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partStarted();
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientViewOutbound;flush", shift = At.Shift.AFTER))
        private void wormholesPortalCost$outboundEnded(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partEnded(0);
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/render/ClientPortalRenderer;finishBuilds"))
        private void wormholesPortalCost$finishBuildsStarted(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partStarted();
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/render/ClientPortalRenderer;finishBuilds", shift = At.Shift.AFTER))
        private void wormholesPortalCost$finishBuildsEnded(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partEnded(1);
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientSeamlessTravel;tick"))
        private void wormholesPortalCost$seamlessStarted(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partStarted();
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientSeamlessTravel;tick", shift = At.Shift.AFTER))
        private void wormholesPortalCost$seamlessEnded(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partEnded(2);
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientArrivalPreparation;tick"))
        private void wormholesPortalCost$arrivalsStarted(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partStarted();
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientArrivalPreparation;tick", shift = At.Shift.AFTER))
        private void wormholesPortalCost$arrivalsEnded(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partEnded(3);
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientViewTick;tick"))
        private void wormholesPortalCost$viewTickStarted(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partStarted();
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientViewTick;tick", shift = At.Shift.AFTER))
        private void wormholesPortalCost$viewTickEnded(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partEnded(4);
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientLocalMeshSources;update"))
        private void wormholesPortalCost$localMeshesStarted(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partStarted();
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientLocalMeshSources;update", shift = At.Shift.AFTER))
        private void wormholesPortalCost$localMeshesEnded(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partEnded(5);
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientMeshViews;update"))
        private void wormholesPortalCost$meshViewsUpdateStarted(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partStarted();
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientMeshViews;update", shift = At.Shift.AFTER))
        private void wormholesPortalCost$meshViewsUpdateEnded(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partEnded(6);
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientMeshViews;tick"))
        private void wormholesPortalCost$meshViewsTickStarted(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partStarted();
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientMeshViews;tick", shift = At.Shift.AFTER))
        private void wormholesPortalCost$meshViewsTickEnded(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partEnded(7);
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientReflectionEntity;tick"))
        private void wormholesPortalCost$reflectionsStarted(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partStarted();
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientReflectionEntity;tick", shift = At.Shift.AFTER))
        private void wormholesPortalCost$reflectionsEnded(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partEnded(8);
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/WormholesClient;attach"))
        private void wormholesPortalCost$attachStarted(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partStarted();
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/WormholesClient;attach", shift = At.Shift.AFTER))
        private void wormholesPortalCost$attachEnded(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partEnded(9);
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientLevelSurface;refreshLight"))
        private void wormholesPortalCost$refreshLightStarted(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partStarted();
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/ClientLevelSurface;refreshLight", shift = At.Shift.AFTER))
        private void wormholesPortalCost$refreshLightEnded(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partEnded(10);
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/WormholesClient;registerDebugEntry"))
        private void wormholesPortalCost$debugEntryStarted(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partStarted();
        }

        @Inject(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lart/arcane/wormholes/modded/client/WormholesClient;registerDebugEntry", shift = At.Shift.AFTER))
        private void wormholesPortalCost$debugEntryEnded(Minecraft minecraft, CallbackInfo callback) {
            PortalCostTap.partEnded(11);
        }
    }

    @Mixin(targets = "art.arcane.wormholes.modded.client.render.PortalFrameStats", remap = false)
    public abstract static class Stats {
        @Inject(method = "overlayShown", at = @At("HEAD"), cancellable = true)
        private static void wormholesPortalCost$forced(CallbackInfoReturnable<Boolean> callback) {
            if (PortalCostTap.counting()) {
                callback.setReturnValue(true);
            }
        }

        @Inject(method = "finished", at = @At("HEAD"))
        private void wormholesPortalCost$finished(FrameSnapshot frame, CallbackInfo callback) {
            PortalCostTap.portalFrame(frame);
        }
    }

    @Mixin(value = ClientPortalRenderer.class, remap = false)
    public abstract static class Suppress {
        @Inject(method = "prepare", at = @At("HEAD"), cancellable = true)
        private void wormholesPortalCost$suppress(CallbackInfo callback) {
            if (PortalCostTap.suppressed()) {
                ((ClientPortalRenderer) (Object) this).discardFrame();
                callback.cancel();
            }
        }
    }
}
