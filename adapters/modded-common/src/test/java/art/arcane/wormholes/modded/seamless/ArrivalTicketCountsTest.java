package art.arcane.wormholes.modded.seamless;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ArrivalTicketCountsTest {
    @Test
    public void onlyTheFirstHolderOfAColumnAddsTheTicket() {
        ArrivalTicketCounts<String> counts = new ArrivalTicketCounts<>();

        assertTrue(counts.hold("nether", 7L));
        assertFalse(counts.hold("nether", 7L));
        assertTrue(counts.hold("nether", 8L));
        assertTrue(counts.hold("overworld", 7L));
    }

    @Test
    public void aHandoverHoldKeepsTheTicketAfterTheRouteReleasesIt() {
        ArrivalTicketCounts<String> counts = new ArrivalTicketCounts<>();
        counts.hold("nether", 7L);
        counts.hold("nether", 7L);

        assertFalse(counts.release("nether", 7L));
        assertTrue(counts.release("nether", 7L));
    }

    @Test
    public void releasingAColumnNobodyHoldsRemovesNothing() {
        ArrivalTicketCounts<String> counts = new ArrivalTicketCounts<>();
        counts.hold("nether", 7L);

        assertFalse(counts.release("nether", 8L));
        assertFalse(counts.release("overworld", 7L));
        assertTrue(counts.release("nether", 7L));
        assertFalse(counts.release("nether", 7L));
    }

    @Test
    public void clearingForgetsEveryHolder() {
        ArrivalTicketCounts<String> counts = new ArrivalTicketCounts<>();
        counts.hold("nether", 7L);
        counts.clear();

        assertTrue(counts.hold("nether", 7L));
    }
}
