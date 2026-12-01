package art.arcane.optics.gravity;

import art.arcane.optics.crossing.GravityEase;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.GravityRotations;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class GravityWireTest {
    @Test
    public void payloadRoundTripsFrameEaseAndFlags() {
        GravityEase ease = new GravityEase(GravityRotations.frame(16), GravityRotations.frame(4), 12_345L, 8);

        GravityWire.Message message = GravityWire.decode(GravityWire.encode(77, ease, GravityRuntime.KEEP_LOOK));

        assertEquals(77, message.entityId());
        assertEquals(ease, message.ease());
        assertEquals(GravityRuntime.KEEP_LOOK, message.flags());
    }

    @Test
    public void newerProtocolsAreDropped() {
        byte[] data = GravityWire.encode(1, GravityEase.settled(GravityFrame.WORLD), 0);
        data[0] = (byte) (GravityWire.PROTOCOL + 1);

        assertNull(GravityWire.decode(data));
    }
}
