package prism.probes;

import net.minecraft.client.Camera;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import prism.PortalWalk;

@Mixin(targets = "art.arcane.wormholes.modded.client.render.stencil.PortalWorldRenderer", remap = false)
abstract class FogProbe {
    @Inject(method = "fillCamera", at = @At("TAIL"))
    private static void sample(CameraRenderState target, CameraRenderState outer, @Coerce Camera camera, Vec3 pos,
                               Matrix4f view, Matrix4f projection, Frustum frustum, FogData fog, CallbackInfo ci) {
        PortalWalk.exitFog = target.fogType.name();
    }
}
