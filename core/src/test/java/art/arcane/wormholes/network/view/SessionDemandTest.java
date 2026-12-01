package art.arcane.wormholes.network.view;

import art.arcane.optics.math.BlockBox;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import art.arcane.wormholes.network.WireMessage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class SessionDemandTest {
    private static final Box AREA = new Box(10.0D, 13.0D, 64.0D, 68.0D, 20.0D, 21.0D);
    private static final ViewCaptureBounds.Options PORTAL = new ViewCaptureBounds.Options(64, 12, 0.75D, -64, 320);

    @Test
    void subscribersUnionToTheWidestSideReachAndMesh() {
        assertEquals(new SessionDemand(96, ViewSide.BOTH, 204),
            SessionDemand.union(List.of(new SessionDemand(0, ViewSide.FRONT, 51), new SessionDemand(96, ViewSide.BACK, 204))));
        assertEquals(new SessionDemand(0, ViewSide.BACK, 51), SessionDemand.union(List.of(new SessionDemand(0, ViewSide.BACK, 51))));
        assertEquals(SessionDemand.FULL, SessionDemand.union(List.of()));
        assertEquals(new SessionDemand(160, ViewSide.FRONT, 255), new SessionDemand(512, ViewSide.FRONT, 255).capMesh(160));
    }

    @Test
    void peerWithoutDemandGetsBothSidesAtFullReach() {
        assertEquals(SessionDemand.FULL, SessionDemand.of(0, null));
        assertEquals(new SessionDemand(128, ViewSide.BOTH, WireMessage.ViewDemand.FULL_REACH), SessionDemand.of(128, null));
        assertEquals(new SessionDemand(0, ViewSide.FRONT, 51), SessionDemand.of(0, new WireMessage.ViewDemand(ViewSide.FRONT, 51)));
        assertEquals(new SessionDemand(0, ViewSide.BOTH, 1), new SessionDemand(0, null, -4));
    }

    @Test
    void fullDemandServesTheUnclippedPortalBox() {
        for (Face normal : Face.values()) {
            assertEquals(ViewCaptureBounds.compute(AREA, normal, PORTAL), ViewCaptureBounds.served(AREA, normal, SessionDemand.FULL, PORTAL));
        }
    }

    @Test
    void sideAndReachCutTheApertureBox() {
        for (Face normal : Face.values()) {
            BlockBox full = ViewCaptureBounds.served(AREA, normal, SessionDemand.FULL, PORTAL);
            for (ViewSide side : new ViewSide[]{ViewSide.FRONT, ViewSide.BACK}) {
                BlockBox cut = ViewCaptureBounds.served(AREA, normal, new SessionDemand(0, side, 255), PORTAL);
                assertEquals(ViewCaptureBounds.clip(full, AREA, normal, side, ViewCaptureBounds.SIDE_MARGIN_BLOCKS), cut);
                assertTrue(cut.cells() < full.cells(), normal + " " + side);
            }
            BlockBox shallow = ViewCaptureBounds.served(AREA, normal, new SessionDemand(0, ViewSide.BOTH, 51), PORTAL);
            assertEquals(ViewCaptureBounds.compute(AREA, normal, new ViewCaptureBounds.Options(16, 12, 0.75D, -64, 320)), shallow,
                normal.name());
        }
    }

    @Test
    void meshDemandServesTheMeshCubeCutToTheSide() {
        BlockBox cube = ViewCaptureBounds.computeMesh(AREA, 96, -64, 320);
        assertEquals(cube, ViewCaptureBounds.served(AREA, Face.S, new SessionDemand(96, ViewSide.BOTH, 51), PORTAL));
        assertEquals(ViewCaptureBounds.clip(cube, AREA, Face.S, ViewSide.BACK, ViewCaptureBounds.SIDE_MARGIN_BLOCKS),
            ViewCaptureBounds.served(AREA, Face.S, new SessionDemand(96, ViewSide.BACK, 255), PORTAL));
    }
}
