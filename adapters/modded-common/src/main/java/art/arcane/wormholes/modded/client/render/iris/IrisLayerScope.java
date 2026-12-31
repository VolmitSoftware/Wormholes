package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.render.stencil.PortalLayer;
import art.arcane.wormholes.modded.client.render.stencil.ViewCutCaps;
import art.arcane.wormholes.modded.client.render.stencil.ViewTransforms;
import art.arcane.wormholes.modded.mixin.client.IrisPortalPipelineAccess;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.PipelineManager;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector4dc;
import org.joml.Vector4f;

import java.util.ArrayDeque;

/** All Iris state one portal layer changes, as undo steps that {@link #close} runs in reverse. */
final class IrisLayerScope implements AutoCloseable {
    private final PortalLayer layer;
    private final ArrayDeque<Runnable> undo = new ArrayDeque<>();

    private IrisLayerScope(PortalLayer layer) {
        this.layer = layer;
    }

    static IrisLayerScope open(PortalLayer layer, boolean shaded) {
        IrisLayerScope scope = new IrisLayerScope(layer);
        try {
            scope.enter(shaded);
            return scope;
        } catch (RuntimeException | Error failure) {
            try {
                scope.close();
            } catch (RuntimeException | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    PortalLayer layer() {
        return layer;
    }

    @Override
    public void close() {
        Throwable failure = null;
        while (!undo.isEmpty()) {
            try {
                undo.pop().run();
            } catch (RuntimeException | Error cleanup) {
                if (failure == null) {
                    failure = cleanup;
                } else {
                    failure.addSuppressed(cleanup);
                }
            }
        }
        if (failure instanceof Error error) {
            throw error;
        }
        if (failure instanceof RuntimeException exception) {
            throw exception;
        }
    }

    private void enter(boolean shaded) {
        if (shaded) {
            // Outermost: it puts back the matrices, textures and framebuffer that every later step may touch.
            undo.push(IrisViewPipelines.open(layer.view())::close);
        }
        keepSelection();
        if (shaded) {
            resetShadowUniforms();
        }
        emptySlot();
        undo.push(clip()::close);
        // Iris skips uniforms it already wrote this frame, so each change of camera has to look like a new frame.
        undo.push(IrisLayerUniforms::transition);
        IrisLayerUniforms.transition();
    }

    private void keepSelection() {
        PipelineManager manager = Iris.getPipelineManager();
        WorldRenderingPipeline selected = manager.getPipelineNullable();
        undo.push(() -> ((IrisPortalPipelineAccess) manager).wormholes$pipeline(selected));
    }

    private void resetShadowUniforms() {
        IrisShadowUniforms saved = IrisShadowUniforms.reset(layer.renderer());
        if (saved != null) {
            undo.push(saved::restore);
        }
    }

    private void emptySlot() {
        LevelRenderer renderer = layer.renderer();
        WorldRenderingPipeline drawing = IrisRendererSlot.read(renderer);
        undo.push(() -> IrisRendererSlot.write(renderer, drawing));
        // Empty, so that the nested render starts with the destination's pipeline.
        IrisRendererSlot.write(renderer, null);
    }

    private IrisClipUniforms.Scope clip() {
        Vec3 eye = layer.camera().pos;
        Vector4f view = ViewTransforms.toView(layer.worldClipPlane(), new Vec3d(eye.x, eye.y, eye.z), layer.camera().viewRotationMatrix);
        return IrisClipUniforms.open(view, layer.clipSpacePlane(), casterPlane(layer));
    }

    /** The sun can see roofs and walls behind an open portal. Clip its casters only for capped cuts. */
    private static @Nullable Vector4f casterPlane(PortalLayer layer) {
        if (!ViewCutCaps.present(layer)) {
            return null;
        }
        Vector4dc world = layer.worldClipPlane();
        Vec3 eye = layer.camera().pos;
        return new Vector4f((float) world.x(), (float) world.y(), (float) world.z(),
            (float) (world.w() + world.x() * eye.x + world.y() * eye.y + world.z() * eye.z));
    }
}
