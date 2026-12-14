package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.wormholes.modded.client.PortalOpening;
import art.arcane.wormholes.modded.client.render.PortalApertureMesh;
import art.arcane.wormholes.modded.client.render.PortalGpuMesh;
import art.arcane.wormholes.modded.client.render.PortalReprojection;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.List;

/** The outer scene already contains all the visible apertures. Keep one color attachment for all of them. */
final class StencilHistory implements AutoCloseable {
    private final PortalReprojection<PortalView> pose = new PortalReprojection<>();
    private TextureTarget color;
    private PortalGpuMesh batch;
    private Vec3 batchEye;
    private List<PortalView> batchViews = List.of();
    private Vec3 previousEye;
    private final Matrix4f previousRotation = new Matrix4f();
    private final Matrix4f lastRotation = new Matrix4f();
    private boolean turning;
    private final List<Region> regions = new ArrayList<>();
    private Region union;
    private boolean complete;
    private final List<Branch> branches = new ArrayList<>();
    private List<PortalView> recursiveRoots;
    private boolean recording;

    boolean stationary(CameraRenderState camera) {
        boolean stationary = camera.pos.equals(previousEye);
        previousEye = camera.pos;
        turning = !lastRotation.equals(camera.viewRotationMatrix);
        previousRotation.set(lastRotation);
        lastRotation.set(camera.viewRotationMatrix);
        union = null;
        return stationary;
    }

    boolean matches(RenderTarget main, CameraRenderState camera, Matrix4fc projection, List<PortalView> views, long tick,
                    PortalViewSelection.Camera selection, PortalViews tree) {
        if (!compatible(main) || !current(tree)) {
            return false;
        }
        if (!pose.needsCoverage(camera, projection)) {
            return pose.matches(camera, projection, views, tick);
        }
        return measure(main, views, selection) && pose.matches(camera, projection, views, tick,
            union.minX(main.width), union.minY(main.height), union.maxX(main.width), union.maxY(main.height));
    }

    private boolean compatible(RenderTarget main) {
        return color != null && color.width == main.width && color.height == main.height
            && color.getColorTexture().getFormat() == main.getColorTexture().getFormat();
    }

    void beginCapture(boolean eligible) {
        forget();
        recording = eligible;
    }

    boolean recording() {
        return recording;
    }

    // Retained views have immutable geometry, but their appearance and children can
    // change in the same tick. A root can also reappear through another root.
    private record Branch(PortalView view, List<PortalView> children, PortalOpening.Frame opening,
                          ApertureCoating coating, ViewStyle style) {}

    void include(PortalView view, PortalViews tree) {
        branches.add(new Branch(view, tree.children(view), view.opening(), view.coating(), view.style()));
        if (recursiveRoots == null && view.recursion() > 1) {
            recursiveRoots = List.copyOf(tree.current());
        }
    }

    boolean current(PortalViews tree) {
        if (recursiveRoots != null && !recursiveRoots.equals(tree.current())) {
            return false;
        }
        for (Branch branch : branches) {
            PortalView view = branch.view;
            if (!branch.children.equals(tree.children(view)) || !branch.opening.equals(view.opening())
                || !branch.coating.equals(view.coating()) || !branch.style.equals(view.style())) {
                return false;
            }
        }
        return true;
    }

    void levelChanged(Object level) {
        for (int i = 0; i < branches.size(); i++) {
            if (branches.get(i).view.destination() == level) {
                forget();
                return;
            }
        }
    }

    void forget() {
        recording = false;
        branches.clear();
        recursiveRoots = null;
        pose.forget();
    }

    private boolean measure(RenderTarget main, List<PortalView> views, PortalViewSelection.Camera selection) {
        if (union != null) {
            return true;
        }
        regions.clear();
        Region bounds = null;
        complete = true;
        for (PortalView view : views) {
            PortalViewSelection.Window window = PortalViewSelection.coverage(view.surface(), selection);
            if (window == null) {
                return false;
            }
            Region region = Region.padded(window, main.width, main.height);
            regions.add(region);
            bounds = bounds == null ? region : bounds.union(region);
            // A disconnected mask can have an entirely offscreen span even with interior bounds.
            complete &= view.surface().aperture().coverageRectangles().size() == 1;
        }
        union = bounds;
        complete &= union.left > 0 && union.bottom > 0 && union.right < main.width && union.top < main.height;
        return true;
    }

