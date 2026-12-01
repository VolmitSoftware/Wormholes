package art.arcane.optics.gravity.mixin.client;

import art.arcane.optics.gravity.client.GravityClient;
import art.arcane.optics.gravity.client.GravityRenderState;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
public abstract class GravityEntityRendererMixin {
    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void optics$extractGravity(Entity entity, EntityRenderState state, float partialTicks, CallbackInfo callback) {
        Quaternionf rotation = GravityClient.rotation(entity, partialTicks);
        ((GravityRenderState) state).opticsModelRotation(rotation);
        if (rotation != null && state.nameTagAttachment != null) {
            Vector3f tag = rotation.transform(new Vector3f((float) state.nameTagAttachment.x, (float) state.nameTagAttachment.y,
                (float) state.nameTagAttachment.z));
            state.nameTagAttachment = new Vec3(tag.x(), tag.y(), tag.z());
        }
    }
}
