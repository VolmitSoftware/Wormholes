package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.wormholes.modded.client.render.stencil.PipelineBackend;
import art.arcane.wormholes.modded.client.render.stencil.PortalLayer;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import net.irisshaders.iris.Iris;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4fc;

import java.util.ArrayDeque;

/** Portal layers with Iris installed. Layers need their Iris state isolated with shaders off too. */
public final class IrisViewBackend implements PipelineBackend {
    public static final PipelineBackend INSTANCE = new IrisViewBackend();

    private final ArrayDeque<IrisLayerScope> layers = new ArrayDeque<>();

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
    public void prepareViews(CameraRenderState camera, Matrix4fc projection) {
        if (!deferred()) {
            return;
        }
        IrisPipelines.requestViews(camera, projection);
        IrisViewPipelines.preparationStep();
    }

    @Override
    public boolean prepareView(PortalView view) {
        return !deferred() || IrisViewPipelines.prepareView(view);
    }

    @Override
    public void closeView(PortalView view) {
        IrisViewPipelines.forget(view);
    }

    @Override
    public void beginLayer(PortalLayer layer) {
        layers.push(IrisLayerScope.open(layer, deferred()));
    }

    @Override
    public void endLayer(PortalLayer layer) {
        IrisLayerScope scope = layers.peek();
        if (scope == null || scope.layer() != layer) {
            throw new IllegalStateException("Iris portal layer " + layer.depth() + " closed out of order");
        }
        layers.pop();
        scope.close();
    }
}
