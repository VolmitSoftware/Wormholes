package art.arcane.wormholes.modded;

import art.arcane.optics.aperture.ApertureCells;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.math.BlockBox;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.CellKeys;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.config.WormholesSettings;
import art.arcane.wormholes.config.toml.MainConfig;
import art.arcane.wormholes.config.toml.NetworkConfig;
import art.arcane.wormholes.config.toml.ProjectionConfig;
import art.arcane.wormholes.config.toml.RenderConfig;
import art.arcane.wormholes.network.NetworkManager;
import art.arcane.wormholes.network.WireCapability;
import art.arcane.wormholes.network.WireMessage;
import art.arcane.wormholes.network.replication.ChunkReplicationManager;
import art.arcane.wormholes.network.replication.ReplicationStreamKey;
import art.arcane.wormholes.network.view.SessionDemand;
import art.arcane.wormholes.network.view.ViewCaptureBounds;
import art.arcane.wormholes.network.view.ViewSide;
import art.arcane.wormholes.portal.ProjectionRenderMode;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.Level;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class MinecraftViewServerDemandTest extends MinecraftTestBase {
    private static final String HUB = "hub";
    private static final String OLD_HUB = "old-hub";
    private static final UUID PORTAL_ID = UUID.fromString("00000000-0000-0000-0000-000000000301");
    private static final Box AREA = new Box(10.0D, 13.0D, 64.0D, 68.0D, 20.0D, 21.0D);
    private static final Face NORMAL = Face.S;

    private final ProjectionConfig projection = new ProjectionConfig();
    private NetworkManager network;
    private ChunkReplicationManager replication;
    private MinecraftViewServer server;

    @Before
    public void start() {
        WormholesModRuntime runtime = mock(WormholesModRuntime.class);
        WormholesModConfiguration configuration = mock(WormholesModConfiguration.class);
        MinecraftServer minecraft = mock(MinecraftServer.class);
        PlayerList players = mock(PlayerList.class);
        MinecraftPortalRegistry registry = mock(MinecraftPortalRegistry.class);
        ServerLevel level = mock(ServerLevel.class);
        MinecraftPortal portal = mock(MinecraftPortal.class);
        ApertureCells geometry = new ApertureCells();
        geometry.setArea(AREA);
        network = mock(NetworkManager.class);
        replication = mock(ChunkReplicationManager.class);
        when(runtime.server()).thenReturn(minecraft);
        when(runtime.configuration()).thenReturn(configuration);
        when(runtime.portals()).thenReturn(registry);
        when(configuration.settings()).thenReturn(new WormholesSettings(new MainConfig(), projection, new RenderConfig(), new NetworkConfig()));
        when(minecraft.getPlayerList()).thenReturn(players);
        when(players.getViewDistance()).thenReturn(10);
        when(registry.get(PORTAL_ID)).thenReturn(portal);
        when(registry.resolveLevel(portal)).thenReturn(level);
        when(level.dimension()).thenReturn(Level.OVERWORLD);
        when(level.getMinY()).thenReturn(-64);
        when(level.getMaxY()).thenReturn(319);
        when(level.getMinSectionY()).thenReturn(-4);
        when(level.getMaxSectionY()).thenReturn(19);
        when(portal.getId()).thenReturn(PORTAL_ID);
        when(portal.getOrigin()).thenReturn(new Vec3d(11.5D, 64.0D, 20.5D));
        when(portal.getGeometry()).thenReturn(geometry);
        when(portal.getFrame()).thenReturn(Frame.canonical(NORMAL));
        when(portal.getRenderMode()).thenReturn(ProjectionRenderMode.VENTICULAR);
        when(portal.getNetworkViewDepth()).thenReturn(64);
        when(portal.getNetworkViewLateralPad()).thenReturn(12);
        when(portal.getNetworkViewEntityIntervalTicks()).thenReturn(10);
        when(network.getReplicationManager()).thenReturn(replication);
        when(network.activeConfig()).thenReturn(new NetworkConfig());
        when(network.peerSupports(eq(HUB), any(WireCapability.class))).thenReturn(true);
        when(network.peerSupports(eq(OLD_HUB), any(WireCapability.class))).thenReturn(false);
        server = new MinecraftViewServer(runtime, network);
    }

    @After
    public void stop() {
        server.close();
    }

    @Test
    public void sessionStreamsOnlyTheSideAndReachTheHubAsksFor() {
        SessionDemand front = SessionDemand.of(0, new WireMessage.ViewDemand(ViewSide.FRONT, 255));
        server.subscribe(HUB, PORTAL_ID, front);
        assertEquals(served(front), announcedBox(HUB));
        assertEquals(columns(served(front)), subscribedColumns(HUB));

        clearInvocations(network, replication);
        SessionDemand shallowBack = SessionDemand.of(0, new WireMessage.ViewDemand(ViewSide.BACK, 51));
        server.subscribe(HUB, PORTAL_ID, shallowBack);
        verify(replication).unsubscribeAll(eq(HUB), any(UUID.class), anyList());
        assertEquals(served(shallowBack), announcedBox(HUB));
        assertEquals(columns(served(shallowBack)), subscribedColumns(HUB));
        assertNotEquals(served(front), served(shallowBack));
    }

    @Test
    public void peerWithoutDemandWidensTheSharedSessionUntilItLeaves() {
        SessionDemand front = SessionDemand.of(0, new WireMessage.ViewDemand(ViewSide.FRONT, 255));
        server.subscribe(HUB, PORTAL_ID, front);
        clearInvocations(network, replication);

        server.subscribe(OLD_HUB, PORTAL_ID, SessionDemand.of(0, null));
        BlockBox full = served(SessionDemand.FULL);
        assertEquals(full, announcedBox(HUB));
        assertEquals(columns(full), subscribedColumns(OLD_HUB));
        assertNull(announcedBox(OLD_HUB));

        clearInvocations(network, replication);
        server.unsubscribe(OLD_HUB, PORTAL_ID);
        assertEquals(served(front), announcedBox(HUB));
        assertEquals(columns(served(front)), subscribedColumns(HUB));
        verify(replication, never()).subscribe(eq(OLD_HUB), any(UUID.class), any(UUID.class), any(ReplicationStreamKey.class));
    }

    private BlockBox served(SessionDemand demand) {
        return ViewCaptureBounds.served(AREA, NORMAL, demand, new ViewCaptureBounds.Options(64, 12, projection.aperturePaddingBlocks, -64, 320));
    }

    private BlockBox announcedBox(String peer) {
        ArgumentCaptor<WireMessage> sent = ArgumentCaptor.forClass(WireMessage.class);
        verify(network, atLeastOnce()).send(eq(peer), sent.capture());
        BlockBox box = null;
        for (WireMessage message : sent.getAllValues()) {
            if (message instanceof WireMessage.ViewAnchor anchor && anchor.viewId().equals(PORTAL_ID)) {
                box = anchor.box();
            }
        }
        return box;
    }

    private Set<Long> subscribedColumns(String peer) {
        ArgumentCaptor<ReplicationStreamKey> streams = ArgumentCaptor.forClass(ReplicationStreamKey.class);
        verify(replication, atLeastOnce()).subscribe(eq(peer), any(UUID.class), any(UUID.class), streams.capture());
        Set<Long> columns = new HashSet<>();
        for (ReplicationStreamKey stream : streams.getAllValues()) {
            columns.add(stream.chunkKey());
        }
        return columns;
    }

    private static Set<Long> columns(BlockBox box) {
        Set<Long> columns = new HashSet<>();
        for (int x = box.minX() >> 4; x <= box.maxX() >> 4; x++) {
            for (int z = box.minZ() >> 4; z <= box.maxZ() >> 4; z++) {
                columns.add(CellKeys.chunkKey(x, z));
            }
        }
        return columns;
    }
}
