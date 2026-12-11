package art.arcane.wormholes.clientgametest;

import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiFramebuffer;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiGenericObjectShaderProgram;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiShadowCullingFrustum;
import com.seibel.distanthorizons.coreapi.DependencyInjection.OverrideInjector;
import net.irisshaders.iris.compat.dh.DHCompatInternal;

final class DistantHorizonsIrisState {
    private final DHCompatInternal compat = DHCompatInternal.current();
    private final IDhApiFramebuffer framebuffer = OverrideInjector.INSTANCE.get(IDhApiFramebuffer.class, 10);
    private final IDhApiGenericObjectShaderProgram generic = OverrideInjector.INSTANCE.get(IDhApiGenericObjectShaderProgram.class, 10);
    private final IDhApiShadowCullingFrustum frustum = OverrideInjector.INSTANCE.get(IDhApiShadowCullingFrustum.class, 10);

    boolean restored() {
        return compat == DHCompatInternal.current()
            && framebuffer == OverrideInjector.INSTANCE.get(IDhApiFramebuffer.class, 10)
            && generic == OverrideInjector.INSTANCE.get(IDhApiGenericObjectShaderProgram.class, 10)
            && frustum == OverrideInjector.INSTANCE.get(IDhApiShadowCullingFrustum.class, 10);
    }
}
