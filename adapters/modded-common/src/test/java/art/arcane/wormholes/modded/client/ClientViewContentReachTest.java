package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.client.MeshPlan;
import art.arcane.optics.math.Face;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.wormholes.modded.MinecraftTestBase;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

public class ClientViewContentReachTest extends MinecraftTestBase {
    private static final ApertureDescriptor GEOMETRY = new ApertureDescriptor(0, 0, 0, Face.S.ordinal(), true, 0, false, 2, 2,
        new long[] {15L}, ShapeDescriptor.FULL, 0, 0, 1, 128, 0, 0, 0, 0, 0, 0, 0, -0.5D, 0, 1, List.of());

    @Test
    public void reachAppliesOnlyToTheMeshGenerationItNames() throws Exception {
        ClientViewSession session = session(ViewStreamCapability.of(ViewStreamCapability.MESH_RENDER, ViewStreamCapability.CONTENT_REACH));
        ClientViewSession.Sink sink = mock(ClientViewSession.Sink.class);
        session.handle(new ViewStreamMessage.Portal(1, 1, GEOMETRY, ApertureCoating.NONE, ViewStyle.NONE), sink);
        session.handle(begin(2), sink);
        assertEquals(Integer.MAX_VALUE, session.contentReach(1));
        session.handle(new ViewStreamMessage.ContentReach(1, 2, 48), sink);
        assertEquals(48, session.contentReach(1));

        session.handle(begin(3), sink);
        assertEquals(Integer.MAX_VALUE, session.contentReach(1));
        session.handle(new ViewStreamMessage.ContentReach(1, 2, 16), sink);
        assertEquals(Integer.MAX_VALUE, session.contentReach(1));
        session.handle(new ViewStreamMessage.ContentReach(1, 3, 96), sink);
        assertEquals(96, session.contentReach(1));

        session.handle(new ViewStreamMessage.PortalDrop(1), sink);
        assertEquals(Integer.MAX_VALUE, session.contentReach(1));
        session.handle(new ViewStreamMessage.ContentReach(1, 3, 32), sink);
        assertEquals(Integer.MAX_VALUE, session.contentReach(1));
    }

    @Test
    public void reachFromAServerThatDidNotNegotiateItIsAProtocolError() throws Exception {
        ClientViewSession session = session(ViewStreamCapability.MESH_RENDER.mask());
        ClientViewSession.Sink sink = mock(ClientViewSession.Sink.class);
        session.handle(new ViewStreamMessage.Portal(1, 1, GEOMETRY, ApertureCoating.NONE, ViewStyle.NONE), sink);
        session.handle(begin(2), sink);
        assertThrows(ViewStreamProtocolException.class, () -> session.handle(new ViewStreamMessage.ContentReach(1, 2, 48), sink));
        assertEquals(Integer.MAX_VALUE, session.contentReach(1));
    }

    @Test
    public void meshClientsAdvertiseTheReach() {
        assertTrue(ViewStreamCapability.CONTENT_REACH.in(session(ViewStreamCapability.MESH_RENDER.mask()).clientCapabilities()));
    }

    private static ViewStreamMessage.MeshBegin begin(int generation) {
        return new ViewStreamMessage.MeshBegin(1, generation, MeshPlan.bounds(GEOMETRY), MeshPlan.capacity(GEOMETRY), 0);
    }

    private static ClientViewSession session(long caps) {
        ClientViewSession session = new ClientViewSession(new WormholesClientConfig(), new ClientPalette(BuiltInRegistries.BLOCK), 1, "test");
        session.accept(new ViewStreamMessage.Accept(1, caps, 20, ViewStreamLimits.DEFAULT_MAX_FRAME_BYTES, 7L, 8));
        return session;
    }
}
