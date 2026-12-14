package art.arcane.wormholes.modded;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.crossing.ScaleRule;
import art.arcane.wormholes.network.PortalSettingsTarget;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.portal.PortalArrivalMode;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.ExactItemPayment;
import art.arcane.wormholes.config.toml.RulesConfig;
import art.arcane.wormholes.rules.RuleDocument;
import art.arcane.wormholes.rules.RuleDocumentCodec;
import art.arcane.wormholes.portal.TravelCurrencyAmount;
import art.arcane.wormholes.portal.BlackoutColor;
import art.arcane.optics.frame.QuarterTurn;
import art.arcane.wormholes.portal.NetworkViewQuality;
import art.arcane.optics.fidelity.AtmosphereMode;
import art.arcane.optics.fidelity.AcousticsProfile;
import art.arcane.optics.volume.LodProfile;
import art.arcane.wormholes.transit.MomentumPolicy;
import art.arcane.wormholes.transit.OrientationPolicy;
import art.arcane.wormholes.transit.ScaleRuleSettings;
import art.arcane.wormholes.transit.TransitionProfile;
import art.arcane.wormholes.portal.PortalPermissionMode;
import art.arcane.wormholes.portal.PortalSurfaceSkins;
import art.arcane.wormholes.portal.ProjectionRenderMode;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import art.arcane.wormholes.access.PortalAdmissionPolicy;
import art.arcane.wormholes.access.PortalRole;
import art.arcane.wormholes.access.PortalPermissionKey;
import art.arcane.wormholes.portal.Portal;
import art.arcane.wormholes.network.mesh.DestinationPolicy;
import art.arcane.wormholes.portal.DimensionalPortalKind;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.aperture.ApertureCells;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.wormholes.portal.ShapedAperture;
import art.arcane.wormholes.portal.PortalStateCodec;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.portal.rtp.RtpSettings;
import art.arcane.wormholes.portal.rtp.RtpSettingsCodec;
import art.arcane.wormholes.portal.ProjectionMode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.Objects;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MinecraftPortal extends Portal implements PortalSettingsTarget {
    private static final Logger LOGGER = LoggerFactory.getLogger("Wormholes");
    private static final String APERTURE_SHAPE = "apertureShape";
    private static final String COATING_OPACITY = "coating.opacity";
    private static final String COATING_SHEEN = "coating.sheen";
    private static final String COATING_COLOR = "coating.color";
    private static final String STYLE_GRID_COLUMNS = "style.gridColumns";
    private static final String STYLE_GRID_ROWS = "style.gridRows";
    private static final String STYLE_FILTER = "style.filter";
    private static final String STYLE_FRAME_RATIO = "style.frameRatio";
    private static final String STYLE_MAX_HZ = "style.maxHz";
    private static final String STYLE_HOLD = "style.hold";
    private static final String STYLE_TRAIL_HALF_LIFE = "style.trailHalfLife";

    private final ApertureCells built;
    private final ApertureCells geometry = new ApertureCells();
    private final String worldKey;
    private final ResourceKey<Level> dimensionKey;
    private final Map<String, Object> values;
    private boolean open = true;
    private DestinationPolicy meshPolicy;
    private ShapedAperture shaped;
    private final PortalPlacement placement;

    public MinecraftPortal(Definition definition) {
        super(definition.state().id(), definition.state().origin());
        restore(definition.state());
        built = definition.geometry();
        worldKey = definition.worldKey();
        var dimension = worldKey == null ? null : ResourceLocation.tryParse(worldKey);
        dimensionKey = dimension == null ? null : ResourceKey.create(Registries.DIMENSION, dimension);
        values = new LinkedHashMap<>(definition.values());
        meshPolicy = DestinationPolicy.decode(values.get("mesh.policy") instanceof String encoded ? encoded : "");
        values.putIfAbsent("access.permissionKey", PortalPermissionKey.sanitize(definition.state().name()));
        if (!definition.state().explicitFrame()) {
            applyFrame(Frame.derive(built.getArea(), getDirection()));
        }
        placement = new PortalPlacement(values);
        placement.reframe(getOrigin(), getFrame(), built.getArea());
        restoreApertureShape();
        setNetworkViewDepth(getNetworkViewDepth());
        setNetworkViewLateralPad(getNetworkViewLateralPad());
        setNetworkViewHeartbeatTicks(getNetworkViewHeartbeatTicks());
        setNetworkViewEntityIntervalTicks(getNetworkViewEntityIntervalTicks());
        setNetworkViewUnsubscribeGraceSeconds(getNetworkViewUnsubscribeGraceSeconds());
        setActivationRange(getActivationRange());
        setAmbientColor(getAmbientColor());
    }

    public static MinecraftPortal read(Map<String, Object> values) {
        ApertureCells geometry = new ApertureCells();
        Map<String, Object> structure = PortalStateCodec.object(values, "structure");
        PortalStateCodec.readGeometry(structure, geometry);
        State state = PortalStateCodec.read(values);
        if (!geometry.getBlockPositions().isEmpty()) {
            state = new State(state.id(), geometry.getApertureCenter(), state.name(), state.frame(), state.explicitFrame());
        }
        return new MinecraftPortal(new Definition(state, geometry,
            PortalStateCodec.string(structure, "worldKey"), values));
    }

    public Map<String, Object> write() {
        Map<String, Object> result = new LinkedHashMap<>(values);
        PortalStateCodec.write(result, new State(getId(), getOrigin(), getName(), getFrame(), true));
        result.put("structure", PortalStateCodec.writeGeometry(worldKey, built));
        placement.write(result);
        return result;
    }

    @Override
    public boolean isRemote() {
        return false;
    }

    public ApertureCells getGeometry() {
        return geometry;
    }

    public ApertureCells getBuiltGeometry() {
        return built;
    }

    public ShapeDescriptor getApertureShape() {
        ShapedAperture current = shaped;
        return current == null ? ShapeDescriptor.FULL : current.shape();
    }

    public boolean acceptsApertureShape(ShapeDescriptor shape) {
        return shape == null || shape.isFull() || built.getArea() != null && ShapedAperture.of(built, getFrame(), shape) != null;
    }

    public boolean setApertureShape(ShapeDescriptor shape) {
        ShapeDescriptor requested = shape == null ? ShapeDescriptor.FULL : shape;
        if (requested.isFull()) {
            shaped = null;
            values.remove(APERTURE_SHAPE);
            geometry.restore(built.getArea(), built.getBlockPositions());
            return true;
        }
        ShapedAperture candidate = built.getArea() == null ? null : ShapedAperture.of(built, getFrame(), requested);
        if (candidate == null) {
            return false;
        }
        shaped = candidate;
        values.put(APERTURE_SHAPE, requested.format());
        geometry.restore(built.getArea(), candidate.cells());
        return true;
    }

    public ApertureDescriptor shapeOutline() {
        ShapedAperture current = shaped;
        return current == null ? null : current.outline();
    }

    public boolean admits(Vec3d intersection, double eyeHeight) {
        ShapedAperture current = shaped;
        return current == null ? geometry.contains(intersection)
            : intersection != null && current.admits(intersection.x(), intersection.y(), intersection.z(), eyeHeight);
    }

    public PortalPose basePose() {
        return placement.base();
    }

    public boolean hasPose() {
        return placement.moved();
    }

    public PortalPose pose() {
        return placement.pose();
    }

    public Frame meshFrame() {
        return hasPose() ? placement.meshFrame() : getFrame();
    }

    public Vec3d meshOrigin(boolean front) {
        return hasPose() ? placement.meshOrigin(front) : getOrigin();
    }

    public Vec3d placedPoint(Vec3d template) {
        return placement.placedPoint(template);
    }

    public Vec3d placedAnchor() {
        return placement.anchor();
    }

    public Box placedArea() {
        return hasPose() ? PortalFootprint.area(pose(), 0) : geometry.getArea();
    }

    public PortalPose previousPose() {
        return placement.previous();
    }

    public PortalPose previousPose(long gameTime) {
        return poseTick() == gameTime ? previousPose() : pose();
    }

    public long poseTick() {
        return placement.tick();
    }

    public void setPose(PortalPose pose) {
        placement.set(pose);
    }

    PortalPlacement placement() {
        return placement;
    }

    /** Test a normalized hit in the original cell mask, including any analytic shape. */
    public boolean containsPose(double u, double v) {
        if (!(u >= 0 && u <= 1 && v >= 0 && v <= 1)) {
            return false;
        }
        Vec3d point = basePose().point(Math.clamp(u, 1.0E-8D, 1.0D - 1.0E-8D), Math.clamp(v, 1.0E-8D, 1.0D - 1.0E-8D));
        return shaped == null ? geometry.containsBlock(point.blockX(), point.blockY(), point.blockZ())
            : shaped.contains(point.x(), point.y(), point.z());
    }

    ResourceKey<Level> dimensionKey() {
        return dimensionKey;
    }

    public String getWorldKey() {
        return worldKey;
    }

    public UUID getOwner() {
        return UUID.fromString(PortalStateCodec.string(values, "owner"));
    }

    public PortalType getType() {
        return PortalType.valueOf(PortalStateCodec.string(values, "type"));
    }

    public UUID getDestinationId() {
        if (!(values.get("tunnel") instanceof Map<?, ?> tunnel) || !(tunnel.get("destination") instanceof String id)) {
            return null;
        }
        return UUID.fromString(id);
    }

    public String getTunnelType() {
        return values.get("tunnel") instanceof Map<?, ?> tunnel ? String.valueOf(tunnel.get("type")) : "";
    }

    public boolean isOpen() {
        return open;
    }

    public void setOpen(boolean open) {
        this.open = open;
    }

    public void setFrame(Frame frame) {
        applyFrame(frame);
    }

    @Override
    protected void applyFrame(Frame frame) {
        super.applyFrame(frame);
        if (placement != null) {
            placement.reframe(getOrigin(), frame, built.getArea());
        }
        if (shaped != null && !setApertureShape(shaped.shape())) {
            setApertureShape(ShapeDescriptor.FULL);
        }
    }

    public ProjectionMode getProjectionMode() {
        return "OFF".equals(values.get("projectionMode")) ? ProjectionMode.OFF : ProjectionMode.ON;
    }

    public RuleDocument ruleDocument(RulesConfig limits) {
        return values.containsKey("rules.document")
            ? RuleDocumentCodec.fromJson(PortalStateCodec.object(values, "rules.document"), limits) : RuleDocument.EMPTY;
    }

    public void setRuleDocument(RuleDocument document) {
        if (document.isInert()) {
            values.remove("rules.document");
        } else {
            values.put("rules.document", RuleDocumentCodec.toJson(document));
        }
    }

    public Map<String, Object> ruleCharges() {
        return values.containsKey("rules.charges") ? PortalStateCodec.object(values, "rules.charges") : Map.of();
    }

    public void setRuleCharges(Map<String, Object> charges) {
        if (charges.isEmpty()) {
            values.remove("rules.charges");
        } else {
            values.put("rules.charges", Map.copyOf(charges));
        }
    }

    public void setItemTravelCost(String encoded) {
        int quantity = values.get("travelCost") instanceof Map<?, ?> price && "VANILLA".equals(price.get("type"))
            && price.get("quantity") instanceof Number number ? number.intValue() : 1;
        values.put("travelCost", Map.of("type", "VANILLA", "item", Objects.requireNonNull(encoded),
            "quantity", ExactItemPayment.clampQuantity(quantity)));
    }

    public void setTravelCostQuantity(int quantity) {
        if (values.get("travelCost") instanceof Map<?, ?> price && "VANILLA".equals(price.get("type"))) {
            values.put("travelCost", Map.of("type", "VANILLA", "item", price.get("item"),
                "quantity", ExactItemPayment.clampQuantity(quantity)));
        }
    }

    public void setCurrencyTravelCost(String amount) {
        values.put("travelCost", Map.of("type", "VAULT", "amount", TravelCurrencyAmount.parse(amount).toPlainString()));
    }

    public void clearTravelCost() {
        values.remove("travelCost");
    }

    public void setProjectionMode(ProjectionMode mode) {
        values.put("projectionMode", mode.name());
    }

    public boolean isMirrorMode() {
        return flag("mirrorMode", false);
    }

    public void setMirrorMode(boolean enabled) {
        if (enabled && isManaged()) {
            return;
        }
        values.put("mirrorMode", enabled);
        if (enabled) {
            if (getType() == PortalType.RTP) {
                values.put("type", PortalType.PORTAL.name());
            }
            values.remove("tunnel");
        }
    }

    public boolean isOutgoingTraversalsEnabled() {
        return getDimensionalKind() != DimensionalPortalKind.END_EXIT && flag("outgoingTraversalsEnabled", true);
    }

    public void setOutgoingTraversalsEnabled(boolean enabled) {
        values.put("outgoingTraversalsEnabled", enabled);
    }

    public boolean isIncomingTraversalsEnabled() {
        return getDimensionalKind() != DimensionalPortalKind.END_EXIT && flag("incomingTraversalsEnabled", true);
    }

    public void setIncomingTraversalsEnabled(boolean enabled) {
        values.put("incomingTraversalsEnabled", enabled);
    }

    public boolean isManaged() {
        return getDimensionalKind().isManagedPortal();
    }

    public DimensionalPortalKind getDimensionalKind() {
        return DimensionalPortalKind.fromName(String.valueOf(values.getOrDefault("dimensionalPortalKind", "NONE")));
    }

    public void setDimensionalKind(DimensionalPortalKind kind) {
        values.put("dimensionalPortalKind", Objects.requireNonNull(kind).name());
    }

    public UUID getCounterpartId() {
        return values.get("dimensionalCounterpartId") instanceof String id ? UUID.fromString(id) : null;
    }

    public void setCounterpartId(UUID id) {
        if (id == null) {
            values.remove("dimensionalCounterpartId");
        } else {
            values.put("dimensionalCounterpartId", id.toString());
        }
    }

    public boolean canManage(UUID playerId, boolean administrator) {
        PortalRole role = role(playerId);
        return administrator || role != null && role.manages()
            || !getId().equals(getOwner()) && getOwner().equals(playerId);
    }

    public boolean allows(UUID playerId, boolean bypass, Predicate<String> permissions, boolean nameAlias) {
        Map<String, Object> roles = roles();
        boolean whitelist = false;
        for (Object value : roles.values()) {
            PortalRole role = storedRole(value);
            if (role != null && role.trusted()) {
                whitelist = true;
                break;
            }
        }
        boolean groupAllowed = false;
        if (values.get("access.groups") instanceof List<?> groups) {
            for (Object group : groups) {
                if (group instanceof String node && permissions.test(node)) {
                    groupAllowed = true;
                    break;
                }
            }
        }
        String nameKey = sanitize(getName());
        String key = String.valueOf(values.getOrDefault("access.permissionKey", nameKey));
        boolean hasPermission = permissions.test("wormholes.portal." + key)
            || nameAlias && !key.equals(nameKey) && permissions.test("wormholes.portal." + nameKey);
        boolean permissionAllowed = "WHITELIST".equals(values.get("permissionMode")) ? hasPermission : !hasPermission;
        return PortalAdmissionPolicy.allows(new PortalAdmissionPolicy.Admission(playerId, getOwner(), role(playerId),
            bypass, true, groupAllowed, whitelist, permissionAllowed));
    }

    @Override
    public int getNetworkViewDepth() {
        return intValue("networkViewDepth", 64);
    }

    @Override
    public void setNetworkViewDepth(int value) {
        values.put("networkViewDepth", Math.max(1, Math.min(128, value)));
    }

    @Override
    public int getNetworkViewLateralPad() {
        return intValue("networkViewLateralPad", 48);
    }

    @Override
    public void setNetworkViewLateralPad(int value) {
        values.put("networkViewLateralPad", Math.max(0, Math.min(64, value)));
    }

    @Override
    public int getNetworkViewHeartbeatTicks() {
        return intValue("networkViewHeartbeatTicks", 60);
    }

    @Override
    public void setNetworkViewHeartbeatTicks(int value) {
        values.put("networkViewHeartbeatTicks", Math.max(2, Math.min(600, value)));
    }

    @Override
    public int getNetworkViewEntityIntervalTicks() {
        return intValue("networkViewEntityIntervalTicks", 10);
    }

    @Override
    public void setNetworkViewEntityIntervalTicks(int value) {
        values.put("networkViewEntityIntervalTicks", Math.max(2, Math.min(600, value)));
    }

    @Override
    public int getNetworkViewUnsubscribeGraceSeconds() {
        return intValue("networkViewUnsubscribeGraceSeconds", 30);
    }

    @Override
    public void setNetworkViewUnsubscribeGraceSeconds(int value) {
        values.put("networkViewUnsubscribeGraceSeconds", Math.max(5, Math.min(600, value)));
    }

    @Override
    public int getAmbientColor() {
        return intValue("ambientColor", 0xB969FF);
    }

    @Override
    public void setAmbientColor(int value) {
        values.put("ambientColor", Math.max(0, Math.min(0xFFFFFF, value)));
    }

    @Override
    public ApertureCoating getCoating() {
        return new ApertureCoating(floatValue(COATING_OPACITY, ApertureCoating.DEFAULT_OPACITY),
            floatValue(COATING_SHEEN, ApertureCoating.DEFAULT_SHEEN), intValue(COATING_COLOR, ApertureCoating.DEFAULT_RGB));
    }

    @Override
    public void setCoating(ApertureCoating coating) {
        ApertureCoating next = coating == null ? ApertureCoating.NONE : coating;
        if (next.equals(ApertureCoating.NONE)) {
            values.remove(COATING_OPACITY);
            values.remove(COATING_SHEEN);
            values.remove(COATING_COLOR);
            return;
        }
        values.put(COATING_OPACITY, (double) next.opacity());
        values.put(COATING_SHEEN, (double) next.sheen());
        values.put(COATING_COLOR, next.rgb());
    }

    @Override
    public ViewStyle getStyle() {
        return new ViewStyle(intValue(STYLE_GRID_COLUMNS, 0), intValue(STYLE_GRID_ROWS, 0),
            enumValue(ViewStyle.Filter.class, STYLE_FILTER, ViewStyle.Filter.NEAREST), floatValue(STYLE_FRAME_RATIO, 1.0F),
            floatValue(STYLE_MAX_HZ, 0.0F), flag(STYLE_HOLD, false), floatValue(STYLE_TRAIL_HALF_LIFE, 0.0F));
    }

    @Override
    public void setStyle(ViewStyle style) {
        ViewStyle next = style == null ? ViewStyle.NONE : style;
        if (next.equals(ViewStyle.NONE)) {
            values.remove(STYLE_GRID_COLUMNS);
            values.remove(STYLE_GRID_ROWS);
            values.remove(STYLE_FILTER);
            values.remove(STYLE_FRAME_RATIO);
            values.remove(STYLE_MAX_HZ);
            values.remove(STYLE_HOLD);
            values.remove(STYLE_TRAIL_HALF_LIFE);
            return;
        }
        values.put(STYLE_GRID_COLUMNS, next.gridColumns());
        values.put(STYLE_GRID_ROWS, next.gridRows());
        values.put(STYLE_FILTER, next.filter().name());
        values.put(STYLE_FRAME_RATIO, (double) next.frameRatio());
        values.put(STYLE_MAX_HZ, (double) next.maxHz());
        values.put(STYLE_HOLD, next.hold());
        values.put(STYLE_TRAIL_HALF_LIFE, (double) next.trailHalfLife());
    }

    @Override
    public boolean isBlackoutBackground() {
        return flag("blackoutBackground", false);
    }

    @Override
    public void setBlackoutBackground(boolean enabled) {
        values.put("blackoutBackground", enabled);
    }

    @Override
    public boolean isSettingsSyncEnabled() {
        return flag("settingsSyncEnabled", true);
    }

    @Override
    public void setSettingsSyncEnabled(boolean enabled) {
        values.put("settingsSyncEnabled", enabled);
    }

    @Override
    public BlackoutColor getBlackoutColor() {
        return enumValue(BlackoutColor.class, "blackoutColor", BlackoutColor.BLACK);
    }

    @Override
    public void setBlackoutColor(BlackoutColor value) {
        values.put("blackoutColor", (value == null ? BlackoutColor.BLACK : value).name());
    }

    @Override
    public ProjectionRenderMode getRenderMode() {
        return enumValue(ProjectionRenderMode.class, "renderMode", ProjectionRenderMode.VENTICULAR);
    }

    @Override
    public void setRenderMode(ProjectionRenderMode value) {
        values.put("renderMode", (value == null ? ProjectionRenderMode.VENTICULAR : value).name());
    }

    @Override
    public AmbientParticleStyle getAmbientStyle() {
        return enumValue(AmbientParticleStyle.class, "ambientStyle", AmbientParticleStyle.SPARKS);
    }

    @Override
    public void setAmbientStyle(AmbientParticleStyle value) {
        values.put("ambientStyle", (value == null ? AmbientParticleStyle.SPARKS : value).name());
    }

    @Override
    public PortalPermissionMode getPermissionMode() {
        return enumValue(PortalPermissionMode.class, "permissionMode", PortalPermissionMode.BLACKLIST);
    }

    @Override
    public void setPermissionMode(PortalPermissionMode value) {
        values.put("permissionMode", (value == null ? PortalPermissionMode.BLACKLIST : value).name());
    }

    @Override
    public QuarterTurn getMirrorRotation() {
        return QuarterTurn.fromDegrees(intValue("mirrorRotationDegrees", 0));
    }

    @Override
    public void setMirrorRotation(QuarterTurn rotation) {
        values.put("mirrorRotationDegrees", (rotation == null ? QuarterTurn.DEGREES_0 : rotation).getDegrees());
    }

    @Override
    public int getActivationRange() {
        return intValue("activationRange", 0);
    }

    @Override
    public void setActivationRange(int value) {
        values.put("activationRange", value <= 0 ? 0 : Math.max(8, Math.min(256, value)));
    }

    @Override
    public String getNetworkViewFallbackBlock() {
        return String.valueOf(values.getOrDefault("networkViewFallbackBlock", "minecraft:air"));
    }

    @Override
    public void setNetworkViewFallbackBlock(String value) {
        String normalized = value == null || value.isBlank() ? "minecraft:air" : value.trim();
        try {
            normalized = BlockStateParser.serialize(BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), normalized, false).blockState());
        } catch (CommandSyntaxException error) {
            normalized = "minecraft:air";
        }
        values.put("networkViewFallbackBlock", normalized);
    }

    @Override
    public String getSurfaceSkin() {
        return String.valueOf(values.getOrDefault("surfaceSkin", ""));
    }

    @Override
    public void setSurfaceSkin(String skin) {
        values.put("surfaceSkin", PortalSurfaceSkins.normalizeSkin(skin));
    }

    public boolean isPublicLookLabel() {
        return flag("publicLookLabel", false);
    }

    public void setPublicLookLabel(boolean enabled) {
        values.put("publicLookLabel", enabled);
    }

    public PortalArrivalMode getArrivalMode() {
        return values.get("arrivalMode") instanceof String mode ? PortalArrivalMode.parse(mode) : PortalArrivalMode.PORTAL;
    }

    public void setArrivalMode(PortalArrivalMode mode) {
        values.put("arrivalMode", (mode == null ? PortalArrivalMode.PORTAL : mode).name());
    }

    public String getDestinationServer() {
        return values.get("tunnel") instanceof Map<?, ?> tunnel && tunnel.get("server") instanceof String server ? server : null;
    }

    private void restoreApertureShape() {
        if (!(values.get(APERTURE_SHAPE) instanceof String stored) || stored.isBlank()) {
            setApertureShape(ShapeDescriptor.FULL);
            return;
        }
        ShapeDescriptor shape;
        try {
            shape = ShapeDescriptor.parse(stored);
        } catch (IllegalArgumentException exception) {
            setApertureShape(ShapeDescriptor.FULL);
            LOGGER.warn("Portal {} has an unreadable aperture shape \"{}\" ({}); using a full aperture", getId(), stored, exception.getMessage());
            return;
        }
        if (!setApertureShape(shape)) {
            setApertureShape(ShapeDescriptor.FULL);
            LOGGER.warn("Portal {} aperture shape {} leaves no open cell in its frame; using a full aperture", getId(), shape.format());
        }
    }

    private int intValue(String key, int fallback) {
        return values.get(key) instanceof Number number ? number.intValue() : fallback;
    }

    private float floatValue(String key, float fallback) {
        return values.get(key) instanceof Number number ? number.floatValue() : fallback;
    }

    private <E extends Enum<E>> E enumValue(Class<E> type, String key, E fallback) {
        if (values.get(key) instanceof String name) {
            try {
                return Enum.valueOf(type, name);
            } catch (IllegalArgumentException error) {
                return fallback;
            }
        }
        return fallback;
    }

    public DestinationPolicy meshPolicy() {
        return meshPolicy;
    }

    public void setMeshPolicy(String encoded) {
        meshPolicy = DestinationPolicy.decode(encoded);
        if (encoded == null) {
            values.remove("mesh.policy");
        } else {
            values.put("mesh.policy", encoded);
        }
    }

    public void setNexusValue(String key, Object value) {
        if (value == null) {
            values.remove("nexus." + key);
        } else {
            values.put("nexus." + key, value);
        }
    }

    public NetworkViewQuality getNetworkViewQuality() {
        return flag("networkViewCustomSelected", false) ? NetworkViewQuality.CUSTOM : NetworkViewQuality.from(
            getNetworkViewDepth(), getNetworkViewHeartbeatTicks(), getNetworkViewEntityIntervalTicks(), getNetworkViewUnsubscribeGraceSeconds());
    }

    public void setNetworkViewQuality(NetworkViewQuality quality) {
        values.put("networkViewCustomSelected", quality == NetworkViewQuality.CUSTOM);
        if (quality != NetworkViewQuality.CUSTOM) {
            setNetworkViewDepth(quality.getDepth());
            setNetworkViewHeartbeatTicks(quality.getHeartbeatTicks());
            setNetworkViewEntityIntervalTicks(quality.getEntityIntervalTicks());
            setNetworkViewUnsubscribeGraceSeconds(quality.getUnsubscribeGraceSeconds());
        }
    }

    public AtmosphereMode getAtmosphereMode() {
        return AtmosphereMode.parse(text("fidelity.atmosphere"), null);
    }

    public void setAtmosphereMode(AtmosphereMode mode) {
        setOverride("fidelity.atmosphere", mode == null ? null : mode.configName());
    }

    public AcousticsProfile getAcousticsProfile() {
        return AcousticsProfile.parse(text("fidelity.acoustics"), null);
    }

    public void setAcousticsProfile(AcousticsProfile profile) {
        setOverride("fidelity.acoustics", profile == null ? null : profile.configName());
    }

    public LodProfile getLodProfile() {
        return LodProfile.parse(text("fidelity.lod"), null);
    }

    public void setLodProfile(LodProfile profile) {
        setOverride("fidelity.lod", profile == null ? null : profile.configName());
    }

    public Boolean getBlockEntities() {
        return values.get("fidelity.block_entities") instanceof Boolean enabled ? enabled : null;
    }

    public void setBlockEntities(Boolean enabled) {
        setOverride("fidelity.block_entities", enabled);
    }

    public MomentumPolicy getMomentum() {
        return MomentumPolicy.decode(text("transit.momentum"));
    }

    public void setMomentum(MomentumPolicy policy) {
        setOverride("transit.momentum", policy == null ? null : policy.encode());
    }

    public OrientationPolicy getOrientation() {
        return OrientationPolicy.parse(text("transit.orientation"), null);
    }

    public void setOrientation(OrientationPolicy policy) {
        setOverride("transit.orientation", policy == null ? null : policy.name());
    }

    public boolean isGravityRotationEnabled() {
        return Boolean.TRUE.equals(values.get("transit.gravityRotation"));
    }

    public void setGravityRotationEnabled(boolean enabled) {
        if (enabled) {
            values.put("transit.gravityRotation", Boolean.TRUE);
        } else {
            values.remove("transit.gravityRotation");
        }
    }

    public boolean isMembrane() {
        return Boolean.TRUE.equals(values.get("transit.membrane"));
    }

    public void setMembrane(boolean enabled) {
        values.put("transit.membrane", enabled);
    }

    public boolean isBounce() {
        return Boolean.TRUE.equals(values.get("transit.bounce"));
    }

    public void setBounce(boolean enabled) {
        values.put("transit.bounce", enabled);
    }

    public ScaleRule getScaleRule() {
        return ScaleRuleSettings.parse(text(ScaleRuleSettings.MODE), text(ScaleRuleSettings.MIN), text(ScaleRuleSettings.MAX));
    }

    public void setScaleRule(ScaleRule rule) {
        boolean standard = rule == null || ScaleRuleSettings.isDefault(rule);
        setOverride(ScaleRuleSettings.MODE, standard ? null : ScaleRuleSettings.format(rule.mode()));
        setOverride(ScaleRuleSettings.MIN, standard ? null : ScaleRuleSettings.format(rule.min()));
        setOverride(ScaleRuleSettings.MAX, standard ? null : ScaleRuleSettings.format(rule.max()));
    }

    public TransitionProfile getTransitionProfile() {
        return TransitionProfile.decode(text("transit.profile"));
    }

    public void setTransitionProfile(TransitionProfile profile) {
        setOverride("transit.profile", profile == null || profile.isNone() ? null : profile.encode());
    }

    private void setOverride(String key, Object value) {
        if (value == null) {
            values.remove(key);
        } else {
            values.put(key, value);
        }
    }

    public Object setting(String key) {
        return values.get(key);
    }

    private String text(String key) {
        return values.get(key) instanceof String value ? value : "";
    }

    void link(MinecraftPortal destination) {
        values.put("tunnel", Map.of("type", worldKey.equals(destination.worldKey) ? "LOCAL" : "DIMENSIONAL",
            "destination", destination.getId().toString()));
    }

    public boolean linkRemote(String serverName, UUID destinationId) {
        if (isMirrorMode() || isManaged() || getType() == PortalType.RTP) {
            return false;
        }
        values.remove("dimensionalCounterpartId");
        values.put("tunnel", Map.of("type", "UNIVERSAL", "server", Objects.requireNonNull(serverName),
            "destination", Objects.requireNonNull(destinationId).toString()));
        return true;
    }

    void unlink() {
        values.remove("tunnel");
    }

    public Map<UUID, PortalRole> getRoles() {
        Map<UUID, PortalRole> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : roles().entrySet()) {
            PortalRole role = storedRole(entry.getValue());
            if (role != null) {
                result.put(UUID.fromString(entry.getKey()), role);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    public void setRole(UUID playerId, PortalRole role) {
        Objects.requireNonNull(playerId, "playerId");
        if (playerId.equals(getOwner())) {
            throw new IllegalArgumentException("The portal owner cannot have an access override");
        }
        Map<String, Object> changed = new LinkedHashMap<>(roles());
        if (role == null) {
            changed.remove(playerId.toString());
        } else {
            changed.put(playerId.toString(), role.name());
        }
        values.put("access.roles", changed);
    }

    public void setOwner(UUID owner) {
        Objects.requireNonNull(owner, "owner");
        values.put("access.transferredFrom", getOwner().toString());
        values.put("owner", owner.toString());
        Map<String, Object> changed = new LinkedHashMap<>(roles());
        changed.remove(owner.toString());
        values.put("access.roles", changed);
    }

    public void setType(PortalType type) {
        if (isManaged()) {
            throw new IllegalStateException("Managed doorway type cannot be changed");
        }
        PortalType previous = getType();
        Objects.requireNonNull(type);
        if ((previous == PortalType.GATEWAY) != (type == PortalType.GATEWAY) || previous == PortalType.RTP || type == PortalType.RTP) {
            values.remove("tunnel");
        }
        values.put("type", type.name());
        if (type == PortalType.RTP) {
            values.put("mirrorMode", false);
            values.remove("tunnel");
        }
    }

    public void setRtpSettings(RtpSettings settings) {
        values.put("rtp", RtpSettingsCodec.writeSettings(Objects.requireNonNull(settings)));
    }

    public String getPermissionKey() {
        return String.valueOf(values.get("access.permissionKey"));
    }

    public void setPermissionKey(String key) {
        if (!PortalPermissionKey.isValid(key)) {
            throw new IllegalArgumentException("Invalid portal permission key");
        }
        values.put("access.permissionKey", key);
    }

    public List<String> getGroups() {
        List<String> groups = new ArrayList<>();
        if (values.get("access.groups") instanceof List<?> stored) {
            for (Object group : stored) {
                if (group instanceof String node && !node.isBlank() && !groups.contains(node)) {
                    groups.add(node);
                }
            }
        }
        return List.copyOf(groups);
    }

    public boolean addGroup(String node) {
        String requested = node == null ? "" : node.trim();
        List<String> groups = new ArrayList<>(getGroups());
        if (requested.isEmpty() || groups.contains(requested)) {
            return false;
        }
        groups.add(requested);
        values.put("access.groups", groups);
        return true;
    }

    public boolean clearGroups() {
        if (getGroups().isEmpty()) {
            return false;
        }
        values.put("access.groups", new ArrayList<>());
        return true;
    }

    public boolean isListed() {
        return flag("access.listed", true);
    }

    public void setListed(boolean listed) {
        values.put("access.listed", listed);
    }

    public PortalRole role(UUID playerId) {
        return storedRole(roles().get(playerId.toString()));
    }

    /** The role a stored roles entry names; null for an absent entry or anything that is not a role name. */
    private static PortalRole storedRole(Object stored) {
        return stored instanceof String name ? PortalRole.fromName(name) : null;
    }

    private Map<String, Object> roles() {
        return values.get("access.roles") instanceof Map<?, ?> ? PortalStateCodec.object(values, "access.roles") : Map.of();
    }

    private boolean flag(String key, boolean fallback) {
        return values.get(key) instanceof Boolean enabled ? enabled : fallback;
    }

    private static String sanitize(String name) {
        return PortalPermissionKey.sanitize(name);
    }

    public record Definition(State state, ApertureCells geometry, String worldKey, Map<String, Object> values) {
    }
}
