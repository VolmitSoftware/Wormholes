package art.arcane.wormholes.modded.client;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.ViewStreamMessage.PortalAffine;
import art.arcane.optics.transform.Quaternion;
import com.sun.management.ThreadMXBean;

import java.lang.management.ManagementFactory;

/** CPU-only. Includes setup for every 20 Hz sample, then renders multiple frames per sample. */
public final class MovingPortalBench {
    private static final int TICKS = 4096;
    private static final long NANOS = 50_000_000L;
    private static final ThreadMXBean THREAD = (ThreadMXBean) ManagementFactory.getThreadMXBean();

    public static void main(String[] args) {
        var samples = new PortalAffine[TICKS + 1];
        var exit = new PortalPose(new Vec3d(231, 76, -632), Quaternion.IDENTITY, 4, 3);
        for (int i = 0; i < samples.length; i++) {
            double t = i * .1;
            var pose = new PortalPose(new Vec3d(40 + Math.cos(t), 68, 112 + Math.sin(t)),
                Quaternion.axisAngle(Vec3d.UNIT_Y, t), 2 + .5 * Math.sin(t), 4);
            samples[i] = new PortalAffine(1, i, pose.affine(), pose.toward(exit, 1), ShapeDescriptor.FULL);
        }
        for (int frames : new int[] {3, 15, 30}) {
            for (int sample = 0; sample < 12; sample++) {
                var stream = new PortalSamples();
                stream.accept(samples[0], 0);
                long checksum = 0;
                long bytes = THREAD.getCurrentThreadAllocatedBytes();
                long start = System.nanoTime();
                for (int tick = 1; tick <= TICKS; tick++) {
                    long time = tick * NANOS;
                    stream.accept(samples[tick], time);
                    for (int frame = 0; frame < frames; frame++) {
                        var view = stream.render(time + (2L * frame + 1) * NANOS / (2L * frames));
                        checksum = 31 * checksum + Double.doubleToLongBits(view.sourceToDestination().translation().x());
                        checksum = 31 * checksum + Double.doubleToLongBits(view.apertureToSource().translation().z());
                    }
                }
                long elapsed = System.nanoTime() - start;
                long allocated = THREAD.getCurrentThreadAllocatedBytes() - bytes;
                if (sample >= 4) {
                    System.out.println(frames + " " + elapsed / (TICKS * frames) + " " + allocated / (TICKS * frames) + " " + checksum);
                }
            }
        }
    }
}
