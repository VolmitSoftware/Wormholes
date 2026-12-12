package art.arcane.wormholes.portal;


import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;

import art.arcane.optics.math.Vec3d;

import art.arcane.wormholes.network.PortalInfo;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import art.arcane.wormholes.util.RemoteWorld;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.frame.QuarterTurn;

public class RemotePortal extends Portal implements IRemotePortal {
    private final RemoteWorld server;
    private final PortalType type;
    private final boolean open;
    private final Box area;
    private final ConcurrentHashMap<String, String> mirroredExtensionSettings = new ConcurrentHashMap<>();
    private volatile ProjectionMode mirroredProjectionMode;
    private volatile boolean mirroredMirrorMode;
    private volatile QuarterTurn mirroredProjectionRotation;
    private volatile PortalPermissionMode mirroredPermissionMode;
    private volatile boolean mirroredOutgoingTraversalsEnabled;
    private volatile boolean mirroredIncomingTraversalsEnabled;
    private volatile int mirroredNetworkViewDepth;
    private volatile int mirroredNetworkViewLateralPad;
    private volatile int mirroredNetworkViewHeartbeatTicks;
    private volatile int mirroredNetworkViewEntityIntervalTicks;
    private volatile int mirroredNetworkViewUnsubscribeGraceSeconds;
    private volatile String mirroredNetworkViewFallbackBlock;
    private volatile boolean mirroredBlackoutBackground;
    private volatile BlackoutColor mirroredBlackoutColor;
    private volatile int mirroredActivationRange;
    private volatile ProjectionRenderMode mirroredRenderMode;
    private volatile AmbientParticleStyle mirroredAmbientStyle;
    private volatile int mirroredAmbientColor;
    private volatile ApertureCoating mirroredCoating;
    private volatile ViewStyle mirroredStyle;
    private volatile String mirroredSurfaceSkin;

    public RemotePortal(UUID id, RemoteWorld server, Vec3d origin, PortalType type, boolean open, Box area) {
        super(id, origin);
        this.server = server;
        this.type = type;
        this.open = open;
        this.area = area;
        this.mirroredProjectionMode = ProjectionMode.ON;
        this.mirroredMirrorMode = false;
        this.mirroredProjectionRotation = QuarterTurn.DEGREES_0;
        this.mirroredPermissionMode = PortalPermissionMode.BLACKLIST;
        this.mirroredOutgoingTraversalsEnabled = true;
        this.mirroredIncomingTraversalsEnabled = true;
        this.mirroredNetworkViewDepth = 64;
        this.mirroredNetworkViewLateralPad = 48;
        this.mirroredNetworkViewHeartbeatTicks = 60;
        this.mirroredNetworkViewEntityIntervalTicks = 10;
        this.mirroredNetworkViewUnsubscribeGraceSeconds = 30;
        this.mirroredNetworkViewFallbackBlock = "minecraft:air";
        this.mirroredBlackoutBackground = true;
        this.mirroredBlackoutColor = BlackoutColor.BLACK;
        this.mirroredActivationRange = 0;
        this.mirroredRenderMode = ProjectionRenderMode.VENTICULAR;
        this.mirroredAmbientStyle = AmbientParticleStyle.SPARKS;
        this.mirroredAmbientColor = 0xB969FF;
        this.mirroredCoating = ApertureCoating.NONE;
        this.mirroredStyle = ViewStyle.NONE;
        this.mirroredSurfaceSkin = "";
    }

    public static RemotePortal fromInfo(String serverName, PortalInfo info) {
        RemotePortal portal = new RemotePortal(
            info.id(),
            new RemoteWorld(serverName, info.worldKey()),
            new Vec3d(info.originX(), info.originY(), info.originZ()),
            PortalType.valueOf(info.typeName()),
            info.open(),
            new Box(info.minX(), info.maxX(), info.minY(), info.maxY(), info.minZ(), info.maxZ())
        );
        portal.setName(info.name());
        portal.applyFrame(new Frame(Face.valueOf(info.frameNormal()), Face.valueOf(info.frameRight()), Face.valueOf(info.frameUp())));
        return portal;
    }

    @Override
    public boolean isRemote() {
        return true;
    }

    @Override
    public RemoteWorld getServer() {
        return server;
    }

    public PortalType getType() {
        return type;
    }

    public boolean isOpen() {
        return open;
    }

    public Box getArea() {
        return area;
    }

    public ProjectionMode getMirroredProjectionMode() {
        return mirroredProjectionMode;
    }

    public void setMirroredProjectionMode(ProjectionMode mode) {
        this.mirroredProjectionMode = mode == null ? ProjectionMode.ON : mode;
    }

    public boolean isMirroredMirrorMode() {
        return mirroredMirrorMode;
    }

    public void setMirroredMirrorMode(boolean mirrorMode) {
        this.mirroredMirrorMode = mirrorMode;
    }

    public QuarterTurn getMirroredProjectionRotation() {
        return mirroredProjectionRotation;
    }

    public void setMirroredProjectionRotation(QuarterTurn rotation) {
        this.mirroredProjectionRotation = rotation == null ? QuarterTurn.DEGREES_0 : rotation;
    }

    public PortalPermissionMode getMirroredPermissionMode() {
        return mirroredPermissionMode;
    }

    public void setMirroredPermissionMode(PortalPermissionMode mode) {
        this.mirroredPermissionMode = mode == null ? PortalPermissionMode.BLACKLIST : mode;
    }

