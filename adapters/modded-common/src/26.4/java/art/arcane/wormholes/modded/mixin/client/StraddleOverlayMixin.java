package art.arcane.wormholes.modded.mixin.client;

import art.arcane.optics.crossing.GravityFrame;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import art.arcane.wormholes.modded.client.ClientStraddles;
import art.arcane.optics.gravity.client.GravityOverlay;
import art.arcane.optics.gravity.MinecraftGravity;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import org.spongepowered.asm.mixin.Mixin;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelExtractor.class)
public abstract class StraddleOverlayMixin {
    @WrapOperation(method = "/^get(?:ViewBlockingState|ViewBlockingStateAndPos|OverlayBlock)$/", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/phys/AABB;move(DDD)Lnet/minecraft/world/phys/AABB;"), require = 1, allow = 1)
    private static AABB wormholes$gravityOverlayProbe(AABB bounds, double x, double y, double z, Operation<AABB> original,
                                                      LocalPlayer player, Frustum frustum) {
        AABB moved = original.call(bounds, x, y, z);
        if (MinecraftGravity.frame(player).equals(GravityFrame.WORLD)) {
            return moved;
        }
        return new AABB(GravityOverlay.sample(player, moved.getMinPosition()), GravityOverlay.sample(player, moved.getMaxPosition()));
    }

    @Inject(method = "extractPlayerState", at = @At("RETURN"))
    private void wormholes$straddleOverlay(Camera camera, DeltaTracker tracker, float partialTicks, PlayerRenderState state, CallbackInfo callback) {
        if (ClientStraddles.hidesInWallOverlay(Minecraft.getInstance().player)) {
            state.blockOverlay = null;
        }
    }
}
