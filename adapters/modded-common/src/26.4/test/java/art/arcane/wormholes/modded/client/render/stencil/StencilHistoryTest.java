package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.frame.Similarity;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.render.stencil.StencilHistory.Region;
import net.minecraft.client.multiplayer.ClientLevel;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class StencilHistoryTest extends MinecraftTestBase {
    @Test
    public void nearbyPortalsShareOneCopyWhileDistantPortalsSkipTheGap() {
        Region first = new Region(0, 250, 240, 850);
        Region adjacent = new Region(245, 250, 485, 850);
        Region far = new Region(1680, 250, 1920, 850);
        assertFalse(StencilHistory.splitCopies(List.of(first), first));
        assertFalse(StencilHistory.splitCopies(List.of(first, adjacent), first.union(adjacent)));
        assertTrue(StencilHistory.splitCopies(List.of(first, far), first.union(far)));
        assertEquals(1_152_000, first.union(far).area());
        assertEquals(288_000, first.area() + far.area());
    }

    @Test
    public void captureRoundsOutAndClampsToTextureEdges() {
        Region region = Region.padded(new PortalViewSelection.Window(-1, -.5, .25, 1), 1024, 512);
        assertEquals(new Region(0, 126, 643, 512), region);
        assertEquals(-1, region.minX(1024), 0);
        assertEquals(1, region.maxY(512), 0);
        assertTrue(region.minY(512) < -.5 && region.maxX(1024) > .25);
    }

    @Test
    public void sameTickEditsInAnyRenderedDimensionCancelTheCapture() {
        StencilHistory history = new StencilHistory();
        PortalViews tree = mock(PortalViews.class);
        PortalView root = view();
        PortalView child = view();
        history.beginCapture(true);
        history.include(root, tree);
        history.include(child, tree);
        history.levelChanged(mock(ClientLevel.class));
        assertTrue(history.recording());
        history.levelChanged(child.destination());
        assertFalse(history.recording());
        history.beginCapture(true);
        history.include(root, tree);
        history.levelChanged(child.destination());
        assertTrue(history.recording());
        history.levelChanged(root.destination());
        assertFalse(history.recording());
    }

    @Test
    public void nativeRecursionRequiresTheSameChildrenAndRootCandidates() {
        StencilHistory history = new StencilHistory();
        PortalViews tree = mock(PortalViews.class);
        PortalView root = view();
        PortalView child = view();
        when(tree.current()).thenReturn(List.of(root));
        when(tree.children(root)).thenReturn(List.of(child));
        history.beginCapture(true);
        history.include(root, tree);
        assertTrue(history.current(tree));
        PortalView replacement = view();
        when(tree.children(root)).thenReturn(List.of(replacement));
        assertFalse(history.current(tree));
        when(tree.children(root)).thenReturn(List.of(child));
        when(tree.current()).thenReturn(List.of(root, replacement));
        assertFalse(history.current(tree));
    }

    private static PortalView view() {
        return new PortalView(PortalView.Kind.ARM, new Object(), mock(ClientLevel.class), mock(ClientLevel.class),
            mock(PortalSurface.class), Similarity.IDENTITY, 3);
    }
}
