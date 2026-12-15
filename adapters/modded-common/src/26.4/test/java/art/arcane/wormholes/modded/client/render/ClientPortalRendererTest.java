package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.ViewStyle;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.frame.OpticTransform;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import art.arcane.optics.aperture.ApertureCells;
import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.claim.BlockClaim;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.wormholes.portal.ApertureKind;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.ProjectionType;
import net.minecraft.client.renderer.fog.FogData;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuSampler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.Blocks;
import art.arcane.optics.transform.Affine;
import art.arcane.optics.stream.ViewStreamMessage;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Options;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.SectionPos;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.mockito.MockedConstruction;

import java.nio.ByteBuffer;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Constructor;
import java.nio.ByteOrder;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.EnumMap;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;

public class ClientPortalRendererTest extends MinecraftTestBase {
    /** A frame prepared by another test leaves the reach its mocked options gave; these tests place sections far apart. */
    @Before
    public void reachEverySection() throws ReflectiveOperationException {
        set(ClientPortalRenderer.instance(), "reachSections", 1 << 16);
    }
    @Test
    public void selfNestedOnlyForPlainSameWorldApertureInRange() {
        assertTrue(ClientPortalRenderer.selfNested(true, "minecraft:overworld", "minecraft:overworld", 12.0D, 192.0D));
        assertFalse(ClientPortalRenderer.selfNested(true, "minecraft:the_nether", "minecraft:overworld", 12.0D, 192.0D));
        assertFalse(ClientPortalRenderer.selfNested(true, "minecraft:overworld", null, 12.0D, 192.0D));
        assertFalse(ClientPortalRenderer.selfNested(true, null, "minecraft:overworld", 12.0D, 192.0D));
        assertFalse(ClientPortalRenderer.selfNested(true, "minecraft:overworld", "minecraft:overworld", 200.0D, 192.0D));
        assertFalse(ClientPortalRenderer.selfNested(false, "minecraft:overworld", "minecraft:overworld", 12.0D, 192.0D));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void sectionOrderingPreservesDistanceTiesAndUpdatesAfterMovement() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        renderer.replaceScene(1, scene());
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        Long2ObjectOpenHashMap<Object> sections = (Long2ObjectOpenHashMap<Object>) get(portal, "sections");
        Object negativeFar = orderingSection(SectionPos.asLong(-2, 0, 0));
        Object negativeNear = orderingSection(SectionPos.asLong(-1, 0, 0));
        Object positiveNear = orderingSection(SectionPos.asLong(0, 0, 0));
        Object positiveFar = orderingSection(SectionPos.asLong(1, 0, 0));
        for (Object section : List.of(negativeFar, negativeNear, positiveNear, positiveFar)) {
            sections.put((long) get(section, "key"), section);
        }
        List<Object> expected = new ArrayList<>();
        for (Object section : sections.values()) {
            if (section == negativeFar || section == positiveFar) {
                expected.add(section);
            }
        }
        for (Object section : sections.values()) {
            if (section == negativeNear || section == positiveNear) {
                expected.add(section);
            }
        }
        CameraRenderState camera = new CameraRenderState();
        camera.pos = new Vec3(0, 8, 8);
        set(renderer, "camera", camera);
        Method ordered = ClientPortalRenderer.class.getDeclaredMethod("orderedSections", portal.getClass());
        ordered.setAccessible(true);
        try {
            List<Object> sorted = (List<Object>) ordered.invoke(renderer, portal);
            assertEquals(expected, sorted);
            assertEquals(576.0, (double) get(negativeFar, "sortDistance"), 0.0);
            assertEquals(64.0, (double) get(negativeNear, "sortDistance"), 0.0);
            camera.pos = new Vec3(40, 8, 8);
            assertSame(sorted, ordered.invoke(renderer, portal));
            assertEquals(List.of(negativeFar, negativeNear, positiveNear, positiveFar), sorted);
            assertEquals(4096.0, (double) get(negativeFar, "sortDistance"), 0.0);
            assertEquals(256.0, (double) get(positiveFar, "sortDistance"), 0.0);
        } finally {
            renderer.clear();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void culledOrderTracksTurningCroppingAndSwitchingBackToMergedDraws() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        renderer.replaceScene(1, scene());
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        Long2ObjectOpenHashMap<Object> sections = (Long2ObjectOpenHashMap<Object>) get(portal, "sections");
        Object near = orderingSection(SectionPos.asLong(0, 0, 0));
        Object far = orderingSection(SectionPos.asLong(3, 0, 0));
        sections.put((long) get(near, "key"), near);
        sections.put((long) get(far, "key"), far);
        CameraRenderState camera = new CameraRenderState();
        camera.pos = new Vec3(0, 8, 8);
        camera.viewRotationMatrix = new Matrix4f();
        set(renderer, "camera", camera);
        set(portal, "viewport", new PortalViewport(0, 0, 96, 64));
        Method order = ClientPortalRenderer.class.getDeclaredMethod("orderedSections", portal.getClass(), Frustum.class);
        order.setAccessible(true);
        Frustum frustum = mock(Frustum.class);
        try {
            when(frustum.isVisible((AABB) get(near, "bounds"))).thenReturn(true);
            assertEquals(List.of(near), order.invoke(renderer, portal, frustum));
            clearInvocations(frustum);
            assertEquals(List.of(near), order.invoke(renderer, portal, frustum));
            verifyNoInteractions(frustum);
            when(frustum.isVisible((AABB) get(far, "bounds"))).thenReturn(true);
            camera.viewRotationMatrix.rotateY(0.1f);
            assertEquals(List.of(far, near), order.invoke(renderer, portal, frustum));
            when(frustum.isVisible((AABB) get(near, "bounds"))).thenReturn(false);
            set(portal, "viewport", new PortalViewport(0, 0, 48, 64));
            assertEquals(List.of(far), order.invoke(renderer, portal, frustum));
            assertEquals(List.of(far, near), order.invoke(renderer, portal, null));
        } finally {
            renderer.clear();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void sectionOrderingReusesUnchangedListAndRefreshesInvalidatedMembership() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        renderer.replaceScene(1, scene());
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        Long2ObjectOpenHashMap<Object> sections = (Long2ObjectOpenHashMap<Object>) get(portal, "sections");
        long nearKey = SectionPos.asLong(-1874999, -128, 1874999);
        long farKey = SectionPos.asLong(-1874998, -128, 1874999);
        Object near = orderingSection(nearKey);
        Object far = orderingSection(farKey);
        sections.put(nearKey, near);
        sections.put(farKey, far);
        CameraRenderState camera = new CameraRenderState();
        camera.pos = new Vec3(-29999976, -2040, 29999992);
        set(renderer, "camera", camera);
        Method ordered = ClientPortalRenderer.class.getDeclaredMethod("orderedSections", portal.getClass());
        ordered.setAccessible(true);
        try {
            List<Object> sorted = (List<Object>) ordered.invoke(renderer, portal);
            assertEquals(List.of(far, near), sorted);
            assertEquals(256.0, (double) get(far, "sortDistance"), 0.0);
            assertEquals(0.0, (double) get(near, "sortDistance"), 0.0);
            sections.remove(farKey);
            assertSame(sorted, ordered.invoke(renderer, portal));
            assertEquals(List.of(far, near), sorted);
            set(portal, "orderDirty", true);
            assertSame(sorted, ordered.invoke(renderer, portal));
            assertEquals(List.of(near), sorted);
            sections.put(farKey, far);
            ((EnumMap<ChunkSectionLayer, PortalGpuMesh>) get(near, "layers")).clear();
            set(portal, "orderDirty", true);
            ordered.invoke(renderer, portal);
            assertEquals(List.of(far), sorted);
        } finally {
            renderer.clear();
        }
    }

    private static Object orderingSection(long key) throws ReflectiveOperationException {
        Class<?> type = Class.forName(ClientPortalRenderer.class.getName() + "$Section");
        Constructor<?> constructor = type.getDeclaredConstructor(long.class, long.class);
        constructor.setAccessible(true);
        Object section = constructor.newInstance(key, 1L);
        @SuppressWarnings("unchecked")
        EnumMap<ChunkSectionLayer, PortalGpuMesh> layers = (EnumMap<ChunkSectionLayer, PortalGpuMesh>) get(section, "layers");
        layers.put(ChunkSectionLayer.SOLID, mock(PortalGpuMesh.class));
        return section;
    }

    @Test
    public void offscreenRootDoesNotAllocateOrClearTheCompositeLayer() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        PortalScene scene = scene();
        when(scene.environment()).thenReturn(PortalEnvironmentTest.environment(OpticTransform.IDENTITY));
        renderer.replaceScene(1, scene);
        CameraRenderState camera = new CameraRenderState();
        camera.pos = new Vec3(1, 1, 3);
        camera.cullFrustum = mock(Frustum.class);
        set(renderer, "rootCamera", camera);
        set(renderer, "camera", camera);
        Minecraft minecraft = mock(Minecraft.class, RETURNS_DEEP_STUBS);
        Options options = mock(Options.class, RETURNS_DEEP_STUBS);
        when(options.ambientOcclusion().get()).thenReturn(false);
        set(minecraft, "options", options);
        set(minecraft, "gameRenderer", mock(GameRenderer.class));
        TextureTarget main = mock(TextureTarget.class);
        main.width = 1920;
        main.height = 1080;
        when(ClientRenderAccess.mainTarget(minecraft)).thenReturn(main);
        set(renderer, "models", minecraft.getModelManager().getBlockStateModelSet());
        set(renderer, "ambientOcclusion", false);
        PortalPipelines pipelines = mock(PortalPipelines.class);
        when(pipelines.colorFormat()).thenReturn(GpuFormat.RGBA8_UNORM);
        set(renderer, "pipelines", pipelines);
        set(renderer, "terrainSampler", mock(GpuSampler.class));
        set(renderer, "anisotropy", 1);
        set(renderer, "layerMesh", mock(PortalGpuMesh.class));
        set(renderer, "portalLayer", mock(TextureTarget.class));
        GpuDevice device = mock(GpuDevice.class);
        Method prepare = ClientPortalRenderer.class.getDeclaredMethod("prepareFrame", GpuBufferSlice.class);
        prepare.setAccessible(true);
        try (MockedStatic<RenderSystem> system = mockStatic(RenderSystem.class);
             MockedStatic<Minecraft> game = mockStatic(Minecraft.class);
             MockedStatic<PortalShaderScope> shaders = mockStatic(PortalShaderScope.class);
             MockedConstruction<TextureTarget> attachments = mockConstruction(TextureTarget.class)) {
            system.when(RenderSystem::getDevice).thenReturn(device);
            game.when(Minecraft::getInstance).thenReturn(minecraft);
            prepare.invoke(renderer, new Object[]{null});
            assertSame(null, get(renderer, "portalLayer"));
            assertTrue(attachments.constructed().isEmpty());
            verifyNoInteractions(device);
            verify(camera.cullFrustum).isVisible(any(AABB.class));
            assertTrue(((List<?>) get(renderer, "visible")).isEmpty());
        } finally {
            renderer.clear();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void disconnectRetiresBothMeshJobsAndReconnectAdmitsNewBuilds() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        ExecutorService originalCompiler = (ExecutorService) get(renderer, "compiler");
        ExecutorService compiler = mock(ExecutorService.class);
        List<Runnable> jobs = new ArrayList<>();
        List<Runnable> clientTasks = new ArrayList<>();
        doAnswer(invocation -> {
            jobs.add(invocation.getArgument(0));
            return null;
        }).when(compiler).execute(any(Runnable.class));
        set(renderer, "compiler", compiler);
        Minecraft minecraft = mock(Minecraft.class, RETURNS_DEEP_STUBS);
        doAnswer(invocation -> {
            clientTasks.add(invocation.getArgument(0));
            return null;
        }).when(minecraft).execute(any(Runnable.class));
        PortalSectionMesh first = mock(PortalSectionMesh.class);
        PortalSectionMesh second = mock(PortalSectionMesh.class);
        PortalSectionMesh rejoinedFirst = mock(PortalSectionMesh.class);
        PortalSectionMesh rejoinedSecond = mock(PortalSectionMesh.class);
        when(rejoinedFirst.meshes()).thenReturn(Map.of());
        when(rejoinedSecond.meshes()).thenReturn(Map.of());
        long firstKey = SectionPos.asLong(0, 0, 0);
        long secondKey = SectionPos.asLong(1, 0, 0);
        PortalScene scene = scene();
        when(scene.revision(anyLong())).thenReturn(1L);
        when(scene.sectionKeys()).thenReturn(new LongArrayList(new long[]{firstKey, secondKey}));
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        Method schedule = ClientPortalRenderer.class.getDeclaredMethod("schedule", portal.getClass(), long.class);
        schedule.setAccessible(true);
        Method maintain = ClientPortalRenderer.class.getDeclaredMethod("maintain", portal.getClass());
        maintain.setAccessible(true);
        Method dispatch = ClientPortalRenderer.class.getDeclaredMethod("dispatchBuilds", long.class);
        dispatch.setAccessible(true);
        try (MockedStatic<Minecraft> game = mockStatic(Minecraft.class);
             MockedStatic<PortalSectionMesh> meshes = mockStatic(PortalSectionMesh.class)) {
            game.when(Minecraft::getInstance).thenReturn(minecraft);
            meshes.when(() -> PortalSectionMesh.compile(anyLong(), any(), any(), any(), any(), any(Boolean.class), any(Boolean.class), any()))
                .thenReturn(first, second, rejoinedFirst, rejoinedSecond);
            schedule.invoke(renderer, portal, firstKey);
            schedule.invoke(renderer, portal, secondKey);
            assertEquals(2, get(renderer, "pendingBuilds"));
            jobs.removeFirst().run();
            clientTasks.clear();
            renderer.clear();
            assertEquals(1, get(renderer, "pendingBuilds"));
            verify(first).close();
            jobs.removeFirst().run();
            clientTasks.clear();
            renderer.finishBuilds();
            renderer.finishBuilds();
            assertEquals(0, get(renderer, "pendingBuilds"));
            verify(second).close();
            assertTrue(((LongSet) get(portal, "building")).isEmpty());
            renderer.replaceScene(1, scene);
            Object rejoined = ((Map<?, ?>) get(renderer, "portals")).get(1);
            CameraRenderState camera = new CameraRenderState();
            camera.pos = Vec3.ZERO;
            camera.blockPos = BlockPos.ZERO;
            Frustum frustum = mock(Frustum.class);
            when(frustum.isVisible(any(AABB.class))).thenReturn(true);
            set(renderer, "camera", camera);
            set(rejoined, "camera", camera);
            set(rejoined, "contentCamera", camera);
            set(rejoined, "cullFrustum", frustum);
            maintain.invoke(renderer, rejoined);
            // Test reconnect admission independently of time spent in the mock executor.
            dispatch.invoke(renderer, Long.MAX_VALUE);
            assertEquals(2, get(renderer, "pendingBuilds"));
            assertEquals(2, jobs.size());
            jobs.removeFirst().run();
            jobs.removeFirst().run();
            renderer.finishBuilds();
            renderer.finishBuilds();
            assertEquals(0, get(renderer, "pendingBuilds"));
            assertEquals(2, ((Map<?, ?>) get(rejoined, "sections")).size());
            assertTrue(((LongSet) get(rejoined, "building")).isEmpty());
            verify(first, times(1)).close();
            verify(second, times(1)).close();
            verify(rejoinedFirst).close();
            verify(rejoinedSecond).close();
            verify(minecraft, never()).execute(any(Runnable.class));
        } finally {
            set(renderer, "compiler", originalCompiler);
            renderer.clear();
        }
    }

    @Test
    public void incompatibleShadersRetainNativeScenesAndOnlyRetryAfterCooldown() {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        CameraRenderState camera = new CameraRenderState();
        RenderPass pass = mock(RenderPass.class);
        PortalScene scene = scene();

        try (MockedStatic<RenderSystem> system = mockStatic(RenderSystem.class);
             MockedStatic<PortalShaderScope> shaders = mockStatic(PortalShaderScope.class)) {
            shaders.when(PortalShaderScope::rendering).thenThrow(new IllegalStateException("Shader binding unavailable"));
            renderer.prepare(camera, null);
            renderer.composite(pass);
            shaders.verify(PortalShaderScope::rendering, never());
            shaders.verify(PortalShaderScope::vertices, never());

            renderer.replaceScene(1, scene);
            renderer.prepare(camera, null);
            renderer.composite(pass);
            renderer.prepare(camera, null);
            renderer.composite(pass);
            renderer.prepare(camera, null);
            renderer.composite(pass);

            shaders.verify(PortalShaderScope::rendering, times(1));
            assertFalse(renderer.available(1));
            assertTrue(renderer.debugLine().contains("gpu=1/0"));
            assertTrue(renderer.debugLine().contains("unavailable=1"));
            verifyNoInteractions(pass);
            system.verify(() -> RenderSystem.setShaderFog(null), times(4));
            renderer.retryUnavailable(System.nanoTime() + ClientPortalRenderer.RETRY_NANOS + 1L);
            assertTrue(renderer.available(1));
            assertTrue(renderer.debugLine().contains("unavailable=1"));
            renderer.prepare(camera, null);
            shaders.verify(PortalShaderScope::rendering, times(2));
            assertFalse(renderer.available(1));
            assertTrue(renderer.debugLine().contains("gpu=1/0"));
            renderer.remove(1);
            renderer.prepare(camera, null);
            shaders.verify(PortalShaderScope::rendering, times(2));
            renderer.replaceScene(1, scene);
            renderer.featureFailed(1, new IllegalStateException("Feature extraction unavailable"));
            assertFalse(renderer.available(1));
            renderer.retryUnavailable(System.nanoTime() + ClientPortalRenderer.RETRY_NANOS + 1L);
            renderer.featuresReady(1);
            assertTrue(renderer.available(1));
            assertTrue(renderer.debugLine().contains("unavailable=0"));
        } finally {
            renderer.clear();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void changedResidentSectionIsSelectedBeforeItsQueuedNeighborhood() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        PortalScene scene = scene();
        when(scene.revision(anyLong())).thenReturn(2L);
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        Frustum frustum = mock(Frustum.class);
        when(frustum.isVisible(any(AABB.class))).thenReturn(true);
        set(portal, "cullFrustum", frustum);
        CameraRenderState camera = new CameraRenderState();
        camera.pos = Vec3.ZERO;
        set(renderer, "camera", camera);
        Class<?> sectionType = Class.forName(ClientPortalRenderer.class.getName() + "$Section");
        Constructor<?> constructor = sectionType.getDeclaredConstructor(long.class, long.class);
        constructor.setAccessible(true);
        Long2ObjectOpenHashMap<Object> sections = (Long2ObjectOpenHashMap<Object>) get(portal, "sections");
        long center = SectionPos.asLong(0, 0, 0);
        set(portal, "cameraSection", center);
        Method select = ClientPortalRenderer.class.getDeclaredMethod("selectNextSection", portal.getClass());
        select.setAccessible(true);
        try {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    for (int x = -1; x <= 1; x++) {
                        long key = SectionPos.asLong(x, y, z);
                        sections.put(key, constructor.newInstance(key, 1L));
                        renderer.invalidate(1, key, false);
                    }
                }
            }
            renderer.invalidate(1, center, true);
            renderer.invalidate(1, center, true);
            renderer.invalidate(1, SectionPos.asLong(-1, -1, -1), false);
            assertEquals(27, ((LongSet) get(portal, "dirty")).size());
            assertEquals(true, select.invoke(renderer, portal));
            assertEquals(center, get(portal, "nextSection"));
            ((LongSet) get(portal, "dirty")).remove(center);
            assertEquals(true, select.invoke(renderer, portal));
            assertEquals(SectionPos.asLong(-1, -1, -1), get(portal, "nextSection"));
        } finally {
            renderer.clear();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void nestedVisibleResidentUpdatesBeatThousandsOfNearerInitialBuildsWithoutStarvingThem() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        PortalScene scene = scene(1);
        when(scene.revision(anyLong())).thenReturn(2L);
        renderer.replaceScene(2, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(2);
        Frustum frustum = mock(Frustum.class);
        when(frustum.isVisible(any(AABB.class))).thenReturn(true);
        set(portal, "cullFrustum", frustum);
        CameraRenderState camera = new CameraRenderState();
        camera.pos = Vec3.ZERO;
        camera.cullFrustum = mock(Frustum.class);
        set(renderer, "camera", camera);
        set(portal, "cameraSection", SectionPos.asLong(0, 0, 0));
        for (int section = 0; section < 9000; section++) {
            markDirty(renderer, portal, SectionPos.asLong(section, 0, 0));
        }
        long changed = SectionPos.asLong(10000, 0, 0);
        Class<?> sectionType = Class.forName(ClientPortalRenderer.class.getName() + "$Section");
        Constructor<?> constructor = sectionType.getDeclaredConstructor(long.class, long.class);
        constructor.setAccessible(true);
        ((Long2ObjectOpenHashMap<Object>) get(portal, "sections")).put(changed, constructor.newInstance(changed, 1L));
        renderer.invalidate(2, changed, true);
        Method select = ClientPortalRenderer.class.getDeclaredMethod("selectNextSection", portal.getClass());
        select.setAccessible(true);
        try {
            for (int rebuild = 0; rebuild < 3; rebuild++) {
                set(renderer, "residentBuilds", rebuild);
                assertEquals(true, select.invoke(renderer, portal));
                assertEquals(changed, get(portal, "nextSection"));
                assertEquals(rebuild, get(renderer, "residentBuilds"));
            }
            set(renderer, "residentBuilds", 3);
            assertEquals(true, select.invoke(renderer, portal));
            assertEquals(SectionPos.asLong(0, 0, 0), get(portal, "nextSection"));
            set(renderer, "residentBuilds", 0);
            assertEquals(true, select.invoke(renderer, portal));
            assertEquals(changed, get(portal, "nextSection"));
        } finally {
            renderer.clear();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void cheapEmptySectionsDoNotUseAsyncBuilderSlotsAndRemainBounded() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        CameraRenderState camera = new CameraRenderState();
        camera.pos = Vec3.ZERO;
        camera.blockPos = BlockPos.ZERO;
        set(renderer, "camera", camera);
        LongArrayList keys = new LongArrayList(200);
        for (int index = 0; index < 200; index++) {
            keys.add(SectionPos.asLong(index, 0, 0));
        }
        PortalScene scene = scene();
        when(scene.sectionKeys()).thenReturn(keys);
        when(scene.revision(anyLong())).thenReturn(1L);
        when(scene.empty(anyLong())).thenReturn(true);
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        Frustum frustum = mock(Frustum.class);
        when(frustum.isVisible(any(AABB.class))).thenReturn(true);
        set(portal, "camera", camera);
        set(portal, "contentCamera", camera);
        set(portal, "cullFrustum", frustum);
        Class<?> portalType = Class.forName(ClientPortalRenderer.class.getName() + "$Portal");
        Method maintain = ClientPortalRenderer.class.getDeclaredMethod("maintain", portalType);
        Method dispatch = ClientPortalRenderer.class.getDeclaredMethod("dispatchBuilds", long.class);
        maintain.setAccessible(true);
        dispatch.setAccessible(true);
        try {
            maintain.invoke(renderer, portal);
            dispatch.invoke(renderer, 0L);
            assertTrue(((Map<?, ?>) get(portal, "sections")).isEmpty());
            dispatch.invoke(renderer, Long.MAX_VALUE);
            assertEquals(200, ((Map<?, ?>) get(portal, "sections")).size());
            assertEquals(0, get(renderer, "pendingBuilds"));
            assertTrue(((LongSet) get(portal, "building")).isEmpty());
            assertTrue(((LongSet) get(portal, "dirty")).isEmpty());
        } finally {
            renderer.clear();
        }
    }

    @Test
    public void cheapSectionsAreInstalledWhileEveryCompileSlotIsTaken() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        CameraRenderState camera = new CameraRenderState();
        camera.pos = Vec3.ZERO;
        camera.blockPos = BlockPos.ZERO;
        set(renderer, "camera", camera);
        LongArrayList keys = new LongArrayList(200);
        for (int index = 0; index < 200; index++) {
            keys.add(SectionPos.asLong(index, 0, 0));
        }
        PortalScene scene = scene();
        when(scene.sectionKeys()).thenReturn(keys);
        when(scene.revision(anyLong())).thenReturn(1L);
        when(scene.empty(anyLong())).thenReturn(true);
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        Frustum frustum = mock(Frustum.class);
        when(frustum.isVisible(any(AABB.class))).thenReturn(true);
        set(portal, "camera", camera);
        set(portal, "contentCamera", camera);
        set(portal, "cullFrustum", frustum);
        Class<?> portalType = Class.forName(ClientPortalRenderer.class.getName() + "$Portal");
        Method maintain = ClientPortalRenderer.class.getDeclaredMethod("maintain", portalType);
        Method dispatch = ClientPortalRenderer.class.getDeclaredMethod("dispatchBuilds", long.class);
        maintain.setAccessible(true);
        dispatch.setAccessible(true);
        try {
            set(renderer, "pendingBuilds", ClientPortalRenderer.BUILD_SLOTS);
            maintain.invoke(renderer, portal);
            assertTrue(((List<?>) get(renderer, "buildDemand")).contains(portal));
            dispatch.invoke(renderer, Long.MAX_VALUE);
            assertEquals(200, ((Map<?, ?>) get(portal, "sections")).size());
            assertEquals(ClientPortalRenderer.BUILD_SLOTS, get(renderer, "pendingBuilds"));
            assertTrue(((LongSet) get(portal, "dirty")).isEmpty());
            assertTrue(((SectionColumns) get(portal, "held")).isEmpty());
        } finally {
            set(renderer, "pendingBuilds", 0);
            renderer.clear();
        }
    }

    @Test
    public void evictedSectionsReturnToTheQueueWhenTheCameraMovesWithoutAnotherSceneScan() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        CameraRenderState camera = new CameraRenderState();
        camera.pos = Vec3.ZERO;
        camera.blockPos = BlockPos.ZERO;
        set(renderer, "camera", camera);
        long evictedKey = SectionPos.asLong(3, 0, 0);
        PortalScene scene = scene();
        when(scene.sectionKeys()).thenReturn(new LongArrayList(new long[] {SectionPos.asLong(1, 0, 0), evictedKey}));
        when(scene.revision(anyLong())).thenReturn(1L);
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        set(portal, "camera", camera);
        set(portal, "contentCamera", camera);
        set(portal, "cullFrustum", mock(Frustum.class));
        Class<?> portalType = Class.forName(ClientPortalRenderer.class.getName() + "$Portal");
        Method maintain = ClientPortalRenderer.class.getDeclaredMethod("maintain", portalType);
        maintain.setAccessible(true);
        try {
            ((SectionColumns) get(portal, "evicted")).add(evictedKey);
            set(portal, "cameraSection", SectionPos.asLong(0, 0, 0));
            maintain.invoke(renderer, portal);
            assertFalse(((LongSet) get(portal, "dirty")).contains(evictedKey));
            clearInvocations(scene);
            camera.blockPos = new BlockPos(16, 0, 0);
            maintain.invoke(renderer, portal);
            verify(scene, never()).sectionKeys();
            assertTrue(((LongSet) get(portal, "dirty")).contains(evictedKey));
            assertTrue(((SectionColumns) get(portal, "evicted")).isEmpty());
        } finally {
            renderer.clear();
        }
    }

    @Test
    public void sectionsBeyondTheViewsReachAreNeverSelected() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        CameraRenderState camera = new CameraRenderState();
        camera.pos = Vec3.ZERO;
        camera.blockPos = BlockPos.ZERO;
        set(renderer, "camera", camera);
        long near = SectionPos.asLong(4, 0, 0);
        long far = SectionPos.asLong(0, 0, 5);
        PortalScene scene = scene();
        when(scene.sectionKeys()).thenReturn(new LongArrayList(new long[] {far, near}));
        when(scene.revision(anyLong())).thenReturn(1L);
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        Frustum frustum = mock(Frustum.class);
        when(frustum.isVisible(any(AABB.class))).thenReturn(true);
        set(portal, "camera", camera);
        set(portal, "contentCamera", camera);
        set(portal, "cullFrustum", frustum);
        Class<?> portalType = Class.forName(ClientPortalRenderer.class.getName() + "$Portal");
        Method maintain = ClientPortalRenderer.class.getDeclaredMethod("maintain", portalType);
        maintain.setAccessible(true);
        int reach = (int) get(renderer, "reachSections");
        try {
            set(renderer, "reachSections", 4);
            maintain.invoke(renderer, portal);
            assertEquals(LongArrayList.of(near), get(portal, "initialQueue"));
            assertTrue(((LongSet) get(portal, "dirty")).contains(far));
        } finally {
            set(renderer, "reachSections", reach);
            renderer.clear();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void memoryPressureEvictsFarthestMeshesToSevenEighthsAndReadmitsOnlyOnceUseFallsBelowIt() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        CameraRenderState camera = new CameraRenderState();
        camera.pos = new Vec3(8.0, 8.0, 8.0);
        camera.blockPos = new BlockPos(8, 8, 8);
        set(renderer, "camera", camera);
        set(renderer, "rootCamera", camera);
        LongArrayList keys = new LongArrayList();
        for (int x = 1; x <= 8; x++) {
            keys.add(SectionPos.asLong(x, 0, 0));
        }
        long empty = SectionPos.asLong(20, 0, 0);
        keys.add(empty);
        PortalScene scene = scene();
        when(scene.sectionKeys()).thenReturn(keys);
        when(scene.revision(anyLong())).thenReturn(1L);
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        set(portal, "camera", camera);
        set(portal, "contentCamera", camera);
        set(portal, "cullFrustum", mock(Frustum.class));
        set(portal, "cameraSection", SectionPos.asLong(0, 0, 0));
        Class<?> portalType = Class.forName(ClientPortalRenderer.class.getName() + "$Portal");
        Class<?> sectionType = Class.forName(ClientPortalRenderer.class.getName() + "$Section");
        Method held = ClientPortalRenderer.class.getDeclaredMethod("held", portalType, sectionType);
        held.setAccessible(true);
        Method trim = ClientPortalRenderer.class.getDeclaredMethod("trim");
        trim.setAccessible(true);
        Method readmit = ClientPortalRenderer.class.getDeclaredMethod("readmitEvicted", portalType);
        readmit.setAccessible(true);
        Long2ObjectOpenHashMap<Object> sections = (Long2ObjectOpenHashMap<Object>) get(portal, "sections");
        try {
            for (long key : keys) {
                Object section = orderingSection(key);
                EnumMap<ChunkSectionLayer, PortalGpuMesh> layers = (EnumMap<ChunkSectionLayer, PortalGpuMesh>) get(section, "layers");
                if (key == empty) {
                    layers.clear();
                } else {
                    when(layers.get(ChunkSectionLayer.SOLID).bytes()).thenReturn(100L);
                }
                sections.put(key, section);
                held.invoke(renderer, portal, section);
            }
            set(renderer, "gpuBytes", 800L);
            set(renderer, "refusedAtBytes", 700L);
            trim.invoke(renderer);
            SectionColumns evicted = (SectionColumns) get(portal, "evicted");
            assertEquals(600L, get(renderer, "gpuBytes"));
            assertEquals(2, evicted.size());
            assertTrue(evicted.contains(SectionPos.asLong(8, 0, 0)));
            assertTrue(evicted.contains(SectionPos.asLong(7, 0, 0)));
            assertTrue(sections.containsKey(empty));
            assertFalse(((LongSet) get(portal, "dirty")).contains(SectionPos.asLong(8, 0, 0)));
            set(renderer, "gpuBytes", 650L);
            readmit.invoke(renderer, portal);
            assertEquals(2, evicted.size());
            set(renderer, "gpuBytes", 600L);
            readmit.invoke(renderer, portal);
            assertTrue(evicted.isEmpty());
            assertTrue(((LongSet) get(portal, "dirty")).contains(SectionPos.asLong(8, 0, 0)));
            set(renderer, "refusedAtBytes", 0L);
            set(renderer, "gpuBytes", 1L << 40);
            trim.invoke(renderer);
            assertEquals(6, ((SectionColumns) get(portal, "held")).size());
        } finally {
            renderer.clear();
            set(renderer, "refusedAtBytes", 0L);
            set(renderer, "gpuBytes", 0L);
        }
    }

    @Test
    public void theDeviceHeuristicOverItsBudgetEvictsNoResidentSection() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        Object portal = pressurePortal(renderer);
        try (MockedStatic<GpuMemoryBudget> device = mockStatic(GpuMemoryBudget.class)) {
            device.when(GpuMemoryBudget::device).thenReturn(new GpuMemoryBudget(4000L, 1000L));
            trim(renderer);
            assertEquals(8, ((SectionColumns) get(portal, "held")).size());
            assertTrue(((SectionColumns) get(portal, "evicted")).isEmpty());
            assertEquals(800L, get(renderer, "gpuBytes"));
        } finally {
            renderer.clear();
            set(renderer, "gpuBytes", 0L);
        }
    }

    @Test
    public void theFrameOfARefusalEvictsTheFarthestSectionsToMakeRoom() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        Object portal = pressurePortal(renderer);
        try {
            set(renderer, "refusedAtBytes", 850L);
            set(renderer, "refusedThisFrame", true);
            trim(renderer);
            SectionColumns evicted = (SectionColumns) get(portal, "evicted");
            assertEquals(700L, get(renderer, "gpuBytes"));
            assertEquals(1, evicted.size());
            assertTrue(evicted.contains(SectionPos.asLong(8, 0, 0)));
            assertFalse((Boolean) get(renderer, "refusedThisFrame"));
            trim(renderer);
            assertEquals(700L, get(renderer, "gpuBytes"));
            assertEquals(850L, get(renderer, "refusedAtBytes"));
        } finally {
            renderer.clear();
            set(renderer, "refusedAtBytes", 0L);
            set(renderer, "refusedThisFrame", false);
            set(renderer, "trimmedBytes", 0L);
            set(renderer, "gpuBytes", 0L);
        }
    }

