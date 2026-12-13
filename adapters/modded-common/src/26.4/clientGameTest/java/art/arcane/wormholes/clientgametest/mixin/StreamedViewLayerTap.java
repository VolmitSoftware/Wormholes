package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.FrameHitchTap;
import art.arcane.wormholes.clientgametest.PortalEntityRenderTap;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.PortalScene;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import art.arcane.wormholes.modded.client.render.stencil.PortalViews;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayDeque;
import java.util.List;

/**
 * A streamed projection drawn per projection is one view layer: its entities are submitted while {@code renderPortal}
 * runs, and the projections nested in it are drawn inside that call, so its entry and exit bracket the layer the way
 * the stencil path's level render does. The layer is named by the view whose stream the projection draws.
 */
@Mixin(targets = "art.arcane.wormholes.modded.client.render.ClientPortalRenderer", remap = false)
public abstract class StreamedViewLayerTap {
    private static final ArrayDeque<Boolean> ENTERED = new ArrayDeque<>();

    @Shadow
    @Final
    private Matrix4f frameProjection;

    @Inject(method = "renderPortal", at = @At("HEAD"), require = 1, allow = 1)
    private void wormholesTest$streamedLayerEnter(@Coerce Object portal, @Coerce Object dimensions, CallbackInfoReturnable<Boolean> callback) {
        int depth = ((DimensionsAccess) dimensions).wormholesTest$streamedDepth() + 1;
        FrameHitchTap.viewDrawn(depth);
        PortalView view = view(((PortalAccess) portal).wormholesTest$streamedKey());
        CameraRenderState camera = ((PortalAccess) portal).wormholesTest$streamedCamera();
        boolean entered = view != null && camera != null;
        if (entered) {
            PortalEntityRenderTap.enter(view, camera, new Matrix4f(frameProjection), depth);
            PortalEntityRenderTap.extracted(((PortalAccess) portal).wormholesTest$streamedScene().entities());
        }
        ENTERED.push(entered);
    }

    @Inject(method = "renderPortal", at = @At("RETURN"), require = 1)
    private void wormholesTest$streamedLayerLeave(@Coerce Object portal, @Coerce Object dimensions, CallbackInfoReturnable<Boolean> callback) {
        if (!ENTERED.isEmpty() && ENTERED.pop()) {
            PortalEntityRenderTap.leave();
        }
    }

    private static PortalView view(int streamKey) {
        WormholesClient client = WormholesClient.instance();
        if (client == null) {
            return null;
        }
        PortalViews views = client.portalViews();
        ArrayDeque<PortalView> pending = new ArrayDeque<>(views.current());
        while (!pending.isEmpty()) {
            PortalView candidate = pending.poll();
            if (views.streamKey(candidate) == streamKey) {
                return candidate;
            }
            List<PortalView> children = views.children(candidate);
            pending.addAll(children);
        }
        return null;
    }

    @Mixin(targets = "art.arcane.wormholes.modded.client.render.ClientPortalRenderer$Portal", remap = false)
    public interface PortalAccess {
        @Accessor("key")
        int wormholesTest$streamedKey();

        @Accessor("camera")
        CameraRenderState wormholesTest$streamedCamera();

        @Accessor("scene")
        PortalScene wormholesTest$streamedScene();
    }

    @Mixin(targets = "art.arcane.wormholes.modded.client.render.ClientPortalRenderer$RenderDimensions", remap = false)
    public interface DimensionsAccess {
        @Accessor("depth")
        int wormholesTest$streamedDepth();
    }
}
