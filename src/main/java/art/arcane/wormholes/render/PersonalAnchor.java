package art.arcane.wormholes.render;

import art.arcane.optics.frame.Frame;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.portal.IPortal;
import art.arcane.wormholes.portal.RemotePortal;

import java.util.UUID;

/** A remote exit portal as one viewer sees it: same frame, moved to that viewer's last location on the peer. */
final class PersonalAnchor implements IPortal {
    private final RemotePortal exit;
    private final UUID viewId;
    private final Vec3d origin;

    PersonalAnchor(RemotePortal exit, UUID viewId, Vec3d origin) {
        this.exit = exit;
        this.viewId = viewId;
        this.origin = origin;
    }

    boolean matches(RemotePortal exit, UUID viewId, double x, double y, double z) {
        return this.exit == exit && this.viewId.equals(viewId) && origin.x() == x && origin.y() == y && origin.z() == z;
    }

    @Override
    public Face getDirection() {
        return exit.getDirection();
    }

    @Override
    public Frame getFrame() {
        return exit.getFrame();
    }

    @Override
    public UUID getId() {
        return viewId;
    }

    @Override
    public String getName() {
        return exit.getName();
    }

    @Override
    public void setName(String name) {
        throw new UnsupportedOperationException("a personal anchor has no name of its own");
    }

    @Override
    public boolean isRemote() {
        return true;
    }

    @Override
    public Vec3d getOrigin() {
        return origin;
    }
}