    void capture(RenderTarget main, CameraRenderState camera, Matrix4fc projection, List<PortalView> views, long tick,
                 PortalViewSelection.Camera selection, boolean animated) {
        recording = false;
        // A turn exposing new rays would discard this copy immediately. When turning
        // away, the next frame can usually reuse the shrinking part that remains.
        if (!measure(main, views, selection) || turning && !complete && !PortalReprojection.covers(previousRotation, projection,
            camera, projection, union.minX(main.width), union.minY(main.height), union.maxX(main.width), union.maxY(main.height))) {
            return;
        }
        if (!compatible(main)) {
            if (color != null) {
                color.destroyBuffers();
            }
            color = new TextureTarget("Wormholes stencil history", main.width, main.height, main.getColorTexture().getFormat(), null);
        }
        if (!camera.pos.equals(batchEye) || !batchViews.equals(views)) {
            releaseBatch();
            batch = PortalApertureMesh.batch(views, selection.eye());
            batchEye = camera.pos;
            batchViews = List.copyOf(views);
        }
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        if (splitCopies(regions, union)) {
            for (Region region : regions) {
                region.copy(encoder, main, color);
            }
        } else {
            union.copy(encoder, main, color);
        }
        pose.remember(camera, projection, views, tick, complete, animated);
    }

    // Save an extra copy command for nearby openings. Split widely spaced portals when
    // copying the empty space between them would cost more than the images themselves.
    static boolean splitCopies(List<Region> regions, Region union) {
        if (regions.size() < 2) {
            return false;
        }
        long area = 0;
        for (Region region : regions) {
            area += region.area();
        }
        return area * 2 < union.area();
    }

    record Region(int left, int bottom, int right, int top) {
        static Region padded(PortalViewSelection.Window window, int width, int height) {
            return new Region(Math.max(0, (int) ((window.minX() + 1) * width * .5) - 2),
                Math.max(0, (int) ((window.minY() + 1) * height * .5) - 2),
                Math.min(width, (int) ((window.maxX() + 1) * width * .5) + 3),
                Math.min(height, (int) ((window.maxY() + 1) * height * .5) + 3));
        }

        Region union(Region other) {
            return new Region(Math.min(left, other.left), Math.min(bottom, other.bottom),
                Math.max(right, other.right), Math.max(top, other.top));
        }

        double minX(int width) { return 2.0 * left / width - 1; }
        double maxX(int width) { return 2.0 * right / width - 1; }
        double minY(int height) { return 2.0 * bottom / height - 1; }
        double maxY(int height) { return 2.0 * top / height - 1; }

        long area() {
            return (long) (right - left) * (top - bottom);
        }

        void copy(CommandEncoder encoder, RenderTarget main, TextureTarget color) {
            encoder.copyTextureToTexture(main.getColorTexture(), color.getColorTexture(), 0, left, bottom, left, bottom,
                right - left, top - bottom);
        }
    }

    void draw(RenderPass pass, CameraRenderState camera, Matrix4fc projection) {
        pass.setUniform("Sampler0", color.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
        boolean aligned = pose.pixelAligned(camera, projection);
        Matrix4f previous = aligned ? new Matrix4f() : new Matrix4f(pose.lens()).mul(pose.rotation());
        pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(
            new DynamicGpuData.Transform(camera.viewRotationMatrix, new Vector4f(1), new Vector3f(aligned ? 1 : 0, 0, 0), previous)));
        batch.draw(pass);
    }

    void invalidate() {
        releaseBatch();
        previousEye = null;
        forget();
    }

    private void releaseBatch() {
        if (batch != null) {
            batch.close();
            batch = null;
            batchViews = List.of();
            batchEye = null;
        }
    }

    @Override
    public void close() {
        invalidate();
        if (color != null) {
            color.destroyBuffers();
            color = null;
        }
    }
}
