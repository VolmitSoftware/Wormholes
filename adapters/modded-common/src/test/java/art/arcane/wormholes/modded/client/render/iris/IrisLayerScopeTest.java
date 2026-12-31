package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.render.stencil.PortalLayer;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import art.arcane.wormholes.modded.client.render.stencil.ViewCutCaps;
import art.arcane.wormholes.modded.mixin.client.IrisPortalPipelineAccess;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.PipelineManager;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.irisshaders.iris.platform.IrisPlatformHelpers;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4d;
import org.joml.Vector4f;
import org.junit.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.stubbing.Answer;

import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class IrisLayerScopeTest extends MinecraftTestBase {
    private static final List<String> SHADED_OPEN = List.of("open view", "reset shadow", "empty slot", "open planes", "transition");
    private static final List<String> SHADED_UNDO = List.of("transition", "close planes", "restore slot", "restore shadow",
        "select pipeline", "close view");

    @Test
    public void aShadedLayerIsUndoneInReverse() {
        try (Scene scene = new Scene()) {
            IrisLayerScope scope = IrisLayerScope.open(scene.layer, true);
            assertSame(scene.layer, scope.layer());
            assertEquals(SHADED_OPEN, scene.takeEvents());
            scope.close();
            assertEquals(SHADED_UNDO, scene.takeEvents());
            scope.close();
            assertEquals(List.of(), scene.takeEvents());
        }
    }

    @Test
    public void anUnshadedLayerKeepsSelectionSlotPlanesAndUniformFrame() {
        try (Scene scene = new Scene()) {
            IrisLayerScope scope = IrisLayerScope.open(scene.layer, false);
            assertEquals(List.of("empty slot", "open planes", "transition"), scene.takeEvents());
            scope.close();
            assertEquals(List.of("transition", "close planes", "restore slot", "select pipeline"), scene.takeEvents());
        }
    }

    @Test
    public void everyStepIsUndoneAfterFailuresAndTheFirstOneIsThrown() {
        try (Scene scene = new Scene()) {
            IrisLayerScope scope = IrisLayerScope.open(scene.layer, true);
            scene.takeEvents();
            scene.failing.addAll(List.of("close planes", "restore shadow", "close view"));
            IllegalStateException failure = assertThrows(IllegalStateException.class, scope::close);
            assertEquals("close planes", failure.getMessage());
            assertEquals(List.of("restore shadow", "close view"), messages(failure.getSuppressed()));
            assertEquals(SHADED_UNDO, scene.takeEvents());
        }
    }

    @Test
    public void aFailedStartUndoesTheStepsTakenSoFar() {
        try (Scene scene = new Scene()) {
            scene.failing.addAll(List.of("open planes", "restore slot"));
            IllegalStateException failure = assertThrows(IllegalStateException.class, () -> IrisLayerScope.open(scene.layer, true));
            assertEquals("open planes", failure.getMessage());
            assertEquals(List.of("restore slot"), messages(failure.getSuppressed()));
            assertEquals(List.of("open view", "reset shadow", "empty slot", "open planes",
                "restore slot", "restore shadow", "select pipeline", "close view"), scene.takeEvents());
        }
    }

    @Test
    public void theWorldPlaneIsSetOnlyForCappedCutsAndRelativeToTheCamera() {
        try (Scene scene = new Scene()) {
            IrisLayerScope.open(scene.layer, false).close();
            assertEquals(null, scene.planes[2]);
            scene.renderers.when(() -> ViewCutCaps.present(scene.layer)).thenReturn(true);
            IrisLayerScope.open(scene.layer, false).close();
            Vector4f plane = new Vector4f(1.0F, 0.0F, 0.0F, 0.5F);
            assertArrayEquals(new Vector4f[] {plane, scene.clipPlane, plane}, scene.planes);
        }
    }

    private static List<String> messages(Throwable[] failures) {
        List<String> messages = new ArrayList<>();
        for (Throwable failure : failures) {
            messages.add(failure.getMessage());
        }
        return messages;
    }

    private static final class Scene implements AutoCloseable {
        private final List<String> events = new ArrayList<>();
        private final List<String> failing = new ArrayList<>();
        private final Vector4f[] planes = new Vector4f[3];
        private final Vector4f clipPlane = new Vector4f(0.0F, 0.0F, 1.0F, 7.0F);
        private final PortalLayer layer = mock(PortalLayer.class);
        private final PipelineManager manager = mock(PipelineManager.class, withSettings().extraInterfaces(IrisPortalPipelineAccess.class));
        private final WorldRenderingPipeline selected = mock(WorldRenderingPipeline.class);
        private final WorldRenderingPipeline drawing = mock(WorldRenderingPipeline.class);
        private final MockedStatic<IrisPlatformHelpers> platform = platform();
        private final MockedStatic<Iris> iris;
        private final MockedStatic<IrisViewPipelines> views = mockStatic(IrisViewPipelines.class);
        private final MockedStatic<IrisShadowUniforms> shadows = mockStatic(IrisShadowUniforms.class);
        private final MockedStatic<IrisRendererSlot> slots = mockStatic(IrisRendererSlot.class);
        private final MockedStatic<IrisClipUniforms> clipping = mockStatic(IrisClipUniforms.class);
        private final MockedStatic<IrisLayerUniforms> uniforms = mockStatic(IrisLayerUniforms.class);
        private final MockedStatic<ViewCutCaps> renderers = mockStatic(ViewCutCaps.class);

        private Scene() {
            platform.when(IrisPlatformHelpers::getInstance).thenReturn(mock(IrisPlatformHelpers.class));
            iris = mockStatic(Iris.class);
            iris.when(Iris::getPipelineManager).thenReturn(manager);
            when(manager.getPipelineNullable()).thenReturn(selected);
            doAnswer(event("select pipeline", null)).when((IrisPortalPipelineAccess) manager).wormholes$pipeline(selected);

            LevelRenderer renderer = mock(LevelRenderer.class);
            PortalView view = mock(PortalView.class);
            CameraRenderState camera = new CameraRenderState();
            camera.pos = new Vec3(10.5D, 64.0D, 0.0D);
            camera.viewRotationMatrix = new Matrix4f();
            when(layer.view()).thenReturn(view);
            when(layer.renderer()).thenReturn(renderer);
            when(layer.camera()).thenReturn(camera);
            when(layer.worldClipPlane()).thenReturn(new Vector4d(1.0D, 0.0D, 0.0D, -10.0D));
            when(layer.clipSpacePlane()).thenReturn(clipPlane);

            IrisViewPipelines.Scope viewScope = mock(IrisViewPipelines.Scope.class);
            doAnswer(event("close view", null)).when(viewScope).close();
            views.when(() -> IrisViewPipelines.open(view)).thenAnswer(event("open view", viewScope));
            IrisShadowUniforms shadow = mock(IrisShadowUniforms.class);
            doAnswer(event("restore shadow", null)).when(shadow).restore();
            shadows.when(() -> IrisShadowUniforms.reset(renderer)).thenAnswer(event("reset shadow", shadow));
            slots.when(() -> IrisRendererSlot.read(renderer)).thenReturn(drawing);
            slots.when(() -> IrisRendererSlot.write(renderer, null)).thenAnswer(event("empty slot", null));
            slots.when(() -> IrisRendererSlot.write(renderer, drawing)).thenAnswer(event("restore slot", null));
            IrisClipUniforms.Scope planeScope = mock(IrisClipUniforms.Scope.class);
            doAnswer(event("close planes", null)).when(planeScope).close();
            Answer<Object> openPlanes = event("open planes", planeScope);
            clipping.when(() -> IrisClipUniforms.open(any(), any(), any())).thenAnswer(invocation -> {
                for (int index = 0; index < planes.length; index++) {
                    planes[index] = invocation.getArgument(index);
                }
                return openPlanes.answer(invocation);
            });
            uniforms.when(IrisLayerUniforms::transition).thenAnswer(event("transition", null));
        }

        private Answer<Object> event(String name, Object result) {
            return invocation -> {
                events.add(name);
                if (failing.contains(name)) {
                    throw new IllegalStateException(name);
                }
                return result;
            };
        }

        private List<String> takeEvents() {
            List<String> taken = List.copyOf(events);
            events.clear();
            return taken;
        }

        private static MockedStatic<IrisPlatformHelpers> platform() {
            Class<? extends IrisPlatformHelpers> provider = ServiceLoader.load(IrisPlatformHelpers.class)
                .stream().findFirst().orElseThrow().type();
            try (MockedConstruction<? extends IrisPlatformHelpers> services = mockConstruction(provider)) {
                return mockStatic(IrisPlatformHelpers.class);
            }
        }

        @Override
        public void close() {
            renderers.close();
            uniforms.close();
            clipping.close();
            slots.close();
            shadows.close();
            views.close();
            iris.close();
            platform.close();
        }
    }
}
