package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.ClientMeshEntities;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The biome ambient particles (ash, spores) a view's destination emits around the mapped eye come from the destination's biome. */
@Mixin(ClientLevel.class)
public abstract class MeshAmbientParticleMixin {
    @WrapOperation(method = "doAnimateTick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/attribute/EnvironmentAttributeSystem;getValue(Lnet/minecraft/world/attribute/EnvironmentAttribute;Lnet/minecraft/core/BlockPos;)Ljava/lang/Object;"))
    private Object wormholes$destinationAmbientParticles(EnvironmentAttributeSystem attributes, EnvironmentAttribute<?> attribute, BlockPos position,
                                                       Operation<Object> original) {
        ClientMeshEntities scene = ClientMeshEntities.inScope(this);
        return scene != null ? scene.ambientParticles(position) : original.call(attributes, attribute, position);
    }
}
