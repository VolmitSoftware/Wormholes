package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.transform.Affine;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.PortalOpening;
import art.arcane.wormholes.modded.client.WormholesClientConfig.OpenAnimation;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.renderpearl.api.textures.GpuTexture;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class DirectPortalCaptureTest extends MinecraftTestBase {
    private final CameraRenderState camera = new CameraRenderState();
    private final Matrix4f lens = new Matrix4f().perspective(1.2f, 2f, .05f, 300);
    private final TextureTarget scratch = mock(TextureTarget.class);
    private long nanos;

    public DirectPortalCaptureTest() {
        camera.pos = new Vec3(1, 2, 3);
        camera.viewRotationMatrix = new Matrix4f();
        scratch.width = 320;
        scratch.height = 160;
        when(scratch.getColorTexture()).thenReturn(mock(GpuTexture.class));
        when(scratch.getDepthTexture()).thenReturn(mock(GpuTexture.class));
    }

    @Test
    public void exactSamplingRequiresAnUnchangedLensAndRotationEvenForReusableViews() {
        var capture = at(32);
        remember(capture, false);
        assertTrue(plan(capture));
        assertTrue(capture.pixelAligned(camera, lens));
        Matrix4f jittered = new Matrix4f(lens).m20(.00001f);
        assertFalse(capture.pixelAligned(camera, jittered));
        camera.viewRotationMatrix.rotateY(.01f);
        assertTrue(plan(capture));
        assertFalse(capture.pixelAligned(camera, lens));
        nanos = 70_000_000;
        assertFalse(plan(capture));
        assertTrue(capture.pixelAligned(camera, lens));
    }

    @Test
    public void repeatedReuseDoesNotExtendEitherLifetime() {
        var animated = at(32);
        var stable = at(96);
        remember(animated, true);
        remember(stable, false);
        nanos = 10_000_000;
        assertTrue(plan(animated, stable));
        assertTrue(animated.reuse());
        assertTrue(stable.reuse());
        nanos = 17_000_000;
        assertTrue(plan(stable, animated));
        assertFalse(animated.reuse());
        assertTrue(stable.reuse());
        assertNull(animated.target());
        assertNull(animated.inverse());
        assertSame(scratch, stable.target());
        nanos = 50_000_000;
        assertFalse(plan(stable));
    }

    @Test
    public void redrawingIntoOldScreenCoordinatesInvalidatesEveryDisplacedCaptureInEitherOrder() {
        for (boolean reversed : List.of(true, false)) {
            var entering = at(32);
            var second = at(32);
            var third = at(64);
            var safe = at(128);
            remember(second, false);
            remember(third, false);
            remember(safe, false);
            second.begin(area(64), true);
            third.begin(area(96), true);
            assertTrue(reversed ? plan(safe, third, second, entering) : plan(entering, second, third, safe));
            assertFalse(entering.reuse());
            assertFalse(second.reuse());
            assertFalse(third.reuse());
            assertTrue(safe.reuse());
        }
    }

    @Test
    public void changingAChildInvalidatesOnlyTheOwningRoot() {
        var stable = at(32);
        var owner = at(96);
        var child = mock(PortalScene.class);
        remember(stable, false);
        owner.include(42, child, PortalOpening.Frame.OPEN, 1, 3, 12);
        remember(owner, false);
        assertTrue(plan(owner, stable));
        assertTrue(owner.reuse());
        when(child.contentRevision()).thenReturn(1L);
        assertOwnerRedraw(stable, owner, child, 1, PortalOpening.Frame.OPEN);
        assertOwnerRedraw(stable, owner, child, 2, PortalOpening.Frame.OPEN);
        when(child.environment()).thenReturn(mock(EnvironmentState.class));
        assertOwnerRedraw(stable, owner, child, 2, PortalOpening.Frame.OPEN);
        for (int x = 1; x <= 2; x++) {
            when(child.affine()).thenReturn(new ViewStreamMessage.PortalAffine(42, 3,
                Affine.translation(x, 0, 0), Affine.IDENTITY, ShapeDescriptor.FULL));
            assertOwnerRedraw(stable, owner, child, 2, PortalOpening.Frame.OPEN);
        }
        assertOwnerRedraw(stable, owner, child, 2, new PortalOpening.Frame(OpenAnimation.TEAR, 2));
        owner.begin(area(96), true);
        assertTrue(plan(stable, owner));
        assertFalse(owner.reuse());
    }

    private void assertOwnerRedraw(DirectPortalCapture stable, DirectPortalCapture owner, PortalScene child, long version,
                                   PortalOpening.Frame opening) {
        owner.begin(area(96), true);
        owner.include(42, child, opening, version, 3, 12);
        assertTrue(plan(stable, owner));
        assertTrue(stable.reuse());
        assertFalse(owner.reuse());
        remember(owner, false);
    }

    @Test
    public void clippedViewRequiresCoverageWhileItsNeighbourCanTurn() {
        var clipped = at(0);
        var complete = at(80);
        remember(clipped, false);
        remember(complete, false);
        lens.m00(lens.m00() * 1.5f);
        assertTrue(plan(clipped, complete));
        assertTrue(clipped.reuse());
        lens.m00(lens.m00() / 2f);
        assertTrue(plan(clipped, complete));
        assertFalse(clipped.reuse());
        assertTrue(complete.reuse());
    }

    @Test
    public void newlyVisibleIslandsOfAMaskedOpeningNeedFreshPixels() {
        var masked = at(96);
        masked.begin(area(96), false);
        remember(masked, false);
        assertTrue(plan(masked));
        masked.begin(area(0), false);
        lens.m00(lens.m00() * .5f);
        assertFalse(plan(masked));
    }

    @Test
    public void staleOrResizedAttachmentsCannotResurface() {
        var view = at(48);
        remember(view, false);
        assertFalse(DirectPortalCapture.plan(List.of(view), camera, lens, 9, 640, 160));
        assertFalse(plan(view));
        remember(view, false);
        when(scratch.getDepthTexture()).thenReturn(mock(GpuTexture.class));
        assertFalse(plan(view));
        remember(view, false);
        when(scratch.getColorTexture().isClosed()).thenReturn(true);
        assertFalse(plan(view));
        assertNull(view.target());
    }

    private DirectPortalCapture at(int x) {
        var view = new DirectPortalCapture(new PortalReprojection<>(() -> nanos));
        view.begin(area(x), true);
        return view;
    }

    private static PortalViewport area(int x) {
        return new PortalViewport(x, 32, 32, 48);
    }

    private void remember(DirectPortalCapture view, boolean animated) {
        view.remember(scratch, new Matrix4f(), camera, lens, 9, animated);
    }

    private boolean plan(DirectPortalCapture... views) {
        return DirectPortalCapture.plan(List.of(views), camera, lens, 9, 320, 160);
    }
}
