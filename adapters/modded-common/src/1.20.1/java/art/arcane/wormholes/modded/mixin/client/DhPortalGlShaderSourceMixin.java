package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.dh.DhClipTransformation;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Distant Horizons 3 returns an immutable string instead of the 2.x shader builder. */
@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.common.render.openGl.glObject.shader.GlShader", remap = false)
public abstract class DhPortalGlShaderSourceMixin {
    @ModifyReturnValue(method = "loadFile(Ljava/lang/String;Z)Ljava/lang/String;", at = @At("RETURN"))
    private static String wormholes$clipVertex(String source, String path, boolean absolute) {
        return absolute ? source : DhClipTransformation.transform(path, source);
    }
}
