package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.aperture.ApertureUvFrame;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.render.CaptureClock;
import art.arcane.optics.render.ViewStyle;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * The surface a styled view is captured into: one texel grid across the aperture's bounding rectangle, in the aperture's
 * own coordinates, so a capture stays fixed to the aperture while the camera moves. Render thread only.
 */
final class StyleSurface implements AutoCloseable {
    private static final int SURFACE_BYTES = 48;
    private static final int RESOLVE_BYTES = 112;
    private final CaptureClock clock = new CaptureClock();
    private ViewStyle style = ViewStyle.NONE;
    private ApertureDescriptor geometry;
    private ApertureUvFrame frame;
    private TextureTarget texture;
    private GpuFormat format;
    private GpuBuffer surfaceUniform;
    private GpuBuffer resolveUniform;
    private int frameWidth;
    private int frameHeight;
    private boolean filled;
    private long capturedNanos;
    private long previousNanos;
    private long captures;
    private float weight;

    /** Follows the portal's style, aperture, colour format and window size; what each change invalidates is kept apart. */
    void follow(ViewStyle next, ApertureDescriptor aperture, GpuFormat colorFormat, int width, int height) {
        clock.configure(next.frameRatio(), next.maxHz());
        if (aperture != geometry) {
            geometry = aperture;
            frame = ApertureUvFrame.of(aperture).relativeTo(aperture.originX(), aperture.originY(), aperture.originZ());
            closeSurfaceUniform();
        }
        ViewStyle.SurfaceSize size = next.surfaceSize(frame.width(), frame.height());
        if (texture == null || format != colorFormat || texture.width != size.columns() || texture.height != size.rows()) {
            closeTexture();
            texture = new TextureTarget("Wormholes style surface", size.columns(), size.rows(), colorFormat, null);
            format = colorFormat;
            try (RenderPass clear = PortalPasses.open(() -> "Wormholes style surface clear", texture.getColorTextureView(),
                Optional.of(new Vector4f(0.0f, 0.0f, 0.0f, 1.0f)), null, OptionalDouble.empty())) {
            }
            filled = false;
        }
        if (width != frameWidth || height != frameHeight) {
            frameWidth = width;
            frameHeight = height;
            clock.reset();
        }
        style = next;
    }

    /** Whether this frame renders the view and captures it: always until a first capture, never while held after one. */
    boolean due(long frameNumber, long nanos, boolean paused) {
        if (!filled) {
            return true;
        }
        return !style.hold() && clock.due(frameNumber, nanos, paused);
    }

    /** Forgets the capture, so the next styled frame captures at full weight; for a view that has been showing live. */
    void forget() {
        filled = false;
        clock.reset();
    }

