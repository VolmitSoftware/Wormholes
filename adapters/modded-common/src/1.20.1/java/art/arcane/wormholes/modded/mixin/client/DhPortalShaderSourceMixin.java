package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.dh.DhClipTransformation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Distant Horizons 2.4 loads every shader stage through this method; its vertex shaders get the portal clip plane. */
@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.core.render.glObject.shader.Shader", remap = false)
public abstract class DhPortalShaderSourceMixin {
    @Inject(method = "loadFile", at = @At("RETURN"), require = 0)
    private static void wormholes$clipVertex(String path, boolean absolute, StringBuilder source, CallbackInfoReturnable<StringBuilder> callback) {
        StringBuilder loaded = callback.getReturnValue();
        if (loaded != null && path.endsWith(".vert")) {
            String original = loaded.toString();
            String patched = DhClipTransformation.vertex(original);
            if (patched != original) {
                loaded.setLength(0);
                loaded.append(patched);
            }
        }
    }
}
