package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.aperture.AperturePolygon;
import art.arcane.optics.math.Face;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.wormholes.portal.ApertureKind;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterable;
import net.minecraft.SharedConstants;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** Exercises the 1.20.1 renderer's CPU work with real frusta and meshes that own no GL resources. */
public class PortalSectionTest {
    private static final ApertureDescriptor OPENING = new ApertureDescriptor(0, 0, 0, Face.S.ordinal(), true, 0, false,
        2, 2, new long[]{15L}, ShapeDescriptor.FULL, 0, 0, 1, 64, 0, 0, 0, 0, 0, 0, ApertureKind.FRAME, 0, 0, 1L, List.of());
    private final Matrix4f rotation = new Matrix4f();
    private ClientPortalRenderer renderer;
    private Object portal;
    private Method prepare;
    private List<?> visible;
    private Object near;
    private Object far;
    private Object behind;

    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Before
    public void setUp() throws Exception {
        var constructor = ClientPortalRenderer.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        renderer = constructor.newInstance();
        renderer.replaceScene(1, new Scene(OPENING));
        portal = ((Map<?, ?>) get(renderer, "portals")).get(1);
        visible = (List<?>) get(portal, "drawSections");
        prepare = ClientPortalRenderer.class.getDeclaredMethod("prepareSections", portal.getClass(), int.class, int.class,
            PortalOcclusionWalk.Result.class);
        prepare.setAccessible(true);
        field(portal, "viewport").set(portal, new PortalViewport(0, 0, 640, 640));
        renderer.captureProjection(new Matrix4f().perspective((float) Math.PI / 2, 1, .05f, 200));
        moveEye(8);
        near = section(-1, true);
        far = section(-4, true);
        behind = section(3, true);
    }

    @Test
    public void roundsOutwardToSixteenPixelsAndPreservesOverlappingViews() {
        var projection = new Matrix4d().scaling(0.25, 0.25, 1).translate(-1, -1, 0);
        var crop = PortalViewport.coverage(AperturePolygon.from(OPENING), projection, 1920, 1080);
        var overlap = new PortalViewport(960, 368, 480, 288);
        assertEquals(new PortalViewport(720, 400, 480, 288), crop);
        assertEquals(new PortalViewport(960, 400, 240, 256), crop.intersect(overlap));
        assertEquals(new PortalViewport(720, 368, 720, 320), crop.union(overlap));
        assertEquals(new PortalViewport(360, 200, 240, 144), crop.rescale(1920, 1080, 960, 540));
    }

    @Test
    public void cullsBeforeSortingAndReusesBothDrawOrdersWhenStationary() throws Exception {
        Object empty = section(-2, false);
        prepare.invoke(renderer, portal, 640, 640, null);
        assertFalse(((List<?>) get(portal, "drawCandidates")).contains(empty));
        assertEquals(0.0, (double) get(behind, "sortDistance"), 0.0);
        assertEquals(List.of(far, near), visible);
        Object region = ((List<?>) get(portal, "drawRegions")).getFirst();
        List<?> opaque = (List<?>) get(region, "sections");
        assertEquals(List.of(near, far), opaque);
        Method draws = ClientPortalRenderer.class.getDeclaredMethod("drawsLayer", portal.getClass(), RenderType.class);
        draws.setAccessible(true);
        assertTrue((boolean) draws.invoke(null, portal, RenderType.solid()));
        assertFalse((boolean) draws.invoke(null, portal, RenderType.cutout()));

        // Clearing or sorting either list again would invalidate its iterator.
        var translucentCursor = visible.iterator();
        var opaqueCursor = opaque.iterator();
        Object frustum = get(portal, "cullFrustum");
        prepare.invoke(renderer, portal, 640, 640, null);
        assertSame(frustum, get(portal, "cullFrustum"));
        assertSame(far, translucentCursor.next());
        assertSame(near, opaqueCursor.next());
    }

