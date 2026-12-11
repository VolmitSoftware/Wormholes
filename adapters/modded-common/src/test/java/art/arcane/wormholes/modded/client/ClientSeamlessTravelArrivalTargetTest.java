package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.math.Face;
import art.arcane.optics.shape.ShapeDescriptor;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ClientSeamlessTravelArrivalTargetTest {
    @Test
    public void theApertureInFrontOfTheEyeIsNearerThanACoplanarNeighbour() {
        ApertureDescriptor left = wall(0);
        ApertureDescriptor right = wall(4);
        double eyeX = 5.5D;
        double eyeY = 71.6D;
        double eyeZ = 23.0D;
        assertEquals(left.signedDistance(eyeX, eyeY, eyeZ), right.signedDistance(eyeX, eyeY, eyeZ), 0.0D);
        assertTrue(ClientSeamlessTravel.apertureDistance(right, eyeX, eyeY, eyeZ)
            < ClientSeamlessTravel.apertureDistance(left, eyeX, eyeY, eyeZ));
    }

    @Test
    public void anEyeInsideTheApertureAreaHasZeroDistance() {
        ApertureDescriptor aperture = wall(0);
        assertEquals(0.0D, ClientSeamlessTravel.apertureDistance(aperture, 1.0D, 71.5D, 20.5D), 0.0D);
    }

    private static ApertureDescriptor wall(int x) {
        return new ApertureDescriptor(x, 70, 20, Face.N.ordinal(), false, 0, false, 2, 3, new long[] {63L},
            ShapeDescriptor.FULL, 0.0F, 0.0F, 1.0F, 64, 0, 0, 0, 0, 0, 0, 0, 0.0D, 0, 11L, List.of());
    }
}
