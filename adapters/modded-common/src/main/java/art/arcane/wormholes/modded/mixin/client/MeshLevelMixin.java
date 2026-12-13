package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.ClientMeshEntities;
import art.arcane.wormholes.modded.client.ProjectedEntityGuard;
import net.minecraft.core.BlockPos;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import java.util.function.Predicate;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
public abstract class MeshLevelMixin {
    @Shadow
    public abstract LevelLightEngine getLightEngine();

    public int getBrightness(LightLayer layer, BlockPos position) {
        ClientMeshEntities scene = ClientMeshEntities.active(this);
        return scene != null ? scene.brightness(layer, position) : getLightEngine().getLayerListener(layer).getLightValue(position);
    }

    public int getRawBrightness(BlockPos position, int skyDarken) {
        ClientMeshEntities scene = ClientMeshEntities.active(this);
        return scene != null ? scene.rawBrightness(position, skyDarken) : getLightEngine().getRawBrightness(position, skyDarken);
    }

    @ModifyVariable(method = "getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;",
        at = @At("HEAD"), argsOnly = true)
    private Predicate<? super Entity> wormholesWorldEntities(Predicate<? super Entity> selector, Entity source, AABB bounds, Predicate<? super Entity> originalSelector) {
        return (Object) this instanceof ClientLevel
            ? ProjectedEntityGuard.localTargets(source, ClientMeshEntities.worldEntityPredicate(source, selector)) : selector;
    }

    @Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
    private void wormholesMeshBlock(BlockPos position, CallbackInfoReturnable<BlockState> callback) {
        ClientMeshEntities scene = ClientMeshEntities.active(this);
        if (scene != null) {
            callback.setReturnValue(scene.blockState(position));
        }
    }

    @Inject(method = "getBlockEntity", at = @At("HEAD"), cancellable = true)
    private void wormholesMeshBlockEntity(BlockPos position, CallbackInfoReturnable<BlockEntity> callback) {
        ClientMeshEntities scene = ClientMeshEntities.active(this);
        if (scene != null) {
            callback.setReturnValue(scene.blockEntity(position));
        }
    }

    /** Inside a view's scope the level rains as the destination does. */
    @Inject(method = "getRainLevel", at = @At("HEAD"), cancellable = true)
    private void wormholesMeshRain(float partialTick, CallbackInfoReturnable<Float> callback) {
        ClientMeshEntities scene = ClientMeshEntities.inScope(this);
        if (scene != null) {
            callback.setReturnValue(scene.rainLevel());
        }
    }

    /** Inside a view's scope a column's height is the destination's surface there. */
    @Inject(method = "getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I", at = @At("HEAD"), cancellable = true)
    private void wormholesMeshHeight(Heightmap.Types type, int x, int z, CallbackInfoReturnable<Integer> callback) {
        ClientMeshEntities scene = ClientMeshEntities.inScope(this);
        if (scene != null) {
            callback.setReturnValue(scene.surface(x, z));
        }
    }

    /** Collisions inside a view read the view's blocks, which the level's own block reads answer while the scope is active. */
    @Inject(method = "getChunkForCollisions", at = @At("HEAD"), cancellable = true)
    private void wormholesMeshCollisions(int chunkX, int chunkZ, CallbackInfoReturnable<BlockGetter> callback) {
        if (ClientMeshEntities.active(this) != null) {
            callback.setReturnValue((BlockGetter) this);
        }
    }

    @Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
    private void wormholesMeshFluid(BlockPos position, CallbackInfoReturnable<FluidState> callback) {
        ClientMeshEntities scene = ClientMeshEntities.active(this);
        if (scene != null) {
            callback.setReturnValue(scene.blockState(position).getFluidState());
        }
    }
}
