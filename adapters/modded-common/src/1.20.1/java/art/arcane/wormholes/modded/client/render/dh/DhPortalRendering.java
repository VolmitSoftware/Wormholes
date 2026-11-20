package art.arcane.wormholes.modded.client.render.dh;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.stencil.PortalLayerMath;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.logging.LogUtils;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Vector4dc;
import org.joml.Vector4fc;
import org.slf4j.Logger;

/**
 * Distant Horizons on 1.20.1 draws LODs with raw OpenGL into one level at a time and has no per-view LOD buffers, so
 * portal views borrow its main-view pass through {@link DhPortalLods}: a top-level stencil layer swaps the pass its
 * level render starts for one from the layer's eye, and a streamed view runs the pass into its own target or, when
 * shaded, into its own shader pipeline. Stencil layers and unshaded streamed views show no LODs under a shader pack,
 * whose DH programs would draw into the main pipeline's buffers mid-frame, and a failure turns view LODs off for the
 * session rather than every frame.
 */
public final class DhPortalRendering {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean PRESENT = WormholesRenderers.installed(WormholesRenderers.DISTANT_HORIZONS);
    private static final Scope NONE = () -> {
    };

    private static boolean failed;

    private DhPortalRendering() {
    }

    /**
     * Draws {@code destination}'s LODs into {@code target}, as seen from {@code eye} with the view rotation {@code view},
     * keeping the positive side of the view-space portal {@code plane}, or everything when it is {@code null}, and only
     * LODs more than {@code nearDepth} blocks along the view axis, when positive. With a shader pack the opaque pass draws solid LODs and the {@code translucent} pass, after the pack's deferred
     * passes, draws the water; without one the opaque pass draws both and the translucent pass does nothing. Returns
     * whether the DH pass ran.
     */
    public static boolean drawLods(ClientLevel destination, RenderTarget target, Vec3 eye, Matrix4fc view, Matrix4fc projection,
                                   Vector4fc plane, float nearDepth, boolean translucent) {
        if (!PRESENT || failed || destination == null) {
            return false;
        }
        try {
            DhPortalLods.draw(destination, target, eye, view, projection, plane, nearDepth, translucent);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            fail(failure);
            return false;
        }
    }

    public static Scope openMain(ClientLevel destination) {
        return NONE;
    }

    /**
     * Opens a stencil layer into {@code destination} seen from {@code camera}, so the DH pass the layer's level render
     * runs draws the destination's LODs from there. Mirrored and scaled layers show none: DH culls faces by its own
     * winding and knows no content scale.
     */
    public static Scope open(PortalView view, ClientLevel destination, Matrix4fc modelView, Matrix4fc projection, float partialTicks,
                             Vector4dc worldPlane, Vec3d camera) {
        if (!PRESENT || failed || Math.abs(modelView.determinant3x3() - 1.0F) > 1.0E-3F) {
            return NONE;
        }
        try {
            return DhPortalLods.openLayer(destination, new Vec3(camera.x(), camera.y(), camera.z()),
                PortalLayerMath.viewPlane(worldPlane, camera, modelView));
        } catch (RuntimeException | LinkageError failure) {
            fail(failure);
            return NONE;
        }
    }

    /** Draws the open layer's LODs in place of the DH pass its level render was about to run; false when none. */
    static boolean drawLayer() {
        if (failed) {
            return false;
        }
        try {
            return DhPortalLods.drawLayer();
        } catch (RuntimeException | LinkageError failure) {
            fail(failure);
            return false;
        }
    }

    /** Adds the portal clip plane to a Distant Horizons vertex shader source as DH loads it. */
    public static void patchShader(String path, StringBuilder source) {
        if (PRESENT) {
            DhClipPlanes.patch(path, source);
        }
    }

    /** Adds the portal clip plane to the vertex source of a shader pack's Distant Horizons program. */
    public static String patchPackShader(String source) {
        return PRESENT ? DhClipPlanes.vertex(source) : source;
    }

    /** A shader pack's Distant Horizons program was just bound. */
    public static void packProgramBound() {
        if (PRESENT) {
            DhClipPlanes.packProgramBound();
        }
    }

    /**
     * Puts Distant Horizons' depth texture back on a shader pipeline's DH framebuffers after the pipeline moved to
     * another main target. {@code dhCompat} is the pipeline's {@code DHCompat} instance, or {@code null} without one.
     */
    public static void reattachPackDepth(Object dhCompat) {
        if (PRESENT && dhCompat != null) {
            DhPackFramebuffers.reattach(dhCompat);
        }
    }

    private static void fail(Throwable failure) {
        failed = true;
        LOGGER.error("Unable to draw Distant Horizons LODs in portal views; views show their terrain only", failure);
    }

    public static void closeView(PortalView view) {
    }

    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
