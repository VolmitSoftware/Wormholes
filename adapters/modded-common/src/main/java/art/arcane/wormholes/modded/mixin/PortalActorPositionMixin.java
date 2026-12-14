package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.clientview.PortalInteractionContext;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Read accessors only. The position used for registration and actual movement stays untouched. */
@Mixin(Entity.class)
public abstract class PortalActorPositionMixin {
    @ModifyExpressionValue(method = {"position", "getX()D", "getY()D", "getZ()D"},
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/Entity;position:Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 wormholes$position(Vec3 actual) {
        var context = PortalInteractionContext.current(this);
        return context == null ? actual : context.position();
    }

    @ModifyExpressionValue(method = {"blockPosition", "getBlockX", "getBlockY", "getBlockZ"},
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/Entity;blockPosition:Lnet/minecraft/core/BlockPos;"))
    private BlockPos wormholes$block(BlockPos actual) {
        var context = PortalInteractionContext.current(this);
        return context == null ? actual : context.block();
    }

    @ModifyReturnValue(method = "chunkPosition", at = @At("RETURN"))
    private ChunkPos wormholes$chunk(ChunkPos actual) {
        var context = PortalInteractionContext.current(this);
        return context == null ? actual : context.chunk();
    }

    @ModifyReturnValue(method = "getBoundingBox", at = @At("RETURN"))
    private AABB wormholes$bounds(AABB actual) {
        var context = PortalInteractionContext.current(this);
        return context == null ? actual : context.bounds();
    }

    @ModifyReturnValue(method = "getEyePosition", at = @At("RETURN"))
    private Vec3 wormholes$eye(Vec3 actual) {
        var context = PortalInteractionContext.current(this);
        return context == null ? actual : context.eye();
    }

    @ModifyReturnValue(method = "getEyeY", at = @At("RETURN"))
    private double wormholes$eyeY(double actual) {
        var context = PortalInteractionContext.current(this);
        return context == null ? actual : context.eye().y;
    }

    @ModifyReturnValue(method = "getYRot", at = @At("RETURN"))
    private float wormholes$yaw(float actual) {
        var context = PortalInteractionContext.current(this);
        return context == null ? actual : context.view().look().yaw();
    }

    @ModifyReturnValue(method = "getXRot", at = @At("RETURN"))
    private float wormholes$pitch(float actual) {
        var context = PortalInteractionContext.current(this);
        return context == null ? actual : context.view().look().pitch();
    }
}
