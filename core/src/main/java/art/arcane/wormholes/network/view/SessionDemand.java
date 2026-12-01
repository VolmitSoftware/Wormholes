package art.arcane.wormholes.network.view;

import art.arcane.wormholes.network.WireMessage;

import java.util.Collection;

/** What one subscriber asks a session for; a shared session serves the union of its subscribers. */
public record SessionDemand(int meshDistance, ViewSide side, int reach) {
    public static final SessionDemand FULL = new SessionDemand(0, ViewSide.BOTH, WireMessage.ViewDemand.FULL_REACH);

    public SessionDemand {
        side = side == null ? ViewSide.BOTH : side;
        reach = Math.clamp(reach, 1, WireMessage.ViewDemand.FULL_REACH);
    }

    /** A subscriber without VIEW_DEMAND sends no demand and gets both sides at full reach. */
    public static SessionDemand of(int meshDistance, WireMessage.ViewDemand demand) {
        WireMessage.ViewDemand wire = demand == null ? WireMessage.ViewDemand.FULL : demand;
        return new SessionDemand(meshDistance, wire.side(), wire.reach());
    }

    public SessionDemand capMesh(int maximum) {
        return new SessionDemand(Math.min(meshDistance, maximum), side, reach);
    }

    public static SessionDemand union(Collection<SessionDemand> demands) {
        int meshDistance = 0;
        ViewSide side = null;
        int reach = 1;
        for (SessionDemand demand : demands) {
            meshDistance = Math.max(meshDistance, demand.meshDistance);
            side = side == null ? demand.side : side.union(demand.side);
            reach = Math.max(reach, demand.reach);
        }
        return side == null ? FULL : new SessionDemand(meshDistance, side, reach);
    }
}
