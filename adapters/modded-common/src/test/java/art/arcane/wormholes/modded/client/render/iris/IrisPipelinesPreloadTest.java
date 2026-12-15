package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.ResidentLevels;
import art.arcane.wormholes.modded.client.render.stencil.PipelineBackend;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalSurface;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import art.arcane.wormholes.modded.client.render.stencil.PortalViews;
import art.arcane.wormholes.modded.client.render.stencil.PortalViewSelection;
import art.arcane.wormholes.modded.client.world.ClientWorldLoader;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import org.joml.Matrix4f;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.AABB;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;

public class IrisPipelinesPreloadTest extends MinecraftTestBase {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String END = "minecraft:the_end";
    private static final Vec3d EYE = new Vec3d(1.0D, 65.0D, 4.0D);

    @Test
    public void offscreenSourceOwnersFollowFiveRequiredPathsWithoutBecomingActualOrTravelRoots() {
        try (Scene scene = new Scene()) {
            PortalView first = scene.arm(0);
            PortalView second = scene.arm(3);
            PortalView visible = scene.sourceMirror("visible", geometry(6, 6, true));
            PortalView hiddenA = scene.sourceMirror("hidden-a", geometry(20, 6, true));
            PortalView hiddenB = scene.sourceMirror("hidden-b", geometry(24, 6, true));
            when(hiddenB.kind()).thenReturn(PortalView.Kind.ARM);
            when(hiddenB.surface()).thenReturn(PortalSurface.of(geometry(24, 0, false)));
            doAnswer(invocation -> invocation.<AABB>getArgument(0).minX < 10.0D)
                .when(scene.frustum).isVisible(any());
            IrisPipelines.Preparation preparation = scene.preparation(List.of(first, second, visible, hiddenB, hiddenA));
            assertEquals(3, preparation.actual().size());
            assertEquals(7, preparation.paths().size());
            assertEquals(4, preparation.anchors().size());
            assertEquals(preparation.actual(), preparation.paths().subList(0, 3));
            assertTrue(preparation.paths().subList(3, 5).stream().allMatch(path -> path.cameras().getFirst().kind().equals("RETURN")));
            IrisViewPipelinePath pathA = nativePreparation(List.of(hiddenA), OVERWORLD).path();
            IrisViewPipelinePath pathB = nativePreparation(List.of(hiddenB), OVERWORLD).path();
            assertEquals(List.of(pathA, pathB), preparation.paths().subList(5, 7));
            assertFalse(preparation.actual().contains(pathA));
            assertFalse(preparation.actual().contains(pathB));
            assertTrue(preparation.paths().stream().allMatch(path -> path.cameras().size() == 1));
            scene.prepared.add(pathB);
            assertEquals(List.of(pathB, pathA), scene.preparation(List.of(hiddenA, visible, second, hiddenB, first)).paths().subList(5, 7));
        }
    }

