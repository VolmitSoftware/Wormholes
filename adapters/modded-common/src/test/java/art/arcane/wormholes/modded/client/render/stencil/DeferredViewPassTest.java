package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.render.PortalGpuMesh;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.Test;
import org.mockito.InOrder;
import org.mockito.MockedStatic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class DeferredViewPassTest extends MinecraftTestBase {
    private final ViewNesting nesting = new ViewNesting(ViewFrame.MAX_DEPTH);
    private final ViewFrame frame = new ViewFrame(nesting);
    private final DestinationRenderer destination = mock(DestinationRenderer.class);
    private final LayerCompositor compositor = mock(LayerCompositor.class);
    private final DeferredViewPass pass = new DeferredViewPass(frame, destination, compositor);
    private final PortalGpuMesh mesh = mock(PortalGpuMesh.class);
    private final Camera outerCamera = mock(Camera.class);
    private final Camera innerCamera = mock(Camera.class);
    private final RenderTarget main = mock(RenderTarget.class);
    private final Matrix4f apertureView = new Matrix4f().translation(1.0F, 2.0F, -3.0F);
    private final Aperture aperture = new Aperture(mesh, false, apertureView);

    @Test
    public void aStreamedViewIsPutIntoTheLevelAroundIt() {
        Vector4f plane = new Vector4f(0.0F, 0.0F, 1.0F, 2.0F);
        when(destination.clipPlane()).thenReturn(plane);
        nest(2);
        draw(() -> {
            assertEquals(3, nesting.depth());
            assertSame(innerCamera, pass.shadedCamera());
        });
        InOrder order = inOrder(compositor);
        order.verify(compositor).mark(2, aperture, frame.projection(), plane, null);
        order.verify(compositor).forget(3);
        order.verify(compositor).composite(main, 3, 2);
        order.verify(compositor).coat(2, aperture, ApertureCoating.NONE, false, frame.projection(), plane);
    }

    @Test
    public void aFailedStreamedViewRestoresTheDepthAndTheCamera() {
        nest(2);
        IllegalStateException failure = new IllegalStateException("render failed");
        assertSame(failure, assertThrows(IllegalStateException.class, () -> draw(() -> {
            throw failure;
        })));
        verify(compositor).mark(2, aperture, frame.projection(), null, null);
        verify(compositor).forget(3);
        verify(compositor, never()).composite(any(), anyInt(), anyInt());
        verify(compositor, never()).coat(anyInt(), any(), any(), anyBoolean(), any(), any());
    }

    @Test
    public void aStreamedViewNeedsRoomInTheBudgetOfTheFrame() {
        nesting.beginFrame(1);
        nesting.claimView();
        pass.shadedView(mesh, false, apertureView, ApertureCoating.NONE, false, innerCamera, () -> {
            throw new AssertionError("drawn without a budget");
        });
        assertFalse(nesting.nested());
        verifyNoInteractions(compositor);
    }

    private void nest(int depth) {
        nesting.beginFrame(ViewFrame.MAX_VIEWS);
        for (int i = 0; i < depth; i++) {
            nesting.enter(false);
        }
    }

    private void draw(Runnable render) {
        pass.shadedCamera(outerCamera);
        Minecraft minecraft = mock(Minecraft.class);
        int depth = nesting.depth();
        try (MockedStatic<Minecraft> client = mockStatic(Minecraft.class);
             MockedStatic<ClientRenderAccess> access = mockStatic(ClientRenderAccess.class);
             MockedStatic<ApertureStencil> stencil = mockStatic(ApertureStencil.class)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            access.when(() -> ClientRenderAccess.mainTarget(minecraft)).thenReturn(main);
            try {
                pass.shadedView(mesh, false, apertureView, ApertureCoating.NONE, false, innerCamera, render);
            } finally {
                assertEquals(depth, nesting.depth());
                assertSame(outerCamera, pass.shadedCamera());
                stencil.verify(() -> ApertureStencil.leave(depth));
            }
        }
    }
}
