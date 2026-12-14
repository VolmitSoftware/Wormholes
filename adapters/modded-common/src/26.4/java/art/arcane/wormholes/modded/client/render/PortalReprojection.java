package art.arcane.wormholes.modded.client.render;

import art.arcane.wormholes.modded.client.ClientPortalInteraction;
import art.arcane.wormholes.modded.client.WormholesClient;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;

/** A change in orientation around a fixed eye preserves the rays through a fully captured opening. */
public final class PortalReprojection<T> {
    private static final long TICK_NANOS = 50_000_000L;
    private static final long ANIMATION_NANOS = 16_666_667L;
    private final LongSupplier clock;
    private ClientPortalInteraction.HighlightKey highlight;
    private final Matrix4f rotation = new Matrix4f();
    private final Matrix4f lens = new Matrix4f();
    private List<T> openings = List.of();
    private Vec3 eye;
    private long tick;
    private long captured;
    private long maxAge;
    private boolean complete;

    public PortalReprojection() {
        this(System::nanoTime);
    }

    PortalReprojection(LongSupplier clock) {
        this.clock = clock;
    }

    private static ClientPortalInteraction.HighlightKey currentHighlight() {
        WormholesClient client = WormholesClient.instance();
        return client == null ? null : client.seamlessTravel().interaction().highlightKey();
    }

    public void forget() {
        highlight = null;
        openings = List.of();
        eye = null;
    }

    public void remember(CameraRenderState camera, Matrix4fc projection, List<T> views, long time, boolean fullyVisible, boolean animated) {
        eye = camera.pos;
        rotation.set(camera.viewRotationMatrix);
        lens.set(projection);
        openings = List.copyOf(views);
        tick = time;
        complete = fullyVisible;
        maxAge = animated ? ANIMATION_NANOS : TICK_NANOS;
        highlight = currentHighlight();
        captured = clock.getAsLong();
    }

    public boolean matches(CameraRenderState camera, Matrix4fc projection, List<T> views, long time) {
        return eye != null && tick == time && clock.getAsLong() - captured < maxAge
            && eye.equals(camera.pos) && (complete || sameFrustum(camera, projection))
            && openings.equals(views) && Objects.equals(highlight, currentHighlight());
    }

    private boolean sameFrustum(CameraRenderState camera, Matrix4fc projection) {
        // TAA shifts the optical center by subpixel offsets, even at rest. The sampler clamps
        // those edge samples. A real turn or zoom can expose rays outside a clipped capture.
        return rotation.equals(camera.viewRotationMatrix) && lens.m00() == projection.m00() && lens.m11() == projection.m11()
            && lens.equals(projection, 0.003f);
    }

    public Matrix4fc lens() {
        return lens;
    }

    public Matrix4fc rotation() {
        return rotation;
    }
}
