package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.PortalScene;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.wormholes.modded.client.render.PortalEnvironmentTest;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.stream.Brick;
import art.arcane.optics.stream.SectionBiomes;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.math.BlockBox;
import art.arcane.optics.math.Face;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.wormholes.portal.ApertureKind;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import art.arcane.wormholes.network.client.ClientViewExtensions;
import art.arcane.wormholes.network.client.RootSource;
import art.arcane.wormholes.network.client.RootSourceExtension;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.OptionInstance;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import org.junit.Before;
import org.junit.After;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.mockito.MockedConstruction;
import org.mockito.ArgumentCaptor;
import java.util.List;
import java.util.ArrayList;
import java.util.Arrays;
import java.lang.reflect.Field;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;
import static org.mockito.Mockito.CALLS_REAL_METHODS;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;

public class ClientMeshViewsTest extends MinecraftTestBase {
    private MockedStatic<Minecraft> minecraftAccess;
    private Minecraft minecraft;
    private OptionInstance<Integer> blendRadius;

    @Before
    @SuppressWarnings("unchecked")
    public void gameOptions() throws ReflectiveOperationException {
        minecraft = mock(Minecraft.class);
        Options options = mock(Options.class);
        blendRadius = mock(OptionInstance.class);
        when(blendRadius.get()).thenReturn(1);
        when(options.biomeBlendRadius()).thenReturn(blendRadius);
        Field optionsField = Minecraft.class.getField("options");
        optionsField.setAccessible(true);
        optionsField.set(minecraft, options);
        minecraftAccess = mockStatic(Minecraft.class);
        minecraftAccess.when(Minecraft::getInstance).thenReturn(minecraft);
    }

    @After
    public void closeGameOptions() {
        if (minecraftAccess != null) {
            minecraftAccess.close();
        }
    }

