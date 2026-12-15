package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.aperture.AperturePolygon;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.transform.Affine;
import org.joml.Matrix4d;
import org.joml.Vector4d;
import org.joml.Vector4f;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class PortalParentClipTest {
    private static ApertureDescriptor geometry(Face face, int position) {
        return new ApertureDescriptor(position, 64, -position, face.ordinal(), true, 0, true, 4, 3, new long[]{4095},
            ShapeDescriptor.FULL, 0, 0, 1, 64, 6, 0, 0, 0, 0, 0, 0, 0.0, 1, 12, List.of());
    }

    @Test
    public void movingAndScaledParentsMatchTheShaderPlaneAndNeverSuppressASurvivingCorner() {
        Random random = new Random(120664);
        int hidden = 0;
        for (var face : List.of(Face.U, Face.D, Face.E, Face.W, Face.N, Face.S)) {
            for (int position : new int[]{0, -29999987, 29999987}) {
                var geometry = geometry(face, position);
                var aperture = AperturePolygon.from(geometry);
                for (int i = 0; i < 512; i++) {
                    boolean front = random.nextBoolean();
                    var plane = new AperturePolygon.Plane(0, 0, 1, random.nextDouble() * 24 - 12);
                    var parent = new Matrix4d().translate(position, 1024, -position).rotateXYZ(.85, -.5, i * .05);
                    var child = new Matrix4d(parent).rotateXYZ(i * .01, i * -.51, .17)
                        .scale(.125 + random.nextDouble() * 3, i % 2 == 0 ? -1 : 1, 1)
                        .translate(-position, -64, position);
                    var clip = PortalParentClip.resolve(null, plane, front, parent, child, geometry, aperture, null);
                    // Original double precision transformation followed by the shader's float coefficients.
                    var v = new Matrix4d(parent).invert().mul(child).transpose()
                        .transform(new Vector4d(plane.x(), plane.y(), plane.z(), plane.offset()));
                    var reference = new Vector4f((float) v.x, (float) v.y, (float) v.z,
                        (float) (v.w + v.x * geometry.originX() + v.y * geometry.originY() + v.z * geometry.originZ()));
                    if (!front) reference.negate();
                    assertEquals(reference, clip.uniform());
                    boolean discarded = true;
                    for (var point : aperture.vertices(aperture.rectangles().get(0))) {
                        var vertex = new Vector4f((float) (point.x() - position), (float) (point.y() - 64),
                            (float) (point.z() + position), 1);
                        discarded &= reference.dot(vertex) > 0;
                    }
                    if (clip.hidden()) {
                        hidden++;
                        assertTrue(discarded);
                    }
                    assertSame(clip, PortalParentClip.resolve(clip, plane, front, parent, child, geometry, aperture, null));
                    child.translate(0, 0, 1);
                    assertNotSame(clip, PortalParentClip.resolve(clip, plane, front, parent, child, geometry, aperture, null));
                }
            }
        }
        assertTrue(hidden > 3000);
    }

    @Test
    public void affineTiltStraddlingThePlaneAndCoplanarEdgesSurviveWithoutARevisionChange() {
        var geometry = geometry(Face.N, 0);
        var plane = new AperturePolygon.Plane(0, 0, 1, 0);
        var space = new Matrix4d();
        PortalParentClip previous = null;
        AffinePortalSurface surface = null;
        for (double z : new double[]{2, .3, 0, -2, 1e-8, 2}) {
            Affine pose = Affine.translation(0, 0, z).compose(Affine.rotation(Vec3d.UNIT_Y, z == 0 || z == 1e-8 ? 0 : .8));
            var sample = new ViewStreamMessage.PortalAffine(1, 1, pose, Affine.IDENTITY, ShapeDescriptor.FULL);
            surface = new AffinePortalSurface(sample, surface, geometry);
            var clip = PortalParentClip.resolve(previous, plane, true, space, space, geometry, surface.localAperture(), surface);
            assertNotSame(previous, clip);
            assertEquals(z > 1, clip.hidden());
            var opposite = PortalParentClip.resolve(clip, plane, false, space, space, geometry, surface.localAperture(), surface);
            assertEquals(z < -1, opposite.hidden());
            previous = clip;
        }
    }

    @Test
    public void thousandsOfUnrelatedStreamsAreVisitedOncePerLayout() {
        record Stream(int key, int parent) {}
        List<Stream> streams = new ArrayList<>();
        for (int i = 1; i <= 4096; i++) streams.add(new Stream(i, i / 2));
        AtomicInteger visits = new AtomicInteger();
        var children = new PortalChildren<>(streams, s -> {
            visits.incrementAndGet();
            return s.parent();
        });
        for (int key = 1; key < 2048; key++) {
            assertEquals(List.of(streams.get(key * 2 - 1), streams.get(key * 2)), children.of(key));
            assertTrue(children.of(key + 2048).isEmpty());
        }
        assertEquals(streams.size(), visits.get());
        Stream moved = streams.remove(2);
        streams.add(new Stream(moved.key(), 4000));
        children.invalidate();
        assertEquals(List.of(streams.get(1)), children.of(1));
        assertEquals(List.of(streams.get(streams.size() - 1)), children.of(4000));
        assertEquals(streams.size() * 2, visits.get());
    }
}
