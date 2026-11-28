package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.stream.ViewStreamLimits;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.core.registries.BuiltInRegistries;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

public class ClientViewConnectionStatusTest extends MinecraftTestBase {
    @Test
    public void pendingAndUnansweredNegotiationAreDisconnectedUntilAccepted() {
        ClientViewSession session = session(new WormholesClientConfig());
        assertEquals(ClientViewSession.ConnectionStatus.DISCONNECTED, session.connectionStatus());
        session.offer(offer(ViewStreamLimits.WIRE_VERSION, 1));
        assertEquals(ClientViewSession.ConnectionStatus.DISCONNECTED, session.connectionStatus());
        session.unanswered();
        assertEquals(ClientViewSession.ConnectionStatus.DISCONNECTED, session.connectionStatus());
        session.accept(accept());
        assertEquals(ClientViewSession.ConnectionStatus.CONNECTED, session.connectionStatus());
    }

    @Test
    public void wireIncompatibilityShowsMismatchFromTheOfferWhileAnotherMinecraftVersionDoesNot() {
        ClientViewSession session = session(new WormholesClientConfig());
        session.offer(offer(ViewStreamLimits.WIRE_VERSION + 1, 1));
        assertEquals(ClientViewSession.ConnectionStatus.MISMATCH, session.connectionStatus());
        session.offer(offer(ViewStreamLimits.WIRE_VERSION, 2));
        assertEquals(ClientViewSession.ConnectionStatus.DISCONNECTED, session.connectionStatus());
        assertTrue(session.crossVersion());
    }

    @Test
    public void explicitMismatchDeclinesClearWhenAnotherNegotiationSucceeds() {
        ClientViewSession session = session(new WormholesClientConfig());
        session.offer(offer(ViewStreamLimits.WIRE_VERSION, 1));
        session.decline(new ViewStreamMessage.Decline(ViewStreamMessage.DeclineReason.WIRE_MISMATCH));
        assertEquals(ClientViewSession.ConnectionStatus.MISMATCH, session.connectionStatus());
        session.offer(offer(ViewStreamLimits.WIRE_VERSION, 1));
        assertEquals(ClientViewSession.ConnectionStatus.DISCONNECTED, session.connectionStatus());
        session.decline(new ViewStreamMessage.Decline(ViewStreamMessage.DeclineReason.DATA_VERSION_MISMATCH));
        assertEquals(ClientViewSession.ConnectionStatus.MISMATCH, session.connectionStatus());
        session.accept(accept());
        assertEquals(ClientViewSession.ConnectionStatus.CONNECTED, session.connectionStatus());
        session.abandon(mock(ClientViewSession.Sink.class));
        assertEquals(ClientViewSession.ConnectionStatus.DISCONNECTED, session.connectionStatus());
    }

    @Test
    public void disabledAndCapacityAreDisconnectedWhileArrivalOnlyCanConnect() {
        ClientViewSession session = session(new WormholesClientConfig());
        session.decline(new ViewStreamMessage.Decline(ViewStreamMessage.DeclineReason.DISABLED));
        assertEquals(ClientViewSession.ConnectionStatus.DISCONNECTED, session.connectionStatus());
        session.decline(new ViewStreamMessage.Decline(ViewStreamMessage.DeclineReason.CAPACITY));
        assertEquals(ClientViewSession.ConnectionStatus.DISCONNECTED, session.connectionStatus());
        WormholesClientConfig config = new WormholesClientConfig();
        config.renderer = "block-packets";
        ClientViewSession standard = session(config);
        standard.offer(offer(ViewStreamLimits.WIRE_VERSION, 1));
        standard.accept(accept());
        assertEquals(ClientViewSession.ConnectionStatus.CONNECTED, standard.connectionStatus());
    }

    @Test
    public void debugEntryShowsTheExactStatusWithWormholesBrandAndStatusColors() {
        assertLine(ClientViewSession.ConnectionStatus.CONNECTED, "Connected", ChatFormatting.GREEN);
        assertLine(ClientViewSession.ConnectionStatus.MISMATCH, "Mismatch", ChatFormatting.YELLOW);
        assertLine(ClientViewSession.ConnectionStatus.DISCONNECTED, "Disconnected", ChatFormatting.RED);
        DebugScreenDisplayer displayer = mock(DebugScreenDisplayer.class);
        List<String> lines = List.of(ClientViewSession.ConnectionStatus.CONNECTED.debugLine(), "second");
        ClientViewDebugEntry entry = new ClientViewDebugEntry(() -> lines);
        entry.display(displayer, null, null, null);
        verify(displayer).addToGroup(ClientViewDebugEntry.GROUP, lines);
    }

    private static void assertLine(ClientViewSession.ConnectionStatus status, String label, ChatFormatting color) {
        assertEquals("Wormholes: " + label, ChatFormatting.stripFormatting(status.debugLine()));
        assertEquals(ChatFormatting.GOLD + "Wormholes: " + color + label + ChatFormatting.RESET, status.debugLine());
    }

    private static ClientViewSession session(WormholesClientConfig config) {
        return new ClientViewSession(config, new ClientPalette(BuiltInRegistries.BLOCK), 1, "test");
    }

    private static ViewStreamMessage.Offer offer(int wire, int dataVersion) {
        return new ViewStreamMessage.Offer(wire, dataVersion, ViewStreamCapability.ALL, ViewStreamLimits.DEFAULT_MAX_FRAME_BYTES, 0L);
    }

    private static ViewStreamMessage.Accept accept() {
        return new ViewStreamMessage.Accept(1, ViewStreamCapability.ALL, ViewStreamLimits.DEFAULT_TICK_RATE,
            ViewStreamLimits.DEFAULT_MAX_FRAME_BYTES, 7L, 8);
    }
}
