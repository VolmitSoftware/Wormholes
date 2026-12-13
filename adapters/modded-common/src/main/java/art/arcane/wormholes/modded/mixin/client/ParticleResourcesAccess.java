package art.arcane.wormholes.modded.mixin.client;

import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleResources;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ParticleEngine.class)
public interface ParticleResourcesAccess {
    @Accessor("resourceManager")
    ParticleResources wormholes$resources();
}
