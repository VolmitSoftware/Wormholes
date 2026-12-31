package art.arcane.wormholes.modded.client.render.iris;

import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

/** Runs without a GL context: any GL call here fails the test. */
public class IrisClipUniformsTest {
    private static final Vector4fc VIEW = new Vector4f(1.0F, 0.0F, 0.0F, 2.0F);
    private static final Vector4fc CLIP = new Vector4f(0.0F, 1.0F, 0.0F, 3.0F);
    private static final Vector4fc WORLD = new Vector4f(0.0F, 0.0F, 1.0F, 4.0F);
    private static final Vector4fc INNER = new Vector4f(0.0F, 0.0F, -1.0F, 5.0F);

    @Test
    public void theInnermostOpenLayerSuppliesThePlanes() {
        assertPlanes(null, null, null);
        try (IrisClipUniforms.Scope outer = IrisClipUniforms.open(VIEW, CLIP, WORLD)) {
            assertPlanes(CLIP, VIEW, WORLD);
            try (IrisClipUniforms.Scope inner = IrisClipUniforms.open(INNER, INNER, null)) {
                assertPlanes(INNER, INNER, null);
            }
            assertPlanes(CLIP, VIEW, WORLD);
        }
        assertPlanes(null, null, null);
    }

    @Test
    public void callersMayReuseTheirVectors() {
        Vector4f reused = new Vector4f(VIEW);
        try (IrisClipUniforms.Scope layer = IrisClipUniforms.open(reused, reused, reused)) {
            reused.zero();
            assertPlanes(VIEW, VIEW, VIEW);
        }
    }

    @Test
    public void anOuterLayerCannotCloseBeforeItsInnerLayer() {
        IrisClipUniforms.Scope outer = IrisClipUniforms.open(VIEW, CLIP, WORLD);
        IrisClipUniforms.Scope inner = IrisClipUniforms.open(INNER, INNER, INNER);
        assertThrows(IllegalStateException.class, outer::close);
        assertPlanes(INNER, INNER, INNER);
        inner.close();
        inner.close();
        assertPlanes(CLIP, VIEW, WORLD);
        outer.close();
        outer.close();
        assertPlanes(null, null, null);
    }

    @Test
    public void programsWithoutPlaneOrUniformStayUnclipped() {
        IrisClipUniforms.upload(3, 0, IrisClipUniforms.Space.CLIP);
        try (IrisClipUniforms.Scope layer = IrisClipUniforms.open(VIEW, CLIP, null)) {
            IrisClipUniforms.upload(3, 0, IrisClipUniforms.Space.WORLD);
            IrisClipPrograms.Binding.NONE.upload();
        }
        IrisClipUniforms.release();
    }

    private static void assertPlanes(Vector4fc clip, Vector4fc view, Vector4fc world) {
        assertPlane(clip, IrisClipUniforms.Space.CLIP);
        assertPlane(view, IrisClipUniforms.Space.VIEW);
        assertPlane(world, IrisClipUniforms.Space.WORLD);
    }

    private static void assertPlane(Vector4fc expected, IrisClipUniforms.Space space) {
        if (expected == null) {
            assertNull(IrisClipUniforms.plane(space));
        } else {
            assertEquals(expected, IrisClipUniforms.plane(space));
        }
    }
}
