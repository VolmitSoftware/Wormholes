package art.arcane.wormholes.modded.seamless;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class HandoverLeasesTest {
    @Test
    public void heldLeasesAreReleasedOnlyOnceTheirHandoverEnds() {
        List<String> released = new ArrayList<>();
        HandoverLeases<String> leases = new HandoverLeases<>(released::add);
        leases.hold(List.of("first-a", "first-b"), 40L);
        leases.hold(List.of("second"), 60L);

        leases.expire(39L);
        assertEquals(List.of(), released);
        leases.expire(40L);
        assertEquals(List.of("first-a", "first-b"), released);
        leases.expire(59L);
        assertEquals(List.of("first-a", "first-b"), released);
        leases.expire(60L);
        assertEquals(List.of("first-a", "first-b", "second"), released);
    }

    @Test
    public void closingReleasesEveryLeaseStillHeld() {
        List<String> released = new ArrayList<>();
        HandoverLeases<String> leases = new HandoverLeases<>(released::add);
        leases.hold(List.of("early"), 10L);
        leases.hold(List.of("late"), 50L);

        leases.expire(10L);
        leases.close();
        leases.close();

        assertEquals(List.of("early", "late"), released);
    }
}
