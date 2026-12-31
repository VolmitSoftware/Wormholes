package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.portal.ApertureKind;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class ViewFrameTest extends MinecraftTestBase {
    private static final Vec3d EYE = new Vec3d(1.5D, 91.6D, 4.0D);

    private final ViewNesting nesting = new ViewNesting(ViewFrame.MAX_DEPTH);
    private final ViewFrame frame = new ViewFrame(nesting);
    private final ClientLevel level = level(true);

    @Test
    public void aReturnViewClaimsTheStreamedApertureItIsSeenThrough() {
        ApertureDescriptor departed = opening(0, true);
        ApertureDescriptor arrival = opening(-1, false);
        Similarity toArrival = Similarity.of(OpticTransform.of(AxisPermutation.IDENTITY, -1.0D, 0.0D, 0.0D), 1.0D);
        claim(new PortalView(PortalView.Kind.RETURN, "return", level, level, PortalSurface.of(departed).through(toArrival), toArrival.inverse(), 1));
        assertTrue(frame.claims(arrival));
        assertFalse(frame.claims(departed));
        assertEquals(1, frame.claimed().size());
        frame.reset();
        assertFalse(frame.claims(arrival));
    }

    @Test
    public void onlyDrawableOpeningsOfTheLevelAreClaimed() {
        ApertureDescriptor geometry = opening(0, true);
        claim(view(PortalView.Kind.ARM, level(true), level, geometry, 4), view(PortalView.Kind.CROSSING, level, level, geometry, 4));
        assertFalse(frame.claims(geometry));
        PortalView failed = view(PortalView.Kind.ARM, level, level, geometry, 4);
        failed.failed(Long.MAX_VALUE);
        claim(failed);
        assertFalse(frame.claims(geometry));
        claim(view(PortalView.Kind.ARM, level, level, geometry, 4));
        assertTrue(frame.claims(geometry));
    }

    @Test
    public void anOpeningWaitsForTheChunkBehindIt() {
        ApertureDescriptor geometry = opening(0, true);
        ClientLevel empty = level(false);
        PortalViews views = mock(PortalViews.class);
        when(views.current()).thenReturn(List.of(view(PortalView.Kind.MIRROR, empty, empty, geometry, 4)));
        frame.begin(empty, views, EYE);
        frame.claim(empty, 0L);
        assertFalse(frame.claims(geometry));
    }

    @Test
    public void theLowestLimitOfTheOpenViewsStopsTheRecursion() {
        PortalView deep = view(PortalView.Kind.ARM, level, level, opening(0, true), 5);
        PortalView shallow = view(PortalView.Kind.ARM, level, level, opening(4, true), 2);
        assertEquals(ViewFrame.MAX_DEPTH, frame.recursionCeiling());
        assertTrue(frame.canEnter(shallow));
        nesting.enter(false);
        frame.push(deep, null);
        assertEquals(5, frame.recursionCeiling());
        assertTrue(frame.canEnter(shallow));
        nesting.enter(false);
        frame.push(shallow, null);
        assertEquals(2, frame.recursionCeiling());
        assertFalse(frame.canEnter(deep));
        frame.pop();
        nesting.exit();
        assertEquals(5, frame.recursionCeiling());
        assertTrue(frame.canEnter(deep));
        frame.pop();
        nesting.exit();
        assertEquals(ViewFrame.MAX_DEPTH, frame.recursionCeiling());
    }

    @Test
    public void preparedViewsLeaveTheRestOfTheBudgetToTheStreamedMeshes() {
        assertEquals(ViewFrame.MAX_VIEWS, frame.preparationBudget());
        frame.preparedViews(5);
        assertEquals(ViewFrame.MAX_VIEWS - 5, frame.preparationBudget());
        frame.preparedViews(ViewFrame.MAX_VIEWS + 3);
        assertEquals(0, frame.preparationBudget());
        frame.reset();
        assertEquals(ViewFrame.MAX_VIEWS, frame.preparationBudget());
    }

    private void claim(PortalView... current) {
        PortalViews views = mock(PortalViews.class);
        when(views.current()).thenReturn(List.of(current));
        frame.reset();
        frame.begin(level, views, EYE);
        frame.claim(level, 0L);
    }

    private static PortalView view(PortalView.Kind kind, ClientLevel source, ClientLevel destination, ApertureDescriptor geometry, int recursion) {
        return new PortalView(kind, kind.name(), source, destination, PortalSurface.of(geometry), Similarity.IDENTITY, recursion);
    }

    private static ClientLevel level(boolean loaded) {
        ClientLevel level = mock(ClientLevel.class);
        ClientChunkCache chunks = mock(ClientChunkCache.class);
        when(level.getChunkSource()).thenReturn(chunks);
        if (loaded) {
            when(chunks.getChunk(anyInt(), anyInt(), any(ChunkStatus.class), anyBoolean())).thenReturn(mock(LevelChunk.class));
        }
        return level;
    }

    private static ApertureDescriptor opening(int x, boolean front) {
        return new ApertureDescriptor(x, 90, 0, Face.S.ordinal(), front, 0, false, 3, 3, new long[] {511L}, ShapeDescriptor.FULL,
            0, 0, 1, 64, 3, 0, 0, 0, 0, 0, ApertureKind.FRAME, 0.0D, 17, 11, List.of());
    }
}
