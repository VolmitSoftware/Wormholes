package art.arcane.wormholes.modded.client;

import net.minecraft.world.level.chunk.DataLayer;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ReceivedLightTest {
    @Test
    public void aSectionTheClientDoesNotStoreIsAChange() {
        assertFalse(ReceivedLight.unchanged(null, new DataLayer()));
    }

    @Test
    public void identicalBytesAreUnchanged() {
        byte[] bytes = new byte[DataLayer.SIZE];
        bytes[17] = 0x3F;
        assertTrue(ReceivedLight.unchanged(new DataLayer(bytes.clone()), new DataLayer(bytes.clone())));
    }

    @Test
    public void oneDifferentNibbleIsAChange() {
        byte[] bytes = new byte[DataLayer.SIZE];
        byte[] other = bytes.clone();
        other[DataLayer.SIZE - 1] = 0x10;
        assertFalse(ReceivedLight.unchanged(new DataLayer(bytes), new DataLayer(other)));
    }

    @Test
    public void anEmptySectionMatchesStoredDarknessWhetherFilledOrExplicit() {
        assertTrue(ReceivedLight.unchanged(new DataLayer(), new DataLayer()));
        assertTrue(ReceivedLight.unchanged(new DataLayer(new byte[DataLayer.SIZE]), new DataLayer()));
        assertFalse(ReceivedLight.unchanged(new DataLayer(15), new DataLayer()));
    }

    @Test
    public void aFilledStoredSectionMatchesTheSameLevelSentAsBytesWithoutBeingExpanded() {
        DataLayer stored = new DataLayer(15);
        byte[] bright = new byte[DataLayer.SIZE];
        Arrays.fill(bright, (byte) 0xFF);
        assertTrue(ReceivedLight.unchanged(stored, new DataLayer(bright.clone())));
        bright[5] = (byte) 0xEF;
        assertFalse(ReceivedLight.unchanged(stored, new DataLayer(bright)));
        assertTrue(stored.isDefinitelyHomogenous());
    }
}
