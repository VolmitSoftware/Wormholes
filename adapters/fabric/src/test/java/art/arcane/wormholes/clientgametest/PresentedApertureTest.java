package art.arcane.wormholes.clientgametest;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Pixels read off presented frames from client game test runs; the wall predicates must keep judging them the same. */
public class PresentedApertureTest {
    private static int rgb(int red, int green, int blue) {
        return 0xFF000000 | red << 16 | green << 8 | blue;
    }

    @Test
    public void wallCountsMagentaUnderEveryRenderer() {
        assertTrue(PresentedAperture.wall(rgb(0x8b, 0x28, 0x7f)));
        assertTrue(PresentedAperture.wall(rgb(136, 41, 129)));
        assertTrue(PresentedAperture.wall(rgb(148, 19, 120)));
        assertTrue(PresentedAperture.wall(rgb(139, 25, 113)));
        assertTrue(PresentedAperture.wall(rgb(194, 59, 179)));
        assertTrue(PresentedAperture.wall(rgb(189, 64, 176)));
    }

    @Test
    public void wallRejectsMetalDistantNetherFog() {
        assertFalse(PresentedAperture.wall(rgb(44, 22, 31)));
        assertFalse(PresentedAperture.wall(rgb(46, 23, 37)));
        assertFalse(PresentedAperture.wall(rgb(51, 24, 41)));
    }

    @Test
    public void wallRejectsObsidianSkyFogAndPortalTexels() {
        assertFalse(PresentedAperture.wall(rgb(46, 29, 60)));
        assertFalse(PresentedAperture.wall(rgb(41, 25, 66)));
        assertFalse(PresentedAperture.wall(rgb(48, 32, 64)));
        assertFalse(PresentedAperture.wall(rgb(30, 6, 25)));
        assertFalse(PresentedAperture.wall(rgb(176, 205, 255)));
        assertFalse(PresentedAperture.wall(rgb(127, 128, 128)));
        assertFalse(PresentedAperture.wall(rgb(42, 0, 18)));
        assertFalse(PresentedAperture.wall(rgb(110, 30, 200)));
    }

    @Test
    public void netherWallCountsPhotonPinkAndPlainWall() {
        assertTrue(PresentedAperture.netherWall(rgb(253, 87, 183)));
        assertTrue(PresentedAperture.netherWall(rgb(255, 121, 203)));
        assertTrue(PresentedAperture.netherWall(rgb(136, 41, 129)));
        assertFalse(PresentedAperture.wall(rgb(253, 87, 183)));
    }

    @Test
    public void netherWallRejectsFogSkyAndObsidian() {
        assertFalse(PresentedAperture.netherWall(rgb(42, 0, 18)));
        assertFalse(PresentedAperture.netherWall(rgb(176, 205, 255)));
        assertFalse(PresentedAperture.netherWall(rgb(46, 29, 60)));
        assertFalse(PresentedAperture.netherWall(rgb(30, 6, 25)));
    }
}
