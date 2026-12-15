package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.wormholes.modded.client.ClientPortal;
import art.arcane.wormholes.modded.client.ClientViewSession;
import net.minecraft.client.multiplayer.ClientLevel;

import java.util.Collection;
import java.util.List;

/** Only the links between stationary mirrors are reusable. Selection still runs for every eye and frame. */
final class MirrorLayout {
    private final Entry[] entries;
    private final boolean recursion;

    private MirrorLayout(Entry[] entries, boolean recursion) {
        this.entries = entries;
        this.recursion = recursion;
    }

    static MirrorLayout capture(ClientLevel level, ClientViewSession session, boolean recursion,
                                Collection<ClientPortal> portals, List<PortalView> roots) {
        if (roots.isEmpty()) return null;
        for (PortalView root : roots) {
            if (root.kind() != PortalView.Kind.MIRROR || root.opening().active()) return null;
        }
        for (ClientPortal portal : portals) {
            if (!portal.geometry().mirror() || session.affine(portal.portalKey()) != null
                || !portal.nested() && !session.matchesSource(portal.portalKey(), level)) return null;
        }
        Entry[] entries = new Entry[portals.size()];
        int i = 0;
        for (ClientPortal portal : portals) {
            entries[i++] = new Entry(portal, portal.geometry(), portal.coating(), portal.style(), session.environment(portal.portalKey()));
        }
        return new MirrorLayout(entries, recursion);
    }

    boolean matches(ClientLevel level, ClientViewSession session, boolean recursive, Collection<ClientPortal> portals) {
        if (recursion != recursive || entries.length != portals.size()) return false;
        int i = 0;
        for (ClientPortal portal : portals) {
            Entry entry = entries[i++];
            if (entry.portal != portal || entry.geometry != portal.geometry() || entry.coating != portal.coating()
                || entry.style != portal.style() || portal.openingFrame().active() || session.affine(portal.portalKey()) != null
                || !portal.nested() && !session.matchesSource(portal.portalKey(), level)
                || !entry.sameDestination(session.environment(portal.portalKey()))) {
                return false;
            }
        }
        return true;
    }

    private record Entry(ClientPortal portal, ApertureDescriptor geometry, ApertureCoating coating,
                         ViewStyle style, EnvironmentState environment) {
        // Time, fog and light change independently of the reflection transform.
        boolean sameDestination(EnvironmentState current) {
            return environment == current || environment != null && current != null
                && environment.scale() == current.scale() && environment.transform().equals(current.transform())
                && environment.world().dimensionKey().equals(current.world().dimensionKey());
        }
    }
}
