package art.arcane.wormholes.modded.client;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ViewBobDampingTest {
    private static final double TIME_CONSTANT = 0.15D;

    private final ViewBobDamping damping = new ViewBobDamping();

    @Test
    public void bobbingFadesFromFreeToStillOnTheWayToAnOpening() {
        assertEquals(1.0D, damping.factor(), 0.0D);
        damping.update(2.5D, 0.0D);
        assertEquals(1.0D, damping.factor(), 0.0D);
        damping.update(1.625D, 0.0D);
        assertEquals(0.5D, damping.factor(), 1.0E-9D);
        damping.update(0.75D, 0.0D);
        assertEquals(0.0D, damping.factor(), 0.0D);
        damping.update(0.0D, 0.0D);
        assertEquals(0.0D, damping.factor(), 0.0D);
    }

    @Test
    public void recoveryTakesTheSameTimeAtAnyFrameRate() {
        double expected = 1.0D - Math.exp(-0.2D / TIME_CONSTANT);
        assertEquals(expected, recovered(6, 1.0D / 30.0D), 1.0E-9D);
        assertEquals(expected, recovered(48, 1.0D / 240.0D), 1.0E-9D);
    }

    @Test
    public void aLongFrameRecoversNoMoreThanATenthOfASecond() {
        assertEquals(1.0D - Math.exp(-0.1D / TIME_CONSTANT), recovered(1, 5.0D), 1.0E-9D);
        assertEquals(0.0D, recovered(1, -1.0D), 0.0D);
    }

    @Test
    public void recoverySettlesOnTheWholeMovement() {
        assertTrue(recovered(10, 0.1D) < 1.0D);
        assertEquals(1.0D, recovered(11, 0.1D), 0.0D);
    }

    @Test
    public void resetGivesTheWholeMovementBack() {
        damping.update(0.0D, 0.0D);
        damping.reset();
        assertEquals(1.0D, damping.factor(), 0.0D);
    }

    private double recovered(int frames, double seconds) {
        damping.update(0.0D, 0.0D);
        for (int frame = 0; frame < frames; frame++) {
            damping.update(Double.POSITIVE_INFINITY, seconds);
        }
        return damping.factor();
    }
}