    @Test
    public void crossDimensionTravelCamerasBorrowIdleDimensionPipelinesInsteadOfPreparing() {
        try (Scene scene = new Scene()) {
            PortalView arm = scene.arm(0);
            IrisPipelines.Preparation unavailable = scene.preparation(List.of(arm));
            assertTrue(unavailable.lendable().isEmpty());
            scene.lenders.addAll(Set.of(OVERWORLD, END));
            IrisPipelines.Preparation preparation = scene.preparation(List.of(arm));
            assertEquals(unavailable.paths(), preparation.paths());
            assertEquals(1, preparation.actual().size());
            List<IrisViewPipelinePath> travel = preparation.paths().subList(1, preparation.paths().size());
            assertEquals(List.of(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(future(arm, PortalView.Kind.RETURN, true))),
                OVERWORLD)), travel);
            assertEquals(Set.copyOf(travel), preparation.lendable());
            assertFalse(preparation.lendable().contains(preparation.actual().getFirst()));
        }
    }

    @Test
    public void sameDimensionResidentDoorPlansItsArmAndOneReverseCameraOnApproach() {
        try (Scene scene = new Scene()) {
            scene.sameDimension();
            scene.lenders.addAll(Set.of(OVERWORLD, END));
            PortalView arm = scene.arm(0);
            IrisPipelines.Preparation preparation = scene.preparation(List.of(arm));
            IrisViewPipelinePath approach = new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(arm)), OVERWORLD);
            IrisViewPipelinePath behind = new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(future(arm, PortalView.Kind.RETURN, true))),
                OVERWORLD);
            assertEquals(List.of(approach, behind), preparation.paths());
            assertEquals(List.of(approach), preparation.actual());
            assertEquals(Map.of(behind, arm), preparation.anchors());
            assertTrue(preparation.lendable().isEmpty());
            assertEquals(0, preparation.capacityMisses());
        }
    }

    @Test
    public void localArrivalUsesThePreparedShaderCameraWithoutAddingADrawOnApproach() {
        try (Scene scene = new Scene(); var backends = mockStatic(PortalBackends.class)) {
            backends.when(PortalBackends::pipeline).thenReturn(PipelineBackend.NONE);
            var views = new PortalViews(mock(ResidentLevels.class));
            var arm = mock(TravelMessage.TravelBegin.class);
            when(arm.sourceWorld()).thenReturn(OVERWORLD);
            when(arm.world()).thenReturn(new TravelMessage.TravelWorld(OVERWORLD, OVERWORLD, 0, false, false, 63, -64, 384));
            when(arm.sourcePortal()).thenReturn(java.util.UUID.randomUUID());
            when(arm.sourceGeometry()).thenReturn(geometry(0, 0, false));
            when(arm.sourceToDestination()).thenReturn(Similarity.of(OpticTransform.of(
                art.arcane.optics.frame.AxisPermutation.IDENTITY, 8, 0, 0), 1));
            when(arm.returnTraversable()).thenReturn(true);
            views.frame(scene.source, scene.eye, List.of(arm), false, false, List.of(), null);
            var prepared = scene.preparation(views.current());
            assertEquals(1, prepared.actual().size());
            assertEquals(2, prepared.paths().size());
            var inverse = prepared.paths().getLast();
            assertEquals("RETURN", inverse.cameras().getFirst().kind());
            assertEquals(views.current().getFirst(), prepared.anchors().get(inverse));
            views.crossed(arm, scene.source, scene.source, false);
            scene.eye = new Vec3d(9, 65, .499);
            views.frame(scene.source, scene.eye, List.of(), false, false, List.of(), null);
            assertEquals(List.of(inverse), scene.preparation(views.current()).actual());
            views.clear();
        }
    }

    @Test
    public void reverseTravelCameraWaitsUntilThePlayerApproachesTheDoor() {
        try (Scene scene = new Scene()) {
            scene.sameDimension();
            PortalView arm = scene.arm(0);
            IrisViewPipelinePath approach = new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(arm)), OVERWORLD);
            scene.eye = new Vec3d(1.0D, 65.0D, 20.0D);
            IrisPipelines.Preparation distant = scene.preparation(List.of(arm));
            assertEquals(List.of(approach), distant.paths());
            assertTrue(distant.anchors().isEmpty());
            assertEquals(0, distant.capacityMisses());
            scene.eye = new Vec3d(1.0D, 65.0D, 15.0D);
            IrisPipelines.Preparation approaching = scene.preparation(List.of(arm));
            assertEquals(2, approaching.paths().size());
            assertEquals(approach, approaching.paths().getFirst());
            assertEquals("RETURN", approaching.paths().getLast().cameras().getFirst().kind());
        }
    }

    @Test
    public void offscreenPreparationRequiresAvailableUniqueServedReachablePhysicalRootsAndRecursion() {
        for (String rejection : List.of("realm", "unavailable", "side", "range", "reach", "recursion", "ambiguous", "departure-depth")) {
            try (Scene scene = new Scene()) {
                PortalView arm = scene.arm(0);
                PortalView hidden = scene.sourceMirror("hidden", geometry(20, 6, true));
                doAnswer(invocation -> invocation.<AABB>getArgument(0).minX < 10.0D)
                    .when(scene.frustum).isVisible(any());
                List<PortalView> views = new ArrayList<>(List.of(arm, hidden));
                switch (rejection) {
                    case "realm" -> when(hidden.source()).thenReturn(scene.destination);
                    case "unavailable" -> {
                        when(hidden.destination()).thenReturn(mock(ClientLevel.class));
                    }
                    case "side" -> when(hidden.surface()).thenReturn(PortalSurface.of(geometry(20, 2, true)));
                    case "range" -> when(hidden.surface()).thenReturn(PortalSurface.of(geometry(256, 6, true)));
                    case "reach" -> when(hidden.toDestination()).thenReturn(Similarity.of(OpticTransform.translation(256.0D, 0.0D, 0.0D), 1.0D));
                    case "recursion" -> when(hidden.recursion()).thenReturn(1);
                    case "ambiguous" -> views.add(scene.sourceMirror("duplicate", geometry(20, 6, true)));
                    case "departure-depth" -> when(arm.recursion()).thenReturn(1);
                    default -> throw new IllegalStateException(rejection);
                }
                IrisPipelines.Preparation preparation = scene.preparation(views);
                assertFalse(rejection, preparation.paths().stream().anyMatch(path -> path.cameras().size() == 1
                    && path.cameras().getFirst().key().equals("hidden")));
            }
        }
    }

    @Test
    public void requiredTravelAndStreamedDemandConsumeCapacityBeforeOffscreenOwners() {
        try (Scene scene = new Scene()) {
            List<PortalView> views = new ArrayList<>();
            for (int index = 0; index < 4; index++) {
                views.add(scene.arm(index * 2));
            }
            views.add(scene.sourceMirror("hidden", geometry(24, 6, true)));
            doAnswer(invocation -> invocation.<AABB>getArgument(0).minX < 10.0D)
                .when(scene.frustum).isVisible(any());
            IrisMeshCamera stream = new IrisMeshCamera(List.of(geometry(0, -8, true)), OVERWORLD, END, EnvironmentState.Skybox.END, Similarity.IDENTITY);
            IrisPipelines.Preparation preparation = IrisPipelines.preparation(scene.options(views), scene.camera(), ignored -> List.of(stream));
            assertEquals(8, preparation.actual().size());
            assertEquals(12, preparation.paths().size());
            assertEquals(0, preparation.capacityMisses());
            assertFalse(preparation.paths().stream().anyMatch(path -> path.cameras().getFirst().key().equals("hidden")));
        }
    }

    @Test
    public void visibleResidentApproachPreparesTheArmAndItsHiddenReturnCamera() {
        try (Scene scene = new Scene()) {
            PortalView arm = scene.arm(0);
            assertFalse(arm.exit().servesEye(arm.toDestination().point(EYE)));
            List<IrisViewPipelinePath> paths = scene.paths(List.of(arm));
            assertEquals(2, paths.size());
            assertTrue(paths.contains(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(arm)), END)));
            assertTrue(paths.contains(new IrisViewPipelinePath(
                List.of(IrisViewPipelines.camera(future(arm, PortalView.Kind.CROSSING, false))), END)));
            assertTrue(paths.contains(new IrisViewPipelinePath(
                List.of(IrisViewPipelines.camera(future(arm, PortalView.Kind.CROSSING, true))), OVERWORLD)));
            assertTrue(paths.contains(new IrisViewPipelinePath(
                List.of(IrisViewPipelines.camera(future(arm, PortalView.Kind.RETURN, true))), OVERWORLD)));
        }
    }

    @Test
    public void culledOrUnavailableApproachesDoNotWarmTheirDestinationWorlds() {
        try (Scene scene = new Scene()) {
            PortalView arm = scene.arm(0);
            when(scene.frustum.isVisible(any())).thenReturn(false);
            assertTrue(scene.paths(List.of(arm)).isEmpty());
            when(scene.frustum.isVisible(any())).thenReturn(true);
            scene.worlds.when(() -> ClientWorldLoader.residentRenderer(scene.destination)).thenReturn(null);
            assertTrue(scene.paths(List.of(arm)).isEmpty());
        }
    }

    @Test
    public void nearbyApproachesKeepThePreparationBudgetAtTwelve() {
        try (Scene scene = new Scene()) {
            List<PortalView> views = new ArrayList<>();
            for (int index = 0; index < 20; index++) {
                views.add(scene.arm(index * 2));
            }
            List<IrisViewPipelinePath> paths = scene.paths(views);
            assertEquals(12, paths.size());
            assertEquals(12, paths.stream().distinct().count());
            assertTrue(paths.stream().allMatch(path -> path.cameras().getFirst().kind().equals(PortalView.Kind.ARM.name())));
            assertEquals(9, scene.preparation(views).capacityMisses());
        }
    }

    @Test
    public void boundedFuturePlanKeepsAnAlreadyPreparedArrivalAheadOfNewSpeculation() {
        try (Scene scene = new Scene()) {
            List<PortalView> arms = new ArrayList<>(8);
            for (int index = 0; index < 8; index++) {
                arms.add(scene.arm(index * 2));
            }
            PortalView returning = future(arms.getLast(), PortalView.Kind.RETURN, true);
            IrisViewPipelinePath retained = new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(returning)), OVERWORLD);
            scene.prepared.add(retained);
            List<IrisViewPipelinePath> paths = scene.paths(arms);
            assertEquals(12, paths.size());
            assertTrue(paths.contains(retained));
            for (PortalView arm : arms) {
                assertTrue(paths.contains(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(arm)), END)));
            }
            assertEquals(4, scene.preparation(arms).capacityMisses());
        }
    }

    @Test
    public void streamedChildPreparesItsDestinationProgramWhileKeepingItsNativeParentIdentity() {
        try (Scene scene = new Scene()) {
            PortalView arm = scene.arm(0);
            IrisMeshCamera stream = new IrisMeshCamera(List.of(geometry(0, -4, true)), END, "minecraft:the_nether",
                EnvironmentState.Skybox.NONE, Similarity.IDENTITY);
            IrisPipelines.Preparation preparation = IrisPipelines.preparation(scene.options(List.of(arm)), scene.camera(),
                ignored -> List.of(stream));
            IrisViewPipelinePath nativeParent = new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(arm)), END);
            IrisViewPipelinePath streamedChild = stream.append(nativeParent.cameras(), "minecraft:the_nether");
            assertEquals(List.of(nativeParent, streamedChild), preparation.actual());
            assertEquals(END, nativeParent.dimension());
            assertEquals("minecraft:the_nether", streamedChild.dimension());
        }
    }

    @Test
    public void knownStreamedChildrenPrepareBeforeSpeculativeTravelWithExactParentPaths() {
        try (Scene scene = new Scene()) {
            List<PortalView> arms = List.of(scene.arm(0), scene.arm(3), scene.arm(6), scene.arm(9));
            Map<PortalView, IrisMeshCamera> streams = new HashMap<>();
            for (PortalView arm : arms) {
                streams.put(arm, new IrisMeshCamera(List.of(geometry(0, -4, true)), OVERWORLD, END, EnvironmentState.Skybox.END, Similarity.IDENTITY));
            }
            IrisPipelines.Preparation combined = IrisPipelines.preparation(scene.options(arms), scene.camera(),
                demand -> List.of(streams.get(demand.parent())));
            assertEquals(12, combined.paths().size());
            assertEquals(8, combined.actual().size());
            assertEquals(combined.actual(), combined.paths().subList(0, combined.actual().size()));
            for (int index = 0; index < arms.size(); index++) {
                IrisViewPipelinePath path = streams.get(arms.get(index)).append(List.of(IrisViewPipelines.camera(arms.get(index))), END);
                assertTrue(combined.actual().contains(path));
                assertEquals(END, path.dimension());
            }
            assertEquals(0, combined.capacityMisses());
        }
    }

    @Test
    public void obstructedTravelViewDoesNotPrepareAnIrisPipelineOrItsChildren() {
        try (Scene scene = new Scene()) {
            var arm = scene.arm(0);
            var options = scene.options(List.of(arm));
            var chunks = mock(ClientChunkCache.class);
            var column = mock(LevelChunk.class);
            when(scene.source.getChunkSource()).thenReturn(chunks);
            when(chunks.getChunkNow(anyInt(), anyInt())).thenReturn(column);
            var stone = cachedState(Blocks.STONE);
            var air = cachedState(Blocks.AIR);
            var wall = new java.util.concurrent.atomic.AtomicBoolean(true);
            when(column.getBlockState(any())).thenAnswer(call -> wall.get() && call.<BlockPos>getArgument(0).getZ() == 2
                ? stone : air);
            var hidden = IrisPipelines.preparation(options, scene.camera(), ignored -> {
                throw new AssertionError("obstructed portal requested streamed children");
            });
            assertTrue(hidden.paths().isEmpty());
            assertTrue(hidden.actual().isEmpty());
            wall.set(false);
            assertEquals(1, IrisPipelines.preparation(options, scene.camera()).actual().size());
        }
    }

    @Test
    public void hiddenOpposingMirrorsConsumeNoShaderCamerasAndRecoverOnTheFirstExposedFrame() {
        try (Scene scene = new Scene()) {
            scene.depth = 4;
            PortalView front = scene.reflector("front", 0, Face.S);
            PortalView back = scene.reflector("back", 8, Face.N);
            var options = scene.options(List.of(front, back));
            var lens = new Matrix4f().setPerspective((float) Math.toRadians(70), 16f / 9, 200, .05f, true);
            var camera = new IrisPipelines.PreparationCamera(scene.eye, new Matrix4f(), lens, null,
                PortalViewSelection.Window.FULL, null, true);
            ClientChunkCache chunks = mock(ClientChunkCache.class);
            LevelChunk column = mock(LevelChunk.class);
            when(scene.source.getChunkSource()).thenReturn(chunks);
            when(chunks.getChunkNow(0, 0)).thenReturn(column);
            var wall = new java.util.concurrent.atomic.AtomicBoolean(false);
            var air = cachedState(Blocks.AIR);
            var stone = cachedState(Blocks.STONE);
            when(column.getBlockState(any())).thenAnswer(call -> wall.get() && call.<BlockPos>getArgument(0).getZ() == 2
                ? stone : air);
            var open = IrisPipelines.preparation(options, camera);
            assertEquals(4, open.actual().size());
            wall.set(true);
            var hidden = IrisPipelines.preparation(options, camera, demand -> {
                throw new AssertionError("an occluded mirror requested streamed children");
            });
            assertTrue(hidden.actual().isEmpty());
            assertTrue(hidden.paths().isEmpty());
            wall.set(false);
            assertEquals(open.actual(), IrisPipelines.preparation(options, camera).actual());
        }
    }

    @Test
    public void futureReturnRootsKeepTheActualMirrorInsteadOfPreparingItsDuplicatePrefixes() {
        try (Scene scene = new Scene()) {
            PortalView arm = scene.arm(0);
            PortalView mirror = mock(PortalView.class);
            PortalSurface surface = PortalSurface.of(geometry(0, 4, true));
            when(mirror.kind()).thenReturn(PortalView.Kind.MIRROR);
            when(mirror.key()).thenReturn("source-mirror");
            when(mirror.historyKey()).thenReturn("source-mirror");
            when(mirror.source()).thenReturn(scene.source);
            when(mirror.destination()).thenReturn(scene.source);
            when(mirror.surface()).thenReturn(surface);
            when(mirror.exit()).thenReturn(surface);
            when(mirror.toDestination()).thenReturn(Similarity.IDENTITY);
            when(mirror.recursion()).thenReturn(2);
            List<IrisViewPipelinePath> paths = scene.paths(List.of(arm, mirror));
            assertTrue(paths.contains(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(mirror)), OVERWORLD)));
            assertFalse(paths.contains(new IrisViewPipelinePath(List.of(
                IrisViewPipelines.camera(future(arm, PortalView.Kind.RETURN, true)), IrisViewPipelines.camera(mirror)), OVERWORLD)));
            assertFalse(paths.contains(new IrisViewPipelinePath(List.of(
                IrisViewPipelines.camera(future(arm, PortalView.Kind.CROSSING, true)), IrisViewPipelines.camera(mirror)), OVERWORLD)));
        }
    }

    @Test
    public void repeatedSixPathPlansExcludeAllFourSourceFloorAndCeilingForecasts() {
        try (Scene scene = new Scene()) {
            PortalView arm = scene.arm(0);
            PortalView floor = scene.sourceMirror("floor", horizontal(64, Face.U));
            PortalView ceiling = scene.sourceMirror("ceiling", horizontal(68, Face.D));
            PortalView child = scene.child("destination-child", 0);
            List<PortalView> views = List.of(arm, floor, ceiling, child);
            IrisMeshCamera stream = new IrisMeshCamera(List.of(geometry(0, -8, true)), OVERWORLD, END, EnvironmentState.Skybox.END, Similarity.IDENTITY);
            IrisPipelines.Preparation preparation = IrisPipelines.preparation(scene.options(views), scene.camera(),
                demand -> demand.parent() == arm ? List.of(stream) : List.of());
            assertEquals(6, preparation.paths().size());
            assertEquals(5, preparation.actual().size());
            assertEquals(preparation.actual(), preparation.paths().subList(0, preparation.actual().size()));
            for (PortalView mirror : List.of(floor, ceiling)) {
                assertTrue(preparation.actual().contains(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(mirror)), OVERWORLD)));
                for (PortalView.Kind kind : List.of(PortalView.Kind.CROSSING, PortalView.Kind.RETURN)) {
                    assertFalse(preparation.paths().contains(new IrisViewPipelinePath(List.of(
                        IrisViewPipelines.camera(future(arm, kind, true)), IrisViewPipelines.camera(mirror)), OVERWORLD)));
                }
            }
            IrisViewPipelinePath unmatched = new IrisViewPipelinePath(List.of(
                IrisViewPipelines.camera(future(arm, PortalView.Kind.CROSSING, false)), IrisViewPipelines.camera(child)), END);
            assertTrue(preparation.paths().contains(unmatched));
            assertTrue(preparation.actual().contains(stream.append(List.of(IrisViewPipelines.camera(arm)), END)));
            for (int index = 0; index < 20; index++) {
                scene.prepared.addAll(preparation.paths());
                assertEquals(preparation, IrisPipelines.preparation(scene.options(views), scene.camera(),
                    demand -> demand.parent() == arm ? List.of(stream) : List.of()));
            }
        }
    }

    @Test
    public void sourceSideCameraVisibleOnlyAfterTravelKeepsBothForecastPrefixes() {
        try (Scene scene = new Scene()) {
            PortalView arm = scene.arm(0);
            PortalView mirror = scene.sourceMirror("unmatched", geometry(0, 2, true));
            IrisPipelines.Preparation preparation = scene.preparation(List.of(arm, mirror));
            assertFalse(preparation.actual().contains(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(mirror)), OVERWORLD)));
            for (PortalView.Kind kind : List.of(PortalView.Kind.CROSSING, PortalView.Kind.RETURN)) {
                assertTrue(preparation.paths().contains(new IrisViewPipelinePath(List.of(
                    IrisViewPipelines.camera(future(arm, kind, true)), IrisViewPipelines.camera(mirror)), OVERWORLD)));
            }
        }
    }

    @Test
    public void skippingADuplicateForecastStillPreparesItsUnmatchedDeeperDescendants() {
        try (Scene scene = new Scene()) {
            scene.depth = 3;
            PortalView arm = scene.arm(0);
            PortalView first = scene.sourceMirror("first", geometry(0, 4, true));
            PortalView second = scene.sourceMirror("second", geometry(0, 2, true));
            when(arm.recursion()).thenReturn(3);
            when(first.recursion()).thenReturn(3);
            when(second.recursion()).thenReturn(3);
            PortalSurface exit = first.surface();
            when(first.exit()).thenReturn(exit);
            IrisPipelines.Preparation preparation = scene.preparation(List.of(arm, first, second));
            assertTrue(preparation.actual().contains(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(first)), OVERWORLD)));
            assertFalse(preparation.actual().contains(new IrisViewPipelinePath(List.of(
                IrisViewPipelines.camera(first), IrisViewPipelines.camera(second)), OVERWORLD)));
            for (PortalView.Kind kind : List.of(PortalView.Kind.CROSSING, PortalView.Kind.RETURN)) {
                IrisViewPipelinePath.Camera root = IrisViewPipelines.camera(future(arm, kind, true));
                assertFalse(preparation.paths().contains(new IrisViewPipelinePath(List.of(root, IrisViewPipelines.camera(first)), OVERWORLD)));
                assertTrue(preparation.paths().contains(new IrisViewPipelinePath(List.of(
                    root, IrisViewPipelines.camera(first), IrisViewPipelines.camera(second)), OVERWORLD)));
            }
        }
    }

    @Test
    public void exactSuffixCanCrossPhysicalWorldsWithoutDroppingAnyCamera() {
        try (Scene scene = new Scene()) {
            PortalView root = future(scene.arm(0), PortalView.Kind.RETURN, true);
            PortalView first = scene.arm(4);
            PortalView second = scene.child("second", 4);
            IrisPipelines.NativePreparation actual = nativePreparation(List.of(first, second), END);
            assertTrue(actual.coversForecast(nativePreparation(List.of(root, first, second), END), scene.source));
            assertFalse(actual.coversForecast(nativePreparation(List.of(root, first), END), scene.source));
            assertFalse(nativePreparation(List.of(first), END).coversForecast(nativePreparation(List.of(root, first, second), END), scene.source));
        }
    }

    @Test
    public void forecastSuffixMustMatchTheEntireTraversalIncludingEveryCameraIdentityField() {
        try (Scene scene = new Scene()) {
            PortalView root = future(scene.arm(0), PortalView.Kind.RETURN, true);
            PortalView first = scene.sourceMirror("first", geometry(0, 4, true));
            PortalView second = scene.sourceMirror("second", geometry(4, 4, true));
            IrisPipelines.NativePreparation actual = nativePreparation(List.of(first, second), OVERWORLD);
            IrisPipelines.NativePreparation forecast = nativePreparation(List.of(root, first, second), OVERWORLD);
            assertTrue(actual.coversForecast(forecast, scene.source));
            assertFalse(actual.coversForecast(nativePreparation(List.of(root, second), OVERWORLD), scene.source));
            assertFalse(actual.coversForecast(nativePreparation(List.of(root, second, first), OVERWORLD), scene.source));
            assertFalse(actual.coversForecast(nativePreparation(List.of(root, first, second), END), scene.source));
            IrisViewPipelinePath.Camera camera = IrisViewPipelines.camera(first);
            List<IrisViewPipelinePath.Camera> different = List.of(
                new IrisViewPipelinePath.Camera(PortalView.Kind.ARM.name(), camera.key(), camera.source(), camera.destination(), camera.transform()),
                new IrisViewPipelinePath.Camera(camera.kind(), List.of(camera.key(), "different-parent"), camera.source(), camera.destination(), camera.transform()),
                new IrisViewPipelinePath.Camera(camera.kind(), camera.key(), END, camera.destination(), camera.transform()),
                new IrisViewPipelinePath.Camera(camera.kind(), camera.key(), camera.source(), END, camera.transform()),
                new IrisViewPipelinePath.Camera(camera.kind(), camera.key(), camera.source(), camera.destination(), Similarity.of(OpticTransform.IDENTITY, 2.0D)),
                new IrisViewPipelinePath.Camera(camera.kind(), camera.key(), camera.source(), camera.destination(), Similarity.of(OpticTransform.translation(1.0D, 0.0D, 0.0D), 1.0D)));
            for (IrisViewPipelinePath.Camera replacement : different) {
                IrisViewPipelinePath path = new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(root), replacement,
                    IrisViewPipelines.camera(second)), OVERWORLD);
                assertFalse(actual.coversForecast(new IrisPipelines.NativePreparation(path, forecast.traversal()), scene.source));
            }
            IrisViewPipelinePath.Camera streamed = new IrisViewPipelinePath.Camera("STREAMED", camera.key(), camera.source(), camera.destination(), camera.transform());
            assertFalse(actual.coversForecast(new IrisPipelines.NativePreparation(new IrisViewPipelinePath(List.of(
                IrisViewPipelines.camera(root), streamed, IrisViewPipelines.camera(second)), OVERWORLD), forecast.traversal()), scene.source));
        }
    }

    @Test
    public void equalDimensionNamesCannotReplacePhysicalRealmProofAtAnySuffixDepth() {
        try (Scene scene = new Scene()) {
            PortalView root = future(scene.arm(0), PortalView.Kind.RETURN, true);
            PortalView first = scene.sourceMirror("first", geometry(0, 4, true));
            PortalView second = scene.sourceMirror("second", geometry(4, 4, true));
            IrisPipelines.NativePreparation actual = nativePreparation(List.of(first, second), OVERWORLD);
            ClientLevel alias = mock(ClientLevel.class);
            when(alias.dimension()).thenReturn(Level.OVERWORLD);
            PortalView otherSource = copy(second);
            when(otherSource.source()).thenReturn(alias);
            assertFalse(actual.coversForecast(nativePreparation(List.of(root, first, otherSource), OVERWORLD), scene.source));
            PortalView otherFirstSource = copy(first);
            when(otherFirstSource.source()).thenReturn(alias);
            assertFalse(actual.coversForecast(nativePreparation(List.of(root, otherFirstSource, second), OVERWORLD), scene.source));
            PortalView otherDestination = copy(second);
            when(otherDestination.destination()).thenReturn(alias);
            assertFalse(actual.coversForecast(nativePreparation(List.of(root, first, otherDestination), OVERWORLD), scene.source));
            PortalView otherRoot = copy(root);
            when(otherRoot.destination()).thenReturn(alias);
            assertFalse(actual.coversForecast(nativePreparation(List.of(otherRoot, first, second), OVERWORLD), scene.source));
            assertFalse(actual.coversForecast(nativePreparation(List.of(root, first, second), OVERWORLD), alias));
        }
    }

    @Test
    public void onlySyntheticCrossingAndReturnPrefixesCanBeRemoved() {
        try (Scene scene = new Scene()) {
            PortalView mirror = scene.sourceMirror("mirror", geometry(0, 4, true));
            IrisPipelines.NativePreparation actual = nativePreparation(List.of(mirror), OVERWORLD);
            for (PortalView.Kind kind : PortalView.Kind.values()) {
                PortalView root = copy(future(scene.arm(0), PortalView.Kind.RETURN, true));
                when(root.kind()).thenReturn(kind);
                assertEquals(kind == PortalView.Kind.CROSSING || kind == PortalView.Kind.RETURN,
                    actual.coversForecast(nativePreparation(List.of(root, mirror), OVERWORLD), scene.source));
            }
            assertFalse(actual.coversForecast(nativePreparation(List.of(
                future(scene.arm(0), PortalView.Kind.CROSSING, false), mirror), OVERWORLD), scene.source));
        }
    }

    @Test
    public void branchOnlyChildIsPreparedWithItsActualParentTraversal() {
        try (Scene scene = new Scene()) {
            PortalView arm = scene.arm(0);
            PortalView child = scene.child("branch-child", 0);
            scene.children.put(arm, List.of(child));
            List<IrisViewPipelinePath> paths = scene.paths(List.of(arm));
            assertTrue(paths.contains(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(arm), IrisViewPipelines.camera(child)), END)));
            assertFalse(paths.contains(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(child)), END)));
        }
    }

    @Test
    public void nativeBranchWinsOverADuplicateRootOpeningDuringPreparation() {
        try (Scene scene = new Scene()) {
            PortalView arm = scene.arm(0);
            PortalView child = scene.child("branch-child", 0);
            PortalView duplicate = scene.child("root-alias", 0);
            scene.children.put(arm, List.of(child));
            List<IrisViewPipelinePath> paths = scene.paths(List.of(arm, duplicate));
            assertTrue(paths.contains(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(arm), IrisViewPipelines.camera(child)), END)));
            assertFalse(paths.contains(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(arm), IrisViewPipelines.camera(duplicate)), END)));
        }
    }

    @Test
    public void childRecursionCannotExceedItsParentsCeiling() {
        try (Scene scene = new Scene()) {
            scene.depth = 8;
            PortalView arm = scene.arm(0);
            PortalView child = scene.child("child", 0);
            PortalView grandchild = scene.child("grandchild", 6);
            when(child.recursion()).thenReturn(8);
            when(grandchild.recursion()).thenReturn(8);
            scene.children.put(arm, List.of(child));
            scene.children.put(child, List.of(grandchild));
            List<IrisViewPipelinePath> paths = scene.paths(List.of(arm));
            assertTrue(paths.contains(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(arm), IrisViewPipelines.camera(child)), END)));
            assertFalse(paths.stream().anyMatch(path -> path.cameras().contains(IrisViewPipelines.camera(grandchild))));
        }
    }

    @Test
    public void streamedDemandConsumesTheSharedBudgetBeforeTheNextNativeRoot() {
        try (Scene scene = new Scene()) {
            List<PortalView> arms = new ArrayList<>();
            for (int index = 0; index < 20; index++) {
                arms.add(scene.arm(index * 2));
            }
            IrisMeshCamera stream = new IrisMeshCamera(List.of(geometry(0, -4, true)), OVERWORLD, END, EnvironmentState.Skybox.END, Similarity.IDENTITY);
            IrisPipelines.Preparation preparation = IrisPipelines.preparation(scene.options(arms), scene.camera(), ignored -> List.of(stream));
            assertEquals(12, preparation.actual().size());
            for (int index = 0; index < 6; index++) {
                IrisViewPipelinePath.Camera parent = IrisViewPipelines.camera(arms.get(index));
                assertEquals(new IrisViewPipelinePath(List.of(parent), END), preparation.actual().get(index * 2));
                assertEquals(stream.append(List.of(parent), END), preparation.actual().get(index * 2 + 1));
            }
            assertFalse(preparation.actual().contains(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(arms.get(6))), END)));
        }
    }

    @Test
    public void twelveSelectedPathsStayStableWhenUnopenedCandidatesChange() {
        try (Scene scene = new Scene()) {
            List<PortalView> arms = List.of(scene.arm(0), scene.arm(2), scene.arm(4), scene.arm(6), scene.arm(8), scene.arm(10));
            IrisMeshCamera stream = new IrisMeshCamera(List.of(geometry(0, -4, true)), OVERWORLD, END, EnvironmentState.Skybox.END, Similarity.IDENTITY);
            List<IrisViewPipelinePath> selected = IrisPipelines.preparation(scene.options(arms), scene.camera(), ignored -> List.of(stream)).actual();
            assertEquals(12, selected.size());
            assertEquals(12, new HashSet<>(selected).size());
            for (int index = 0; index < 40; index++) {
                List<PortalView> candidates = new ArrayList<>(arms);
                candidates.add(scene.arm(256 + index));
                assertEquals(selected, IrisPipelines.preparation(scene.options(candidates), scene.camera(), ignored -> List.of(stream)).actual());
            }
        }
    }

    @Test
    public void childrenOnTheClippedSideOfTheirAncestorDoNotBecomeActualDemand() {
        try (Scene scene = new Scene()) {
            PortalView arm = scene.arm(0);
            PortalView child = scene.child("clipped", 0);
            when(child.surface()).thenReturn(PortalSurface.of(geometry(0, 2, false)));
            scene.children.put(arm, List.of(child));
            IrisPipelines.Preparation preparation = scene.preparation(List.of(arm));
            assertEquals(List.of(new IrisViewPipelinePath(List.of(IrisViewPipelines.camera(arm)), END)), preparation.actual());
        }
    }

    private static PortalView future(PortalView arm, PortalView.Kind kind, boolean reverse) {
        ClientLevel source = reverse ? arm.destination() : arm.source();
        return PortalViews.futureTravelViews(arm).stream()
            .filter(view -> view.kind() == kind && view.source() == source).findFirst().orElseThrow();
    }

    private static IrisPipelines.NativePreparation nativePreparation(List<PortalView> traversal, String dimension) {
        List<IrisViewPipelinePath.Camera> cameras = new ArrayList<>(traversal.size());
        for (PortalView view : traversal) {
            cameras.add(IrisViewPipelines.camera(view));
        }
        return new IrisPipelines.NativePreparation(new IrisViewPipelinePath(cameras, dimension), traversal);
    }

    private static PortalView copy(PortalView original) {
        PortalView.Kind kind = original.kind();
        Object key = original.key();
        Object historyKey = original.historyKey();
        ClientLevel source = original.source();
        ClientLevel destination = original.destination();
        Similarity transform = original.toDestination();
        PortalView view = mock(PortalView.class);
        when(view.kind()).thenReturn(kind);
        when(view.key()).thenReturn(key);
        when(view.historyKey()).thenReturn(historyKey);
        when(view.source()).thenReturn(source);
        when(view.destination()).thenReturn(destination);
        when(view.toDestination()).thenReturn(transform);
        return view;
    }

    private static ApertureDescriptor horizontal(int y, Face facing) {
        return new ApertureDescriptor(0, y, 3, facing.ordinal(), true, 0, true, 2, 3, new long[]{63L}, ShapeDescriptor.FULL,
            0.0F, 0.0F, 0.0F, 16, 2, 0, 0, 0, 0, 0, 0, 0.0D, 0, 0L, List.of());
    }

    private static ApertureDescriptor geometry(int x, int z, boolean mirror) {
        return new ApertureDescriptor(x, 64, z, mirror ? Face.N.ordinal() : Face.S.ordinal(), true, 0, mirror, 2, 3, new long[]{63L}, ShapeDescriptor.FULL,
            0.0F, 0.0F, 0.0F, 16, 2, 0, 0, 0, 0, 0, 0, 0.0D, 0, 0L, List.of());
    }

    private static final class Scene implements AutoCloseable {
        private final ClientLevel source = mock(ClientLevel.class);
        private final ClientLevel destination = mock(ClientLevel.class);
        private final ShaderPack pack = mock(ShaderPack.class);
        private final Frustum frustum = mock(Frustum.class);
        private final MockedStatic<ClientWorldLoader> worlds = mockStatic(ClientWorldLoader.class);
        private final Map<PortalView, List<PortalView>> children = new HashMap<>();
        private final Set<IrisViewPipelinePath> prepared = new HashSet<>();
        private final Set<String> lenders = new HashSet<>();
        private int depth = 2;
        private Vec3d eye = EYE;

        private Scene() {
            when(source.dimension()).thenReturn(Level.OVERWORLD);
            when(destination.dimension()).thenReturn(Level.END);
            DimensionType sourceType = mock(DimensionType.class);
            DimensionType destinationType = mock(DimensionType.class);
            when(sourceType.skybox()).thenReturn(DimensionType.Skybox.OVERWORLD);
            when(destinationType.skybox()).thenReturn(DimensionType.Skybox.END);
            when(source.dimensionType()).thenReturn(sourceType);
            when(destination.dimensionType()).thenReturn(destinationType);
            when(pack.getDimensionMap()).thenReturn(Map.of());
            when(frustum.isVisible(any())).thenReturn(true);
            worlds.when(ClientWorldLoader::mainLevel).thenReturn(source);
            LevelRenderer renderer = mock(LevelRenderer.class);
            worlds.when(() -> ClientWorldLoader.residentRenderer(destination)).thenReturn(renderer);
        }

        private void sameDimension() {
            when(destination.dimension()).thenReturn(Level.OVERWORLD);
            DimensionType overworld = mock(DimensionType.class);
            when(overworld.skybox()).thenReturn(DimensionType.Skybox.OVERWORLD);
            when(destination.dimensionType()).thenReturn(overworld);
        }

        private PortalView arm(int x) {
            PortalView view = mock(PortalView.class);
            PortalSurface surface = PortalSurface.of(geometry(x, 0, false));
            Similarity transform = Similarity.of(OpticTransform.IDENTITY, 1.0D);
            when(view.kind()).thenReturn(PortalView.Kind.ARM);
            when(view.key()).thenReturn("arm-" + x);
            when(view.historyKey()).thenReturn("arm-" + x);
            when(view.source()).thenReturn(source);
            when(view.destination()).thenReturn(destination);
            when(view.surface()).thenReturn(surface);
            when(view.exit()).thenReturn(surface.through(transform));
            when(view.toDestination()).thenReturn(transform);
            when(view.recursion()).thenReturn(2);
            return view;
        }

        private List<IrisViewPipelinePath> paths(List<PortalView> views) {
            return preparation(views).paths();
        }

        private PortalView child(String key, int x) {
            PortalView view = mock(PortalView.class);
            PortalSurface surface = PortalSurface.of(geometry(x, -4, false));
            when(view.kind()).thenReturn(PortalView.Kind.MIRROR);
            when(view.key()).thenReturn(key);
            when(view.historyKey()).thenReturn(key);
            when(view.source()).thenReturn(destination);
            when(view.destination()).thenReturn(destination);
            when(view.surface()).thenReturn(surface);
            when(view.exit()).thenReturn(surface);
            when(view.toDestination()).thenReturn(Similarity.IDENTITY);
            when(view.recursion()).thenReturn(2);
            return view;
        }

        private PortalView reflector(String key, int z, Face face) {
            var geometry = new ApertureDescriptor(0, 64, z, face.ordinal(), true, 0, true, 2, 3, new long[]{63L},
                ShapeDescriptor.FULL, 0, 0, 0, 80, 4, 0, 0, 0, 0, 0, 0, 0, 0, 0L, List.of());
            var view = sourceMirror(key, geometry);
            var transform = Similarity.of(PortalSurface.mirrorTransform(geometry), 1);
            var exit = view.surface().through(transform);
            when(view.exit()).thenReturn(exit);
            when(view.toDestination()).thenReturn(transform);
            when(view.recursion()).thenReturn(depth);
            return view;
        }

        private PortalView sourceMirror(String key, ApertureDescriptor geometry) {
            PortalView view = child(key, 0);
            PortalSurface exit = mock(PortalSurface.class);
            when(exit.signedDistance(any())).thenReturn(-1.0D);
            when(view.source()).thenReturn(source);
            when(view.destination()).thenReturn(source);
            when(view.surface()).thenReturn(PortalSurface.of(geometry));
            when(view.exit()).thenReturn(exit);
            return view;
        }

        private IrisPipelines.Preparation preparation(List<PortalView> views) {
            return IrisPipelines.preparation(options(views), camera());
        }

        private IrisPipelines.PreparationCamera camera() {
            return new IrisPipelines.PreparationCamera(eye, null, null, frustum, PortalViewSelection.Window.FULL, null, false);
        }

        private IrisPipelines.PreparationOptions options(List<PortalView> views) {
            return new IrisPipelines.PreparationOptions(views,
                view -> children.getOrDefault(view, List.of()), prepared::contains, source, eye, 8, pack, depth, lenders::contains);
        }

        @Override
        public void close() {
            worlds.close();
        }
    }
}
