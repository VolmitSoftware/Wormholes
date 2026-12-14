package art.arcane.wormholes.modded.client.render;

import art.arcane.wormholes.modded.MinecraftTestBase;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.junit.Test;

import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PortalReprojectionTest extends MinecraftTestBase {
    private final CameraRenderState camera = new CameraRenderState();
    private final Matrix4f lens = new Matrix4f().perspective(1.2f, 1.7f, 0.05f, 300);
    private long nanos;
    private final PortalReprojection<String> history = new PortalReprojection<>(() -> nanos);
    private final List<String> openings = List.of("left", "right");

    public PortalReprojectionTest() {
        camera.pos = new Vec3(1, 2, 3);
        camera.viewRotationMatrix = new Matrix4f();
    }

    @Test
    public void onlyExactScreenRaysCanBypassHistorySampling() {
        history.remember(camera, lens, openings, 1, true, false);
        assertTrue(history.pixelAligned(camera, new Matrix4f(lens)));
        Matrix4f jittered = new Matrix4f(lens).m21(.0001f);
        assertTrue(history.matches(camera, jittered, openings, 1));
        assertFalse(history.pixelAligned(camera, jittered));
        camera.viewRotationMatrix.rotateZ(.0001f);
        assertFalse(history.pixelAligned(camera, lens));
        camera.viewRotationMatrix.identity();
        camera.pos = camera.pos.add(0, 0, .0001);
        assertFalse(history.pixelAligned(camera, lens));
        history.forget();
        assertFalse(history.pixelAligned(camera, lens));
    }

    @Test
    public void turnsWithoutCurrentBoundsRequireFullCaptures() {
        history.remember(camera, lens, openings, 1, false, false);
        camera.viewRotationMatrix.rotateY(.05f);
        assertFalse(history.matches(camera, lens, openings, 1));
        history.remember(camera, lens, openings, 1, true, false);
        camera.viewRotationMatrix.rotateY(.05f);
        assertTrue(history.matches(camera, lens, openings, 1));
        camera.pos = camera.pos.add(0, 0, .0001);
        assertFalse(history.matches(camera, lens, openings, 1));
    }

    @Test
    public void neverCarriesPixelsAcrossTicksOrChangesOfOwnership() {
        history.remember(camera, lens, openings, 1, true, false);
        assertFalse(history.matches(camera, lens, openings, 2));
        assertFalse(history.matches(camera, lens, openings.reversed(), 1));
        assertFalse(history.matches(camera, lens, openings.subList(0, 1), 1));
        history.forget();
        assertFalse(history.matches(camera, lens, openings, 1));
    }

    @Test
    public void animatedAndPausedViewsExpireEvenWithoutTicks() {
        history.remember(camera, lens, openings, 1, true, true);
        nanos += 17_000_000;
        assertFalse(history.matches(camera, lens, openings, 1));
        history.remember(camera, lens, openings, 1, true, false);
        nanos += 17_000_000;
        assertTrue(history.matches(camera, lens, openings, 1));
        nanos += 33_000_000;
        assertFalse(history.matches(camera, lens, openings, 1));
    }

    @Test
    public void temporalJitterIsSafeButZoomExposesNewRaysInPartialCaptures() {
        history.remember(camera, lens, openings, 1, false, false);
        lens.m20(.0005f);
        assertTrue(history.matches(camera, lens, openings, 1));
        lens.m00(lens.m00() * .9f);
        assertFalse(history.matches(camera, lens, openings, 1));
    }

    @Test
    public void shrinkingClippedViewCanReplayUntilNewRaysOrChangesArrive() {
        history.remember(camera, lens, openings, 1, false, false);
        camera.viewRotationMatrix.rotateY(.05f);
        assertTrue(history.matches(camera, lens, openings, 1, -1, -.4, .72, .4));
        assertFalse(history.matches(camera, lens, openings, 1, -.72, -.4, 1, .4));
        assertFalse(history.matches(camera, lens, openings, 1, -1, -.4, 1, .4));
        assertFalse(history.matches(camera, lens, openings.reversed(), 1, -1, -.4, .72, .4));
        assertFalse(history.matches(camera, lens, openings, 2, -1, -.4, .72, .4));
        camera.pos = camera.pos.add(0, .0001, 0);
        assertFalse(history.matches(camera, lens, openings, 1, -1, -.4, .72, .4));
    }

    @Test
    public void invalidOrNonPerspectivePartialViewsFallBackToRendering() {
        history.remember(camera, lens, openings, 1, false, false);
        camera.viewRotationMatrix.rotateY(.05f);
        assertFalse(history.matches(camera, lens, openings, 1, Double.NaN, -.4, .72, .4));
        assertFalse(history.matches(camera, lens, openings, 1, .72, -.4, .72, .4));
        assertFalse(history.matches(camera, new Matrix4f(), openings, 1, -.4, -.4, .4, .4));
        assertFalse(history.matches(camera, new Matrix4f(lens).m00(0), openings, 1, -.4, -.4, .4, .4));
        camera.viewRotationMatrix.translate(.01f, 0, 0);
        assertFalse(history.matches(camera, lens, openings, 1, -.4, -.4, .4, .4));
        camera.viewRotationMatrix.rotationY((float) Math.PI);
        assertFalse(history.matches(camera, lens, openings, 1, -.4, -.4, .4, .4));
    }

    @Test
    public void coverageAgreesWithIndependentRaysAcrossTurnsZoomAndJitter() {
        Random random = new Random(831147);
        int hits = 0;
        for (int i = 0; i < 4096; i++) {
            float yaw = random.nextFloat(-3, 3);
            float pitch = random.nextFloat(-1, 1);
            float turnedYaw = yaw + random.nextFloat(-.5f, .5f);
            float turnedPitch = pitch + random.nextFloat(-.3f, .3f);
            camera.viewRotationMatrix.rotationX(pitch).rotateY(yaw);
            history.remember(camera, lens, openings, 1, false, false);
            camera.viewRotationMatrix.rotationX(turnedPitch).rotateY(turnedYaw);
            Matrix4f next = new Matrix4f().perspective(random.nextFloat(.9f, 1.5f), 1.7f, .05f, 300, i % 2 == 0)
                .m20(random.nextFloat(-.003f, .003f)).m21(random.nextFloat(-.003f, .003f));
            double left = i % 2 == 0 ? -1 : random.nextDouble(-1, 0);
            double right = i % 2 == 1 ? 1 : random.nextDouble(0, 1);
            boolean expected = true;
            for (int x = 0; x <= 4; x++) {
                for (int y = 0; y <= 4; y++) {
                    Vector3d ray = new Vector3d((left + x * (right - left) / 4 + next.m20()) / next.m00(),
                        (-.6 + .3 * y + next.m21()) / next.m11(), -1)
                        .rotateX(-turnedPitch).rotateY(-turnedYaw).rotateY(yaw).rotateX(pitch);
                    expected &= Math.max(Math.abs(ray.x * lens.m00()), Math.abs(ray.y * lens.m11())) < -ray.z * .99999;
                }
            }
            boolean hit = history.matches(camera, next, openings, 1, left, -.6, right, .6);
            assertEquals("turn " + i, expected, hit);
            if (hit) {
                hits++;
            }
        }
        assertTrue(hits > 100 && hits < 3996);
    }
}