    /**
     * Resolves {@code view}, just rendered with its aperture seen through {@code apertureToClip}, into the surface. Each texel
     * reads the view where its point on the aperture lands; {@code area} is the part of the view's target that was drawn.
     */
    void capture(PortalPipelines pipelines, TextureTarget view, Matrix4f apertureToClip, PortalViewport area, PortalGpuMesh screen,
                 long frameNumber, long nanos) {
        float weight = filled ? (float) style.trailWeight((nanos - capturedNanos) / 1_000_000_000.0D) : 1.0f;
        Matrix4f surfaceToClip = new Matrix4f(apertureToClip).mul(basis());
        if (resolveUniform == null) {
            resolveUniform = RenderSystem.getDevice().createBuffer(() -> "Portal style resolve", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST,
                RESOLVE_BYTES);
        }
        ByteBuffer data = MemoryUtil.memAlloc(RESOLVE_BYTES);
        try {
            surfaceToClip.get(data);
            data.position(64);
            data.putFloat(area.x()).putFloat(area.y()).putFloat(area.width()).putFloat(area.height());
            data.putFloat(texture.width).putFloat(texture.height).putFloat(0.0f).putFloat(0.0f);
            data.putFloat(view.width).putFloat(view.height).putFloat(weight).putFloat(0.0f).flip();
            RenderSystem.getDevice().createCommandEncoder().writeToBuffer(resolveUniform.slice(), data);
        } finally {
            MemoryUtil.memFree(data);
        }
        try (RenderPass pass = PortalPasses.open(() -> "Wormholes style capture", texture.getColorTextureView(), Optional.empty(), null,
            OptionalDouble.empty())) {
            pass.setPipeline(pipelines.resolve(pass));
            pass.setUniform("Resolve", resolveUniform);
            pass.setUniform("Sampler0", view.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            screen.draw(pass);
        }
        clock.captured(frameNumber, nanos);
        previousNanos = capturedNanos;
        capturedNanos = nanos;
        this.weight = weight;
        captures++;
        filled = true;
    }

    long captures() {
        return captures;
    }

    /** The weight the last capture was blended with. */
    float weight() {
        return weight;
    }

    long capturedNanos() {
        return capturedNanos;
    }

    long previousNanos() {
        return previousNanos;
    }

    /** Binds what the surface pipeline reads: the aperture-to-surface map and the surface with the style's filter. */
    void bind(RenderPass pass) {
        pass.setUniform("Surface", surfaceUniform());
        pass.setUniform("Sampler0", texture.getColorTextureView(), sampler());
    }

    GpuTextureView view() {
        return texture.getColorTextureView();
    }

    private GpuSampler sampler() {
        return RenderSystem.getSamplerCache().getClampToEdge(style.filter() == ViewStyle.Filter.SMOOTH ? FilterMode.LINEAR : FilterMode.NEAREST);
    }

    /** Surface {@code (s, t, 0)} to the aperture mesh's space: {@code corner + s * u + t * v}. */
    private Matrix4f basis() {
        Vec3d corner = frame.corner();
        Vec3d u = frame.u();
        Vec3d v = frame.v();
        return new Matrix4f((float) u.x(), (float) u.y(), (float) u.z(), 0.0f,
            (float) v.x(), (float) v.y(), (float) v.z(), 0.0f,
            0.0f, 0.0f, 0.0f, 0.0f,
            (float) corner.x(), (float) corner.y(), (float) corner.z(), 1.0f);
    }

    private GpuBuffer surfaceUniform() {
        if (surfaceUniform != null) {
            return surfaceUniform;
        }
        Vec3d corner = frame.corner();
        Vec3d u = frame.u();
        Vec3d v = frame.v();
        double uLength = u.x() * u.x() + u.y() * u.y() + u.z() * u.z();
        double vLength = v.x() * v.x() + v.y() * v.y() + v.z() * v.z();
        ByteBuffer data = MemoryUtil.memAlloc(SURFACE_BYTES);
        try {
            data.putFloat((float) corner.x()).putFloat((float) corner.y()).putFloat((float) corner.z()).putFloat(0.0f);
            data.putFloat((float) (u.x() / uLength)).putFloat((float) (u.y() / uLength)).putFloat((float) (u.z() / uLength)).putFloat(0.0f);
            data.putFloat((float) (v.x() / vLength)).putFloat((float) (v.y() / vLength)).putFloat((float) (v.z() / vLength)).putFloat(0.0f).flip();
            surfaceUniform = RenderSystem.getDevice().createBuffer(() -> "Portal style surface", GpuBuffer.USAGE_UNIFORM, data);
        } finally {
            MemoryUtil.memFree(data);
        }
        return surfaceUniform;
    }

    private void closeSurfaceUniform() {
        if (surfaceUniform != null) {
            surfaceUniform.close();
            surfaceUniform = null;
        }
    }

    private void closeTexture() {
        if (texture != null) {
            texture.destroyBuffers();
            texture = null;
        }
        filled = false;
    }

    @Override
    public void close() {
        closeTexture();
        closeSurfaceUniform();
        if (resolveUniform != null) {
            resolveUniform.close();
            resolveUniform = null;
        }
    }
}
