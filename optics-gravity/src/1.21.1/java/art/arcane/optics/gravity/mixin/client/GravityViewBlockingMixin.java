package art.arcane.optics.gravity.mixin.client;

import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.gravity.MinecraftGravity;
import art.arcane.optics.gravity.client.GravityViewProbe;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ScreenEffectRenderer.class)
public abstract class GravityViewBlockingMixin {
    // Forge names the sampling method getOverlayBlock and NeoForge getViewBlockingStateAndPos.
    @WrapOperation(method = {"getViewBlockingState", "getOverlayBlock", "getViewBlockingStateAndPos"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/core/BlockPos$MutableBlockPos;set(DDD)Lnet/minecraft/core/BlockPos$MutableBlockPos;"))
    private static BlockPos.MutableBlockPos optics$gravityViewProbe(BlockPos.MutableBlockPos position, double x, double y, double z,
                                                                    Operation<BlockPos.MutableBlockPos> original) {
        LocalPlayer player = Minecraft.getInstance().player;
        GravityFrame frame = player == null ? GravityFrame.WORLD : MinecraftGravity.frame(player);
        if (frame.equals(GravityFrame.WORLD)) {
            return original.call(position, x, y, z);
        }
        Vec3 point = GravityViewProbe.point(frame, player.position(), player.getEyeY(), player.getEyePosition(), x, y, z);
        return original.call(position, point.x, point.y, point.z);
    }
}
