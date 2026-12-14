package art.arcane.wormholes.modded.client.render;

import art.arcane.wormholes.modded.MinecraftTestBase;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.Test;

import java.util.List;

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
    public void onlyFullCapturesAllowRotation() {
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
}
