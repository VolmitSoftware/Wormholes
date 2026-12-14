package art.arcane.wormholes.network.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import art.arcane.optics.stream.ViewStreamCapability;
import org.junit.jupiter.api.Test;

final class RemoteViewOptionsTest {
    @Test
    void remoteViewBudgetsAreClamped() {
        RemoteViewOptions low = new RemoteViewOptions(true, 0, 0, 1);
        RemoteViewOptions high = new RemoteViewOptions(true, 99, 900, Integer.MAX_VALUE);

        assertEquals(1, low.routes());
        assertEquals(1, low.chunksPerTick());
        assertEquals(RemoteViewOptions.MIN_BYTES_PER_TICK, low.bytesPerTick());
        assertEquals(RemoteViewOptions.MAX_ROUTES, high.routes());
        assertEquals(RemoteViewOptions.MAX_CHUNKS_PER_TICK, high.chunksPerTick());
        assertEquals(RemoteViewOptions.MAX_BYTES_PER_TICK, high.bytesPerTick());
        assertEquals(new RemoteViewOptions(true, 2, 8, 192 * 1024), RemoteViewOptions.DEFAULT);
    }

    @Test
    void disabledRemoteViewWithholdsTheResidentCapabilities() {
        assertEquals(0L, RemoteViewOptions.DEFAULT.withheldCaps());
        assertEquals(ClientViewExtensions.REMOTE_VIEW | ClientViewExtensions.SEAMLESS_TRAVEL
            | ClientViewExtensions.PORTAL_USE | ClientViewExtensions.PORTAL_ACTION | ClientViewExtensions.PORTAL_EFFECTS | ClientViewExtensions.PORTAL_PICK,
            new RemoteViewOptions(false, 2, 8, 192 * 1024).withheldCaps());
    }

    @Test
    void travelPrerequisitesAreDeclaredByTheExtension() {
        long mesh = ViewStreamCapability.MESH_RENDER.mask();
        assertEquals(ClientViewExtensions.REMOTE_VIEW | ClientViewExtensions.SEAMLESS_TRAVEL
            | ClientViewExtensions.PORTAL_USE | ClientViewExtensions.PORTAL_ACTION | ClientViewExtensions.PORTAL_EFFECTS | ClientViewExtensions.PORTAL_PICK, TravelExtension.INSTANCE.capabilities());
        assertEquals(ClientViewExtensions.REMOTE_VIEW | ClientViewExtensions.ROOT_SOURCE | mesh, TravelExtension.INSTANCE.requires(ClientViewExtensions.SEAMLESS_TRAVEL));
        long travel = ClientViewExtensions.REMOTE_VIEW | ClientViewExtensions.ROOT_SOURCE | mesh | ClientViewExtensions.SEAMLESS_TRAVEL;
        assertEquals(travel, TravelExtension.INSTANCE.requires(ClientViewExtensions.PORTAL_USE));
        assertEquals(travel | ClientViewExtensions.PORTAL_USE, TravelExtension.INSTANCE.requires(ClientViewExtensions.PORTAL_ACTION));
        assertEquals(travel | ClientViewExtensions.PORTAL_USE | ClientViewExtensions.PORTAL_ACTION,
            TravelExtension.INSTANCE.requires(ClientViewExtensions.PORTAL_EFFECTS));
        assertEquals(0L, TravelExtension.INSTANCE.requires(ClientViewExtensions.REMOTE_VIEW));
    }
}
