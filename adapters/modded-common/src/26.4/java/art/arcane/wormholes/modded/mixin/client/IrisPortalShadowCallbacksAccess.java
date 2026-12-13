package art.arcane.wormholes.modded.mixin.client;

import net.irisshaders.iris.api.v0.IrisShadowRenderCallback;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.shadows.ShadowRenderCallbacks", remap = false)
public interface IrisPortalShadowCallbacksAccess {
    @Accessor("CALLBACKS")
    static List<IrisShadowRenderCallback> wormholes$callbacks() {
        throw new AssertionError();
    }
}