    @Test
    public void failedFeatureExtractionRetainsTheSceneAndWaitsForRendererRecovery() {
        ClientViewSession session = mock(ClientViewSession.class);
        ClientMeshSections meshes = mock(ClientMeshSections.class);
        ClientMeshSections.View view = mock(ClientMeshSections.View.class);
        ClientPortal portal = mock(ClientPortal.class);
        ApertureDescriptor geometry = mock(ApertureDescriptor.class);
        ClientPortalRenderer renderer = mock(ClientPortalRenderer.class);
        ClientLevel level = mock(ClientLevel.class);
        bindLevel(level);
        EnvironmentState environment = mock(EnvironmentState.class);
        Camera camera = mock(Camera.class);
        when(session.active()).thenReturn(true);
        when(session.meshes()).thenReturn(meshes);
        when(meshes.view(7)).thenReturn(view);
        when(view.changed()).thenReturn(new LongOpenHashSet());
        when(portal.portalKey()).thenReturn(7);
        when(portal.geometry()).thenReturn(geometry);
        when(geometry.sameSurface(geometry)).thenReturn(true);
        when(session.portal(7)).thenReturn(portal);
        Int2ObjectOpenHashMap<ClientPortal> portals = new Int2ObjectOpenHashMap<>();
        portals.put(7, portal);
        when(session.portals()).thenReturn(portals);
        when(session.environment(7)).thenReturn(environment);
        when(environment.transform()).thenReturn(OpticTransform.of(AxisPermutation.of(Face.E, Face.U, Face.S), 0, 0, 0));
        when(renderer.available(7)).thenReturn(true);
        IllegalStateException failure = new IllegalStateException("Feature renderer unavailable");
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class,
                 (entities, context) -> doThrow(failure).when(entities).extract(eq(7), any(Camera.class), anyFloat(), any()))) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(renderer);
            ClientMeshViews views = new ClientMeshViews();
            views.update(session, level, world -> null);
            views.extract(camera, 0.5F);
            verify(renderer).featureFailed(7, failure);
            when(renderer.available(7)).thenReturn(false);
            views.update(session, level, world -> null);
            views.extract(camera, 0.5F);
            verify(features.constructed().getFirst(), times(1)).extract(eq(7), any(Camera.class), anyFloat(), any());
            verify(renderer, times(1)).replaceScene(eq(7), any(PortalScene.class));
            verify(renderer, never()).remove(7);
        }
    }

    @Test
    public void descendantChangesKeepTheGpuSceneAndPublishCurrentTopology() {
        ClientViewSession session = mock(ClientViewSession.class);
        ClientMeshSections meshes = mock(ClientMeshSections.class);
        ClientMeshSections.View view = mock(ClientMeshSections.View.class);
        ClientPortal portal = mock(ClientPortal.class);
        ClientPortalRenderer renderer = mock(ClientPortalRenderer.class);
        ClientLevel level = mock(ClientLevel.class);
        bindLevel(level);
        ApertureDescriptor base = new ApertureDescriptor(0, 64, 0, Face.S.ordinal(), true, 0, true,
            1, 2, new long[]{3}, ShapeDescriptor.FULL, 0, 0, 1, 64, 3, 0, 0, 0, 0, 0, ApertureKind.FRAME, 0.0D, 0, 1, List.of());
        when(session.active()).thenReturn(true);
        when(session.meshes()).thenReturn(meshes);
        when(meshes.view(7)).thenReturn(view);
        when(view.changed()).thenReturn(new LongOpenHashSet());
        when(portal.portalKey()).thenReturn(7);
        when(portal.geometry()).thenReturn(base);
        when(session.portal(7)).thenReturn(portal);
        Int2ObjectOpenHashMap<ClientPortal> portals = new Int2ObjectOpenHashMap<>();
        portals.put(7, portal);
        when(session.portals()).thenReturn(portals);
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(renderer);
            ClientMeshViews views = new ClientMeshViews();
            views.update(session, level, world -> null);
            ArgumentCaptor<PortalScene> scene = ArgumentCaptor.forClass(PortalScene.class);
            verify(renderer).replaceScene(eq(7), scene.capture());
            ApertureDescriptor first = base.withParent(7);
            ApertureDescriptor second = base.withParent(8);
            List<ApertureDescriptor> changes = List.of(base.withNested(List.of(first)),
                base.withNested(List.of(first.withNested(List.of(second)), second)),
                base.withNested(List.of(second, first)), base);
            for (ApertureDescriptor geometry : changes) {
                when(portal.geometry()).thenReturn(geometry);
                views.update(session, level, world -> null);
                assertSame(geometry, scene.getValue().geometry());
            }
            verify(renderer, times(1)).replaceScene(eq(7), any(PortalScene.class));
            assertEquals(1, features.constructed().size());
            when(portal.geometry()).thenReturn(surface(base, 1, base.targetIdentity()));
            views.update(session, level, world -> null);
            verify(renderer, times(2)).replaceScene(eq(7), any(PortalScene.class));
            when(portal.geometry()).thenReturn(surface(base, 1, 99L));
            views.update(session, level, world -> null);
            verify(renderer, times(3)).replaceScene(eq(7), any(PortalScene.class));
            ClientLevel refreshed = mock(ClientLevel.class);
            bindLevel(refreshed);
            views.update(session, refreshed, world -> null);
            verify(renderer, times(4)).replaceScene(eq(7), any(PortalScene.class));
        }
    }

    @Test
    public void changedDestinationTransformReplacesTheSceneEvenWithIdenticalGeometryAndSectionGeneration() {
        ClientViewSession session = mock(ClientViewSession.class);
        ClientMeshSections meshes = mock(ClientMeshSections.class);
        ClientMeshSections.View view = mock(ClientMeshSections.View.class);
        ClientPortal portal = mock(ClientPortal.class);
        ApertureDescriptor geometry = mock(ApertureDescriptor.class);
        ClientPortalRenderer renderer = mock(ClientPortalRenderer.class);
        ClientLevel level = mock(ClientLevel.class);
        bindLevel(level);
        EnvironmentState environment = mock(EnvironmentState.class);
        when(session.active()).thenReturn(true);
        when(session.meshes()).thenReturn(meshes);
        when(meshes.view(7)).thenReturn(view);
        when(view.changed()).thenReturn(new LongOpenHashSet());
        when(portal.portalKey()).thenReturn(7);
        when(portal.geometry()).thenReturn(geometry);
        when(geometry.sameSurface(geometry)).thenReturn(true);
        when(session.portal(7)).thenReturn(portal);
        Int2ObjectOpenHashMap<ClientPortal> portals = new Int2ObjectOpenHashMap<>();
        portals.put(7, portal);
        when(session.portals()).thenReturn(portals);
        when(session.environment(7)).thenReturn(environment);
        when(environment.transform()).thenReturn(OpticTransform.of(AxisPermutation.of(Face.E, Face.U, Face.S), 0, 0, 0));
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(renderer);
            ClientMeshViews views = new ClientMeshViews();
            views.update(session, level, world -> null);
            views.update(session, level, world -> null);
            verify(renderer, times(1)).replaceScene(eq(7), any(PortalScene.class));
            when(environment.transform()).thenReturn(OpticTransform.of(AxisPermutation.of(Face.U, Face.W, Face.S), 0, 0, 0));
            views.update(session, level, world -> null);
            views.update(session, level, world -> null);
            verify(renderer, times(2)).replaceScene(eq(7), any(PortalScene.class));
            when(session.environment(7)).thenReturn(null);
            views.update(session, level, world -> null);
            verify(renderer, times(3)).replaceScene(eq(7), any(PortalScene.class));
        }
    }

    @Test
    public void sameDimensionLevelSwitchRebindsStreamedMeshesBeforeAnyArrivalTick() throws Exception {
        var constructor = WormholesClient.class.getDeclaredConstructor(WormholesClientConfig.class, java.nio.file.Path.class,
            java.util.function.Consumer.class);
        constructor.setAccessible(true);
        var config = new WormholesClientConfig();
        config.normalize();
        WormholesClient client = constructor.newInstance(config, java.nio.file.Path.of("."), (java.util.function.Consumer<byte[]>) bytes -> {});
        var session = client.session();
        var origin = mock(ClientLevel.class);
        var destination = mock(ClientLevel.class);
        for (var level : List.of(origin, destination)) {
            when(level.dimension()).thenReturn(Level.OVERWORLD);
            when(level.registryAccess()).thenReturn(RegistryAccess.EMPTY);
        }
        var camera = mock(Camera.class);
        var renderer = mock(ClientPortalRenderer.class);
        when(renderer.available(7)).thenReturn(true);
        try (var renderers = mockStatic(ClientPortalRenderer.class);
             var surfaces = mockConstruction(ClientLevelSurface.class);
             var features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(renderer);
            minecraft.level = origin;
            client.attach(origin);
            session.accept(new ViewStreamMessage.Accept(1, ViewStreamCapability.ALL, 20,
                ViewStreamLimits.DEFAULT_MAX_FRAME_BYTES, 7L, 8));
            var environment = PortalEnvironmentTest.environment(OpticTransform.IDENTITY);
            session.handle(new ViewStreamMessage.Portal(7, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), client.tickState());
            session.handle(RootSourceExtension.INSTANCE.wrap(new RootSource(7, 1, "minecraft:overworld")), client.tickState());
            session.handle(new ViewStreamMessage.MeshBegin(7, 1, new BlockBox(-32, -32, -32, 64, 64, 64), 8, 0), client.tickState());
            session.handle(new ViewStreamMessage.Environment(7, environment), client.tickState());
            client.meshViews().update(session, origin, ignored -> null);
            var initial = ArgumentCaptor.forClass(PortalScene.class);
            verify(renderer).replaceScene(eq(7), initial.capture());
            assertSame(origin, initial.getValue().sourceLevel());
            for (int i = 1; i <= 12; i++) {
                ClientLevel next = i % 2 == 1 ? destination : origin;
                minecraft.level = next;
                client.attach(next);
                // No update() or tick between the switch, visibility check and first extraction.
                var scene = ArgumentCaptor.forClass(PortalScene.class);
                verify(renderer, times(i)).refreshScene(eq(7), scene.capture(), eq(true));
                assertSame(next, scene.getValue().sourceLevel());
                assertFalse(scene.getValue().sourceExpired());
                client.meshViews().extract(camera, .5f);
                verify(features.constructed().get(i)).extract(7, camera, .5f, OpticTransform.IDENTITY);
                client.meshViews().update(session, next, ignored -> null);
            }
            verify(renderer, times(1)).replaceScene(eq(7), any());
            verify(renderer, never()).remove(7);
            assertEquals(13, features.constructed().size());
        } finally {
            client.tickState().detach();
        }
    }

    @Test
    public void identicalTerrainRebindsFreshFeaturesToTheNewPhysicalLevelWithoutDeletingGpuGeometry() {
        Fixture fixture = new Fixture();
        ClientLevel destination = mock(ClientLevel.class);
        bindLevel(destination);
        when(destination.registryAccess()).thenReturn(RegistryAccess.EMPTY);
        List<ClientLevel> featureLevels = new ArrayList<>();
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class,
                 (entities, context) -> featureLevels.add((ClientLevel) context.arguments().get(1)))) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            ClientMeshSections.Identity sameIdentity = new ClientMeshSections.Identity(fixture.environment, 1, 1);
            when(fixture.view.identity()).thenReturn(sameIdentity);
            minecraft.level = destination;
            fixture.views.update(fixture.session, destination, world -> null);
            fixture.views.update(fixture.session, destination, world -> null);
            ArgumentCaptor<PortalScene> scene = ArgumentCaptor.forClass(PortalScene.class);
            verify(fixture.renderer).replaceScene(eq(7), any(PortalScene.class));
            verify(fixture.renderer).refreshScene(eq(7), scene.capture(), eq(true));
            assertEquals(List.of(fixture.level, destination), featureLevels);
            Camera camera = mock(Camera.class);
            fixture.views.extract(camera, 0.5F);
            verify(features.constructed().get(1)).extract(7, camera, 0.5F, OpticTransform.IDENTITY);
            fixture.views.detach();
            verify(fixture.renderer).remove(7);
        }
    }

    @Test
    public void changedRegistryCanonicalIdentityViewOrDimensionUsesOrdinarySceneReplacement() {
        Fixture fixture = new Fixture();
        ClientLevel foreignRegistry = mock(ClientLevel.class);
        bindLevel(foreignRegistry);
        RegistryAccess foreignAccess = mock(RegistryAccess.class);
        when(foreignRegistry.registryAccess()).thenReturn(foreignAccess);
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            fixture.views.update(fixture.session, foreignRegistry, world -> null);
            ClientMeshSections.Identity replacementIdentity = new ClientMeshSections.Identity(fixture.environment, 1, 2);
            when(fixture.view.identity()).thenReturn(replacementIdentity);
            fixture.views.update(fixture.session, foreignRegistry, world -> null);
            when(fixture.world.dimensionKey()).thenReturn("minecraft:the_nether");
            ClientMeshSections.Identity worldIdentity = new ClientMeshSections.Identity(fixture.environment, 1, 2);
            when(fixture.view.identity()).thenReturn(worldIdentity);
            fixture.views.update(fixture.session, foreignRegistry, world -> null);
            when(fixture.environment.dimension()).thenReturn(new EnvironmentState.Dimension(-64, 384, true,
                EnvironmentState.CardinalLighting.NETHER, 63, false));
            fixture.views.update(fixture.session, foreignRegistry, world -> null);
            ClientMeshSections.View replacement = mock(ClientMeshSections.View.class);
            when(replacement.changed()).thenReturn(new LongOpenHashSet());
            when(fixture.meshes.view(7)).thenReturn(replacement);
            fixture.views.update(fixture.session, foreignRegistry, world -> null);
            verify(fixture.renderer, times(6)).replaceScene(eq(7), any(PortalScene.class));
            verify(fixture.renderer, never()).refreshScene(eq(7), any(PortalScene.class), anyBoolean());
            assertEquals(6, features.constructed().size());
        }
    }

    @Test
    public void unknownCanonicalIdentityDoesNotAuthorizeTerrainAcrossPhysicalLevels() {
        Fixture fixture = new Fixture();
        when(fixture.view.identity()).thenReturn(null);
        ClientLevel destination = mock(ClientLevel.class);
        bindLevel(destination);
        when(destination.registryAccess()).thenReturn(RegistryAccess.EMPTY);
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            fixture.views.update(fixture.session, destination, world -> null);
            verify(fixture.renderer, times(2)).replaceScene(eq(7), any(PortalScene.class));
            verify(fixture.renderer, never()).refreshScene(eq(7), any(PortalScene.class), anyBoolean());
            assertEquals(2, features.constructed().size());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void biomeBlendOptionChangeReplacesTerrainAndEachSceneBuildUsesItsCapturedRadius() {
        Fixture fixture = new Fixture();
        RegistryAccess registry = mock(RegistryAccess.class);
        Registry<Biome> biomes = mock(Registry.class);
        when(registry.lookupOrThrow(Registries.BIOME)).thenReturn(biomes);
        when(fixture.level.registryAccess()).thenReturn(registry);
        List<Integer> snapshotRadii = new ArrayList<>();
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class);
             MockedConstruction<ClientMeshWorld> worlds = mockConstruction(ClientMeshWorld.class,
                 (world, context) -> snapshotRadii.add(((ClientMeshWorld.Snapshot) context.arguments().getFirst()).blendRadius()))) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            when(blendRadius.get()).thenReturn(2);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            ArgumentCaptor<PortalScene> scenes = ArgumentCaptor.forClass(PortalScene.class);
            verify(fixture.renderer, times(2)).replaceScene(eq(7), scenes.capture());
            scenes.getAllValues().get(0).world(0L);
            scenes.getAllValues().get(1).world(0L);
            assertEquals(List.of(1, 2), snapshotRadii);
            assertEquals(2, features.constructed().size());
            assertEquals(2, worlds.constructed().size());
        }
    }

    @Test
    public void unchangedSceneReusesOneImmutableContextWithoutRepeatedFactories() {
        Fixture fixture = new Fixture();
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class);
             MockedStatic<ClientMeshWorld> worlds = mockStatic(ClientMeshWorld.class, CALLS_REAL_METHODS)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            ArgumentCaptor<PortalScene> captured = ArgumentCaptor.forClass(PortalScene.class);
            verify(fixture.renderer).replaceScene(eq(7), captured.capture());
            PortalScene scene = captured.getValue();
            PortalScene.MeshIdentity context = scene.meshContext();
            PortalScene.MeshIdentity proof = scene.meshIdentity(0L);
            assertNotNull(context);
            for (int lookup = 0; lookup < 100; lookup++) {
                assertSame(context, scene.meshContext());
                assertTrue(scene.matchesMeshIdentity(0L, proof));
            }
            worlds.verify(() -> ClientMeshWorld.meshIdentity(any(ClientMeshWorld.Snapshot.class)), times(1));
            when(fixture.environment.gameTime()).thenReturn(200L);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            assertSame(context, scene.meshContext());
            worlds.verify(() -> ClientMeshWorld.meshContext(any(ClientMeshWorld.Snapshot.class)), times(1));
            verify(fixture.renderer, times(1)).replaceScene(eq(7), any(PortalScene.class));
        }
    }

    @Test
    public void contextChangesRejectStaleLookupBeforeSceneUpdateAndInstallFreshContextAfterward() {
        Fixture fixture = new Fixture();
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            ArgumentCaptor<PortalScene> captured = ArgumentCaptor.forClass(PortalScene.class);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer).replaceScene(eq(7), captured.capture());
            PortalScene first = captured.getValue();
            PortalScene.MeshIdentity firstContext = first.meshContext();
            PortalScene.MeshIdentity firstProof = first.meshIdentity(0L);
            assertTrue(first.matchesMeshIdentity(0L, firstProof));
            when(fixture.view.bounds()).thenReturn(new BlockBox(-16, -32, -16, 48, 256, 48));
            assertNull(first.meshContext());
            assertFalse(first.matchesMeshIdentity(0L, firstProof));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer).refreshScene(eq(7), captured.capture(), eq(false));
            PortalScene second = captured.getValue();
            assertNotNull(second.meshContext());
            assertNotSame(firstContext, second.meshContext());
            assertNull(first.meshContext());
            ClientMeshSections.Identity rebound = new ClientMeshSections.Identity(fixture.environment, 1, 2);
            when(fixture.view.identity()).thenReturn(rebound);
            assertNull(second.meshContext());
            assertFalse(second.matchesMeshIdentity(0L, firstProof));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, times(2)).replaceScene(eq(7), captured.capture());
            PortalScene third = captured.getValue();
            assertNotNull(third.meshContext());
            when(fixture.environment.dimension()).thenReturn(new EnvironmentState.Dimension(-32, 256, false,
                EnvironmentState.CardinalLighting.NETHER, 63, false));
            assertNull(third.meshContext());
            assertFalse(third.matchesMeshIdentity(0L, firstProof));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, times(3)).replaceScene(eq(7), captured.capture());
            PortalScene fourth = captured.getValue();
            assertNotNull(fourth.meshContext());
            when(fixture.environment.transform()).thenReturn(OpticTransform.of(AxisPermutation.of(Face.E, Face.U, Face.S), 16, 0, 0));
            assertNull(fourth.meshContext());
            assertFalse(fourth.matchesMeshIdentity(0L, firstProof));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, times(4)).replaceScene(eq(7), captured.capture());
            PortalScene awaitingBinding = captured.getValue();
            assertNull(awaitingBinding.meshContext());
            rebound = new ClientMeshSections.Identity(fixture.environment, 1, 2);
            when(fixture.view.identity()).thenReturn(rebound);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, times(5)).replaceScene(eq(7), captured.capture());
            assertNotNull(captured.getValue().meshContext());
            when(fixture.world.dimensionKey()).thenReturn("minecraft:the_nether");
            assertNull(captured.getValue().meshContext());
            when(fixture.session.environment(7)).thenReturn(null);
            assertNull(captured.getValue().meshContext());
        }
    }

    @Test
    public void freshSceneConsumesPendingSectionChangesWithoutInvalidatingUnownedGeometry() {
        Fixture fixture = new Fixture();
        LongLinkedOpenHashSet changed = new LongLinkedOpenHashSet(new long[]{0L, SectionPos.asLong(1, 0, 0)});
        when(fixture.view.changed()).thenReturn(changed);
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer).replaceScene(eq(7), any(PortalScene.class));
            verify(fixture.renderer, never()).invalidate(eq(7), anyLong(), anyBoolean());
            assertTrue(changed.isEmpty());
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, never()).invalidate(eq(7), anyLong(), anyBoolean());
        }
    }

    @Test
    public void retainedSceneAndSameRegistryRebindKeepNeighborInvalidationButNewRegistryReplacesIt() throws Exception {
        Fixture fixture = new Fixture();
        LongLinkedOpenHashSet changed = new LongLinkedOpenHashSet();
        when(fixture.view.changed()).thenReturn(changed);
        when(fixture.view.section(anyLong())).thenReturn(stone());
        ClientLevel retainedLevel = mock(ClientLevel.class);
        bindLevel(retainedLevel);
        when(retainedLevel.registryAccess()).thenReturn(RegistryAccess.EMPTY);
        ClientLevel changedRegistry = mock(ClientLevel.class);
        bindLevel(changedRegistry);
        RegistryAccess foreignAccess = mock(RegistryAccess.class);
        when(changedRegistry.registryAccess()).thenReturn(foreignAccess);
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            changed.add(0L);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, times(27)).invalidate(eq(7), anyLong(), anyBoolean());
            verify(fixture.renderer).invalidate(7, 0L, true);
            assertTrue(changed.isEmpty());
            long next = SectionPos.asLong(1, 0, 0);
            changed.add(next);
            fixture.views.update(fixture.session, retainedLevel, world -> null);
            verify(fixture.renderer).refreshScene(eq(7), any(PortalScene.class), eq(true));
            verify(fixture.renderer, times(54)).invalidate(eq(7), anyLong(), anyBoolean());
            verify(fixture.renderer).invalidate(7, next, true);
            assertTrue(changed.isEmpty());
            changed.add(SectionPos.asLong(2, 0, 0));
            fixture.views.update(fixture.session, changedRegistry, world -> null);
            verify(fixture.renderer, times(2)).replaceScene(eq(7), any(PortalScene.class));
            verify(fixture.renderer, times(54)).invalidate(eq(7), anyLong(), anyBoolean());
            assertTrue(changed.isEmpty());
        }
    }

    @Test
    public void consumedFreshHistoryChangesStillRejectACompiledMeshWithAChangedNeighbor() throws Exception {
        Fixture fixture = new Fixture();
        ClientPalette palette = new ClientPalette(BuiltInRegistries.BLOCK);
        palette.apply(new ViewStreamMessage.Palette(List.of(new ViewStreamMessage.PaletteEntry(3, "minecraft:stone"),
            new ViewStreamMessage.PaletteEntry(4, "minecraft:dirt"))));
        ClientMeshSections store = new ClientMeshSections(palette);
        BlockBox bounds = fixture.view.bounds();
        ClientMeshSections.Identity identity = new ClientMeshSections.Identity(fixture.environment, 1, 1);
        store.begin(7, 1, bounds, 64);
        store.bind(7, identity);
        store.put(new ViewStreamMessage.MeshSection(7, 1, 0, 0, 0, 1, 3, Brick.single(0, 3), SectionBiomes.NONE));
        store.put(new ViewStreamMessage.MeshSection(7, 1, 1, 0, 0, 1, 3, Brick.single(0, 3), SectionBiomes.NONE));
        ClientMeshSections.View previous = store.view(7);
        PortalScene.MeshIdentity compiled = ClientMeshWorld.meshIdentity(new ClientMeshWorld.Snapshot(previous, 0L,
            RegistryAccess.EMPTY, fixture.environment, 1));
        store.remove(7);
        store.begin(7, 2, bounds, 64);
        store.bind(7, identity);
        ClientMeshSections.View current = store.view(7);
        assertSame(previous.section(0L), current.section(0L));
        store.put(new ViewStreamMessage.MeshSection(7, 2, 1, 0, 0, 2, 4, Brick.single(0, 4), SectionBiomes.NONE));
        assertFalse(current.changed().isEmpty());
        when(fixture.meshes.view(7)).thenReturn(current);
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            ArgumentCaptor<PortalScene> scenes = ArgumentCaptor.forClass(PortalScene.class);
            verify(fixture.renderer).replaceScene(eq(7), scenes.capture());
            verify(fixture.renderer, never()).invalidate(eq(7), anyLong(), anyBoolean());
            assertTrue(current.changed().isEmpty());
            PortalScene.MeshIdentity refreshed = scenes.getValue().meshIdentity(0L);
            assertTrue(compiled.sameContext(refreshed));
            assertFalse(compiled.same(refreshed));
        }
    }

    @Test
    public void overlappingChangesInvalidateNeighborsOnceInFirstSeenOrderBeforePrioritizingCenters() throws Exception {
        Fixture fixture = new Fixture();
        long first = SectionPos.asLong(-1, -2, -3);
        long second = SectionPos.asLong(0, -2, -3);
        LongLinkedOpenHashSet changed = new LongLinkedOpenHashSet();
        when(fixture.view.changed()).thenReturn(changed);
        when(fixture.view.section(anyLong())).thenReturn(stone());
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            changed.add(first);
            changed.add(second);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            ArgumentCaptor<Long> coordinates = ArgumentCaptor.forClass(Long.class);
            ArgumentCaptor<Boolean> priorities = ArgumentCaptor.forClass(Boolean.class);
            verify(fixture.renderer, times(38)).invalidate(eq(7), coordinates.capture(), priorities.capture());
            List<Long> expected = neighbors(first);
            for (long neighbor : neighbors(second)) {
                if (!expected.contains(neighbor)) {
                    expected.add(neighbor);
                }
            }
            assertEquals(36, expected.size());
            expected.add(first);
            expected.add(second);
            assertEquals(expected, coordinates.getAllValues());
            assertTrue(priorities.getAllValues().subList(0, 36).stream().noneMatch(Boolean::booleanValue));
            assertEquals(List.of(true, true), priorities.getAllValues().subList(36, 38));
            assertEquals(SectionPos.asLong(-2, -3, -4), coordinates.getAllValues().getFirst().longValue());
            assertTrue(changed.isEmpty());
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, times(38)).invalidate(eq(7), anyLong(), anyBoolean());
            changed.add(first);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, times(65)).invalidate(eq(7), anyLong(), anyBoolean());
        }
    }

    @Test
    public void neighborDeduplicationRemainsIndependentForEachPortalView() throws Exception {
        Fixture fixture = new Fixture();
        long first = SectionPos.asLong(-1, -2, -3);
        long second = SectionPos.asLong(0, -2, -3);
        ClientMeshSections.Section stone = stone();
        when(fixture.view.changed()).thenReturn(new LongLinkedOpenHashSet());
        when(fixture.view.section(anyLong())).thenReturn(stone);
        ClientMeshSections.View otherView = mock(ClientMeshSections.View.class);
        when(otherView.section(anyLong())).thenReturn(stone);
        ClientPortal otherPortal = mock(ClientPortal.class);
        BlockBox bounds = fixture.view.bounds();
        ClientMeshSections.Identity identity = fixture.view.identity();
        ApertureDescriptor geometry = fixture.portal.geometry();
        when(otherView.changed()).thenReturn(new LongLinkedOpenHashSet());
        when(otherView.bounds()).thenReturn(bounds);
        when(otherView.identity()).thenReturn(identity);
        when(otherPortal.portalKey()).thenReturn(8);
        when(otherPortal.geometry()).thenReturn(geometry);
        when(fixture.meshes.view(8)).thenReturn(otherView);
        when(fixture.session.portal(8)).thenReturn(otherPortal);
        when(fixture.session.environment(8)).thenReturn(fixture.environment);
        fixture.session.portals().put(8, otherPortal);
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            fixture.view.changed().add(first);
            fixture.view.changed().add(second);
            otherView.changed().add(first);
            otherView.changed().add(second);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            ArgumentCaptor<Long> firstCoordinates = ArgumentCaptor.forClass(Long.class);
            ArgumentCaptor<Long> secondCoordinates = ArgumentCaptor.forClass(Long.class);
            ArgumentCaptor<Boolean> firstPriorities = ArgumentCaptor.forClass(Boolean.class);
            ArgumentCaptor<Boolean> secondPriorities = ArgumentCaptor.forClass(Boolean.class);
            verify(fixture.renderer, times(38)).invalidate(eq(7), firstCoordinates.capture(), firstPriorities.capture());
            verify(fixture.renderer, times(38)).invalidate(eq(8), secondCoordinates.capture(), secondPriorities.capture());
            assertEquals(firstCoordinates.getAllValues(), secondCoordinates.getAllValues());
            assertEquals(firstPriorities.getAllValues(), secondPriorities.getAllValues());
            assertTrue(fixture.view.changed().isEmpty());
            assertTrue(otherView.changed().isEmpty());
        }
    }

    @Test
    public void neighborsRebuildOnlyWhenTheCellsTheirMeshesReadChange() throws Exception {
        Fixture fixture = new Fixture();
        ClientPalette palette = new ClientPalette(BuiltInRegistries.BLOCK);
        palette.apply(new ViewStreamMessage.Palette(List.of(new ViewStreamMessage.PaletteEntry(3, "minecraft:stone"),
            new ViewStreamMessage.PaletteEntry(4, "minecraft:dirt"))));
        ClientMeshSections store = new ClientMeshSections(palette);
        store.begin(7, 1, fixture.view.bounds(), 64);
        store.bind(7, fixture.view.identity());
        when(fixture.meshes.view(7)).thenReturn(store.view(7));
        long west = SectionPos.asLong(-1, 0, 0);
        long east = SectionPos.asLong(0, 0, 0);
        long sky = SectionPos.asLong(1, 0, 0);
        long above = SectionPos.asLong(0, 1, 0);
        long south = SectionPos.asLong(-1, 0, 1);
        byte[] bright = new byte[ViewStreamLimits.LIGHT_NIBBLE_BYTES];
        Arrays.fill(bright, (byte) 0xFF);
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            ArgumentCaptor<PortalScene> scenes = ArgumentCaptor.forClass(PortalScene.class);
            verify(fixture.renderer).replaceScene(eq(7), scenes.capture());

            store.put(meshSection(west, 1, Brick.single(0, 3)));
            store.put(meshSection(east, 1, Brick.single(0, 3)));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer).invalidate(7, west, false);
            verify(fixture.renderer).invalidate(7, east, false);
            verify(fixture.renderer, times(4)).invalidate(eq(7), anyLong(), anyBoolean());

            store.put(meshSection(sky, 1, Brick.empty(0)));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer).invalidate(7, sky, true);
            verify(fixture.renderer, times(5)).invalidate(eq(7), anyLong(), anyBoolean());
            assertTrue(scenes.getValue().empty(sky));
            assertFalse(scenes.getValue().empty(east));
            assertFalse(scenes.getValue().empty(south));

            store.put(meshSection(west, 2, cells(3, 4, 8, 8, 8)));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, times(6)).invalidate(eq(7), anyLong(), anyBoolean());

            store.put(meshSection(west, 3, cells(3, 4, 15, 8, 8)));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, times(2)).invalidate(7, east, false);
            verify(fixture.renderer, times(8)).invalidate(eq(7), anyLong(), anyBoolean());

            store.put(meshSection(above, 1, Brick.empty(0).withLight(new byte[ViewStreamLimits.LIGHT_NIBBLE_BYTES], bright)));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, times(3)).invalidate(7, east, false);
            verify(fixture.renderer, times(2)).invalidate(7, west, false);
            verify(fixture.renderer, never()).invalidate(7, sky, false);
            verify(fixture.renderer, times(11)).invalidate(eq(7), anyLong(), anyBoolean());

            store.put(meshSection(south, 1, cells(0, 3, 8, 8, 8)));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, times(12)).invalidate(eq(7), anyLong(), anyBoolean());

            store.put(meshSection(west, 4, cells(3, 4, 15, 8, 8, 8, 8, 15)));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, never()).invalidate(7, south, false);
            verify(fixture.renderer, times(13)).invalidate(eq(7), anyLong(), anyBoolean());
        }
    }

    @Test
    public void batchedEmptySectionsDirtyBuiltNeighborsOnlyWhenLit() throws Exception {
        Fixture fixture = new Fixture();
        ClientPalette palette = new ClientPalette(BuiltInRegistries.BLOCK);
        palette.apply(new ViewStreamMessage.Palette(List.of(new ViewStreamMessage.PaletteEntry(3, "minecraft:stone"))));
        ClientMeshSections store = new ClientMeshSections(palette);
        store.begin(7, 1, fixture.view.bounds(), 64);
        store.bind(7, fixture.view.identity());
        when(fixture.meshes.view(7)).thenReturn(store.view(7));
        long built = SectionPos.asLong(0, 0, 0);
        long dark = SectionPos.asLong(1, 0, 0);
        long open = SectionPos.asLong(0, 1, 0);
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            ArgumentCaptor<PortalScene> scenes = ArgumentCaptor.forClass(PortalScene.class);
            verify(fixture.renderer).replaceScene(eq(7), scenes.capture());

            store.put(meshSection(built, 1, Brick.single(0, 3)));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, times(1)).invalidate(eq(7), anyLong(), anyBoolean());

            store.put(new ViewStreamMessage.EmptySection(1, 0, 0, 1, 0, 0).section(7, 1));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer).invalidate(7, dark, true);
            verify(fixture.renderer, never()).invalidate(7, built, false);
            verify(fixture.renderer, times(2)).invalidate(eq(7), anyLong(), anyBoolean());

            store.put(new ViewStreamMessage.EmptySection(0, 1, 0, 1, 0, 15).section(7, 1));
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer).invalidate(7, open, true);
            verify(fixture.renderer).invalidate(7, built, false);
            verify(fixture.renderer, never()).invalidate(7, dark, false);
            verify(fixture.renderer, times(4)).invalidate(eq(7), anyLong(), anyBoolean());
            assertTrue(scenes.getValue().empty(dark));
            assertTrue(scenes.getValue().empty(open));
            assertFalse(scenes.getValue().empty(built));
        }
    }

    private static ViewStreamMessage.MeshSection meshSection(long key, int revision, Brick brick) {
        return new ViewStreamMessage.MeshSection(7, 1, SectionPos.x(key), SectionPos.y(key), SectionPos.z(key), revision, 3, brick,
            SectionBiomes.NONE);
    }

    private static Brick cells(int background, int block, int... coordinates) {
        long[] indices = new long[Brick.packedLongs(1)];
        for (int index = 0; index < coordinates.length; index += 3) {
            int cell = coordinates[index + 1] << 8 | coordinates[index + 2] << 4 | coordinates[index];
            indices[cell >>> 6] |= 1L << (cell & 63);
        }
        return new Brick(0, Brick.Encoding.PALETTED, 1, 0, 0, new int[] {background, block}, indices, null, null, null);
    }

    private static ClientMeshSections.Section stone() throws ViewStreamProtocolException {
        ClientPalette palette = new ClientPalette(BuiltInRegistries.BLOCK);
        palette.apply(new ViewStreamMessage.Palette(List.of(new ViewStreamMessage.PaletteEntry(3, "minecraft:stone"))));
        return new ClientMeshSections(palette).localSection(new ViewStreamMessage.MeshSection(7, 1, 0, 0, 0, 1, 3,
            Brick.single(0, 3), SectionBiomes.NONE));
    }

    private static List<Long> neighbors(long center) {
        List<Long> neighbors = new ArrayList<>(26);
        for (int y = -1; y <= 1; y++) {
            for (int z = -1; z <= 1; z++) {
                for (int x = -1; x <= 1; x++) {
                    if (x != 0 || y != 0 || z != 0) {
                        neighbors.add(SectionPos.asLong(SectionPos.x(center) + x, SectionPos.y(center) + y,
                            SectionPos.z(center) + z));
                    }
                }
            }
        }
        return neighbors;
    }

    private void bindLevel(ClientLevel level) {
        when(level.dimension()).thenReturn(Level.OVERWORLD);
        minecraft.level = level;
    }

    @Test
    public void graceRetainedSourceScenesCannotRebindIntoTheDestinationBeforeDrop() {
        Fixture fixture = new Fixture();
        when(fixture.session.has(ClientViewExtensions.ROOT_SOURCE)).thenReturn(true);
        when(fixture.session.rootSourceWorld(7)).thenReturn("minecraft:overworld");
        ClientLevel nether = mock(ClientLevel.class);
        when(nether.dimension()).thenReturn(Level.NETHER);
        when(nether.registryAccess()).thenReturn(RegistryAccess.EMPTY);
        Camera camera = mock(Camera.class);
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            ArgumentCaptor<PortalScene> scene = ArgumentCaptor.forClass(PortalScene.class);
            verify(fixture.renderer).replaceScene(eq(7), scene.capture());
            assertSame(fixture.level, scene.getValue().sourceLevel());
            minecraft.level = nether;
            fixture.views.extract(camera, 0.5F);
            fixture.views.update(fixture.session, nether, world -> null);
            fixture.views.update(fixture.session, nether, world -> null);
            fixture.views.extract(camera, 0.5F);
            assertEquals(1, features.constructed().size());
            verify(features.constructed().getFirst(), never()).extract(eq(7), any(Camera.class), anyFloat(), any());
            verify(fixture.renderer, never()).refreshScene(eq(7), any(), anyBoolean());
            verify(fixture.renderer, never()).remove(7);
            assertSame(fixture.level, scene.getValue().sourceLevel());
            minecraft.level = fixture.level;
            fixture.views.update(fixture.session, fixture.level, world -> null);
            fixture.views.extract(camera, 0.5F);
            verify(features.constructed().getFirst()).extract(7, camera, 0.5F, OpticTransform.IDENTITY);
            verify(fixture.renderer, times(1)).replaceScene(eq(7), any());
        }
    }

    @Test
    public void firstEverDelayedRootWaitsForMetadataAndNeverAdoptsDestination() {
        Fixture fixture = new Fixture();
        when(fixture.session.has(ClientViewExtensions.ROOT_SOURCE)).thenReturn(true);
        ClientLevel nether = mock(ClientLevel.class);
        when(nether.dimension()).thenReturn(Level.NETHER);
        minecraft.level = nether;
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, nether, world -> null);
            when(fixture.session.rootSourceWorld(7)).thenReturn("minecraft:overworld");
            fixture.views.update(fixture.session, nether, world -> null);
            assertTrue(features.constructed().isEmpty());
            verify(fixture.renderer, never()).replaceScene(eq(7), any());
            minecraft.level = fixture.level;
            fixture.views.update(fixture.session, fixture.level, world -> null);
            assertEquals(1, features.constructed().size());
        }
    }

    @Test
    public void optionalCapabilityFallbackRetainsTheFirstOwningWorld() {
        Fixture fixture = new Fixture();
        ClientLevel nether = mock(ClientLevel.class);
        when(nether.dimension()).thenReturn(Level.NETHER);
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            minecraft.level = nether;
            fixture.views.update(fixture.session, nether, world -> null);
            verify(fixture.renderer, times(1)).replaceScene(eq(7), any());
            verify(fixture.renderer, never()).refreshScene(eq(7), any(), anyBoolean());
            assertEquals(1, features.constructed().size());
        }
    }

    @Test
    public void metadataRevisionMismatchImmediatelyExpiresThePreparedScene() {
        Fixture fixture = new Fixture();
        when(fixture.session.has(ClientViewExtensions.ROOT_SOURCE)).thenReturn(true);
        when(fixture.session.rootSourceWorld(7)).thenReturn("minecraft:overworld");
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            ArgumentCaptor<PortalScene> scene = ArgumentCaptor.forClass(PortalScene.class);
            verify(fixture.renderer).replaceScene(eq(7), scene.capture());
            assertFalse(scene.getValue().sourceExpired());
            when(fixture.session.rootSourceWorld(7)).thenReturn(null);
            assertTrue(scene.getValue().sourceExpired());
            fixture.views.extract(mock(Camera.class), 0.5F);
            verify(features.constructed().getFirst(), never()).extract(eq(7), any(Camera.class), anyFloat(), any());
        }
    }

    @Test
    public void aViewRootedWhereAnArmedCrossingLandsIsMeshedThereAndKeptAcrossTheSwap() {
        Fixture fixture = new Fixture();
        ClientLevel nether = mock(ClientLevel.class);
        when(nether.dimension()).thenReturn(Level.NETHER);
        when(nether.registryAccess()).thenReturn(RegistryAccess.EMPTY);
        when(fixture.session.has(ClientViewExtensions.ROOT_SOURCE)).thenReturn(true);
        when(fixture.session.rootSourceWorld(7)).thenReturn("minecraft:the_nether");
        try (MockedStatic<ClientPortalRenderer> renderers = mockStatic(ClientPortalRenderer.class);
             MockedConstruction<ClientMeshEntities> features = mockConstruction(ClientMeshEntities.class)) {
            renderers.when(ClientPortalRenderer::instance).thenReturn(fixture.renderer);
            fixture.views.update(fixture.session, fixture.level, world -> null);
            verify(fixture.renderer, never()).replaceScene(eq(7), any());

            fixture.views.update(fixture.session, fixture.level, world -> "minecraft:the_nether".equals(world) ? nether : null);
            ArgumentCaptor<PortalScene> scene = ArgumentCaptor.forClass(PortalScene.class);
            verify(fixture.renderer).replaceScene(eq(7), scene.capture());
            assertSame(nether, scene.getValue().sourceLevel());

            minecraft.level = nether;
            fixture.views.update(fixture.session, nether, world -> null);
            verify(fixture.renderer, times(1)).replaceScene(eq(7), any());
            verify(fixture.renderer, never()).refreshScene(eq(7), any(), anyBoolean());
            verify(fixture.renderer, never()).remove(7);
            assertEquals(1, features.constructed().size());
        }
    }

    private final class Fixture {
        private final ClientViewSession session = mock(ClientViewSession.class);
        private final ClientMeshSections meshes = mock(ClientMeshSections.class);
        private final ClientMeshSections.View view = mock(ClientMeshSections.View.class);
        private final ClientPortal portal = mock(ClientPortal.class);
        private final ClientPortalRenderer renderer = mock(ClientPortalRenderer.class);
        private final ClientLevel level = mock(ClientLevel.class);
        private final EnvironmentState environment = mock(EnvironmentState.class);
        private final EnvironmentState.World world = mock(EnvironmentState.World.class);
        private final ClientMeshViews views = new ClientMeshViews();

        private Fixture() {
            bindLevel(level);
            when(session.active()).thenReturn(true);
            when(session.meshes()).thenReturn(meshes);
            when(meshes.view(7)).thenReturn(view);
            when(view.changed()).thenReturn(new LongOpenHashSet());
            when(view.bounds()).thenReturn(new BlockBox(-16, -64, -16, 48, 384, 48));
            when(level.registryAccess()).thenReturn(RegistryAccess.EMPTY);
            ApertureDescriptor geometry = new ApertureDescriptor(0, 64, 0, Face.S.ordinal(), true, 0, true,
                1, 2, new long[]{3}, ShapeDescriptor.FULL, 0, 0, 1, 64, 3, 0, 0, 0, 0, 0, ApertureKind.FRAME, 0.0D, 0, 1, List.of());
            when(portal.portalKey()).thenReturn(7);
            when(portal.geometry()).thenReturn(geometry);
            when(session.portal(7)).thenReturn(portal);
            Int2ObjectOpenHashMap<ClientPortal> portals = new Int2ObjectOpenHashMap<>();
            portals.put(7, portal);
            when(session.portals()).thenReturn(portals);
            when(session.environment(7)).thenReturn(environment);
            when(environment.transform()).thenReturn(OpticTransform.IDENTITY);
            when(world.dimensionKey()).thenReturn("minecraft:overworld");
            when(environment.world()).thenReturn(world);
            ClientMeshSections.Identity identity = new ClientMeshSections.Identity(environment, 1, 1);
            when(view.identity()).thenReturn(identity);
            when(environment.dimension()).thenReturn(new EnvironmentState.Dimension(-64, 384, true,
                EnvironmentState.CardinalLighting.DEFAULT, 63, false));
            when(renderer.available(7)).thenReturn(true);
        }
    }

    private static ApertureDescriptor surface(ApertureDescriptor base, int quarterTurns, long targetIdentity) {
        return new ApertureDescriptor(base.originX(), base.originY(), base.originZ(), base.facing(), base.frontSide(), quarterTurns,
            base.mirror(), base.apertureWidth(), base.apertureHeight(), base.apertureMask(), ShapeDescriptor.FULL, base.nearPlanePadding(),
            base.aperturePadding(), base.frustumCullingRatio(), base.depthBlocks(), base.recursionDepth(), base.blackoutPolicy(),
            base.blackoutState(), base.maskAirPolicy(), base.lightingPolicy(), base.fidelityFlags(), base.kind(), base.planeOffset(),
            base.parentPortalKey(), targetIdentity, base.nested());
    }
}
