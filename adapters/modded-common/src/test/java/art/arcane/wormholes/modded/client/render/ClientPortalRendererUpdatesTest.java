package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.optics.math.Face;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.wormholes.portal.ApertureKind;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ExecutorService;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ClientPortalRendererUpdatesTest extends MinecraftTestBase {
    /** A frame prepared by another test leaves the reach its mocked options gave; these tests place sections far apart. */
    @Before
    public void reachEverySection() throws Exception {
        set(ClientPortalRenderer.instance(), "reachSections", 1 << 16);
    }
    private static final long SECTION = SectionPos.asLong(0, 4, 0);

    @Test
    @SuppressWarnings("unchecked")
    public void invalidSectionContentDoesNotEscapeSchedulingOrDisableHealthyPortals() throws Exception {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        List<LogEvent> events = new ArrayList<>();
        AbstractAppender appender = new AbstractAppender("portal-content-test", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                events.add(event.toImmutable());
            }
        };
        appender.start();
        Logger logger = (Logger) LogManager.getLogger(ClientPortalRenderer.class);
        logger.addAppender(appender);
        try {
            PortalScene broken = scene();
            when(broken.world(SECTION)).thenThrow(new IllegalArgumentException("Unknown destination biome iris:biomes/test"));
            renderer.replaceScene(7, broken);
            renderer.replaceScene(8, scene());
            Object portal = ((Int2ObjectMap<?>) field(renderer, "portals")).get(7);
            set(portal, "hasInitialBuild", true);
            set(portal, "initialSection", SECTION);
            ((List<Object>) field(renderer, "buildDemand")).add(portal);
            Method dispatch = ClientPortalRenderer.class.getDeclaredMethod("dispatchBuilds", long.class);
            dispatch.setAccessible(true);
            Throwable escaped = null;
            try {
                dispatch.invoke(renderer, System.nanoTime() + 100_000_000L);
            } catch (InvocationTargetException failure) {
                escaped = failure.getCause();
            }
            assertNull("A bad section must remain local to its portal", escaped);
            assertFalse(renderer.available(7));
            assertTrue(renderer.available(8));
            renderer.retryUnavailable(System.nanoTime() + 60_000_000_000L);
            assertFalse("Identical invalid content must wait for a content change", renderer.available(7));
            renderer.refreshScene(7, broken, false);
            assertFalse("Refreshing the same scene must not retry invalid content", renderer.available(7));
            renderer.invalidate(7, SECTION, false);
            assertFalse("Unchanged sections must not retry invalid content", renderer.available(7));
            renderer.invalidate(7, SectionPos.asLong(1, 4, 0), true);
            dispatch.invoke(renderer, System.nanoTime() + 100_000_000L);
            assertFalse(renderer.available(7));
            assertTrue(renderer.available(8));
            assertEquals("Unrelated arrivals must not repeat the same content stacktrace", 1, events.size());
            assertSame("The first failure retains its full stacktrace", IllegalArgumentException.class,
                events.getFirst().getThrown().getClass());
            renderer.invalidate(7, SECTION, true);
            assertTrue(renderer.available(7));
            assertTrue(renderer.available(8));
            ((LongSet) field(portal, "dirty")).clear();
            when(broken.empty(SECTION)).thenReturn(true);
            dispatch.invoke(renderer, System.nanoTime() + 100_000_000L);
            assertTrue("Replacing the failed content must recover the portal", renderer.available(7));
            when(broken.empty(SECTION)).thenReturn(false);
            set(portal, "hasInitialBuild", true);
            renderer.invalidate(7, SECTION, true);
            dispatch.invoke(renderer, System.nanoTime() + 100_000_000L);
            assertEquals("A failure after genuine recovery retains a new stacktrace", 2, events.size());
            assertTrue(renderer.available(8));
        } finally {
            logger.removeAppender(appender);
            appender.stop();
            renderer.clear();
        }
    }

    private static void set(Object owner, String name, Object value) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    @Test
    public void continualChangesPublishCompletedSnapshotsAndKeepTheNextRebuildPending() throws Exception {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        try {
            PortalScene scene = scene();
            renderer.replaceScene(7, scene);
            Object portal = ((Int2ObjectMap<?>) field(renderer, "portals")).get(7);
            Long2ObjectMap<?> sections = (Long2ObjectMap<?>) field(portal, "sections");
            LongSet dirty = (LongSet) field(portal, "dirty");
            Object previous = null;
            for (long compiled = 1; compiled <= 12; compiled++) {
                dirty.remove(SECTION);
                when(scene.revision(SECTION)).thenReturn(compiled + 1);
                if ((compiled & 1) == 0) {
                    renderer.invalidate(7, SECTION, true);
                }
                PortalSectionMesh mesh = mesh();
                complete(renderer, portal, compiled, 0, mesh);
                Object displayed = sections.get(SECTION);
                assertNotSame(previous, displayed);
                assertEquals(compiled, field(displayed, "revision"));
                assertTrue(dirty.contains(SECTION));
                assertTrue(renderer.available(7));
                verify(mesh).close();
                previous = displayed;
            }
            when(scene.revision(SECTION)).thenReturn(12L);
            renderer.invalidate(7, SECTION, true);
            complete(renderer, portal, 12, 0, mesh());
            assertNotSame(previous, sections.get(SECTION));
            assertTrue(dirty.contains(SECTION));
            dirty.remove(SECTION);
            previous = sections.get(SECTION);
            PortalSectionMesh older = mesh();
            complete(renderer, portal, 11, 0, older);
            assertSame(previous, sections.get(SECTION));
            verify(older).close();
            assertEquals(0, field(renderer, "pendingBuilds"));
        } finally {
            renderer.clear();
        }
    }

    @Test
    public void removedSectionsAndObsoleteSceneGenerationsCannotPublishCompletedMeshes() throws Exception {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        try {
            PortalScene scene = scene();
            renderer.replaceScene(7, scene);
            Object portal = ((Int2ObjectMap<?>) field(renderer, "portals")).get(7);
            Long2ObjectMap<?> sections = (Long2ObjectMap<?>) field(portal, "sections");
            when(scene.revision(SECTION)).thenReturn(-1L);
            PortalSectionMesh removed = mesh();
            complete(renderer, portal, 1, 0, removed);
            assertTrue(sections.isEmpty());
            verify(removed).close();
            when(scene.revision(SECTION)).thenReturn(1L);
            PortalSectionMesh obsolete = mesh();
            complete(renderer, portal, 1, -1, obsolete);
            assertTrue(sections.isEmpty());
            verify(obsolete).close();
            renderer.remove(7);
            PortalSectionMesh inactive = mesh();
            complete(renderer, portal, 1, 0, inactive);
            assertTrue(sections.isEmpty());
            verify(inactive).close();
        } finally {
            renderer.clear();
        }
    }

    @Test
    public void neighborInvalidationLeavesSectionsWithoutAMeshAlone() throws Exception {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        try {
            renderer.replaceScene(7, scene());
            Object portal = ((Int2ObjectMap<?>) field(renderer, "portals")).get(7);
            LongSet dirty = (LongSet) field(portal, "dirty");
            SectionColumns evicted = (SectionColumns) field(portal, "evicted");
            long unbuilt = SectionPos.asLong(1, 4, 0);
            long far = SectionPos.asLong(2, 4, 0);
            evicted.add(far);
            renderer.invalidate(7, unbuilt, false);
            renderer.invalidate(7, far, false);
            assertTrue(dirty.isEmpty());
            assertTrue(evicted.contains(far));
            ((LongOpenHashSet) field(portal, "building")).add(SECTION);
            renderer.invalidate(7, SECTION, false);
            assertTrue(dirty.contains(SECTION));
            renderer.invalidate(7, unbuilt, true);
            assertTrue(dirty.contains(unbuilt));
        } finally {
            renderer.clear();
        }
    }

    @Test
    public void oneDispatchFillsEveryBuildSlotNearestFirstFromOneScan() throws Exception {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        renderer.clear();
        ExecutorService originalCompiler = (ExecutorService) field(renderer, "compiler");
        set(renderer, "compiler", mock(ExecutorService.class));
        CameraRenderState camera = new CameraRenderState();
        camera.pos = Vec3.ZERO;
        camera.blockPos = BlockPos.ZERO;
        set(renderer, "camera", camera);
        int slots = ClientPortalRenderer.BUILD_SLOTS;
        LongArrayList keys = new LongArrayList();
        for (int index = slots * 3 - 1; index >= 0; index--) {
            keys.add(SectionPos.asLong(index, 0, 0));
        }
        PortalScene scene = scene();
        when(scene.sectionKeys()).thenReturn(keys);
        when(scene.revision(anyLong())).thenReturn(1L);
        Minecraft minecraft = mock(Minecraft.class, RETURNS_DEEP_STUBS);
        try (MockedStatic<Minecraft> game = mockStatic(Minecraft.class)) {
            game.when(Minecraft::getInstance).thenReturn(minecraft);
            renderer.replaceScene(7, scene);
            Object portal = ((Int2ObjectMap<?>) field(renderer, "portals")).get(7);
            Frustum frustum = mock(Frustum.class);
            when(frustum.isVisible(any(AABB.class))).thenReturn(true);
            set(portal, "camera", camera);
            set(portal, "contentCamera", camera);
            set(portal, "cullFrustum", frustum);
            Method maintain = ClientPortalRenderer.class.getDeclaredMethod("maintain", portal.getClass());
            maintain.setAccessible(true);
            Method dispatch = ClientPortalRenderer.class.getDeclaredMethod("dispatchBuilds", long.class);
            dispatch.setAccessible(true);
            LongSet building = (LongSet) field(portal, "building");
            set(renderer, "pendingBuilds", slots - 1);
            maintain.invoke(renderer, portal);
            dispatch.invoke(renderer, Long.MAX_VALUE);
            assertEquals(1, building.size());
            assertTrue(building.contains(SectionPos.asLong(0, 0, 0)));
            set(renderer, "pendingBuilds", 1);
            ((List<?>) field(renderer, "buildDemand")).clear();
            maintain.invoke(renderer, portal);
            dispatch.invoke(renderer, Long.MAX_VALUE);
            assertEquals(slots, field(renderer, "pendingBuilds"));
            assertEquals(slots, building.size());
            for (int index = 0; index < slots; index++) {
                assertTrue(building.contains(SectionPos.asLong(index, 0, 0)));
            }
        } finally {
            set(renderer, "pendingBuilds", 0);
            set(renderer, "compiler", originalCompiler);
            renderer.clear();
        }
    }

    private static PortalScene scene() {
        PortalScene scene = mock(PortalScene.class);
        when(scene.style()).thenReturn(ViewStyle.NONE);
        when(scene.geometry()).thenReturn(new ApertureDescriptor(0, 64, 0, Face.S.ordinal(), true, 0, false,
            1, 2, new long[]{3}, ShapeDescriptor.FULL, 0, 0, 1, 64, 0, 0, 0, 0, 0, 0, ApertureKind.FRAME, 0.0D, 0, 1, List.of()));
        return scene;
    }

    private static PortalSectionMesh mesh() {
        PortalSectionMesh mesh = mock(PortalSectionMesh.class);
        when(mesh.meshes()).thenReturn(Map.of());
        return mesh;
    }

    private static void complete(ClientPortalRenderer renderer, Object portal, long revision, int generation,
                                 PortalSectionMesh mesh) throws Exception {
        ((LongOpenHashSet) field(portal, "building")).add(SECTION);
        Field pending = ClientPortalRenderer.class.getDeclaredField("pendingBuilds");
        pending.setAccessible(true);
        pending.setInt(renderer, 1);
        Method finish = ClientPortalRenderer.class.getDeclaredMethod("finish", portal.getClass(), long.class, long.class,
            int.class, PortalScene.MeshIdentity.class, PortalSectionMesh.class, Throwable.class);
        finish.setAccessible(true);
        finish.invoke(renderer, portal, SECTION, revision, generation, null, mesh, null);
        assertTrue(((LongOpenHashSet) field(portal, "building")).isEmpty());
    }

    private static Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }
}
