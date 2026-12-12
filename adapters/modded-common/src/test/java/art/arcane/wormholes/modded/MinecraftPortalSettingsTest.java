package art.arcane.wormholes.modded;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.portal.NetworkViewQuality;
import art.arcane.optics.frame.QuarterTurn;
import art.arcane.optics.crossing.ScaleRule;
import art.arcane.wormholes.transit.ScaleRuleSettings;
import art.arcane.wormholes.portal.Portal;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.aperture.ApertureCells;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.optics.fidelity.AcousticsProfile;
import art.arcane.optics.fidelity.AtmosphereMode;
import art.arcane.optics.volume.LodProfile;
import art.arcane.wormholes.transit.MomentumPolicy;
import art.arcane.wormholes.transit.OrientationPolicy;
import art.arcane.wormholes.transit.TransitionProfile;
import art.arcane.optics.math.Face;
import art.arcane.wormholes.config.WormholesSettings;
import art.arcane.wormholes.menu.MenuService;
import art.arcane.wormholes.network.PortalSettingsApplyQueue;
import art.arcane.wormholes.network.PortalSyncService;
import art.arcane.wormholes.portal.DimensionalPortalKind;
import art.arcane.wormholes.portal.ProjectionMode;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class MinecraftPortalSettingsTest extends MinecraftTestBase {
    @Test
    public void gravityRotationSyncsBothEnablingAndDisablingWithoutCopyingFrames() {
        WormholesModRuntime runtime = mock(WormholesModRuntime.class);
        when(runtime.portals()).thenReturn(mock(MinecraftPortalRegistry.class));
        MinecraftPortalSyncAccess sync = new MinecraftPortalSyncAccess(runtime);
        MinecraftPortal source = portal();
        MinecraftPortal destination = portal();
        source.setFrame(source.getFrame().rotateClockwise());
        Frame destinationFrame = destination.getFrame();
        source.setGravityRotationEnabled(true);
        sync.applySettings(destination, sync.collectSettings(source));
        assertTrue(destination.isGravityRotationEnabled());
        assertEquals(destinationFrame, destination.getFrame());
        source.setGravityRotationEnabled(false);
        sync.applySettings(destination, sync.collectSettings(source));
        assertFalse(destination.isGravityRotationEnabled());
        assertEquals(destinationFrame, destination.getFrame());
    }

    @Test
    public void aOneWayEndArrivalKeepsItsProjectionOffWhenItsSourceSettingsSync() {
        Sync fixture = new Sync(false);

        fixture.sync.syncLinkedLocals(fixture.source);

        assertEquals(ProjectionMode.ON, fixture.source.getProjectionMode());
        assertEquals(ProjectionMode.OFF, fixture.arrival.getProjectionMode());
        assertEquals(64, fixture.arrival.getNetworkViewDepth());
    }

    @Test
    public void aTwoWayEndPairSyncsSettingsBothWays() {
        Sync fixture = new Sync(true);
        fixture.arrival.setProjectionMode(ProjectionMode.ON);

        fixture.sync.syncLinkedLocals(fixture.source);
        assertEquals(96, fixture.arrival.getNetworkViewDepth());
        fixture.arrival.setNetworkViewDepth(40);
        fixture.sync.syncLinkedLocals(fixture.arrival);

        assertEquals(40, fixture.source.getNetworkViewDepth());
        assertEquals(ProjectionMode.ON, fixture.source.getProjectionMode());
        assertEquals(ProjectionMode.ON, fixture.arrival.getProjectionMode());
    }

    @Test
    public void settingsSyncKeepsBounceLocalAndClearsFidelityOverrides() {
        WormholesModRuntime runtime = mock(WormholesModRuntime.class);
        when(runtime.portals()).thenReturn(mock(MinecraftPortalRegistry.class));
        MinecraftPortalSyncAccess sync = new MinecraftPortalSyncAccess(runtime);
        MinecraftPortal source = portal();
        source.setAtmosphereMode(AtmosphereMode.FULL);
        source.setAcousticsProfile(AcousticsProfile.FULL);
        source.setLodProfile(LodProfile.FAR);
        source.setBlockEntities(false);
        source.setMomentum(MomentumPolicy.of(MomentumPolicy.Mode.SCALE).withFactor(2.5));
        source.setOrientation(OrientationPolicy.LOOK);
        source.setMembrane(true);
        source.setBounce(true);
        source.setTransitionProfile(new TransitionProfile("minecraft:portal", "minecraft:block.portal.travel", 20));
        Map<String, String> wire = sync.collectSettings(source);
        assertFalse(wire.containsKey("transit.bounce"));
        MinecraftPortal destination = portal();
        sync.applySettings(destination, wire);
        assertEquals("full", destination.setting("fidelity.atmosphere"));
        assertEquals(Boolean.FALSE, destination.setting("fidelity.block_entities"));
        assertEquals(2.5D, MomentumPolicy.decode((String) destination.setting("transit.momentum")).factor(), 0D);
        assertEquals(Boolean.TRUE, destination.setting("transit.membrane"));
        assertEquals(20, TransitionProfile.decode((String) destination.setting("transit.profile")).maskOverrideTicks());
        assertNull(destination.setting("transit.bounce"));
        source.setAtmosphereMode(null);
        source.setAcousticsProfile(null);
        source.setLodProfile(null);
        source.setBlockEntities(null);
        sync.applySettings(destination, sync.collectSettings(source));
        assertNull(destination.setting("fidelity.atmosphere"));
        assertNull(destination.setting("fidelity.acoustics"));
        assertNull(destination.setting("fidelity.lod"));
        assertNull(destination.setting("fidelity.block_entities"));
    }

    @Test
    public void scaleModeAndBoundsSyncIncludingAResetToDefaultOff() {
        WormholesModRuntime runtime = mock(WormholesModRuntime.class);
        when(runtime.portals()).thenReturn(mock(MinecraftPortalRegistry.class));
        MinecraftPortalSyncAccess sync = new MinecraftPortalSyncAccess(runtime);
        MinecraftPortal source = portal();
        MinecraftPortal destination = portal();
        ScaleRule rule = ScaleRule.ratio(0.125D, 8.0D);
        source.setScaleRule(rule);
        Map<String, String> settings = sync.collectSettings(source);
        assertEquals("ratio", settings.get(ScaleRuleSettings.MODE));
        assertEquals("0.125", settings.get(ScaleRuleSettings.MIN));
        assertEquals("8", settings.get(ScaleRuleSettings.MAX));
        sync.applySettings(destination, settings);
        assertEquals(rule, destination.getScaleRule());
        source.setScaleRule(ScaleRuleSettings.DEFAULT);
        sync.applySettings(destination, sync.collectSettings(source));
        assertEquals(ScaleRuleSettings.DEFAULT, destination.getScaleRule());
    }

    @Test
    public void gatewayModeChangesClearIncompatibleLinksAndMirrorStopsTravel() {
        MinecraftPortal source = portal();
        MinecraftPortal target = portal();
        source.link(target);
        source.setType(PortalType.GATEWAY);
        assertNull(source.getDestinationId());
        assertTrue(source.linkRemote("peer", UUID.randomUUID()));
        source.setType(PortalType.PORTAL);
        assertNull(source.getDestinationId());
        source.setType(PortalType.RTP);
        source.setMirrorMode(true);
        assertEquals(PortalType.PORTAL, source.getType());
        assertTrue(source.isMirrorMode());
    }

    @Test
    public void wallMirrorQuarterTurnsSurvivePersistenceAndSettingsSync() {
        WormholesModRuntime runtime = mock(WormholesModRuntime.class);
        when(runtime.portals()).thenReturn(mock(MinecraftPortalRegistry.class));
        MinecraftPortalSyncAccess sync = new MinecraftPortalSyncAccess(runtime);
        MinecraftProjectorPortalAccess packets = new MinecraftProjectorPortalAccess(runtime);
        for (QuarterTurn rotation : List.of(QuarterTurn.DEGREES_90, QuarterTurn.DEGREES_270)) {
            MinecraftPortal source = portal();
            source.setMirrorMode(true);
            source.setMirrorRotation(rotation);
            MinecraftPortal loaded = MinecraftPortal.read(source.write());
            assertEquals(rotation, loaded.getMirrorRotation());
            MinecraftPortal destination = portal();
            sync.applySettings(destination, sync.collectSettings(loaded));
            assertEquals(rotation, destination.getMirrorRotation());
            assertEquals(rotation, packets.mirrorTurns(destination));
        }
    }

    @Test
    public void coatingSurvivesPersistenceAndSettingsSyncAndIsOnlyStoredWhenSet() {
        WormholesModRuntime runtime = mock(WormholesModRuntime.class);
        when(runtime.portals()).thenReturn(mock(MinecraftPortalRegistry.class));
        MinecraftPortalSyncAccess sync = new MinecraftPortalSyncAccess(runtime);
        MinecraftPortal source = portal();
        assertEquals(ApertureCoating.NONE, source.getCoating());
        assertFalse(source.write().containsKey("coating.opacity"));
        ApertureCoating coating = new ApertureCoating(0.45F, 0.7F, 0x305070);
        source.setCoating(coating);
        assertEquals(0.45F, ((Number) source.write().get("coating.opacity")).floatValue(), 0.0F);
        assertEquals(0.7F, ((Number) source.write().get("coating.sheen")).floatValue(), 0.0F);
        assertEquals(0x305070, ((Number) source.write().get("coating.color")).intValue());
        MinecraftPortal loaded = MinecraftPortal.read(source.write());
        assertEquals(coating, loaded.getCoating());
        MinecraftPortal destination = portal();
        sync.applySettings(destination, sync.collectSettings(loaded));
        assertEquals(coating, destination.getCoating());
        loaded.setCoating(ApertureCoating.NONE);
        assertFalse(loaded.write().containsKey("coating.opacity"));
        assertEquals(ApertureCoating.NONE, MinecraftPortal.read(loaded.write()).getCoating());
    }

    @Test
    public void aPortalSavedWithoutCoatingKeysLoadsUncoatedWithOtherSettingsUnchanged() {
        MinecraftPortal source = portal();
        source.setMirrorMode(true);
        source.setAmbientColor(0x123456);
        Map<String, Object> saved = source.write();
        assertTrue(saved.keySet().stream().noneMatch(key -> key.startsWith("coating.")));

        MinecraftPortal loaded = MinecraftPortal.read(saved);

        assertEquals(ApertureCoating.NONE, loaded.getCoating());
        assertTrue(loaded.getCoating().isNone(true));
        assertEquals(saved, loaded.write());
    }

    @Test
    public void styleSurvivesPersistenceAndSettingsSyncAndIsOnlyStoredWhenSet() {
        WormholesModRuntime runtime = mock(WormholesModRuntime.class);
        when(runtime.portals()).thenReturn(mock(MinecraftPortalRegistry.class));
        MinecraftPortalSyncAccess sync = new MinecraftPortalSyncAccess(runtime);
        MinecraftPortal source = portal();
        assertEquals(ViewStyle.NONE, source.getStyle());
        assertTrue(source.write().keySet().stream().noneMatch(key -> key.startsWith("style.")));
        ViewStyle style = new ViewStyle(64, 32, ViewStyle.Filter.SMOOTH, 0.25F, 20.0F, true, 1.5F);
        source.setStyle(style);
        assertEquals(64, ((Number) source.write().get("style.gridColumns")).intValue());
        assertEquals("SMOOTH", source.write().get("style.filter"));
        assertEquals(Boolean.TRUE, source.write().get("style.hold"));
        MinecraftPortal loaded = MinecraftPortal.read(source.write());
        assertEquals(style, loaded.getStyle());
        MinecraftPortal destination = portal();
        sync.applySettings(destination, sync.collectSettings(loaded));
        assertEquals(style, destination.getStyle());
        loaded.setStyle(ViewStyle.NONE);
        assertTrue(loaded.write().keySet().stream().noneMatch(key -> key.startsWith("style.")));
        assertEquals(ViewStyle.NONE, MinecraftPortal.read(loaded.write()).getStyle());
    }

    @Test
    public void aPortalSavedWithoutStyleKeysLoadsUnstyledWithOtherSettingsUnchanged() {
        MinecraftPortal source = portal();
        source.setCoating(new ApertureCoating(0.45F, 0.7F, 0x305070));
        source.setAmbientColor(0x123456);
        Map<String, Object> saved = source.write();
        assertTrue(saved.keySet().stream().noneMatch(key -> key.startsWith("style.")));

        MinecraftPortal loaded = MinecraftPortal.read(saved);

        assertEquals(ViewStyle.NONE, loaded.getStyle());
        assertTrue(loaded.getStyle().isNone());
        assertEquals(saved, loaded.write());
    }

    @Test
    public void presetsApplyAllBudgetsAndCustomSelectionSurvivesPersistence() {
        MinecraftPortal portal = portal();
        portal.setNetworkViewQuality(NetworkViewQuality.CINEMATIC);
        assertEquals(96, portal.getNetworkViewDepth());
        assertEquals(20, portal.getNetworkViewHeartbeatTicks());
        assertEquals(2, portal.getNetworkViewEntityIntervalTicks());
        assertEquals(45, portal.getNetworkViewUnsubscribeGraceSeconds());
        portal.setNetworkViewQuality(NetworkViewQuality.CUSTOM);
        MinecraftPortal loaded = MinecraftPortal.read(portal.write());
        assertEquals(NetworkViewQuality.CUSTOM, loaded.getNetworkViewQuality());
        assertEquals(96, loaded.getNetworkViewDepth());
        loaded.setNetworkViewQuality(NetworkViewQuality.STANDARD);
        assertEquals(NetworkViewQuality.STANDARD, loaded.getNetworkViewQuality());
    }

    @Test
    public void restoredOriginsUseExactCellGeometryForForwardAndReverseFloorTravel() {
        ApertureCells sourceGeometry = new ApertureCells();
        sourceGeometry.setBlocks(List.of(new Vec3d(1001, 200, 0), new Vec3d(1001, 205, 0)));
        ApertureCells targetGeometry = new ApertureCells();
        targetGeometry.setBlocks(List.of(new Vec3d(1103, 80, 0), new Vec3d(1103, 85, 0)));
        UUID id = UUID.randomUUID();
        Map<String, Object> values = Map.of("owner", id.toString(), "type", "PORTAL");
        Frame frame = Frame.canonical(Face.N);
        MinecraftPortal source = new MinecraftPortal(new MinecraftPortal.Definition(new Portal.State(id,
            new Vec3d(1001.4995D, 202.9995D, 0.4995D), "Source", frame, true),
            sourceGeometry, "minecraft:overworld", values));
        MinecraftPortal target = new MinecraftPortal(new MinecraftPortal.Definition(new Portal.State(UUID.randomUUID(),
            new Vec3d(1103.4995D, 82.9995D, 0.4995D), "Target", frame, true),
            targetGeometry, "minecraft:the_nether", values));
        source = MinecraftPortal.read(source.write());
        target = MinecraftPortal.read(target.write());
        assertEquals(new Vec3d(1001.5D, 203.0D, 0.5D), source.getOrigin());
        assertEquals(new Vec3d(1103.5D, 83.0D, 0.5D), target.getOrigin());
        Vec3d feet = new Vec3d(1001.5D, 200.0D, 0.4785775140992615D);
        Vec3d mapped = OpticTransform.between(frame, source.getOrigin(), frame, target.getOrigin()).point(feet);
        assertEquals(80.0D, mapped.y(), 0.0D);
        assertEquals(feet, OpticTransform.between(frame, target.getOrigin(), frame, source.getOrigin()).point(mapped));
        assertEquals(205.999D, source.getGeometry().getArea().getYb(), 0.0D);
    }

    private static final class Sync {
        private final MinecraftPortal source = portal();
        private final MinecraftPortal arrival = portal();
        private final PortalSyncService<MinecraftPortal> sync;

        private Sync(boolean twoWay) {
            WormholesModRuntime runtime = mock(WormholesModRuntime.class);
            WormholesModConfiguration configuration = mock(WormholesModConfiguration.class);
            WormholesSettings settings = MinecraftTestSettings.defaults();
            settings.getMain().twoWayEndPortals = twoWay;
            when(runtime.portals()).thenReturn(mock(MinecraftPortalRegistry.class));
            when(runtime.menus()).thenReturn(mock(MenuService.class));
            when(runtime.configuration()).thenReturn(configuration);
            when(configuration.settings()).thenReturn(settings);
            MinecraftPortalSyncAccess access = new MinecraftPortalSyncAccess(runtime);
            source.setDimensionalKind(DimensionalPortalKind.END_SOURCE);
            arrival.setDimensionalKind(DimensionalPortalKind.END_ARRIVAL);
            source.setCounterpartId(arrival.getId());
            arrival.setCounterpartId(source.getId());
            source.setSettingsSyncEnabled(true);
            arrival.setSettingsSyncEnabled(true);
            source.setProjectionMode(ProjectionMode.ON);
            arrival.setProjectionMode(ProjectionMode.OFF);
            source.setNetworkViewDepth(96);
            arrival.setNetworkViewDepth(64);
            PortalSettingsApplyQueue<MinecraftPortal> queue = new PortalSettingsApplyQueue<>(access, new PortalSettingsApplyQueue.Dispatch<>(
                (target, task, retired) -> {
                    task.run();
                    return true;
                }, (task, delayTicks) -> task.run(), (reason, target, failure) -> {
                }));
            sync = new PortalSyncService<>(null, new PortalSyncService.Options<>(() -> List.of(source, arrival), Runnable::run, () -> null,
                access, queue));
        }
    }

    private static MinecraftPortal portal() {
        ApertureCells geometry = new ApertureCells();
        geometry.setBlocks(List.of(new Vec3d(0, 64, 0), new Vec3d(0, 65, 0)));
        UUID id = UUID.randomUUID();
        return new MinecraftPortal(new MinecraftPortal.Definition(new Portal.State(id, geometry.getApertureCenter(), "Settings",
            Frame.canonical(Face.N), true), geometry, "minecraft:overworld", Map.of("owner", id.toString(), "type", "PORTAL")));
    }
}
