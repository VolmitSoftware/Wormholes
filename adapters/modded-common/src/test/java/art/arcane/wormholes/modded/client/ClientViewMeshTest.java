package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.render.PortalEnvironmentTest;
import art.arcane.optics.client.MeshPlan;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.SectionBiomes;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.stream.Brick;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.math.BlockBox;
import art.arcane.optics.shape.ShapeDescriptor;
import net.minecraft.core.SectionPos;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ClientViewMeshTest extends MinecraftTestBase {
    @Test
    public void streamedSectionsAreAcknowledgedWithoutChangingWorldBlocks() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL);
        begin(harness);
        ViewStreamMessage.MeshSection update = new ViewStreamMessage.MeshSection(1, 1, 0, 4, 0, 1, 3, Brick.single(0, 3), SectionBiomes.NONE);
        harness.receive(update, 0);
        harness.tick(1.5, 65.5, 15.5);

        assertNotNull(harness.session.meshes().view(1).section(SectionPos.asLong(0, 4, 0)));
        assertTrue(harness.sent.contains(new ViewStreamMessage.MeshAck(1, 1, 0, 4, 0, 1)));
        assertEquals(0, harness.tick.applier().writes());
        assertEquals(0, harness.tick.overlay().size());
        assertEquals(0, harness.tick.protocolFailures());
    }

    @Test
    public void portalDropDiscardsSectionsAndIgnoresDelayedData() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL);
        begin(harness);
        harness.receive(new ViewStreamMessage.MeshSection(1, 1, 0, 4, 0, 1, 3, Brick.single(0, 3), SectionBiomes.NONE), 0);
        harness.tick(1.5, 65.5, 15.5);
        harness.receive(new ViewStreamMessage.PortalDrop(1), 0);
        harness.receive(new ViewStreamMessage.MeshSection(1, 1, 0, 4, 0, 2, 3, Brick.single(0, 3), SectionBiomes.NONE), 0);
        harness.tick(1.5, 65.5, 15.5);

        assertNull(harness.session.meshes().view(1));
        assertEquals(0, harness.session.meshes().bytes());
        assertEquals(0, harness.tick.protocolFailures());
    }

    @Test
    public void destinationAtmosphereKeepsAuthoritativeTimeAndWeatherWithoutAVoxelSweep() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL);
        begin(harness);
        harness.scene.weather(0.2F, 0.1F);
        harness.receive(new ViewStreamMessage.Atmosphere(1, 18000L, 0.8F, 0.5F,
            ViewStreamMessage.Atmosphere.withSkyDarken(ViewStreamMessage.Atmosphere.FLAG_TIME
                | ViewStreamMessage.Atmosphere.FLAG_WEATHER, 7)), 0);
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, 11.0D);
        assertTrue(harness.session.nativeSelected());
        assertTrue(harness.tick.atmosphere().holds(1));
        assertEquals(7, harness.tick.atmosphere().skyDarken(1));
        assertEquals(0, harness.tick.atmosphere().dominant());
        assertEquals(0.2F, harness.scene.rain, 0.0F);
        assertEquals(0.1F, harness.scene.thunder, 0.0F);
        assertEquals(1000L, harness.scene.clock);
        harness.scene.clock = 6000L;
        harness.scene.gameTime += 20L;
        harness.scene.weather(0.3F, 0.0F);
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, 11.0D);
        assertEquals(6000L, harness.scene.clock);
        assertEquals(0.3F, harness.scene.rain, 0.0F);
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, 30.0D);
        assertEquals(6000L, harness.scene.clock);
        assertEquals(0.3F, harness.scene.rain, 0.0F);
        harness.receive(new ViewStreamMessage.PortalDrop(1), 0);
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, 11.0D);
        assertEquals(0, harness.tick.atmosphere().dominant());
        assertEquals(6000L, harness.scene.clock);
    }

    @Test
    public void nativeLevelRebindingNeverCarriesADestinationNightSnapshotIntoTheActiveClock() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL);
        begin(harness);
        harness.receive(new ViewStreamMessage.Atmosphere(1, 18000L, 0.8F, 0.5F,
            ViewStreamMessage.Atmosphere.FLAG_TIME | ViewStreamMessage.Atmosphere.FLAG_WEATHER), 0);
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, 11.0D);
        ClientViewHarness.FakeScene destination = new ClientViewHarness.FakeScene();
        destination.clock = 12000L;
        destination.gameTime = 100L;
        harness.tick.detach();
        harness.tick.attach(new Object(), harness.surface, destination);
        harness.receive(new ViewStreamMessage.Atmosphere(1, 18000L, 0.8F, 0.5F,
            ViewStreamMessage.Atmosphere.FLAG_TIME | ViewStreamMessage.Atmosphere.FLAG_WEATHER), 0);
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, 11.0D);

        assertEquals(1000L, harness.scene.clock);
        assertEquals(12000L, destination.clock);
        assertEquals(0, harness.tick.atmosphere().dominant());
        destination.gameTime += 20L;
        destination.clock += 20L;
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, 11.0D);
        assertEquals(12020L, destination.clock);
    }

    @Test
    public void residentLimitRefusalCoversOnlyTheCurrentGenerationOnceAndKeepsNativeOwnership() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL);
        begin(harness);
        harness.receive(new ViewStreamMessage.Portal(2, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), 0);
        harness.receive(new ViewStreamMessage.MeshBegin(2, 1, new BlockBox(-16, 48, -16, 48, 48, 48), 27, 0), 0);
        harness.receive(new ViewStreamMessage.MeshBegin(1, 2, new BlockBox(-16, 48, -16, 48, 48, 48), 27, 0), 0);
        harness.tick(1.5, 65.5, 15.5);
        harness.session.refuseMesh(1, 1, harness.tick);
        assertNotNull(harness.session.meshes().view(1));
        assertTrue(harness.sent.stream().noneMatch(message -> message instanceof ViewStreamMessage.PlateRefused));
        harness.session.refuseMesh(1, 2, harness.tick);
        harness.session.refuseMesh(1, 2, harness.tick);
        assertNull(harness.session.meshes().view(1));
        assertNotNull(harness.session.portal(1));
        assertEquals(ClientViewSession.State.CLIENT_VIEW, harness.session.state());
        assertEquals(ClientViewSession.MeshFailure.RESIDENT_LIMIT, harness.session.meshFailure(1));
        assertNotNull(harness.session.meshes().view(2));
        assertEquals(1, harness.sent.stream().filter(message -> message.equals(new ViewStreamMessage.PlateRefused(1, 2))).count());
    }

    @Test
    public void residentLimitOverrunRetriesAtTheSameDistanceWithoutPacketProjection() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL);
        harness.receive(new ViewStreamMessage.Palette(List.of(new ViewStreamMessage.PaletteEntry(3, "minecraft:stone"))), 0);
        harness.receive(new ViewStreamMessage.Portal(1, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), 0);
        harness.receive(new ViewStreamMessage.MeshBegin(1, 1, new BlockBox(-16, 48, -16, 48, 48, 48), 1, 0), 0);
        harness.tick(1.5, 65.5, 15.5);
        double distance = harness.session.portal(1).geometry().depthBlocks();
        harness.receive(new ViewStreamMessage.MeshSection(1, 1, 0, 4, 0, 1, 3, Brick.single(0, 3), SectionBiomes.NONE), 0);
        harness.receive(new ViewStreamMessage.MeshSection(1, 1, 0, 3, 0, 1, 3, Brick.single(0, 3), SectionBiomes.NONE), 0);
        harness.tick(1.5, 65.5, 15.5);
        assertEquals(ClientViewSession.State.CLIENT_VIEW, harness.session.state());
        assertTrue(harness.session.nativeSelected());
        assertEquals(ClientViewSession.MeshFailure.RESIDENT_LIMIT, harness.session.meshFailure(1));
        assertEquals(distance, harness.session.portal(1).geometry().depthBlocks(), 0);
        assertEquals(0, harness.surface.changedCells());
        harness.receive(new ViewStreamMessage.MeshBegin(1, 2, new BlockBox(-16, 48, -16, 48, 48, 48), 27, 0), 0);
        harness.receive(new ViewStreamMessage.MeshSection(1, 2, 0, 4, 0, 1, 3, Brick.single(0, 3), SectionBiomes.NONE), 0);
        harness.tick(1.5, 65.5, 15.5);
        assertNull(harness.session.meshFailure(1));
        assertNotNull(harness.session.meshes().view(1).section(SectionPos.asLong(0, 4, 0)));
        assertTrue(harness.sent.contains(new ViewStreamMessage.MeshAck(1, 2, 0, 4, 0, 1)));
        assertEquals(distance, harness.session.portal(1).geometry().depthBlocks(), 0);
        assertEquals(0, harness.surface.changedCells());
    }

    @Test
    public void nativeMirrorsAndNestedGeometryWaitForMeshDataWithoutWritingWorldBlocks() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL);
        ApertureDescriptor child = mirror(List.of()).withParent(1);
        harness.receive(new ViewStreamMessage.Portal(1, 1, mirror(List.of(child)), ApertureCoating.NONE, ViewStyle.NONE), 0);
        for (int key = 2; key <= 17; key++) {
            harness.receive(new ViewStreamMessage.Portal(key, 1, child, ApertureCoating.NONE, ViewStyle.NONE), ViewStreamLimits.FLAG_LAST);
        }
        for (int tick = 0; tick < 4; tick++) {
            harness.tick(1.5, 65.5, 15.5);
        }
        assertEquals(17, harness.session.portals().size());
        assertNull(harness.session.meshes().view(1));
        assertEquals(0, harness.surface.changedCells());
        assertEquals(0, harness.surface.writes.size());
        assertEquals(0, harness.tick.applier().writes());
        assertEquals(0, harness.tick.overlay().size());
        for (ClientPortal portal : harness.session.portals().values()) {
            assertNull(harness.tick.mirror(portal.portalKey()));
            assertNull(portal.content());
            assertNull(portal.sweep());
        }
        harness.receive(new ViewStreamMessage.MeshBegin(1, 1, new BlockBox(-16, 48, -16, 48, 48, 48), 27, 0), 0);
        harness.receive(new ViewStreamMessage.MeshSection(1, 1, 0, 4, 0, 1, 3, Brick.single(0, 0), SectionBiomes.NONE), 0);
        harness.tick(1.5, 65.5, 15.5);
        assertNotNull(harness.session.meshes().view(1).section(SectionPos.asLong(0, 4, 0)));
        assertEquals(0, harness.surface.writes.size());
    }

    @Test
    public void nativeAcceptanceDiscardsQueuedPlateStreamAndStandbyHandles() throws Exception {
        ClientViewHarness harness = new ClientViewHarness();
        harness.stream();
        harness.receive(new ViewStreamMessage.PlatePatch(1, 1, 2, List.of()), 0);
        harness.receive(new ViewStreamMessage.PlateHandle(1, 2, 999L), ViewStreamLimits.FLAG_LAST);
        harness.session.accept(new ViewStreamMessage.Accept(2, ViewStreamCapability.ALL, 20,
            ViewStreamLimits.DEFAULT_MAX_FRAME_BYTES, 9L, 8));
        harness.tick(1.5, 65.5, 15.5);
        assertNotNull(harness.session.portal(1));
        assertNull(harness.session.portal(1).content());
        assertEquals(0, harness.session.plates().size());
        assertEquals(0, harness.session.plates().bytes());
        assertEquals(0, harness.tick.protocolFailures());
        assertEquals(0, harness.surface.writes.size());
        assertTrue(harness.sent.stream().noneMatch(message -> message instanceof ViewStreamMessage.BrickMiss
            || message instanceof ViewStreamMessage.PlateRefused));
    }

    @Test
    public void nativeAcceptanceRestoresExistingLegacyProjectionAndKeepsGeometryPending() throws Exception {
        ClientViewHarness harness = new ClientViewHarness();
        harness.stream();
        harness.receive(new ViewStreamMessage.Portal(2, 1, mirror(List.of()), ApertureCoating.NONE, ViewStyle.NONE), ViewStreamLimits.FLAG_LAST);
        harness.receive(new ViewStreamMessage.Atmosphere(1, 18000L, 0.8F, 0.5F,
            ViewStreamMessage.Atmosphere.FLAG_TIME | ViewStreamMessage.Atmosphere.FLAG_WEATHER), ViewStreamLimits.FLAG_LAST);
        harness.tick(1.5, 65.5, 11.0D);
        assertEquals(18000L, harness.scene.clock);
        assertEquals(0.8F, harness.scene.rain, 0.0F);
        assertTrue(harness.surface.changedCells() > 0);
        assertNotNull(harness.tick.mirror(2));
        harness.session.accept(new ViewStreamMessage.Accept(2, ViewStreamCapability.ALL, 20,
            ViewStreamLimits.DEFAULT_MAX_FRAME_BYTES, 9L, 8));
        harness.tick(1.5, 65.5, 15.5);
        assertEquals(2, harness.session.portals().size());
        assertEquals(0, harness.surface.changedCells());
        assertEquals(0, harness.tick.overlay().size());
        assertEquals(0, harness.session.plates().bytes());
        assertNull(harness.tick.mirror(2));
        assertNull(harness.session.portal(1).content());
        assertNull(harness.session.portal(2).content());
        assertEquals(1000L, harness.scene.clock);
        assertEquals(0.0F, harness.scene.rain, 0.0F);
        assertEquals(0.0F, harness.scene.thunder, 0.0F);
        int writes = harness.surface.writes.size();
        harness.tick(1.5, 65.5, 15.5);
        assertEquals(writes, harness.surface.writes.size());
    }

    @Test
    public void sideFlipRestoresTheReturningSidesOwnSectionsAndClaimsBeforeItsEnvironmentArrives() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL);
        ApertureDescriptor front = ClientViewHarness.geometry();
        ApertureDescriptor rear = side(front, false);
        EnvironmentState environment = PortalEnvironmentTest.environment(OpticTransform.IDENTITY);
        harness.receive(new ViewStreamMessage.Palette(List.of(new ViewStreamMessage.PaletteEntry(3, "minecraft:stone"))), 0);
        harness.receive(new ViewStreamMessage.Portal(1, 1, front, ApertureCoating.NONE, ViewStyle.NONE), 0);
        harness.receive(new ViewStreamMessage.MeshBegin(1, 1, MeshPlan.bounds(front), MeshPlan.capacity(front), 0), 0);
        harness.receive(new ViewStreamMessage.Environment(1, environment), 0);
        long frontSection = SectionPos.asLong(0, 4, 0);
        harness.receive(section(1, frontSection, 3), 0);
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, ClientViewHarness.EYE_Z);
        ClientMeshSections.Section frontContent = harness.session.meshes().view(1).section(frontSection);

        harness.receive(new ViewStreamMessage.Portal(1, 2, rear, ApertureCoating.NONE, ViewStyle.NONE), 0);
        harness.receive(new ViewStreamMessage.MeshBegin(1, 2, MeshPlan.bounds(rear), MeshPlan.capacity(rear), 0), 0);
        harness.receive(new ViewStreamMessage.Environment(1, environment), 0);
        harness.receive(section(2, frontSection, 0), 0);
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, 4.5D);
        assertNotSame(frontContent, harness.session.meshes().view(1).section(frontSection));

        harness.receive(new ViewStreamMessage.Portal(1, 3, front, ApertureCoating.NONE, ViewStyle.NONE), 0);
        harness.receive(new ViewStreamMessage.MeshBegin(1, 3, MeshPlan.bounds(front), MeshPlan.capacity(front), 0), 0);
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, ClientViewHarness.EYE_Z);
        harness.session.flushCached(harness.sent::add);

        ClientMeshSections.View view = harness.session.meshes().view(1);
        assertEquals(3, view.generation());
        assertSame(frontContent, view.section(frontSection));
        assertEquals(environment, harness.session.environment(1));
        assertTrue(harness.sent.stream().anyMatch(message -> message instanceof ViewStreamMessage.MeshCached cached
            && cached.generation() == 3 && cached.claims().stream().anyMatch(claim -> claim.x() == SectionPos.x(frontSection)
            && claim.y() == SectionPos.y(frontSection) && claim.z() == SectionPos.z(frontSection))));
        assertEquals(0, harness.tick.protocolFailures());
    }

    private static ApertureDescriptor side(ApertureDescriptor source, boolean frontSide) {
        return new ApertureDescriptor(source.originX(), source.originY(), source.originZ(), source.facing(), frontSide,
            source.quarterTurns(), source.mirror(), source.apertureWidth(), source.apertureHeight(), source.apertureMask(), source.shape(),
            source.nearPlanePadding(), source.aperturePadding(), source.frustumCullingRatio(), source.depthBlocks(), source.recursionDepth(),
            source.blackoutPolicy(), source.blackoutState(), source.maskAirPolicy(), source.lightingPolicy(), source.fidelityFlags(),
            source.kind(), source.planeOffset(), source.parentPortalKey(), source.targetIdentity(), source.nested());
    }

    private static ViewStreamMessage.MeshSection section(int generation, long key, int state) {
        return new ViewStreamMessage.MeshSection(1, generation, SectionPos.x(key), SectionPos.y(key), SectionPos.z(key), 1, 3,
            Brick.single(0, state), SectionBiomes.NONE);
    }

    private static ApertureDescriptor mirror(List<ApertureDescriptor> nested) {
        ApertureDescriptor source = ClientViewHarness.geometry();
        return new ApertureDescriptor(source.originX(), source.originY(), source.originZ(), source.facing(), source.frontSide(),
            source.quarterTurns(), true, source.apertureWidth(), source.apertureHeight(), source.apertureMask(), ShapeDescriptor.FULL,
            source.nearPlanePadding(), source.aperturePadding(), source.frustumCullingRatio(), source.depthBlocks(), 3,
            source.blackoutPolicy(), source.blackoutState(), source.maskAirPolicy(), source.lightingPolicy(), source.fidelityFlags(),
            source.kind(), source.planeOffset(), 0, 0L, nested);
    }

    @Test
    public void aCarriedGenerationKeepsTheSectionsInsideItsBoundsAndDropsTheRest() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL);
        begin(harness);
        harness.receive(new ViewStreamMessage.MeshSection(1, 1, 0, 4, 0, 1, 3, Brick.single(0, 3), SectionBiomes.NONE), 0);
        harness.receive(new ViewStreamMessage.MeshSection(1, 1, 1, 4, 1, 2, 3, Brick.single(0, 3), SectionBiomes.NONE), 0);
        harness.tick(1.5, 65.5, 15.5);
        ClientMeshSections.View view = harness.session.meshes().view(1);
        ClientMeshSections.Section kept = view.section(SectionPos.asLong(0, 4, 0));
        assertNotNull(kept);
        assertNotNull(view.section(SectionPos.asLong(1, 4, 1)));
        long held = harness.session.meshes().bytes();
        view.changed().clear();

        harness.receive(new ViewStreamMessage.MeshBegin(1, 2, new BlockBox(-16, 48, -16, 32, 48, 32), 8, 1), 0);
        harness.tick(1.5, 65.5, 15.5);

        assertSame(view, harness.session.meshes().view(1));
        assertEquals(2, view.generation());
        assertSame(kept, view.section(SectionPos.asLong(0, 4, 0)));
        assertNull(view.section(SectionPos.asLong(1, 4, 1)));
        assertTrue(view.changed().contains(SectionPos.asLong(1, 4, 1)));
        assertTrue(harness.session.meshes().bytes() < held);
        harness.receive(new ViewStreamMessage.MeshSection(1, 2, 0, 4, 0, 1, 3, Brick.single(0, 3), SectionBiomes.NONE), 0);
        harness.tick(1.5, 65.5, 15.5);
        assertSame(kept, view.section(SectionPos.asLong(0, 4, 0)));

        harness.receive(new ViewStreamMessage.MeshBegin(1, 3, new BlockBox(-16, 48, -16, 32, 48, 32), 8, 1), 0);
        harness.tick(1.5, 65.5, 15.5);
        assertNotSame(view, harness.session.meshes().view(1));
        assertEquals(0, harness.tick.protocolFailures());
    }

    private static void begin(ClientViewHarness harness) throws Exception {
        harness.receive(new ViewStreamMessage.Palette(List.of(new ViewStreamMessage.PaletteEntry(3, "minecraft:stone"))), 0);
        harness.receive(new ViewStreamMessage.Portal(1, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), 0);
        harness.receive(new ViewStreamMessage.MeshBegin(1, 1, new BlockBox(-16, 48, -16, 48, 48, 48), 27, 0), 0);
    }
}