    @Test
    public void stationaryViewRespondsToOcclusionAndNewMeshes() throws Exception {
        prepare.invoke(renderer, portal, 640, 640, null);
        Object frustum = get(portal, "cullFrustum");
        var reach = PortalOcclusionWalk.visible(LongArrayList.of(SectionPos.asLong(0, 0, -1)), 0, 0, 0,
            new PortalOcclusionWalk.Bounds(0, 0, -4, 0, 0, 3), key -> PortalOcclusionWalk.OPEN,
            key -> key != SectionPos.asLong(0, 0, -2));
        prepare.invoke(renderer, portal, 640, 640, reach);
        assertEquals(List.of(near), visible);
        prepare.invoke(renderer, portal, 640, 640, null);
        assertEquals(List.of(far, near), visible);
        Object added = section(-3, true);
        prepare.invoke(renderer, portal, 640, 640, null);
        assertEquals(List.of(far, added, near), visible);
        assertSame(frustum, get(portal, "cullFrustum"));
    }

    @Test
    public void cameraAndViewportChangesInvalidateTheFrustum() throws Exception {
        prepare.invoke(renderer, portal, 640, 640, null);
        rotation.rotateY((float) Math.PI);
        prepare.invoke(renderer, portal, 640, 640, null);
        assertEquals(List.of(behind), visible);
        rotation.identity();
        prepare.invoke(renderer, portal, 640, 640, null);
        assertEquals(List.of(far, near), visible);
        Object frustum = get(portal, "cullFrustum");
        prepare.invoke(renderer, portal, 641, 640, null);
        assertNotSame(frustum, get(portal, "cullFrustum"));
        field(portal, "viewport").set(portal, new PortalViewport(0, 0, 60, 60));
        prepare.invoke(renderer, portal, 641, 640, null);
        assertFalse(visible.contains(far));
        field(portal, "viewport").set(portal, new PortalViewport(0, 0, 641, 640));
        prepare.invoke(renderer, portal, 641, 640, null);
        assertEquals(List.of(far, near), visible);
        renderer.captureProjection(new Matrix4f().perspective((float) Math.PI / 2, 1, .05f, 36));
        prepare.invoke(renderer, portal, 641, 640, null);
        assertEquals(List.of(near), visible);
        moveEye(110);
        prepare.invoke(renderer, portal, 641, 640, null);
        assertTrue(visible.isEmpty());
    }

    private void moveEye(int z) throws Exception {
        var projection = (Matrix4f) get(renderer, "frameProjection");
        var eye = new PortalViewCamera(new Vec3(8, 8, z), new BlockPos(8, 8, z), rotation, projection, null, 0);
        field(renderer, "camera").set(renderer, eye);
    }

    @SuppressWarnings("unchecked")
    private Object section(int z, boolean meshed) throws Exception {
        var constructor = Class.forName(ClientPortalRenderer.class.getName() + "$Section").getDeclaredConstructor(long.class, long.class);
        constructor.setAccessible(true);
        long key = SectionPos.asLong(0, 0, z);
        Object section = constructor.newInstance(key, 1L);
        if (meshed) {
            var layers = (Map<RenderType, PortalGpuMesh>) get(section, "layers");
            layers.put(RenderType.solid(), new PortalGpuMesh());
            layers.put(RenderType.translucent(), new PortalGpuMesh());
        }
        ((Map<Long, Object>) get(portal, "sections")).put(key, section);
        field(portal, "orderDirty").setBoolean(portal, true);
        return section;
    }

    private static Field field(Object target, String name) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Object get(Object target, String name) throws Exception {
        return field(target, name).get(target);
    }

    private record Scene(ApertureDescriptor geometry) implements PortalScene {
        public LongIterable sectionKeys() { return new LongArrayList(); }
        public long revision(long key) { return 1L; }
        public BlockAndTintGetter world(long key) { throw new AssertionError("Unexpected mesh build"); }
    }
}
