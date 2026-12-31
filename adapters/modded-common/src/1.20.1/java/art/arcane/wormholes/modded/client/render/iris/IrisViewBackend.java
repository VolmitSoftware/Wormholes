package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.wormholes.modded.client.render.stencil.PipelineBackend;
import art.arcane.wormholes.modded.client.render.stencil.PortalLayer;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import art.arcane.wormholes.modded.mixin.client.IrisPortalPipelineAccess;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;

/**
 * Iris 1.7 and Oculus 1.8 on 1.20.1. With a shader pack active the main pass draws into Iris's own targets, which share the
 * main depth texture and are cleared and resolved by the one pipeline instance. A layer re-entering that pipeline mid-frame
 * would wipe the main view, so shaded frames refuse stencil layers and portals use the streamed path composited after Iris's
 * final pass.
 */
public final class IrisViewBackend implements PipelineBackend {
    public static final PipelineBackend INSTANCE = new IrisViewBackend();

    private final ArrayDeque<Enclosing> layers = new ArrayDeque<>();

    private IrisViewBackend() {
    }

    @Override
    public String name() {
        return deferred() ? "iris" : "iris-off";
    }

    @Override
    public boolean deferred() {
        return Iris.isPackInUseQuick();
    }

    @Override
    public boolean prepareView(PortalView view) {
        return !deferred();
    }

    @Override
    public void beginLayer(PortalLayer layer) {
        if (deferred()) {
            throw new IllegalStateException("A portal layer cannot re-enter an active Iris shader pipeline; shaded portals use the streamed path");
        }
        layers.push(new Enclosing(layer, pipelines().wormholes$pipeline(), IrisRendererSlot.read(layer.renderer()), IrisCapturedState.capture()));
    }

    @Override
    public void endLayer(PortalLayer layer) {
        Enclosing enclosing = layers.peek();
        if (enclosing == null || enclosing.layer() != layer) {
            throw new IllegalStateException("Iris portal layer " + layer.depth() + " closed out of order");
        }
        layers.pop();
        enclosing.restore();
    }

    private static IrisPortalPipelineAccess pipelines() {
        return (IrisPortalPipelineAccess) Iris.getPipelineManager();
    }

    /** The Iris state around a layer, which its {@code renderLevel} overwrites with shaders off too. */
    private record Enclosing(PortalLayer layer, @Nullable WorldRenderingPipeline selected, @Nullable WorldRenderingPipeline drawing,
                             IrisCapturedState captured) {
        private void restore() {
            try {
                captured.restore();
            } finally {
                try {
                    IrisRendererSlot.write(layer.renderer(), drawing);
                } finally {
                    pipelines().wormholes$pipeline(selected);
                }
            }
        }
    }
}
