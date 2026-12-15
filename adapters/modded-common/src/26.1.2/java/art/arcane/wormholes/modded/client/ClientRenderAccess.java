package art.arcane.wormholes.modded.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.client.renderer.state.GameRenderState;

public final class ClientRenderAccess {
    private ClientRenderAccess() {
    }

    public static boolean solidRender(BlockState state, BlockGetter world, BlockPos position) {
        return state.isSolidRender();
    }

    public static RenderTarget mainTarget(Minecraft minecraft) {
        return minecraft.getMainRenderTarget();
    }

    public static void extractWeather(WeatherEffectRenderer renderer, ClientLevel level, float partialTick, Vec3 eye, WeatherRenderState state) {
        renderer.extractRenderState(level, (int) level.getGameTime(), partialTick, eye, state);
    }

    public static Camera mainCamera(Minecraft minecraft) {
        return minecraft.gameRenderer.getMainCamera();
    }

    public static GameRenderState gameState(Minecraft minecraft) {
        return minecraft.gameRenderer.getGameRenderState();
    }

    public static void finishLevelLoading(Minecraft minecraft, LevelLoadTracker tracker) {
        if (tracker == null) {
            return;
        }
        tracker.loadingPacketsReceived();
        tracker.tickClientLoad();
        if (tracker.isLevelReady() && minecraft.screen instanceof LevelLoadingScreen screen) {
            screen.onClose();
        }
    }

    public static boolean assignedEntityId(int entityId) {
        return entityId != 0;
    }


    public static String backendName() {
        return RenderSystem.tryGetDevice() == null ? null : RenderSystem.tryGetDevice().getBackendName();
    }

    public static boolean reversedDepth() {
        return false;
    }

    public static boolean zeroToOneDepth() {
        return RenderSystem.getDevice().isZZeroToOne();
    }
}
