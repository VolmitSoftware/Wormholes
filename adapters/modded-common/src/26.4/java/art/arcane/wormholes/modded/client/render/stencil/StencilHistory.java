package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.render.PortalApertureMesh;
import art.arcane.wormholes.modded.client.render.PortalGpuMesh;
import art.arcane.wormholes.modded.client.render.PortalReprojection;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;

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
    private boolean turning;

    boolean stationary(CameraRenderState camera) {
        boolean stationary = camera.pos.equals(previousEye);
        previousEye = camera.pos;
        turning = !previousRotation.equals(camera.viewRotationMatrix);
        previousRotation.set(camera.viewRotationMatrix);
        return stationary;
    }

    boolean matches(RenderTarget main, CameraRenderState camera, Matrix4fc projection, List<PortalView> views, long tick) {
        return compatible(main) && pose.matches(camera, projection, views, tick);
    }

    private boolean compatible(RenderTarget main) {
        return color != null && color.width == main.width && color.height == main.height
            && color.getColorTexture().getFormat() == main.getColorTexture().getFormat();
    }

    void forget() {
        pose.forget();
    }

    void capture(RenderTarget main, CameraRenderState camera, Matrix4fc projection, List<PortalView> views, long tick,
                 PortalViewSelection.Camera selection, boolean animated) {
        int left = main.width, bottom = main.height, right = 0, top = 0;
        for (PortalView view : views) {
            PortalViewSelection.Window window = PortalViewSelection.coverage(view.surface(), selection);
            if (window == null) {
                return;
            }
            left = Math.min(left, Math.max(0, (int) ((window.minX() + 1) * main.width * .5) - 2));
            bottom = Math.min(bottom, Math.max(0, (int) ((window.minY() + 1) * main.height * .5) - 2));
            right = Math.max(right, Math.min(main.width, (int) ((window.maxX() + 1) * main.width * .5) + 3));
            top = Math.max(top, Math.min(main.height, (int) ((window.maxY() + 1) * main.height * .5) + 3));
        }
        boolean complete = left > 0 && bottom > 0 && right < main.width && top < main.height;
        // A clipped image only serves the same orientation. Avoid a full-screen GPU copy
        // on every frame of a turn when the next frame would immediately discard it.
        if (turning && !complete) {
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
        RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(main.getColorTexture(), color.getColorTexture(),
            0, left, bottom, left, bottom, right - left, top - bottom);
        pose.remember(camera, projection, views, tick, complete, animated);
    }

    void draw(RenderPass pass, CameraRenderState camera) {
        pass.setUniform("Sampler0", color.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
        Matrix4f previous = new Matrix4f(pose.lens()).mul(pose.rotation());
        pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(
            new DynamicGpuData.Transform(camera.viewRotationMatrix, new Vector4f(1), new Vector3f(), previous)));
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
