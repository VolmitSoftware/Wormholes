package art.arcane.optics.gravity.mixin.client;

import art.arcane.optics.gravity.client.GravityRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(EntityRenderState.class)
public abstract class GravityRenderStateMixin implements GravityRenderState {
    @Unique private Quaternionf optics$modelRotation;

    @Override
    public Quaternionf opticsModelRotation() {
        return optics$modelRotation;
    }

    @Override
    public void opticsModelRotation(Quaternionf rotation) {
        optics$modelRotation = rotation;
    }
}
