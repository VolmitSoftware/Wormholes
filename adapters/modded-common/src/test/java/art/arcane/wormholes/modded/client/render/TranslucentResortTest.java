package art.arcane.wormholes.modded.client.render;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TranslucentResortTest {
    @Test
    public void theFirstLookAlwaysSorts() {
        assertTrue(new TranslucentResort().due(100.5f, 3.5f, 100.5f));
    }

    @Test
    public void movingInsideOneBlockKeepsTheOrder() {
        TranslucentResort resort = new TranslucentResort();
        resort.due(8.2f, 8.2f, 8.2f);
        assertFalse(resort.due(8.2f, 8.2f, 8.2f));
        assertFalse(resort.due(8.9f, 8.1f, 8.7f));
    }

    @Test
    public void aNewBlockResortsASectionTheCameraIsAlignedWith() {
        TranslucentResort resort = new TranslucentResort();
        resort.due(8.5f, 40.5f, 200.5f);
        assertTrue("the camera is inside the section's x range, so faces can swap", resort.due(9.5f, 40.5f, 200.5f));
    }

    @Test
    public void aNewBlockResortsANearbySection() {
        TranslucentResort resort = new TranslucentResort();
        resort.due(20.5f, 20.5f, 20.5f);
        assertTrue("a diagonal neighbour is close enough for a block step to matter", resort.due(21.5f, 20.5f, 20.5f));
    }

    @Test
    public void aNewBlockKeepsTheOrderOfAFarDiagonalSection() {
        TranslucentResort resort = new TranslucentResort();
        resort.due(100.5f, 100.5f, 100.5f);
        assertFalse(resort.due(101.5f, 100.5f, 102.5f));
    }

    @Test
    public void crossingIntoAnotherPointOfViewResorts() {
        TranslucentResort resort = new TranslucentResort();
        resort.due(100.5f, 100.5f, 16.5f);
        assertTrue("the camera moved into the section's z range", resort.due(100.5f, 100.5f, 15.5f));
    }
}
