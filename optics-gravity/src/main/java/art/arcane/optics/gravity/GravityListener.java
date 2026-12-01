package art.arcane.optics.gravity;

import net.minecraft.world.entity.Entity;

@FunctionalInterface
public interface GravityListener {
    void changed(Entity entity, GravityChange change);
}
