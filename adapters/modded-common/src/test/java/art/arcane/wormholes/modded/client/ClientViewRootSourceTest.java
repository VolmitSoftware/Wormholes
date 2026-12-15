package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.transform.Affine;
import art.arcane.optics.transform.Quaternion;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.network.client.ClientViewExtensions;
import art.arcane.wormholes.network.client.FxMessage;
import art.arcane.wormholes.network.client.RootSource;
import art.arcane.wormholes.network.client.RootSourceExtension;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.util.List;
import java.util.function.IntFunction;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.AdditionalMatchers.eq;

public class ClientViewRootSourceTest extends MinecraftTestBase {
    @Test
    public void anExistingDustEmitterFollowsTheLatestRenderedPlacement() {
        var world = mock(ClientSceneWorld.class);
        var geometry = ClientViewHarness.geometry();
        var portal = new ClientPortal(7, geometry, 1, 0);
        var base = PortalPose.of(geometry);
        var sample = new java.util.concurrent.atomic.AtomicReference<ViewStreamMessage.PortalAffine>();
        var fx = new ClientFxRunner(world, key -> sample.get());
        Vec3d point = base.point(.25, .75);
        var dust = new FxMessage.FxEmitter(FxMessage.FxKind.RIM_DUST, "", point.x(), point.y(), point.z(), 255, 1, 1, 1);
        fx.apply(new FxMessage.Fx(7, List.of(dust)), key -> portal, true);
        for (int i = 1; i <= 8; i++) {
            var pose = new PortalPose(new Vec3d(i, 65, -427), Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, 41 * i), 3, 3);
            sample.set(new ViewStreamMessage.PortalAffine(7, i, pose.affine(), pose.toward(base, 1), geometry.shape()));
            fx.tick(key -> portal);
            Vec3d expected = pose.point(.25, .75);
            verify(world).dust(eq(expected.x(), 1e-8), eq(expected.y(), 1e-8), eq(expected.z(), 1e-8),
                org.mockito.ArgumentMatchers.eq(255), org.mockito.ArgumentMatchers.eq(1f));
        }
    }

    @Test
    public void returningToAnOpenDoorDoesNotReplayTheRevealButClosingStillRearmsIt() throws Exception {
        var session = session(ViewStreamCapability.ALL);
        var sink = mock(ClientViewSession.Sink.class);
        String home = "minecraft:overworld";
        session.bindSourceWorld(home);
        show(session, sink, 7, home);
        assertTrue(session.portal(7).openingFrame().active());
        for (int key = 8; key < 28; key++) {
            session.bindSourceWorld("minecraft:the_nether");
            if (key % 2 == 0) {
                session.handle(new ViewStreamMessage.PortalDrop(key - 1), sink);
            } else {
                session.handle(new ViewStreamMessage.SessionReset(ViewStreamMessage.ResetReason.DIMENSION), sink);
            }
            session.bindSourceWorld(home);
            show(session, sink, key, home);
            assertFalse(session.portal(key).openingFrame().active());
        }
        session.handle(new ViewStreamMessage.PortalDrop(27), sink);
        show(session, sink, 28, home);
        assertTrue(session.portal(28).openingFrame().active());
    }

    @Test
    public void openingHistoryDistinguishesDimensionsAndDoesNotSurviveDisconnect() throws Exception {
        var session = session(ViewStreamCapability.ALL);
        var sink = mock(ClientViewSession.Sink.class);
        show(session, sink, 1, "minecraft:overworld");
        show(session, sink, 2, "minecraft:the_nether");
        assertTrue(session.portal(2).openingFrame().active());
        session.clearPortals();
        show(session, sink, 1, "minecraft:overworld");
        assertTrue(session.portal(1).openingFrame().active());
    }

    private static void show(ClientViewSession session, ClientViewSession.Sink sink, int key, String world) throws Exception {
        session.handle(new ViewStreamMessage.Portal(key, key, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), sink);
        source(session, sink, key, key, world);
    }

    @Test
    public void coincidentSurfacesInDifferentWorldsHaveIndependentTravelTransforms() throws Exception {
        var session = session(ViewStreamCapability.ALL);
        var sink = mock(ClientViewSession.Sink.class);
        show(session, sink, 7, "minecraft:overworld");
        show(session, sink, 9, "minecraft:the_nether");
        var geometry = ClientViewHarness.geometry();
        for (int key : new int[] {7, 9}) {
            session.handle(new ViewStreamMessage.PortalAffine(key, 1, Affine.translation(key, 0, 0), Affine.IDENTITY, geometry.shape()), sink);
        }
        assertEquals(7, session.affine(geometry, "minecraft:overworld").portalKey());
        assertEquals(9, session.affine(geometry, "minecraft:the_nether").portalKey());
        assertNull(session.affine(geometry, "minecraft:the_end"));
        session.handle(new ViewStreamMessage.PortalDrop(7), sink);
        assertNull(session.affine(geometry, "minecraft:overworld"));
        assertEquals(9, session.affine(geometry, "minecraft:the_nether").portalKey());
    }

    @Test
    public void lateFirstRootMetadataCannotAdoptTheCurrentDestination() throws Exception {
        ClientViewSession session = session(ViewStreamCapability.ALL);
        ClientViewSession.Sink sink = mock(ClientViewSession.Sink.class);
        session.bindSourceWorld("minecraft:the_nether");
        session.handle(new ViewStreamMessage.Portal(7, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), sink);
        assertFalse(session.matchesSource(7, nether()));
        assertNull(session.rootSourceWorld(7));
        source(session, sink, 7, 1, "minecraft:overworld");
        assertEquals("minecraft:overworld", session.rootSourceWorld(7));
        assertFalse(session.matchesSource(7, nether()));
        session.bindSourceWorld("minecraft:the_nether");
        assertEquals("minecraft:overworld", session.rootSourceWorld(7));
    }

    @Test
    public void descendantsInheritTheRootAndWaitForMatchingGeometryMetadata() throws Exception {
        ClientViewSession session = session(ViewStreamCapability.ALL);
        ClientViewSession.Sink sink = mock(ClientViewSession.Sink.class);
        session.handle(new ViewStreamMessage.Portal(7, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), sink);
        session.handle(new ViewStreamMessage.Portal(8, 1, ClientViewHarness.geometry().withParent(7), ApertureCoating.NONE, ViewStyle.NONE), sink);
        session.handle(new ViewStreamMessage.Portal(9, 1, ClientViewHarness.geometry().withParent(8), ApertureCoating.NONE, ViewStyle.NONE), sink);
        source(session, sink, 7, 1, "minecraft:the_nether");
        assertTrue(session.matchesSource(9, nether()));
        session.handle(new ViewStreamMessage.Portal(7, 2, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), sink);
        assertNull(session.rootSourceWorld(9));
        source(session, sink, 7, 1, "minecraft:the_nether");
        assertNull(session.rootSourceWorld(9));
        source(session, sink, 7, 2, "minecraft:the_nether");
        assertTrue(session.matchesSource(8, nether()));
        assertTrue(session.matchesSource(9, nether()));
    }

    @Test
    public void rootDropAndResetRemoveOwnershipAndDelayedMetadataIsIgnored() throws Exception {
        ClientViewSession session = session(ViewStreamCapability.ALL);
        ClientViewSession.Sink sink = mock(ClientViewSession.Sink.class);
        session.handle(new ViewStreamMessage.Portal(7, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), sink);
        source(session, sink, 7, 1, "minecraft:the_nether");
        session.handle(new ViewStreamMessage.PortalDrop(7), sink);
        source(session, sink, 7, 1, "minecraft:the_nether");
        assertNull(session.rootSourceWorld(7));
        session.handle(new ViewStreamMessage.Portal(7, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), sink);
        assertNull(session.rootSourceWorld(7));
        source(session, sink, 7, 1, "minecraft:overworld");
        session.handle(new ViewStreamMessage.SessionReset(ViewStreamMessage.ResetReason.DIMENSION), sink);
        assertNull(session.rootSourceWorld(7));
    }

    @Test
    public void sourceCannotChangeWithinTheSameRootLifetimeOrBindToAChild() throws Exception {
        ClientViewSession session = session(ViewStreamCapability.ALL);
        ClientViewSession.Sink sink = mock(ClientViewSession.Sink.class);
        session.handle(new ViewStreamMessage.Portal(7, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), sink);
        source(session, sink, 7, 1, "minecraft:overworld");
        assertThrows(ViewStreamProtocolException.class, () -> source(session, sink, 7, 1, "minecraft:the_nether"));
        assertEquals("minecraft:overworld", session.rootSourceWorld(7));
        session.handle(new ViewStreamMessage.Portal(8, 1, ClientViewHarness.geometry().withParent(7), ApertureCoating.NONE, ViewStyle.NONE), sink);
        assertThrows(ViewStreamProtocolException.class, () -> source(session, sink, 8, 1, "minecraft:the_nether"));
    }

    @Test
    public void ordinaryPaperFallbackKeepsRootsLocalAcrossAttachmentAndAllowsNewDestinationRoots() throws Exception {
        ClientViewSession session = session(ViewStreamCapability.ALL & ~ClientViewExtensions.ROOT_SOURCE);
        ClientViewSession.Sink sink = mock(ClientViewSession.Sink.class);
        session.bindSourceWorld("minecraft:overworld");
        session.handle(new ViewStreamMessage.Portal(7, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), sink);
        session.bindSourceWorld("minecraft:the_nether");
        session.handle(new ViewStreamMessage.Portal(8, 1, ClientViewHarness.geometry().withParent(7), ApertureCoating.NONE, ViewStyle.NONE), sink);
        session.handle(new ViewStreamMessage.Portal(9, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), sink);
        assertEquals("minecraft:overworld", session.rootSourceWorld(8));
        assertFalse(session.matchesSource(7, nether()));
        assertTrue(session.matchesSource(9, nether()));
        assertThrows(ViewStreamProtocolException.class, () -> source(session, sink, 9, 1, "minecraft:the_nether"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void projectedEntityAndEffectLookupRejectsPromotionBeforeTheAttachmentTick() throws Exception {
        ClientViewSession session = session(ViewStreamCapability.ALL);
        ClientViewSession.Sink sink = mock(ClientViewSession.Sink.class);
        session.handle(new ViewStreamMessage.Portal(7, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), sink);
        source(session, sink, 7, 1, "minecraft:the_nether");
        ClientViewTick tick = new ClientViewTick(session, new ClientViewReceiver(session), session.config(), new ClientViewStats());
        ClientLevel owner = nether();
        Field levelField = ClientViewTick.class.getDeclaredField("sourceLevel");
        levelField.setAccessible(true);
        levelField.set(tick, owner);
        Field portalsField = ClientViewTick.class.getDeclaredField("portals");
        portalsField.setAccessible(true);
        IntFunction<ClientPortal> lookup = (IntFunction<ClientPortal>) portalsField.get(tick);
        Minecraft minecraft = mock(Minecraft.class);
        try (MockedStatic<Minecraft> game = mockStatic(Minecraft.class)) {
            game.when(Minecraft::getInstance).thenReturn(minecraft);
            minecraft.level = owner;
            assertEquals(session.portal(7), lookup.apply(7));
            minecraft.level = mock(ClientLevel.class);
            assertNull(lookup.apply(7));
            levelField.set(tick, minecraft.level);
            when(minecraft.level.dimension()).thenReturn(Level.OVERWORLD);
            assertNull(lookup.apply(7));
            assertEquals("minecraft:the_nether", session.rootSourceWorld(7));
        }
    }

    @Test
    public void positionalPortalEffectsWaitForTheirOwnerWhileWorldEffectsStillFire() {
        ClientSceneWorld world = mock(ClientSceneWorld.class);
        ClientFxRunner fx = new ClientFxRunner(world);
        FxMessage.FxEmitter dust = new FxMessage.FxEmitter(FxMessage.FxKind.RIM_DUST, "", 0, 64, 0, 0xFF0000, 1, 1, 1);
        FxMessage.FxEmitter sound = new FxMessage.FxEmitter(FxMessage.FxKind.SOUND, "minecraft:block.note_block.chime",
            0, 64, 0, 1, 1, 0, 0);
        fx.apply(new FxMessage.Fx(7, List.of(dust, sound)), key -> null, true);
        fx.tick(key -> null);
        verifyNoInteractions(world);
        assertEquals(1, fx.emitters(7));
        ClientPortal portal = mock(ClientPortal.class);
        fx.tick(key -> portal);
        assertEquals(1L, fx.fired());
        fx.apply(new FxMessage.Fx(FxMessage.WORLD_FX_KEY, List.of(sound)), key -> null, true);
        assertEquals(2L, fx.fired());
    }

    private static ClientViewSession session(long caps) {
        WormholesClientConfig config = new WormholesClientConfig();
        config.normalize();
        ClientViewSession session = new ClientViewSession(config, new ClientPalette(BuiltInRegistries.BLOCK), 1, "test");
        session.accept(new ViewStreamMessage.Accept(1, caps, 20, ViewStreamLimits.DEFAULT_MAX_FRAME_BYTES, 7L, 8));
        return session;
    }

    private static ClientLevel nether() {
        ClientLevel level = mock(ClientLevel.class);
        when(level.dimension()).thenReturn(Level.NETHER);
        return level;
    }

    private static void source(ClientViewSession session, ClientViewSession.Sink sink, int key, int revision, String world) throws Exception {
        session.handle(RootSourceExtension.INSTANCE.wrap(new RootSource(key, revision, world)), sink);
    }
}
