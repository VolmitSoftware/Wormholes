package art.arcane.wormholes.network;

import art.arcane.optics.aperture.MirrorCoating;
import art.arcane.optics.frame.QuarterTurn;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.BlackoutColor;
import art.arcane.wormholes.portal.PortalPermissionMode;
import art.arcane.wormholes.portal.ProjectionRenderMode;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.portal.ProjectionMode;
import art.arcane.wormholes.portal.RemotePortal;
import art.arcane.optics.math.Box;
import art.arcane.wormholes.util.RemoteWorld;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

public final class PortalSettingsCodecTest {
    @Test
    public void localAndRemoteProjectionSettingsFollowTheSamePrecedence() {
        List<ProjectionCase> cases = List.of(
            new ProjectionCase(Map.of(), ProjectionMode.OFF, true),
            new ProjectionCase(Map.of("projectionMode", "ON"), ProjectionMode.ON, false),
            new ProjectionCase(Map.of("projectionMode", "MIRROR"), ProjectionMode.ON, true),
            new ProjectionCase(Map.of("projectionMode", "MIRROR", "projectionEnabled", "false", "mirrorMode", "false"), ProjectionMode.OFF, false),
            new ProjectionCase(Map.of("projectionMode", "OFF", "projectionEnabled", "true", "mirrorMode", "true"), ProjectionMode.ON, true),
            new ProjectionCase(Map.of("projectionEnabled", "true"), ProjectionMode.ON, true),
            new ProjectionCase(Map.of("projectionMode", "invalid", "projectionEnabled", "invalid", "mirrorMode", "invalid"), ProjectionMode.OFF, true),
            new ProjectionCase(Map.of("projectionMode", "ON", "mirrorMode", "invalid"), ProjectionMode.ON, true),
            new ProjectionCase(Map.of("projectionMode", "invalid", "mirrorMode", "false"), ProjectionMode.OFF, false));

        for (ProjectionCase test : cases) {
            LocalTarget local = new LocalTarget();
            RemotePortal remote = new RemotePortal(UUID.randomUUID(), new RemoteWorld("alpha", "minecraft:overworld"),
                new Vec3d(0, 64, 0), PortalType.PORTAL, true, new Box(0, 1, 64, 66, 0, 1));
            remote.setMirroredProjectionMode(ProjectionMode.OFF);
            remote.setMirroredMirrorMode(true);

            PortalSettingsCodec.applyToLocal(local.portal(), test.settings());
            PortalSettingsCodec.applyToRemote(remote, test.settings());

            assertEquals(test.projection(), local.projection, test.settings().toString());
            assertEquals(test.mirror(), local.mirror, test.settings().toString());
            assertEquals(test.projection(), remote.getMirroredProjectionMode(), test.settings().toString());
            assertEquals(test.mirror(), remote.isMirroredMirrorMode(), test.settings().toString());
        }
    }

    @Test
    public void projectionIsAppliedBeforeMirrorAndMissingFieldsDoNotInvokeSetters() {
        LocalTarget local = new LocalTarget();
        PortalSettingsCodec.applyToLocal(local.portal(), Map.of("projectionEnabled", "true", "mirrorMode", "false"));
        assertEquals(List.of("setProjectionMode", "setMirrorMode"), local.applied);

        local.applied.clear();
        PortalSettingsCodec.applyToLocal(local.portal(), Map.of());
        assertEquals(List.of(), local.applied);
    }

