package art.arcane.wormholes.clientgametest.mixin;

import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Particle.class)
public interface ParticlePositionTap {
    @Accessor("x")
    double wormholesTest$x();

    @Accessor("y")
    double wormholesTest$y();

    @Accessor("z")
    double wormholesTest$z();
}
