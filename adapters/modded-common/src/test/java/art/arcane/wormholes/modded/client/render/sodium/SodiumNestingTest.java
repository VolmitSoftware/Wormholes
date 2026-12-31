package art.arcane.wormholes.modded.client.render.sodium;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class SodiumNestingTest {
    @Test
    public void irisOwnsDedicatedTerrainWhileSharedRenderersKeepSeparateLists() {
        assertFalse(SodiumTerrainBackend.needsLayer(false, true));
        assertTrue(SodiumTerrainBackend.needsLayer(true, true));
        assertTrue(SodiumTerrainBackend.needsLayer(false, false));
        assertTrue(SodiumTerrainBackend.needsLayer(true, false));
    }

    @Test
    public void openingSavesTheOuterStateAndClosingPutsItBack() {
        SodiumNesting<String> nesting = new SodiumNesting<>();
        Renderer home = new Renderer("main lists");
        nesting.open(1, home);
        assertEquals(1, nesting.slot());
        assertSame(home, nesting.innermost());
        home.state = "portal lists";
        nesting.close(home);
        assertEquals("main lists", home.state);
        assertEquals(0, nesting.slot());
        assertNull(nesting.innermost());
    }

    @Test
    public void nestedLayersOnTheSameRendererRestoreInReverseOrder() {
        SodiumNesting<String> nesting = new SodiumNesting<>();
        Renderer home = new Renderer("main");
        Renderer nether = new Renderer("nether idle");
        nesting.open(1, nether);
        nether.state = "nether through portal";
        nesting.open(2, home);
        home.state = "main through nested portal";
        assertEquals(2, nesting.slot());
        nesting.close(home);
        assertEquals("main", home.state);
        assertEquals("nether through portal", nether.state);
        assertEquals(1, nesting.slot());
        nesting.close(nether);
        assertEquals("nether idle", nether.state);
        assertEquals(0, nesting.slot());
        assertEquals(List.of("main through nested portal"), home.replaced);
    }

    @Test
    public void siblingLayersReuseTheSameSlot() {
        SodiumNesting<String> nesting = new SodiumNesting<>();
        Renderer nether = new Renderer("idle");
        nesting.open(1, nether);
        nether.state = "first portal";
        nesting.close(nether);
        nesting.open(1, nether);
        assertEquals(1, nesting.slot());
        nether.state = "second portal";
        nesting.close(nether);
        assertEquals("idle", nether.state);
    }

    @Test
    public void aLayerCannotOpenAtOrBelowTheCurrentSlot() {
        SodiumNesting<String> nesting = new SodiumNesting<>();
        Renderer home = new Renderer("main");
        assertThrows(IllegalStateException.class, () -> nesting.open(0, home));
        nesting.open(2, home);
        assertThrows(IllegalStateException.class, () -> nesting.open(2, new Renderer("other")));
        assertThrows(IllegalStateException.class, () -> nesting.open(1, new Renderer("other")));
        assertEquals(2, nesting.slot());
    }

    @Test
    public void closingAnythingButTheInnermostLayerIsRejectedWithoutTouchingState() {
        SodiumNesting<String> nesting = new SodiumNesting<>();
        Renderer outer = new Renderer("outer");
        Renderer inner = new Renderer("inner");
        assertThrows(IllegalStateException.class, () -> nesting.close(outer));
        nesting.open(1, outer);
        nesting.open(2, inner);
        outer.state = "changed";
        assertThrows(IllegalStateException.class, () -> nesting.close(outer));
        assertEquals("changed", outer.state);
        assertEquals(2, nesting.slot());
    }

    @Test
    public void aFailedLoadStillClosesTheLayer() {
        SodiumNesting<String> nesting = new SodiumNesting<>();
        Renderer broken = new Renderer("main") {
            @Override
            public void load(String state) {
                throw new IllegalStateException("load failed");
            }
        };
        nesting.open(1, broken);
        assertThrows(IllegalStateException.class, () -> nesting.close(broken));
        assertEquals(0, nesting.slot());
        assertNull(nesting.innermost());
    }

    private static class Renderer implements SodiumNesting.View<String> {
        private final List<String> replaced = new ArrayList<>();
        private String state;

        private Renderer(String state) {
            this.state = state;
        }

        @Override
        public String save() {
            return state;
        }

        @Override
        public void load(String state) {
            replaced.add(this.state);
            this.state = state;
        }
    }
}
