package art.arcane.wormholes.network;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.frame.QuarterTurn;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.render.ViewStyle;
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
    public void coatingRoundTripsToLocalAndRemotePortals() {
        ApertureCoating coating = new ApertureCoating(0.35F, 0.6F, 0x1A2B3C);
        CoatingTarget source = new CoatingTarget(coating);
        Map<String, String> settings = PortalSettingsCodec.collectSettings(source.portal());
        assertEquals("0.35", settings.get(PortalSettingsCodec.KEY_COATING_OPACITY));
        assertEquals("0.6", settings.get(PortalSettingsCodec.KEY_COATING_SHEEN));
        assertEquals(Integer.toString(0x1A2B3C), settings.get(PortalSettingsCodec.KEY_COATING_COLOR));

        CoatingTarget local = new CoatingTarget(ApertureCoating.NONE);
        PortalSettingsCodec.applyToLocal(local.portal(), Map.of(
            PortalSettingsCodec.KEY_COATING_OPACITY, settings.get(PortalSettingsCodec.KEY_COATING_OPACITY),
            PortalSettingsCodec.KEY_COATING_SHEEN, settings.get(PortalSettingsCodec.KEY_COATING_SHEEN),
            PortalSettingsCodec.KEY_COATING_COLOR, settings.get(PortalSettingsCodec.KEY_COATING_COLOR)));
        assertEquals(coating, local.coating);

        RemotePortal remote = new RemotePortal(UUID.randomUUID(), new RemoteWorld("alpha", "minecraft:overworld"),
            new Vec3d(0, 64, 0), PortalType.PORTAL, true, new Box(0, 1, 64, 66, 0, 1));
        assertEquals(ApertureCoating.NONE, remote.getMirroredCoating());
        PortalSettingsCodec.applyToRemote(remote, settings);
        assertEquals(coating, remote.getMirroredCoating());
    }

    @Test
    public void malformedCoatingValuesKeepTheCurrentValueAndOutOfRangeValuesClamp() {
        ApertureCoating current = new ApertureCoating(0.5F, 0.5F, 0x112233);
        CoatingTarget local = new CoatingTarget(current);
        PortalSettingsCodec.applyToLocal(local.portal(), Map.of(PortalSettingsCodec.KEY_COATING_OPACITY, "NaN"));
        assertEquals(current, local.coating);
        PortalSettingsCodec.applyToLocal(local.portal(), Map.of(PortalSettingsCodec.KEY_COATING_SHEEN, "bright"));
        assertEquals(current, local.coating);
        PortalSettingsCodec.applyToLocal(local.portal(), Map.of(PortalSettingsCodec.KEY_COATING_OPACITY, "4"));
        assertEquals(current.withOpacity(1.0F), local.coating);
    }

    @Test
    public void styleRoundTripsToLocalAndRemotePortals() {
        ViewStyle style = new ViewStyle(64, 32, ViewStyle.Filter.SMOOTH, 0.25F, 20.0F, true, 1.5F);
        CoatingTarget source = new CoatingTarget(ApertureCoating.NONE);
        source.style = style;
        Map<String, String> settings = PortalSettingsCodec.collectSettings(source.portal());
        assertEquals("64", settings.get(PortalSettingsCodec.KEY_STYLE_GRID_COLUMNS));
        assertEquals("32", settings.get(PortalSettingsCodec.KEY_STYLE_GRID_ROWS));
        assertEquals("SMOOTH", settings.get(PortalSettingsCodec.KEY_STYLE_FILTER));
        assertEquals("0.25", settings.get(PortalSettingsCodec.KEY_STYLE_FRAME_RATIO));
        assertEquals("20.0", settings.get(PortalSettingsCodec.KEY_STYLE_MAX_HZ));
        assertEquals("true", settings.get(PortalSettingsCodec.KEY_STYLE_HOLD));
        assertEquals("1.5", settings.get(PortalSettingsCodec.KEY_STYLE_TRAIL_HALF_LIFE));

        CoatingTarget local = new CoatingTarget(ApertureCoating.NONE);
        PortalSettingsCodec.applyToLocal(local.portal(), settings);
        assertEquals(style, local.style);

        RemotePortal remote = new RemotePortal(UUID.randomUUID(), new RemoteWorld("alpha", "minecraft:overworld"),
            new Vec3d(0, 64, 0), PortalType.PORTAL, true, new Box(0, 1, 64, 66, 0, 1));
        assertEquals(ViewStyle.NONE, remote.getMirroredStyle());
        PortalSettingsCodec.applyToRemote(remote, settings);
        assertEquals(style, remote.getMirroredStyle());
    }

    @Test
    public void settingsWithoutStyleKeysLoadAsNoStyle() {
        CoatingTarget source = new CoatingTarget(new ApertureCoating(0.5F, 0.5F, 0x112233));
        Map<String, String> settings = new java.util.HashMap<>(PortalSettingsCodec.collectSettings(source.portal()));
        settings.keySet().removeIf(key -> key.startsWith("style"));
        CoatingTarget local = new CoatingTarget(ApertureCoating.NONE);
        PortalSettingsCodec.applyToLocal(local.portal(), settings);
        assertEquals(ViewStyle.NONE, local.style);
        RemotePortal remote = new RemotePortal(UUID.randomUUID(), new RemoteWorld("alpha", "minecraft:overworld"),
            new Vec3d(0, 64, 0), PortalType.PORTAL, true, new Box(0, 1, 64, 66, 0, 1));
        PortalSettingsCodec.applyToRemote(remote, settings);
        assertEquals(ViewStyle.NONE, remote.getMirroredStyle());
    }

    @Test
    public void malformedStyleValuesKeepTheCurrentValueAndOutOfRangeValuesClamp() {
        ViewStyle current = new ViewStyle(4, 1, ViewStyle.Filter.NEAREST, 0.5F, 10.0F, false, 0.0F);
        CoatingTarget local = new CoatingTarget(ApertureCoating.NONE);
        local.style = current;
        PortalSettingsCodec.applyToLocal(local.portal(), Map.of(PortalSettingsCodec.KEY_STYLE_GRID_COLUMNS, "wide",
            PortalSettingsCodec.KEY_STYLE_FILTER, "blurry", PortalSettingsCodec.KEY_STYLE_HOLD, "maybe", PortalSettingsCodec.KEY_STYLE_FRAME_RATIO, "NaN"));
        assertEquals(current, local.style);
        PortalSettingsCodec.applyToLocal(local.portal(), Map.of(PortalSettingsCodec.KEY_STYLE_GRID_ROWS, "4096",
            PortalSettingsCodec.KEY_STYLE_TRAIL_HALF_LIFE, "90"));
        assertEquals(current.withGrid(4, ViewStyle.MAX_GRID).withTrailHalfLife(ViewStyle.MAX_TRAIL_HALF_LIFE), local.style);
    }

    private static final class CoatingTarget implements InvocationHandler {
        private ApertureCoating coating;
        private ViewStyle style = ViewStyle.NONE;

        private CoatingTarget(ApertureCoating coating) {
            this.coating = coating;
        }

        private PortalSettingsTarget portal() {
            return (PortalSettingsTarget) Proxy.newProxyInstance(PortalSettingsTarget.class.getClassLoader(),
                new Class<?>[] {PortalSettingsTarget.class}, this);
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] arguments) {
            return switch (method.getName()) {
                case "getCoating" -> coating;
                case "getStyle" -> style;
                case "setStyle" -> {
                    style = (ViewStyle) arguments[0];
                    yield null;
                }
                case "setCoating" -> {
                    coating = (ApertureCoating) arguments[0];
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