    public boolean isMirroredOutgoingTraversalsEnabled() {
        return mirroredOutgoingTraversalsEnabled;
    }

    public void setMirroredOutgoingTraversalsEnabled(boolean enabled) {
        this.mirroredOutgoingTraversalsEnabled = enabled;
    }

    public boolean isMirroredIncomingTraversalsEnabled() {
        return mirroredIncomingTraversalsEnabled;
    }

    public boolean acceptsInboundTraversal() {
        return acceptsInboundTraversal(false);
    }

    public boolean acceptsInboundTraversal(boolean bypassesAccess) {
        if (!open || mirroredMirrorMode) {
            return false;
        }
        if (bypassesAccess) {
            return true;
        }
        return mirroredIncomingTraversalsEnabled;
    }

    public void setMirroredIncomingTraversalsEnabled(boolean enabled) {
        this.mirroredIncomingTraversalsEnabled = enabled;
    }

    public int getMirroredNetworkViewDepth() {
        return mirroredNetworkViewDepth;
    }

    public void setMirroredNetworkViewDepth(int depth) {
        this.mirroredNetworkViewDepth = depth;
    }

    public int getMirroredNetworkViewLateralPad() {
        return mirroredNetworkViewLateralPad;
    }

    public void setMirroredNetworkViewLateralPad(int lateralPad) {
        this.mirroredNetworkViewLateralPad = lateralPad;
    }

    public int getMirroredNetworkViewHeartbeatTicks() {
        return mirroredNetworkViewHeartbeatTicks;
    }

    public void setMirroredNetworkViewHeartbeatTicks(int ticks) {
        this.mirroredNetworkViewHeartbeatTicks = ticks;
    }

    public int getMirroredNetworkViewEntityIntervalTicks() {
        return mirroredNetworkViewEntityIntervalTicks;
    }

    public void setMirroredNetworkViewEntityIntervalTicks(int ticks) {
        this.mirroredNetworkViewEntityIntervalTicks = ticks;
    }

    public int getMirroredNetworkViewUnsubscribeGraceSeconds() {
        return mirroredNetworkViewUnsubscribeGraceSeconds;
    }

    public void setMirroredNetworkViewUnsubscribeGraceSeconds(int seconds) {
        this.mirroredNetworkViewUnsubscribeGraceSeconds = seconds;
    }

    public String getMirroredNetworkViewFallbackBlock() {
        return mirroredNetworkViewFallbackBlock;
    }

    public void setMirroredNetworkViewFallbackBlock(String blockState) {
        this.mirroredNetworkViewFallbackBlock = blockState == null ? "minecraft:air" : blockState;
    }

    public boolean isMirroredBlackoutBackground() {
        return mirroredBlackoutBackground;
    }

    public void setMirroredBlackoutBackground(boolean enabled) {
        this.mirroredBlackoutBackground = enabled;
    }

    public BlackoutColor getMirroredBlackoutColor() {
        return mirroredBlackoutColor;
    }

    public void setMirroredBlackoutColor(BlackoutColor color) {
        this.mirroredBlackoutColor = color == null ? BlackoutColor.BLACK : color;
    }

    public int getMirroredActivationRange() {
        return mirroredActivationRange;
    }

    public void setMirroredActivationRange(int rangeBlocks) {
        this.mirroredActivationRange = rangeBlocks;
    }

    public ProjectionRenderMode getMirroredRenderMode() {
        return mirroredRenderMode;
    }

    public void setMirroredRenderMode(ProjectionRenderMode mode) {
        this.mirroredRenderMode = mode == null ? ProjectionRenderMode.VENTICULAR : mode;
    }

    public AmbientParticleStyle getMirroredAmbientStyle() {
        return mirroredAmbientStyle;
    }

    public void setMirroredAmbientStyle(AmbientParticleStyle style) {
        this.mirroredAmbientStyle = style == null ? AmbientParticleStyle.SPARKS : style;
    }

    public int getMirroredAmbientColor() {
        return mirroredAmbientColor;
    }

    public void setMirroredAmbientColor(int color) {
        this.mirroredAmbientColor = color;
    }

    public ApertureCoating getMirroredCoating() {
        return mirroredCoating;
    }

    public void setMirroredCoating(ApertureCoating coating) {
        this.mirroredCoating = coating == null ? ApertureCoating.NONE : coating;
    }

    public ViewStyle getMirroredStyle() {
        return mirroredStyle;
    }

    public void setMirroredStyle(ViewStyle style) {
        this.mirroredStyle = style == null ? ViewStyle.NONE : style;
    }

    public String getMirroredSurfaceSkin() {
        return mirroredSurfaceSkin;
    }

    public void setMirroredSurfaceSkin(String skin) {
        this.mirroredSurfaceSkin = skin == null ? "" : skin;
    }

    /** Replicated lane-owned settings (keys prefixed by the owning extension key) mirrored from the peer. */
    public void putMirroredExtensionSetting(String key, String value) {
        if (key == null || value == null) {
            return;
        }
        mirroredExtensionSettings.put(key, value);
    }

    public String mirroredExtensionSetting(String key) {
        return key == null ? null : mirroredExtensionSettings.get(key);
    }

    public Map<String, String> mirroredExtensionSettings() {
        return Collections.unmodifiableMap(mirroredExtensionSettings);
    }
}