    @Test
    public void mirrorCoatingRoundTripsToLocalAndRemotePortals() {
        MirrorCoating coating = new MirrorCoating(0.35F, 0.6F, 0x1A2B3C);
        CoatingTarget source = new CoatingTarget(coating);
        Map<String, String> settings = PortalSettingsCodec.collectSettings(source.portal());
        assertEquals("0.35", settings.get(PortalSettingsCodec.KEY_MIRROR_REFLECTANCE));
        assertEquals("0.6", settings.get(PortalSettingsCodec.KEY_MIRROR_FRESNEL));
        assertEquals(Integer.toString(0x1A2B3C), settings.get(PortalSettingsCodec.KEY_MIRROR_BASE_COLOR));

        CoatingTarget local = new CoatingTarget(MirrorCoating.NONE);
        PortalSettingsCodec.applyToLocal(local.portal(), Map.of(
            PortalSettingsCodec.KEY_MIRROR_REFLECTANCE, settings.get(PortalSettingsCodec.KEY_MIRROR_REFLECTANCE),
            PortalSettingsCodec.KEY_MIRROR_FRESNEL, settings.get(PortalSettingsCodec.KEY_MIRROR_FRESNEL),
            PortalSettingsCodec.KEY_MIRROR_BASE_COLOR, settings.get(PortalSettingsCodec.KEY_MIRROR_BASE_COLOR)));
        assertEquals(coating, local.coating);

        RemotePortal remote = new RemotePortal(UUID.randomUUID(), new RemoteWorld("alpha", "minecraft:overworld"),
            new Vec3d(0, 64, 0), PortalType.PORTAL, true, new Box(0, 1, 64, 66, 0, 1));
        assertEquals(MirrorCoating.NONE, remote.getMirroredMirrorCoating());
        PortalSettingsCodec.applyToRemote(remote, settings);
        assertEquals(coating, remote.getMirroredMirrorCoating());
    }

    @Test
    public void malformedCoatingValuesKeepTheCurrentValueAndOutOfRangeValuesClamp() {
        MirrorCoating current = new MirrorCoating(0.5F, 0.5F, 0x112233);
        CoatingTarget local = new CoatingTarget(current);
        PortalSettingsCodec.applyToLocal(local.portal(), Map.of(PortalSettingsCodec.KEY_MIRROR_REFLECTANCE, "NaN"));
        assertEquals(current, local.coating);
        PortalSettingsCodec.applyToLocal(local.portal(), Map.of(PortalSettingsCodec.KEY_MIRROR_FRESNEL, "bright"));
        assertEquals(current, local.coating);
        PortalSettingsCodec.applyToLocal(local.portal(), Map.of(PortalSettingsCodec.KEY_MIRROR_REFLECTANCE, "4"));
        assertEquals(current.withReflectance(1.0F), local.coating);
    }

    private static final class CoatingTarget implements InvocationHandler {
        private MirrorCoating coating;

        private CoatingTarget(MirrorCoating coating) {
            this.coating = coating;
        }

        private PortalSettingsTarget portal() {
            return (PortalSettingsTarget) Proxy.newProxyInstance(PortalSettingsTarget.class.getClassLoader(),
                new Class<?>[] {PortalSettingsTarget.class}, this);
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] arguments) {
            return switch (method.getName()) {
                case "getMirrorCoating" -> coating;
                case "setMirrorCoating" -> {
                    coating = (MirrorCoating) arguments[0];
                    yield null;
                }
                case "isMirrorMode", "isBlackoutBackground", "isIncomingTraversalsEnabled", "isOutgoingTraversalsEnabled",
                     "isSettingsSyncEnabled" -> Boolean.FALSE;
                case "getProjectionMode" -> ProjectionMode.OFF;
                case "getMirrorRotation" -> QuarterTurn.DEGREES_0;
                case "getPermissionMode" -> PortalPermissionMode.BLACKLIST;
                case "getBlackoutColor" -> BlackoutColor.BLACK;
                case "getRenderMode" -> ProjectionRenderMode.PANOPTIC;
                case "getAmbientStyle" -> AmbientParticleStyle.SPARKS;
                case "getNetworkViewFallbackBlock", "getSurfaceSkin" -> "";
                default -> method.getReturnType() == int.class ? Integer.valueOf(0) : null;
            };
        }
    }

    private record ProjectionCase(Map<String, String> settings, ProjectionMode projection, boolean mirror) {
    }

    private static final class LocalTarget implements InvocationHandler {
        private final List<String> applied = new ArrayList<>();
        private ProjectionMode projection = ProjectionMode.OFF;
        private boolean mirror = true;

        private PortalSettingsTarget portal() {
            return (PortalSettingsTarget) Proxy.newProxyInstance(PortalSettingsTarget.class.getClassLoader(),
                new Class<?>[] {PortalSettingsTarget.class}, this);
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] arguments) {
            switch (method.getName()) {
                case "setProjectionMode" -> projection = (ProjectionMode) arguments[0];
                case "setMirrorMode" -> mirror = ((Boolean) arguments[0]).booleanValue();
                default -> throw new AssertionError("Unexpected portal operation: " + method.getName());
            }
            applied.add(method.getName());
            return null;
        }
    }
}
