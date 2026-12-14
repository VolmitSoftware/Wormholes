package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.wormholes.modded.client.PortalOpening;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.renderpearl.api.textures.GpuTexture;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.ArrayList;
import java.util.List;

/** A direct root owns only its captured rectangle in the shared colour and depth textures. */
final class DirectPortalCapture {
    private final PortalReprojection<Input> history;
    private final List<Input> inputs = new ArrayList<>();
    private PortalViewport requested;
    private PortalViewport captured;
    private TextureTarget target;
    private GpuTexture color;
    private GpuTexture depth;
    private Matrix4f inverse;
    private boolean singleRectangle;
    private boolean reuse;

    DirectPortalCapture(PortalReprojection<Input> history) {
        this.history = history;
    }

    void begin(PortalViewport viewport, boolean singleRectangle) {
        this.singleRectangle = singleRectangle;
        requested = viewport;
        inputs.clear();
    }

    // A root's texture already contains its children. Track even offscreen children so a move
    // into the opening, a reparent or a removal cannot leave stale pixels in the parent.
    void include(int key, PortalScene scene, PortalOpening.Frame opening, long sections, int recursion, int reach) {
        inputs.add(new Input(key, scene, scene.geometry(), scene.environment(), scene.affine(), opening, scene.coating(),
            scene.contentRevision(), sections, recursion, reach, scene.contentReach()));
    }

    record Input(int key, PortalScene scene, ApertureDescriptor geometry, EnvironmentState environment,
                 ViewStreamMessage.PortalAffine affine, PortalOpening.Frame opening, ApertureCoating coating,
                 long content, long sections, int recursion, int reach, int contentReach) {}

    void remember(TextureTarget target, Matrix4f inverse, CameraRenderState camera, Matrix4fc lens, long tick, boolean animated) {
        this.target = target;
        color = target.getColorTexture();
        depth = target.getDepthTexture();
        this.inverse = inverse;
        captured = requested;
        // A disconnected mask can have an entirely offscreen piece even when its visible
        // bounding rectangle touches no screen edge. Require a ray coverage check in that case.
        boolean complete = singleRectangle && captured.x() > 0 && captured.y() > 0
            && captured.x() + captured.width() < target.width && captured.y() + captured.height() < target.height;
        history.remember(camera, lens, inputs, tick, complete, animated);
    }

    void forget() {
        history.forget();
        target = null;
        color = null;
        depth = null;
        inverse = null;
        reuse = false;
    }

    TextureTarget target() {
        return target;
    }

    Matrix4fc inverse() {
        return inverse;
    }

    boolean reuse() {
        return reuse;
    }

    /** The direct target is full resolution. Unchanged rays can sample the exact screen texel. */
    boolean pixelAligned(CameraRenderState camera, Matrix4fc lens) {
        return !reuse || history.rotation().equals(camera.viewRotationMatrix) && history.lens().equals(lens);
    }

    private boolean matches(CameraRenderState camera, Matrix4fc lens, long tick, int width, int height) {
        return target != null && target.width == width && target.height == height
            && color != null && color == target.getColorTexture() && !color.isClosed()
            && depth != null && depth == target.getDepthTexture() && !depth.isClosed()
            && history.matches(camera, lens, inputs, tick,
                2.0 * requested.x() / width - 1, 2.0 * requested.y() / height - 1,
                2.0 * (requested.x() + requested.width()) / width - 1, 2.0 * (requested.y() + requested.height()) / height - 1);
    }

    /** Resolve all conflicts before the first clear. A redraw may itself displace another saved rectangle. */
    static boolean plan(List<DirectPortalCapture> views, CameraRenderState camera, Matrix4fc lens, long tick, int width, int height) {
        List<DirectPortalCapture> redraw = new ArrayList<>();
        for (DirectPortalCapture view : views) {
            view.reuse = view.matches(camera, lens, tick, width, height);
            if (!view.reuse) {
                redraw.add(view);
            }
        }
        for (int i = 0; i < redraw.size() && redraw.size() < views.size(); i++) {
            PortalViewport write = redraw.get(i).requested;
            for (DirectPortalCapture view : views) {
                if (view.reuse && view.captured.intersect(write) != null) {
                    view.reuse = false;
                    redraw.add(view);
                }
            }
        }
        for (DirectPortalCapture view : redraw) {
            view.forget();
        }
        return redraw.size() < views.size();
    }
}
