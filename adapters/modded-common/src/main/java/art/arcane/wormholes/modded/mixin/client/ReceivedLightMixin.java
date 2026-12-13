package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.ReceivedLight;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A received light section equal to the one the client holds does not rebuild the sections around it. It is still queued
 * as vanilla does, so a removal of the column queued before it cannot leave the section without light.
 */
@Mixin(ClientPacketListener.class)
public abstract class ReceivedLightMixin {
    @WrapOperation(method = "readSectionList", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/lighting/LevelLightEngine;queueSectionData(Lnet/minecraft/world/level/LightLayer;Lnet/minecraft/core/SectionPos;Lnet/minecraft/world/level/chunk/DataLayer;)V"),
        require = 1)
    private void wormholes$compareReceivedLight(LevelLightEngine engine, LightLayer layer, SectionPos section, DataLayer data, Operation<Void> original,
                                               @Share("unchanged") LocalBooleanRef unchanged) {
        unchanged.set(data != null && ReceivedLight.unchanged(engine.getLayerListener(layer).getDataLayerData(section), data));
        original.call(engine, layer, section, data);
    }

    @WrapWithCondition(method = "readSectionList", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;setSectionDirtyWithNeighbors(III)V"), require = 1)
    private boolean wormholes$rebuildChangedLight(ClientLevel level, int x, int y, int z, @Share("unchanged") LocalBooleanRef unchanged) {
        return !unchanged.get();
    }
}
