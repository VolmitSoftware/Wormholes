package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.mixin.client.SceneEntityDispatcherAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;

/** What the two shared entity dispatchers know about the level drawn last. Drawing another level overwrites all of it. */
record DispatcherState(Level entityLevel, Camera entityCamera, Entity aimed, Level blockEntityLevel, Camera blockEntityCamera, HitResult hit) {
    static DispatcherState capture() {
        EntityRenderDispatcher entities = Minecraft.getInstance().getEntityRenderDispatcher();
        BlockEntityRenderDispatcher blockEntities = Minecraft.getInstance().getBlockEntityRenderDispatcher();
        return new DispatcherState(((SceneEntityDispatcherAccess) entities).wormholes$level(), entities.camera, entities.crosshairPickEntity,
            blockEntities.level, blockEntities.camera, blockEntities.cameraHitResult);
    }

    void restore() {
        EntityRenderDispatcher entities = Minecraft.getInstance().getEntityRenderDispatcher();
        entities.setLevel(entityLevel);
        entities.camera = entityCamera;
        entities.crosshairPickEntity = aimed;
        if (entityCamera != null) {
            entities.overrideCameraOrientation(entityCamera.rotation());
        }
        BlockEntityRenderDispatcher blockEntities = Minecraft.getInstance().getBlockEntityRenderDispatcher();
        blockEntities.level = blockEntityLevel;
        blockEntities.camera = blockEntityCamera;
        blockEntities.cameraHitResult = hit;
    }
}
