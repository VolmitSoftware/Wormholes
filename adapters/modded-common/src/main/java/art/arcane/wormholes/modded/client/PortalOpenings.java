package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureDescriptor;

import java.util.LinkedHashSet;

/** A dimension change can replace all stream keys without closing any physical openings. */
final class PortalOpenings {
    private static final int MAX_REMEMBERED = 512;
    private final LinkedHashSet<Surface> open = new LinkedHashSet<>();

    void show(ClientPortal portal, String world) {
        if (portal.nested()) {
            return;
        }
        Surface surface = Surface.of(portal.geometry(), world);
        if (open.remove(surface)) {
            portal.alreadyOpen();
        }
        open.add(surface);
        if (open.size() > MAX_REMEMBERED) {
            open.remove(open.iterator().next());
        }
    }

    void close(ClientPortal portal, String world) {
        open.remove(Surface.of(portal.geometry(), world));
    }

    void clear() {
        open.clear();
    }

    // Viewing side, destination, stream key and revision can all change while a door stays open.
    private record Surface(String world, int x, int y, int z, int axis, int width, int height, int kind) {
        static Surface of(ApertureDescriptor geometry, String world) {
            return new Surface(world, geometry.originX(), geometry.originY(), geometry.originZ(),
                geometry.facingDirection().axisIndex(), geometry.apertureWidth(), geometry.apertureHeight(), geometry.kind());
        }
    }
}
