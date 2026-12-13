package art.arcane.wormholes.modded.client;

import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ArrivalFacingTest {
    private static final Matrix4f PROJECTION = new Matrix4f().perspective((float) Math.toRadians(70.0D), 16.0F / 9.0F, 0.05F, 1024.0F);

    @Test
    public void anArrivalLookingTheSameWayKeepsTheCameraFrustum() {
        Quaternionf rotation = ArrivalFacing.rotation(30.0F, 10.0F);
        Matrix4f camera = new Matrix4f(PROJECTION).rotate(new Quaternionf(rotation).conjugate());

        Matrix4f facing = ArrivalFacing.matrix(camera, rotation, 30.0F, 10.0F);

        assertTrue(facing.equals(camera, 1.0E-5F));
    }

    @Test
    public void theFrustumTurnsWithTheArrivalLook() {
        Quaternionf south = ArrivalFacing.rotation(0.0F, 0.0F);
        Matrix4f camera = new Matrix4f(PROJECTION).rotate(new Quaternionf(south).conjugate());
        FrustumIntersection lookingSouth = new FrustumIntersection(camera);
        FrustumIntersection lookingNorth = new FrustumIntersection(ArrivalFacing.matrix(camera, south, 180.0F, 0.0F));

        assertTrue(lookingSouth.testPoint(0.0F, 0.0F, 50.0F));
        assertFalse(lookingSouth.testPoint(0.0F, 0.0F, -50.0F));
        assertTrue(lookingNorth.testPoint(0.0F, 0.0F, -50.0F));
        assertFalse(lookingNorth.testPoint(0.0F, 0.0F, 50.0F));
    }
}
