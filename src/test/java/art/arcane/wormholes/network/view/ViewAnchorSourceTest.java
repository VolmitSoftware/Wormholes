package art.arcane.wormholes.network.view;

import art.arcane.optics.math.BlockBox;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.portal.ILocalPortal;
import art.arcane.wormholes.portal.PortalStructure;
import art.arcane.wormholes.portal.ProjectionRenderMode;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class ViewAnchorSourceTest {
    @Test
    void shiftedAnchorKeepsTheApertureShapeAndStandsItOnTheFeetPosition() {
        World portalWorld = mock(World.class);
        World lastWorld = mock(World.class);
        when(lastWorld.getUID()).thenReturn(UUID.randomUUID());
        ILocalPortal portal = mock(ILocalPortal.class);
        PortalStructure structure = mock(PortalStructure.class);
        UUID portalId = UUID.randomUUID();
        when(portal.getId()).thenReturn(portalId);
        when(portal.getStructure()).thenReturn(structure);
        when(structure.getWorld()).thenReturn(portalWorld);
        when(structure.getArea()).thenReturn(new Box(10.0D, 13.0D, 64.0D, 68.0D, 20.0D, 21.0D));
        when(portal.getOrigin()).thenReturn(new Vec3d(11.5D, 66.0D, 20.5D));
        UUID viewId = UUID.randomUUID();

        ViewAnchorSource source = ViewAnchorSource.shifted(viewId, portal, new Location(lastWorld, -300.7D, 91.0D, 512.2D));

        assertEquals(viewId, source.id());
        assertSame(lastWorld, source.world());
        assertEquals(new Vec3d(-300.5D, 93.0D, 512.5D), source.origin());
        assertEquals(91.0D, Math.min(source.area().getYa(), source.area().getYb()));
        assertEquals(3.0D, source.area().sizeX());
        assertEquals(4.0D, source.area().sizeY());

        ViewSession session = new ViewSession(viewId, portalId, lastWorld, BlockBox.spanning(0, 64, 0, 0, 64, 0),
            ProjectionRenderMode.PANOPTIC, 0, 0, source.origin().x(), source.origin().y(), source.origin().z());
        assertTrue(session.personal());
        assertTrue(source.matches(session));
        assertFalse(ViewAnchorSource.shifted(viewId, portal, new Location(lastWorld, 0.0D, 70.0D, 0.0D)).matches(session));
        assertEquals(portalId, ViewAnchorSource.portal(portal).id());
    }
}
