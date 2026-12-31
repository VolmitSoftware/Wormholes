package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.stencil.ClipPlaneShaders;
import art.arcane.wormholes.modded.client.render.stencil.ClippedProgram;
import art.arcane.wormholes.modded.client.render.stencil.PortalClipState;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Vector4fc;
import org.lwjgl.opengl.GL20C;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every draw applies its program, but a program keeps its uniforms, so the plane is only written after it changed. */
@Mixin(ShaderInstance.class)
public abstract class PortalClipUniformMixin implements ClippedProgram {
    @Shadow @Final private int programId;
    @Unique private boolean wormholes$located;
    @Unique private int wormholes$planeLocation;
    @Unique private int wormholes$planeRevision;

    @Override
    public void wormholes$uploadClipPlane() {
        if (!wormholes$located) {
            wormholes$located = true;
            wormholes$planeLocation = GL20C.glGetUniformLocation(programId, ClipPlaneShaders.CLIP_PLANE);
        }
        if (wormholes$planeLocation < 0 || wormholes$planeRevision == PortalClipState.revision()) {
            return;
        }
        Vector4fc plane = PortalClipState.current();
        GL20C.glUniform4f(wormholes$planeLocation, plane.x(), plane.y(), plane.z(), plane.w());
        wormholes$planeRevision = PortalClipState.revision();
    }

    @Inject(method = "apply()V", at = @At("TAIL"))
    private void wormholes$clipPlane(CallbackInfo callback) {
        wormholes$uploadClipPlane();
    }
}