    @Test
    public void aRefusalIsReleasedOnceSomethingOtherThanTheTrimFreesMeshBytes() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        Object portal = pressurePortal(renderer);
        Class<?> portalType = Class.forName(ClientPortalRenderer.class.getName() + "$Portal");
        Method readmit = ClientPortalRenderer.class.getDeclaredMethod("readmitEvicted", portalType);
        readmit.setAccessible(true);
        try {
            set(renderer, "refusedAtBytes", 1000L);
            trim(renderer);
            assertEquals(1000L, get(renderer, "refusedAtBytes"));
            trim(renderer);
            assertEquals(1000L, get(renderer, "refusedAtBytes"));
            set(renderer, "gpuBytes", 700L);
            trim(renderer);
            assertEquals(0L, get(renderer, "refusedAtBytes"));
            ((SectionColumns) get(portal, "evicted")).add(SectionPos.asLong(30, 0, 0));
            readmit.invoke(renderer, portal);
            assertTrue(((SectionColumns) get(portal, "evicted")).isEmpty());
        } finally {
            renderer.clear();
            set(renderer, "refusedAtBytes", 0L);
            set(renderer, "trimmedBytes", 0L);
            set(renderer, "gpuBytes", 0L);
        }
    }

    /** A view holding eight 100-byte sections one to eight sections east of the camera, and one section without a mesh. */
    @SuppressWarnings("unchecked")
    private static Object pressurePortal(ClientPortalRenderer renderer) throws ReflectiveOperationException {
        renderer.clear();
        CameraRenderState camera = new CameraRenderState();
        camera.pos = new Vec3(8.0, 8.0, 8.0);
        camera.blockPos = new BlockPos(8, 8, 8);
        set(renderer, "camera", camera);
        set(renderer, "rootCamera", camera);
        LongArrayList keys = new LongArrayList();
        for (int x = 1; x <= 8; x++) {
            keys.add(SectionPos.asLong(x, 0, 0));
        }
        long empty = SectionPos.asLong(20, 0, 0);
        keys.add(empty);
        PortalScene scene = scene();
        when(scene.sectionKeys()).thenReturn(keys);
        when(scene.revision(anyLong())).thenReturn(1L);
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        set(portal, "camera", camera);
        set(portal, "contentCamera", camera);
        set(portal, "cullFrustum", mock(Frustum.class));
        set(portal, "cameraSection", SectionPos.asLong(0, 0, 0));
        Class<?> portalType = Class.forName(ClientPortalRenderer.class.getName() + "$Portal");
        Class<?> sectionType = Class.forName(ClientPortalRenderer.class.getName() + "$Section");
        Method held = ClientPortalRenderer.class.getDeclaredMethod("held", portalType, sectionType);
        held.setAccessible(true);
        Long2ObjectOpenHashMap<Object> sections = (Long2ObjectOpenHashMap<Object>) get(portal, "sections");
        for (long key : keys) {
            Object section = orderingSection(key);
            EnumMap<ChunkSectionLayer, PortalGpuMesh> layers = (EnumMap<ChunkSectionLayer, PortalGpuMesh>) get(section, "layers");
            if (key == empty) {
                layers.clear();
            } else {
                when(layers.get(ChunkSectionLayer.SOLID).bytes()).thenReturn(100L);
            }
            sections.put(key, section);
            held.invoke(renderer, portal, section);
        }
        set(renderer, "gpuBytes", 800L);
        return portal;
    }

    private static void trim(ClientPortalRenderer renderer) throws ReflectiveOperationException {
        Method trim = ClientPortalRenderer.class.getDeclaredMethod("trim");
        trim.setAccessible(true);
        trim.invoke(renderer);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void meshesListedForTheFrameStayOpenUntilTwoFramesAfterMaintainDropsThem() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        CameraRenderState camera = new CameraRenderState();
        camera.pos = Vec3.ZERO;
        camera.blockPos = BlockPos.ZERO;
        set(renderer, "camera", camera);
        long dropped = SectionPos.asLong(1, 0, 0);
        long beyond = SectionPos.asLong(9, 0, 0);
        PortalScene scene = scene();
        when(scene.sectionKeys()).thenReturn(new LongArrayList(new long[] {dropped, beyond}));
        when(scene.revision(anyLong())).thenReturn(1L);
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        set(portal, "camera", camera);
        set(portal, "contentCamera", camera);
        set(portal, "cullFrustum", mock(Frustum.class));
        Class<?> portalType = Class.forName(ClientPortalRenderer.class.getName() + "$Portal");
        Class<?> sectionType = Class.forName(ClientPortalRenderer.class.getName() + "$Section");
        Method held = ClientPortalRenderer.class.getDeclaredMethod("held", portalType, sectionType);
        held.setAccessible(true);
        Method maintain = ClientPortalRenderer.class.getDeclaredMethod("maintain", portalType);
        maintain.setAccessible(true);
        Long2ObjectOpenHashMap<Object> sections = (Long2ObjectOpenHashMap<Object>) get(portal, "sections");
        List<Object> drawSections = (List<Object>) get(portal, "drawSections");
        int reach = (int) get(renderer, "reachSections");
        try {
            set(renderer, "reachSections", 4);
            List<PortalGpuMesh> listed = new ArrayList<>();
            for (long key : new long[] {dropped, beyond}) {
                Object section = orderingSection(key);
                PortalGpuMesh mesh = ((EnumMap<ChunkSectionLayer, PortalGpuMesh>) get(section, "layers")).get(ChunkSectionLayer.SOLID);
                when(mesh.bytes()).thenReturn(100L);
                listed.add(mesh);
                sections.put(key, section);
                held.invoke(renderer, portal, section);
                drawSections.add(section);
            }
            set(renderer, "preparedFrame", 10L);
            when(scene.revision(dropped)).thenReturn(-1L);
            when(scene.contentRevision()).thenReturn(1L);
            maintain.invoke(renderer, portal);
            assertFalse(sections.containsKey(dropped));
            assertFalse(sections.containsKey(beyond));
            for (PortalGpuMesh mesh : listed) {
                verify(mesh, never()).close();
            }
            Method boundary = ClientPortalRenderer.class.getDeclaredMethod("closeRetiredMeshes");
            boundary.setAccessible(true);
            set(renderer, "preparedFrame", 11L);
            boundary.invoke(renderer);
            for (PortalGpuMesh mesh : listed) {
                verify(mesh, never()).close();
            }
            set(renderer, "preparedFrame", 12L);
            boundary.invoke(renderer);
            for (PortalGpuMesh mesh : listed) {
                verify(mesh, times(1)).close();
            }
        } finally {
            set(renderer, "reachSections", reach);
            renderer.clear();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void aSectionThatFailsToDrawIsRebuiltWithoutTakingTheViewDown() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        long broken = SectionPos.asLong(1, 0, 0);
        long healthy = SectionPos.asLong(2, 0, 0);
        PortalScene scene = scene();
        when(scene.sectionKeys()).thenReturn(new LongArrayList(new long[] {broken, healthy}));
        when(scene.revision(anyLong())).thenReturn(1L);
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        Class<?> portalType = Class.forName(ClientPortalRenderer.class.getName() + "$Portal");
        Class<?> sectionType = Class.forName(ClientPortalRenderer.class.getName() + "$Section");
        Method draw = ClientPortalRenderer.class.getDeclaredMethod("drawSection", portalType, sectionType, PortalGpuMesh.class, RenderPass.class);
        draw.setAccessible(true);
        Long2ObjectOpenHashMap<Object> sections = (Long2ObjectOpenHashMap<Object>) get(portal, "sections");
        RenderPass pass = mock(RenderPass.class);
        long failuresBefore = renderer.sectionDrawFailures();
        try {
            Object brokenSection = orderingSection(broken);
            Object healthySection = orderingSection(healthy);
            sections.put(broken, brokenSection);
            sections.put(healthy, healthySection);
            PortalGpuMesh brokenMesh = ((EnumMap<ChunkSectionLayer, PortalGpuMesh>) get(brokenSection, "layers")).get(ChunkSectionLayer.SOLID);
            PortalGpuMesh healthyMesh = ((EnumMap<ChunkSectionLayer, PortalGpuMesh>) get(healthySection, "layers")).get(ChunkSectionLayer.SOLID);
            doAnswer(invocation -> {
                throw new IllegalStateException("Vertex buffer at slot 0 has been closed!");
            }).when(brokenMesh).draw(pass);
            assertFalse((boolean) draw.invoke(renderer, portal, brokenSection, brokenMesh, pass));
            assertTrue((boolean) draw.invoke(renderer, portal, healthySection, healthyMesh, pass));
            verify(healthyMesh).draw(pass);
            assertEquals(failuresBefore + 1L, renderer.sectionDrawFailures());
            assertTrue((boolean) get(brokenSection, "failed"));
            assertTrue((boolean) get(portal, "active"));
            assertEquals(null, get(portal, "failure"));
            assertFalse(sections.containsKey(broken));
            assertTrue(sections.containsKey(healthy));
            assertTrue(((LongSet) get(portal, "dirty")).contains(broken));
        } finally {
            renderer.clear();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void aSectionThatFailsToBuildKeepsTheViewAndWaitsForNewContent() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        long shown = SectionPos.asLong(1, 0, 0);
        long missing = SectionPos.asLong(2, 0, 0);
        PortalScene scene = scene();
        when(scene.sectionKeys()).thenReturn(new LongArrayList(new long[] {shown, missing}));
        when(scene.revision(anyLong())).thenReturn(2L);
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        Long2ObjectOpenHashMap<Object> sections = (Long2ObjectOpenHashMap<Object>) get(portal, "sections");
        Method finish = ClientPortalRenderer.class.getDeclaredMethod("finish", portal.getClass(), long.class, long.class,
            int.class, PortalScene.MeshIdentity.class, PortalSectionMesh.class, Throwable.class);
        finish.setAccessible(true);
        long failuresBefore = renderer.sectionBuildFailures();
        try {
            Object previous = orderingSection(shown);
            sections.put(shown, previous);
            for (long key : new long[] {shown, missing}) {
                set(renderer, "pendingBuilds", (int) get(renderer, "pendingBuilds") + 1);
                finish.invoke(renderer, portal, key, 2L, get(portal, "generation"), null, null,
                    new java.util.concurrent.CompletionException(new ClassCastException("model")));
            }
            assertEquals(failuresBefore + 2L, renderer.sectionBuildFailures());
            assertTrue((boolean) get(portal, "active"));
            assertEquals(null, get(portal, "failure"));
            assertSame(previous, sections.get(shown));
            verify(((EnumMap<ChunkSectionLayer, PortalGpuMesh>) get(previous, "layers")).get(ChunkSectionLayer.SOLID), never()).close();
            assertTrue(((EnumMap<ChunkSectionLayer, PortalGpuMesh>) get(sections.get(missing), "layers")).isEmpty());
            assertFalse(((LongSet) get(portal, "dirty")).contains(shown));
            assertFalse(((LongSet) get(portal, "dirty")).contains(missing));
        } finally {
            renderer.clear();
        }
    }

    @Test
    public void maintainScansTheSceneOnlyAfterItChangesNotWhenTheCameraMoves() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        CameraRenderState camera = new CameraRenderState();
        camera.pos = Vec3.ZERO;
        camera.blockPos = BlockPos.ZERO;
        set(renderer, "camera", camera);
        PortalScene scene = scene();
        when(scene.sectionKeys()).thenReturn(new LongArrayList(new long[] {SectionPos.asLong(1, 0, 0), SectionPos.asLong(2, 0, 0)}));
        when(scene.revision(anyLong())).thenReturn(1L);
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        Frustum frustum = mock(Frustum.class);
        set(portal, "camera", camera);
        set(portal, "contentCamera", camera);
        set(portal, "cullFrustum", frustum);
        Class<?> portalType = Class.forName(ClientPortalRenderer.class.getName() + "$Portal");
        Method maintain = ClientPortalRenderer.class.getDeclaredMethod("maintain", portalType);
        maintain.setAccessible(true);
        try {
            maintain.invoke(renderer, portal);
            clearInvocations(scene);
            maintain.invoke(renderer, portal);
            maintain.invoke(renderer, portal);
            verify(scene, never()).sectionKeys();
            when(scene.contentRevision()).thenReturn(1L);
            maintain.invoke(renderer, portal);
            verify(scene, times(1)).sectionKeys();
            camera.blockPos = new BlockPos(16, 0, 0);
            maintain.invoke(renderer, portal);
            verify(scene, times(1)).sectionKeys();
        } finally {
            renderer.clear();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void childFirstCollectionCannotConsumeTheSharedSlotsBeforeParentUpdatesRegister() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        int[] order = {8, 9, 7, 1};
        CameraRenderState camera = new CameraRenderState();
        camera.pos = Vec3.ZERO;
        camera.blockPos = BlockPos.ZERO;
        set(renderer, "camera", camera);
        Class<?> portalType = Class.forName(ClientPortalRenderer.class.getName() + "$Portal");
        Class<?> sectionType = Class.forName(ClientPortalRenderer.class.getName() + "$Section");
        Constructor<?> constructor = sectionType.getDeclaredConstructor(long.class, long.class);
        constructor.setAccessible(true);
        Method maintain = ClientPortalRenderer.class.getDeclaredMethod("maintain", portalType);
        maintain.setAccessible(true);
        Method next = ClientPortalRenderer.class.getDeclaredMethod("nextBuildPortal", boolean.class);
        next.setAccessible(true);
        Method dispatch = ClientPortalRenderer.class.getDeclaredMethod("dispatchBuilds");
        dispatch.setAccessible(true);
        try {
            for (int key : order) {
                long resident = SectionPos.asLong(key, 0, 0);
                long initial = SectionPos.asLong(-key, 0, 0);
                PortalScene scene = scene(key == 1 ? 0 : 1);
                when(scene.revision(anyLong())).thenReturn(2L);
                when(scene.sectionKeys()).thenReturn(new LongArrayList(new long[] {resident, initial}));
                renderer.replaceScene(key, scene);
                Object portal = ((Map<?, ?>) get(renderer, "portals")).get(key);
                Frustum frustum = mock(Frustum.class);
                when(frustum.isVisible(any(AABB.class))).thenReturn(true);
                set(portal, "camera", camera);
                set(portal, "contentCamera", camera);
                set(portal, "cullFrustum", frustum);
                ((Long2ObjectOpenHashMap<Object>) get(portal, "sections")).put(resident,
                    constructor.newInstance(resident, 1L));
                renderer.invalidate(key, resident, true);
                maintain.invoke(renderer, portal);
                assertEquals(0, get(renderer, "pendingBuilds"));
                assertTrue(((LongSet) get(portal, "building")).isEmpty());
                set(portal, "rendered", true);
            }
            assertEquals(4, ((List<?>) get(renderer, "buildDemand")).size());
            assertEquals(8, get(next.invoke(renderer, true), "key"));
            set(renderer, "lastBuildPortal", 8);
            assertEquals(9, get(next.invoke(renderer, true), "key"));
            set(renderer, "lastBuildPortal", 9);
            set(renderer, "pendingBuilds", ClientPortalRenderer.BUILD_SLOTS);
            dispatch.invoke(renderer);
            for (Object portal : ((Map<?, ?>) get(renderer, "portals")).values()) {
                assertTrue(((LongSet) get(portal, "building")).isEmpty());
            }
            set(renderer, "pendingBuilds", 0);
            assertEquals(7, get(next.invoke(renderer, true), "key"));
            set(renderer, "lastBuildPortal", 7);
            assertEquals(1, get(next.invoke(renderer, true), "key"));
            set(renderer, "residentBuilds", 3);
            assertEquals(1, get(next.invoke(renderer, false), "key"));
            assertEquals(3, get(renderer, "residentBuilds"));
        } finally {
            set(renderer, "pendingBuilds", 0);
            renderer.clear();
        }
        assertTrue(((List<?>) get(renderer, "buildDemand")).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void residentInvalidationDuringBuildRemainsQueuedAndResumesAheadOfInitialWork() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        PortalScene scene = scene();
        when(scene.revision(anyLong())).thenReturn(3L);
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        Frustum frustum = mock(Frustum.class);
        when(frustum.isVisible(any(AABB.class))).thenReturn(true);
        set(portal, "cullFrustum", frustum);
        CameraRenderState camera = new CameraRenderState();
        camera.pos = Vec3.ZERO;
        set(renderer, "camera", camera);
        long changed = SectionPos.asLong(20, 0, 0);
        long initial = SectionPos.asLong(0, 0, 0);
        Class<?> sectionType = Class.forName(ClientPortalRenderer.class.getName() + "$Section");
        Constructor<?> constructor = sectionType.getDeclaredConstructor(long.class, long.class);
        constructor.setAccessible(true);
        ((Long2ObjectOpenHashMap<Object>) get(portal, "sections")).put(changed, constructor.newInstance(changed, 1L));
        LongSet dirty = (LongSet) get(portal, "dirty");
        LongSet building = (LongSet) get(portal, "building");
        building.add(changed);
        set(portal, "cameraSection", SectionPos.asLong(0, 0, 0));
        markDirty(renderer, portal, initial);
        renderer.invalidate(1, changed, true);
        renderer.invalidate(1, changed, true);
        Method select = ClientPortalRenderer.class.getDeclaredMethod("selectNextSection", portal.getClass());
        select.setAccessible(true);
        try {
            assertEquals(true, select.invoke(renderer, portal));
            assertEquals(initial, get(portal, "nextSection"));
            assertTrue(dirty.contains(changed));
            assertEquals(2, dirty.size());
            PortalSectionMesh mesh = mock(PortalSectionMesh.class);
            when(mesh.meshes()).thenReturn(Map.of());
            set(renderer, "pendingBuilds", 1);
            Method finish = ClientPortalRenderer.class.getDeclaredMethod("finish", portal.getClass(), long.class, long.class,
                int.class, PortalScene.MeshIdentity.class, PortalSectionMesh.class, Throwable.class);
            finish.setAccessible(true);
            finish.invoke(renderer, portal, changed, 2L, get(portal, "generation"), null, mesh, null);
            assertEquals(0, get(renderer, "pendingBuilds"));
            assertFalse(building.contains(changed));
            assertTrue(dirty.contains(changed));
            assertEquals(true, select.invoke(renderer, portal));
            assertEquals(changed, get(portal, "nextSection"));
        } finally {
            renderer.clear();
        }
    }

    @Test
    public void reflectedCameraCullsInItsTransformedWorldSpace() {
        CameraRenderState root = new CameraRenderState();
        root.pos = new Vec3(778, 192, 12);
        root.projectionMatrix = new Matrix4f().setPerspective((float) Math.toRadians(70), 16.0f / 9.0f, 200, 0.05f, false);
        CameraRenderState reflected = ClientPortalRenderer.transformedCamera(root,
            new Matrix4d().m22(-1).m32(17), root.projectionMatrix);
        assertEquals(new Vec3(778, 192, 5), reflected.pos);
        assertTrue(reflected.cullFrustum.isVisible(new AABB(777, 191, 27, 779, 194, 29)));
        assertFalse(reflected.cullFrustum.isVisible(new AABB(777, 191, -28, 779, 194, -26)));
    }

    @Test
    public void terrainFogUsesCameraRelativePositionsAcrossSectionBoundaries() {
        CameraRenderState camera = new CameraRenderState();
        camera.pos = new Vec3(6.5, 125.62, 8.5);
        camera.viewRotationMatrix = new Matrix4f().rotateX((float) (Math.PI / 2.0));
        DynamicGpuData.Transform near = ClientPortalRenderer.terrainTransform(camera, SectionPos.asLong(0, 0, 0), new Matrix4f());
        DynamicGpuData.Transform far = ClientPortalRenderer.terrainTransform(camera, SectionPos.asLong(0, -1, 0), new Matrix4f());
        Vector3f nearBoundary = new Vector3f(7, 0, 9).add(near.modelOffset());
        Vector3f farBoundary = new Vector3f(7, 16, 9).add(far.modelOffset());
        assertEquals(new Vector3f(0.5f, -125.62f, 0.5f), nearBoundary);
        assertEquals(nearBoundary.x, farBoundary.x, 0.00002f);
        assertEquals(nearBoundary.y, farBoundary.y, 0.00002f);
        assertEquals(nearBoundary.z, farBoundary.z, 0.00002f);
        assertEquals(camera.viewRotationMatrix, near.modelView());
        Vector3f transformed = near.modelView().transformPosition(new Vector3f(nearBoundary));
        assertEquals(0.5f, transformed.x, 0.0001f);
        assertEquals(-0.5f, transformed.y, 0.0001f);
        assertEquals(-125.62f, transformed.z, 0.0001f);
    }

    @Test
    public void pushedSectionOffsetsMeetAtSectionBoundariesAndLeaveTheViewTransformUnshifted() {
        CameraRenderState camera = new CameraRenderState();
        camera.pos = new Vec3(6.5, 125.62, 8.5);
        camera.viewRotationMatrix = new Matrix4f().rotateX((float) (Math.PI / 2.0));
        ByteBuffer data = ByteBuffer.allocate(PortalPipelines.SECTION_OFFSET_BYTES).order(ByteOrder.nativeOrder());
        ClientPortalRenderer.writeSectionOffset(data, camera, SectionPos.asLong(0, 0, 0));
        Vector3f near = new Vector3f(7 + data.getFloat(0), data.getFloat(4), 9 + data.getFloat(8));
        assertEquals(PortalPipelines.SECTION_OFFSET_BYTES, data.remaining());
        ClientPortalRenderer.writeSectionOffset(data, camera, SectionPos.asLong(0, -1, 0));
        Vector3f far = new Vector3f(7 + data.getFloat(0), 16 + data.getFloat(4), 9 + data.getFloat(8));
        assertEquals(new Vector3f(0.5f, -125.62f, 0.5f), near);
        assertEquals(near.x, far.x, 0.00002f);
        assertEquals(near.y, far.y, 0.00002f);
        assertEquals(near.z, far.z, 0.00002f);
        DynamicGpuData.Transform view = ClientPortalRenderer.viewTransform(camera, new Matrix4f());
        assertEquals(new Vector3f(), view.modelOffset());
        assertEquals(camera.viewRotationMatrix, view.modelView());
    }

    @Test
    public void branchIndexTracksOutOfOrderArrivalReparentReplacementAndRemoval() throws ReflectiveOperationException {
        var renderer = ClientPortalRenderer.instance();
        renderer.clear();
        var children = (PortalChildren<?>) get(renderer, "children");
        var streams = (Map<?, ?>) get(renderer, "portals");
        try {
            renderer.replaceScene(10, scene(1));
            assertEquals(List.of(streams.get(10)), children.of(1));
            renderer.replaceScene(1, scene());
            renderer.replaceScene(2, scene());
            renderer.replaceScene(11, scene(10));
            assertEquals(List.of(streams.get(11)), children.of(10));
            renderer.refreshScene(10, scene(2), true);
            assertTrue(children.of(1).isEmpty());
            assertEquals(List.of(streams.get(10)), children.of(2));
            Object previous = streams.get(10);
            renderer.replaceScene(10, scene(2));
            assertFalse(children.of(2).contains(previous));
            assertEquals(List.of(streams.get(10)), children.of(2));
            renderer.remove(10);
            assertTrue(children.of(2).isEmpty());
            assertEquals(List.of(streams.get(11)), children.of(10));
        } finally {
            renderer.clear();
        }
        assertTrue(children.of(10).isEmpty());
    }

    @Test
    public void streamedMirrorPlanningUsesTheCurrentTiltedBoundsWithoutHidingNestedViews() throws ReflectiveOperationException {
        checkStreamedOcclusion(true);
    }

    @Test
    public void streamedPortalsRespectWallsAndMovingBoundsWithoutSamplingTheParentWorldForAChild() throws ReflectiveOperationException {
        checkStreamedOcclusion(false);
    }

    private static void checkStreamedOcclusion(boolean mirror) throws ReflectiveOperationException {
        Constructor<ClientPortalRenderer> constructor = ClientPortalRenderer.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        ClientPortalRenderer renderer = constructor.newInstance();
        var level = mock(ClientLevel.class);
        var chunks = mock(ClientChunkCache.class);
        var chunk = mock(LevelChunk.class);
        when(level.getChunkSource()).thenReturn(chunks);
        when(chunks.getChunkNow(anyInt(), anyInt())).thenReturn(chunk);
        var air = cachedState(Blocks.AIR);
        var stone = cachedState(Blocks.STONE);
        when(chunk.getBlockState(any())).thenAnswer(call -> call.<BlockPos>getArgument(0).getZ() == 4
            ? stone : air);
        var scene = scene();
        var geometry = new ApertureDescriptor(0, 0, 0, Face.S.ordinal(), true, 0, mirror, 2, 2, new long[]{15L},
            ShapeDescriptor.FULL, 0, 0, 0, 64, 4, 0, 0, 0, 0, 0, 0, 0, 0, 0L, List.of());
        var env = mock(EnvironmentState.class);
        when(env.transform()).thenReturn(OpticTransform.IDENTITY);
        when(env.scale()).thenReturn(1f);
        when(scene.environment()).thenReturn(env);
        when(scene.sourceLevel()).thenReturn(level);
        when(scene.geometry()).thenReturn(geometry);
        var camera = new CameraRenderState();
        camera.pos = new Vec3(1, 1, 8);
        camera.viewRotationMatrix = new Matrix4f();
        var projection = new Matrix4f().setPerspective((float) Math.toRadians(70), 16f / 9, 200, .05f, true);
        camera.cullFrustum = new Frustum(camera.viewRotationMatrix, projection);
        camera.cullFrustum.prepare(camera.pos.x, camera.pos.y, camera.pos.z);
        try {
            renderer.replaceScene(1, scene);
            Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
            Class<?> dims = Class.forName(ClientPortalRenderer.class.getName() + "$RenderDimensions");
            Constructor<?> size = dims.getDeclaredConstructor(int.class, int.class, int.class);
            size.setAccessible(true);
            Method select = ClientPortalRenderer.class.getDeclaredMethod("selectPortal", portal.getClass(), CameraRenderState.class,
                Matrix4d.class, Matrix4f.class, PortalViewport.class, dims, BooleanSupplier.class, boolean.class,
                art.arcane.optics.aperture.ApertureCoverage.class);
            select.setAccessible(true);
            for (int z : new int[]{0, 2, 6, 1}) {
                if (z != 0) {
                    Affine pose = Affine.translation(1, 1, z).compose(Affine.rotation(art.arcane.optics.math.Vec3d.UNIT_Y, .45));
                    when(scene.affine()).thenReturn(new ViewStreamMessage.PortalAffine(1, 1, pose, Affine.IDENTITY, ShapeDescriptor.FULL));
                }
                for (int depth : new int[]{0, 1}) {
                    Object demand = select.invoke(null, portal, camera, new Matrix4d(), projection, null,
                        size.newInstance(1920, 1080, depth), (BooleanSupplier) () -> true, false, null);
                    assertEquals("depth=" + depth + " z=" + z, depth == 1 || z > 4, demand != null);
                    if (depth == 0 && z == 0) {
                        clearInvocations(chunk);
                        // A failed direct plan can fall back to a regular render and then a mesh warmup.
                        assertNull(select.invoke(null, portal, camera, new Matrix4d(), projection, null,
                            size.newInstance(1920, 1080, 0), (BooleanSupplier) () -> true, false, null));
                        verifyNoInteractions(chunk);
                        // A different eye in the same frame cannot inherit the original obstruction.
                        camera.pos = new Vec3(1, 1, 3);
                        assertTrue(select.invoke(null, portal, camera, new Matrix4d(), projection, null,
                            size.newInstance(1920, 1080, 0), (BooleanSupplier) () -> true, false, null) != null);
                        camera.pos = new Vec3(1, 1, 8);
                    }
                }
            }
            Method reset = ClientPortalRenderer.class.getDeclaredMethod("resetProjection", portal.getClass());
            reset.setAccessible(true);
            reset.invoke(null, portal);
            doAnswer(call -> air).when(chunk).getBlockState(any());
            assertTrue("removing the wall must reveal the opening without eye movement",
                select.invoke(null, portal, camera, new Matrix4d(), projection, null,
                    size.newInstance(1920, 1080, 0), (BooleanSupplier) () -> true, false, null) != null);
        } finally {
            renderer.clear();
        }
    }

    @Test
    public void terminalMirrorKeepsFeaturesCloudsAndGlassInOnePassAndSplitsBeforeRefraction() throws ReflectiveOperationException {
        checkMirrorPasses(true, false, false);
        checkMirrorPasses(false, false, false);
        checkMirrorPasses(true, true, false);
        checkMirrorPasses(true, true, true);
    }

    @SuppressWarnings("unchecked")
    private static void checkMirrorPasses(boolean metal, boolean terrain, boolean water) throws ReflectiveOperationException {
        var constructor = ClientPortalRenderer.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        var renderer = constructor.newInstance();
        var scene = scene();
        var geometry = new ApertureDescriptor(0, 0, 0, Face.S.ordinal(), true, 0, true, 2, 2, new long[]{15L},
            ShapeDescriptor.FULL, 0, 0, 0, 64, 4, 0, 0, 0, 0, 0, 0, 0, 0, 0L, List.of());
        when(scene.geometry()).thenReturn(geometry);
        renderer.replaceScene(1, scene);
        Object portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        var camera = new CameraRenderState();
        camera.pos = new Vec3(1, 1, 6);
        camera.viewRotationMatrix = new Matrix4f();
        var target = mock(TextureTarget.class, RETURNS_DEEP_STUBS);
        var env = mock(PortalEnvironmentRenderer.class);
        var fog = new FogData();
        fog.color = new Vector4f();
        when(env.fogData()).thenReturn(fog);
        when(env.clouds()).thenReturn(true);
        var features = mock(PortalFeatureRenderer.class);
        when(features.hasTranslucentWork()).thenReturn(metal);
        var shading = mock(StreamedShading.class);
        when(shading.shadesWater()).thenReturn(water);
        var targets = mock(PortalRenderTargets.class, RETURNS_DEEP_STUBS);
        set(renderer, "camera", camera);
        set(renderer, "targets", targets);
        set(renderer, "shadingActive", metal);
        set(renderer, "shading", shading);
        set(renderer, "pipelines", mock(PortalPipelines.class));
        set(renderer, "layerMesh", mock(PortalGpuMesh.class));
        set(portal, "contentCamera", camera);
        set(portal, "target", target);
        set(portal, "environment", env);
        set(portal, "skyKind", metal ? StreamedShading.SKY_OVERWORLD : StreamedShading.SKY_NONE);
        set(portal, "viewport", new PortalViewport(5, 9, 72, 91));
        ((Matrix4f) get(renderer, "frameProjection")).setPerspective(1.2f, 1.6f, 200, .05f, true);
        var mesh = mock(PortalGpuMesh.class);
        if (terrain) {
            Object section = orderingSection(0L);
            var layers = (EnumMap<ChunkSectionLayer, PortalGpuMesh>) get(section, "layers");
            layers.clear();
            layers.put(ChunkSectionLayer.TRANSLUCENT, mesh);
            ((List<Object>) get(portal, "drawSections")).add(section);
        }
        var dims = Class.forName(ClientPortalRenderer.class.getName() + "$RenderDimensions");
        var size = dims.getDeclaredConstructor(int.class, int.class, int.class);
        size.setAccessible(true);
        var draw = ClientPortalRenderer.class.getDeclaredMethod("drawDestination", portal.getClass(), dims,
            PortalFeatureRenderer.class, PipelineCache.class, PipelineCache.class, ProjectionType.class);
        draw.setAccessible(true);
        var pass = mock(RenderPass.class);
        var copy = mock(RenderPass.class);
        var after = mock(RenderPass.class);
        var game = mock(Minecraft.class, RETURNS_DEEP_STUBS);
        try (var api = mockStatic(RenderSystem.class, RETURNS_DEEP_STUBS);
             var client = mockStatic(Minecraft.class);
             var passes = mockStatic(PortalPasses.class)) {
            client.when(Minecraft::getInstance).thenReturn(game);
            passes.when(() -> PortalPasses.open(any(), any(), any(), any(), any())).thenReturn(pass);
            passes.when(() -> PortalPasses.open(any(), any(), any(), any(), any(), any())).thenReturn(metal ? copy : pass, after);
            draw.invoke(renderer, portal, size.newInstance(1920, 1080, 0), features, null, null, ProjectionType.PERSPECTIVE);

            var order = org.mockito.Mockito.inOrder(features, shading, mesh, env, pass, copy, after);
            order.verify(features).executeSolid(pass);
            if (water) {
                order.verify(pass).close();
                order.verify(shading).captureScene();
                order.verify(copy).close();
            } else {
                verify(shading, never()).captureScene();
                verifyNoInteractions(copy, after);
            }
            var last = water ? after : pass;
            if (terrain) order.verify(mesh).draw(last);
            order.verify(features).executeTranslucent(last);
            if (metal) verify(env, never()).renderClouds(any());
            else order.verify(env).renderClouds(last);
            order.verify(last).close();
            verify(targets).projection(0);
            verify(env).fogBuffer();
        } finally {
            renderer.clear();
        }
    }

    @Test
    public void nestedEditRedrawsOnlyItsOwnRootAndClearsOnlyItsRectangle() throws ReflectiveOperationException {
        Constructor<ClientPortalRenderer> constructor = ClientPortalRenderer.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        ClientPortalRenderer renderer = constructor.newInstance();
        CameraRenderState camera = new CameraRenderState();
        camera.pos = Vec3.ZERO;
        camera.viewRotationMatrix = new Matrix4f();
        set(renderer, "rootCamera", camera);
        set(renderer, "frameLevel", mock(ClientLevel.class));
        set(renderer, "frameWidth", 320);
        set(renderer, "frameHeight", 160);
        TextureTarget scratch = mock(TextureTarget.class, RETURNS_DEEP_STUBS);
        scratch.width = 320;
        scratch.height = 160;
        try {
            for (int key = 1; key <= 4; key++) {
                PortalScene scene = scene(key <= 2 ? 0 : key == 3 ? 1 : 3);
                when(scene.environment()).thenReturn(mock(EnvironmentState.class));
                renderer.replaceScene(key, scene);
            }
            Map<?, ?> portals = (Map<?, ?>) get(renderer, "portals");
            Object left = portals.get(1);
            DirectPortalCapture first = directRoot(left, 32);
            DirectPortalCapture second = directRoot(portals.get(2), 96);
            Method plan = ClientPortalRenderer.class.getDeclaredMethod("planDirectReuse");
            plan.setAccessible(true);
            assertFalse((boolean) plan.invoke(renderer));
            for (var capture : List.of(first, second)) {
                capture.remember(scratch, new Matrix4f(), camera, (Matrix4f) get(renderer, "frameProjection"), 0, false);
            }
            assertTrue((boolean) plan.invoke(renderer));
            assertTrue(first.reuse());
            assertTrue(second.reuse());
            renderer.refreshScene(4, (PortalScene) get(portals.get(4), "scene"), true);
            assertNull(first.target());
            assertSame(scratch, second.target());
            first.remember(scratch, new Matrix4f(), camera, (Matrix4f) get(renderer, "frameProjection"), 0, false);
            set(portals.get(4), "sectionsVersion", 2L);
            assertTrue((boolean) plan.invoke(renderer));
            assertFalse(first.reuse());
            assertTrue(second.reuse());

            set(renderer, "directRoots", true);
            set(renderer, "preserveDirect", true);
            set(renderer, "shadingActive", true);
            set(left, "target", scratch);
            Method destination = ClientPortalRenderer.class.getDeclaredMethod("destinationPass", left.getClass(), Optional.class);
            destination.setAccessible(true);
            Optional<Vector4fc> clear = Optional.of(new Vector4f(1));
            var color = scratch.getColorTextureView();
            var depth = scratch.getDepthTextureView();
            try (var passes = mockStatic(PortalPasses.class)) {
                destination.invoke(renderer, left, clear);
                passes.verify(() -> PortalPasses.open(any(), eq(color), eq(clear),
                    eq(depth), eq(OptionalDouble.of(0)), eq(new RenderPass.RenderArea(32, 16, 48, 64))));
            }
            renderer.discardFrame();
            assertNull(get(portals.get(2), "direct"));
        } finally {
            renderer.clear();
        }
    }

    private static DirectPortalCapture directRoot(Object portal, int x) throws ReflectiveOperationException {
        var viewport = new PortalViewport(x, 16, 48, 64);
        var demand = Class.forName(ClientPortalRenderer.class.getName() + "$StreamDemand").getDeclaredConstructors()[0];
        demand.setAccessible(true);
        set(portal, "viewport", viewport);
        set(portal, "plannedDemand", demand.newInstance(null, null, null, viewport, null));
        set(portal, "apertureMesh", mock(PortalGpuMesh.class));
        set(portal, "compositeUniform", mock(GpuBuffer.class));
        var capture = new DirectPortalCapture(new PortalReprojection<>(() -> 0L));
        set(portal, "direct", capture);
        return capture;
    }

    @Test
    @SuppressWarnings("unchecked")
    public void directRootsShareBindingsUntilTheTargetChangesButKeepIndividualTransforms() throws ReflectiveOperationException {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        Object original = get(renderer, "pipelines");
        PortalPipelines pipelines = mock(PortalPipelines.class);
        RenderPass pass = mock(RenderPass.class);
        TextureTarget first = mock(TextureTarget.class);
        TextureTarget second = mock(TextureTarget.class);
        List<Object> visible = (List<Object>) get(renderer, "visible");
        try (MockedStatic<RenderSystem> system = mockStatic(RenderSystem.class, RETURNS_DEEP_STUBS)) {
            set(renderer, "pipelines", pipelines);
            for (TextureTarget target : List.of(first, first, second, first)) {
                int id = visible.size() + 1;
                PortalScene scene = scene();
                when(scene.coating()).thenReturn(ApertureCoating.NONE);
                renderer.replaceScene(id, scene);
                Object portal = ((Map<?, ?>) get(renderer, "portals")).get(id);
                set(portal, "target", target);
                set(portal, "apertureMesh", mock(PortalGpuMesh.class));
                set(portal, "compositeUniform", mock(GpuBuffer.class));
                set(portal, "directTransform", mock(GpuBufferSlice.class));
                visible.add(portal);
            }
            Method draw = ClientPortalRenderer.class.getDeclaredMethod("compositeDirect", RenderPass.class);
            draw.setAccessible(true);
            draw.invoke(renderer, pass);
            verify(pipelines, times(3)).direct(pass);
            system.verify(() -> RenderSystem.bindDefaultUniforms(pass), times(3));
            verify(first, times(2)).getColorTextureView();
            verify(first, times(2)).getDepthTextureView();
            verify(second).getColorTextureView();
            verify(second).getDepthTextureView();
            for (Object portal : visible) {
                verify(pass).setUniform("DynamicTransforms", (GpuBufferSlice) get(portal, "directTransform"));
                verify((PortalGpuMesh) get(portal, "apertureMesh")).draw(pass);
            }
        } finally {
            set(renderer, "pipelines", original);
            renderer.clear();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void deferredDepthCopyTracksTheWorldViewportAcrossScaleChanges() throws ReflectiveOperationException {
        Constructor<ClientPortalRenderer> constructor = ClientPortalRenderer.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        ClientPortalRenderer renderer = constructor.newInstance();
        TextureTarget target = mock(TextureTarget.class);
        target.width = 2560;
        target.height = 1382;
        Method area = ClientPortalRenderer.class.getDeclaredMethod("depthArea", com.mojang.blaze3d.pipeline.RenderTarget.class);
        area.setAccessible(true);
        List<Object> visible = (List<Object>) get(renderer, "visible");
        for (PortalViewport rect : List.of(new PortalViewport(1281, 705, 64, 64), new PortalViewport(2200, 1216, 360, 166))) {
            int id = visible.size() + 1;
            renderer.replaceScene(id, scene());
            Object portal = ((Map<?, ?>) get(renderer, "portals")).get(id);
            set(portal, "viewport", rect);
            visible.add(portal);
        }
        assertEquals(new RenderPass.RenderArea(0, 0, 2560, 1382), area.invoke(renderer, target));
        set(renderer, "worldViewport", new RenderPass.RenderArea(0, 0, 1920, 1037));
        assertEquals(new RenderPass.RenderArea(960, 529, 960, 508), area.invoke(renderer, target));
        set(renderer, "worldViewport", new RenderPass.RenderArea(0, 0, 2560, 1382));
        assertEquals(new RenderPass.RenderArea(1281, 705, 1279, 677), area.invoke(renderer, target));
        renderer.clear();
    }

    @Test
    public void rootCompositeUploadsDisabledClipPlaneAndNativePixelViewport() {
        GpuDevice device = mock(GpuDevice.class, RETURNS_DEEP_STUBS);
        GpuBuffer buffer = mock(GpuBuffer.class);
        when(device.createBuffer(any(), anyInt(), any(ByteBuffer.class))).thenAnswer(invocation -> {
            ByteBuffer data = invocation.getArgument(2);
            assertEquals(64, data.remaining());
            for (int component = 0; component < 4; component++) {
                assertEquals(0.0f, data.getFloat(component * Float.BYTES), 0.0f);
            }
            assertEquals(768.0f, data.getFloat(16), 0.0f);
            assertEquals(1080.0f, data.getFloat(20), 0.0f);
            assertEquals(576.0f, data.getFloat(24), 0.0f);
            assertEquals(0.0f, data.getFloat(28), 0.0f);
            assertEquals(device.getDeviceInfo().isZZeroToOne() ? 1.0f : 0.5f, data.getFloat(32), 0.0f);
            assertEquals(device.getDeviceInfo().isZZeroToOne() ? 0.0f : 0.5f, data.getFloat(36), 0.0f);
            assertEquals(StreamedShading.SHADE_VANILLA, data.getFloat(48), 0.0f);
            assertEquals(1.0f, data.getFloat(52), 0.0f);
            return buffer;
        });
        try (MockedStatic<RenderSystem> system = mockStatic(RenderSystem.class)) {
            system.when(RenderSystem::getDevice).thenReturn(device);
            assertSame(buffer, ClientPortalRenderer.compositeUniform(new PortalViewport(576, 0, 768, 1080)));
            when(device.getDeviceInfo().isZZeroToOne()).thenReturn(true);
            assertSame(buffer, ClientPortalRenderer.compositeUniform(new PortalViewport(576, 0, 768, 1080)));
        }
    }
    private static void markDirty(ClientPortalRenderer renderer, Object portal, long key) throws ReflectiveOperationException {
        Method mark = ClientPortalRenderer.class.getDeclaredMethod("markDirty", portal.getClass(), long.class, boolean.class);
        mark.setAccessible(true);
        mark.invoke(renderer, portal, key, false);
    }

    private static Object get(Object owner, String name) throws ReflectiveOperationException {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    private static void set(Object owner, String name, Object value) throws ReflectiveOperationException {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    private static void finish(ClientPortalRenderer renderer, Object portal, long key, long revision) throws ReflectiveOperationException {
        PortalSectionMesh mesh = mock(PortalSectionMesh.class);
        when(mesh.meshes()).thenReturn(Map.of());
        Method finish = ClientPortalRenderer.class.getDeclaredMethod("finish", portal.getClass(), long.class, long.class,
            int.class, PortalScene.MeshIdentity.class, PortalSectionMesh.class, Throwable.class);
        finish.setAccessible(true);
        finish.invoke(renderer, portal, key, revision, get(portal, "generation"), null, mesh, null);
    }

    private static PortalScene scene() {
        return scene(0);
    }

    private static PortalScene scene(int parent) {
        return scene(parent, true);
    }

    private static PortalScene scene(int parent, boolean front) {
        PortalScene scene = mock(PortalScene.class);
        when(scene.style()).thenReturn(ViewStyle.NONE);
        ApertureCells aperture = new ApertureCells();
        aperture.setArea(new Box(0, 1.999, 0, 1.999, 0, 0.999));
        ApertureDescriptor geometry = ApertureDescriptor.fromPortal(new ApertureDescriptor.Source(aperture,
            Frame.canonical(Face.S), front, false, 0, 0, 0, 0, 64, 0,
            ApertureDescriptor.BLACKOUT_OFF, 0, ApertureDescriptor.MASK_AIR_PROJECT,
            BlockClaim.LightingPolicy.LOCAL, 0, ApertureKind.FRAME, 0.0D, parent, 0, ShapeDescriptor.FULL, List.of())).orElseThrow();
        when(scene.geometry()).thenReturn(geometry);
        when(scene.sectionKeys()).thenReturn(new LongArrayList());
        return scene;
    }

}
