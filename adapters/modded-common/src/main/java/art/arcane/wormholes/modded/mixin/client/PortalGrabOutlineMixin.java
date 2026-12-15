package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.PortalGrabInput;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class PortalGrabOutlineMixin {
    @Inject(method = "finalizeGizmoCollection", at = @At("HEAD"))
    private void wormholes$grabOutline(CallbackInfo callback) {
        if (!PortalGrabInput.showOutline() || PortalStencilRenderer.instance().nested()) {
            return;
        }
        try (var ignored = ((LevelRenderer) (Object) this).collectPerFrameRenderThreadGizmos()) {
            PortalGrabInput.drawOutline((from, to, color) -> {
                Vec3 start = new Vec3(from.x(), from.y(), from.z());
                Vec3 end = new Vec3(to.x(), to.y(), to.z());
                Gizmos.line(start, end, 0xcc10202c, 4.0F).setAlwaysOnTop();
                Gizmos.line(start, end, color, 2.0F).setAlwaysOnTop();
            });
        }
    }
}
