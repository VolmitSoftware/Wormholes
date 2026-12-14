import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.wormholes.modded.client.render.stencil.PortalSurface;
import art.arcane.wormholes.modded.client.render.stencil.PortalViewSelection;
import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Random;
import org.joml.Matrix4f;

/** Exercises the production CPU clipper without loading the Minecraft client or creating a window. */
public final class ProjectionBench {
    private static final int SAMPLES = 512;
    private static final int ROUNDS = 128;
    private static volatile long result;

    public static void main(String[] args) {
        var meter = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long thread = Thread.currentThread().threadId();
        var cameras = new PortalViewSelection.Camera[SAMPLES];
        for (int i = 0; i < SAMPLES; i++) {
            float angle = (float) Math.sin(2 * Math.PI * i / SAMPLES);
            var eye = new Vec3d(0.25, 81.62, 7.0 + angle * 3.0);
            var lens = new Matrix4f().setPerspective(1.3f, 16f / 9, 300f, .05f, true);
            cameras[i] = new PortalViewSelection.Camera(eye, new Matrix4f().rotationY(angle * .58f),
                lens, null, PortalViewSelection.Window.FULL, null, true);
        }
        for (long mask : new long[]{0xffff, 0xa5a5}) {
            var surfaces = new PortalSurface[3];
            for (int i = 0; i < surfaces.length; i++) {
                surfaces[i] = surface(i * 5 - 7, 0, Face.S, mask);
            }
            for (int run = 0; run < 12; run++) {
                long used = meter.getThreadAllocatedBytes(thread);
                long start = System.nanoTime();
                long hash = 1;
                for (int r = 0; r < ROUNDS; r++) {
                    for (var camera : cameras) {
                        for (var surface : surfaces) {
                            var bounds = PortalViewSelection.coverage(surface, camera);
                            hash = hash * 31 + (bounds == null ? 0 : bounds.hashCode());
                        }
                    }
                }
                result = hash;
                long nanos = System.nanoTime() - start;
                long bytes = meter.getThreadAllocatedBytes(thread) - used;
                if (run >= 4) {
                    System.out.printf("%x %d %d %d%n", mask, nanos / (ROUNDS * SAMPLES), bytes / (ROUNDS * SAMPLES), result);
                }
            }
        }
        checkEdges();
    }

    private static PortalSurface surface(int x, int z, Face face, long mask) {
        return PortalSurface.of(new ApertureDescriptor(x, 80, z, face.ordinal(), true,
            0, false, 4, 4, new long[]{mask}, ShapeDescriptor.FULL, 0, 0, 0, 16, 3, 0, 0, 0, 0, 0, 0, 0, 0, 0L, List.of()));
    }

    // Exercise cameras touching or straddling an opening, including near the world border.
    // Run after timing so these poses do not influence JIT warmup.
    private static void checkEdges() {
        var random = new Random(1729);
        for (Face face : Face.values()) {
            long hash = 1;
            int visible = 0;
            for (int x : new int[]{0, -29999950, 29999950}) {
                var opening = surface(x, -x, face, 0xa5a5);
                var center = opening.aperture().point(2, 2);
                for (int i = 0; i < 512; i++) {
                    boolean zeroToOne = (i & 1) == 0;
                    double offset = (i % 7 - 3) * ((i & 2) == 0 ? 0.025 : 1.25);
                    var eye = new Vec3d(center.x() + face.x() * offset, center.y() + face.y() * offset,
                        center.z() + face.z() * offset);
                    var rotation = new Matrix4f().rotationYXZ(random.nextFloat() * 6.28f, random.nextFloat() * 3.14f, 0);
                    var lens = new Matrix4f().setPerspective(.5f + random.nextFloat() * 1.5f, 16f / 9, 300f, .05f, zeroToOne);
                    var camera = new PortalViewSelection.Camera(eye, rotation, lens, null,
                        PortalViewSelection.Window.FULL, null, zeroToOne);
                    var bounds = PortalViewSelection.coverage(opening, camera);
                    if (bounds != null) visible++;
                    hash = hash * 31 + (bounds == null ? 0 : bounds.hashCode());
                }
            }
            System.out.printf("edge %s %d %d%n", face.name(), visible, hash);
        }
    }
}
