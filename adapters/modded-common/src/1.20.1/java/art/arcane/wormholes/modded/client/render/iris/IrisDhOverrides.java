package art.arcane.wormholes.modded.client.render.iris;

import com.seibel.distanthorizons.api.interfaces.override.IDhApiOverrideable;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiFramebuffer;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiGenericObjectShaderProgram;
import com.seibel.distanthorizons.coreapi.DependencyInjection.OverrideInjector;
import net.irisshaders.iris.compat.dh.DhFrameBufferWrapper;
import net.irisshaders.iris.compat.dh.IrisGenericRenderProgram;

/**
 * Before each Distant Horizons pass, Iris unbinds the current pipeline's framebuffer and program overrides and binds
 * them again. An override bound by another pipeline (a crossing renders the destination's dimension with its own
 * pipeline) or by a wrapper Iris has since replaced is never unbound, and Distant Horizons then rejects Iris's bind at
 * the same priority on every pass. Releasing whatever Iris override holds that priority first lets the current
 * pipeline bind. Render thread only; Iris and Distant Horizons must both be present.
 */
public final class IrisDhOverrides {
    /** {@code IDhApiOverrideable}'s default priority, which Iris's overrides keep. */
    private static final int IRIS_PRIORITY = 10;
    private static final int MAX_RELEASES = 8;

    private IrisDhOverrides() {
    }

    public static void release() {
        release(IDhApiFramebuffer.class, DhFrameBufferWrapper.class);
        release(IDhApiGenericObjectShaderProgram.class, IrisGenericRenderProgram.class);
    }

    private static <T extends IDhApiOverrideable> void release(Class<T> type, Class<?> owner) {
        for (int released = 0; released < MAX_RELEASES; released++) {
            T bound = OverrideInjector.INSTANCE.get(type, IRIS_PRIORITY);
            if (!owner.isInstance(bound)) {
                return;
            }
            OverrideInjector.INSTANCE.unbind(type, bound);
        }
    }
}
