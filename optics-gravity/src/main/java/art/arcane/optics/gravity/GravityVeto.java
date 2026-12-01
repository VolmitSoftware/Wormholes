package art.arcane.optics.gravity;

import net.minecraft.world.entity.Entity;

@FunctionalInterface
public interface GravityVeto {
    boolean refuse(Entity entity, GravityChange change);
}
