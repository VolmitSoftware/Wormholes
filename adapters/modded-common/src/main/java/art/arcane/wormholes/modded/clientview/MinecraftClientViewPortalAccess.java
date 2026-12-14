package art.arcane.wormholes.modded.clientview;

import art.arcane.optics.interaction.ViewPick;
import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.config.WormholesSettings;
import art.arcane.wormholes.config.toml.ProjectionConfig;
import art.arcane.wormholes.config.toml.RenderConfig;
import art.arcane.wormholes.door.view.DoorApertureFrames;
import art.arcane.optics.view.WorldChangeTracker;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.MinecraftPortalRegistry;
import art.arcane.wormholes.modded.MinecraftProjectionService;
import art.arcane.wormholes.modded.MinecraftProjectionWorldView;
import art.arcane.wormholes.modded.MinecraftProjectorBlocks;
import art.arcane.wormholes.modded.MinecraftProjectorPortalAccess;
import art.arcane.wormholes.modded.MinecraftViewPlates;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.optics.stream.BrickLightSource;
import art.arcane.optics.stream.SectionBiomes;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.SessionPalette;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.frame.QuarterTurn;
import art.arcane.optics.frame.ViewWindow;
import art.arcane.optics.client.MeshPlan;
import art.arcane.optics.frame.Similarity;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.render.FidelitySettings;
import art.arcane.optics.claim.BlockClaim;
import art.arcane.optics.scan.PassRevision;
import art.arcane.optics.fidelity.AcousticsProfile;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.recursion.ClientRecursionPlanner;
import art.arcane.optics.stream.ViewStreamEndpoints;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.wormholes.network.client.ClientViewExtensions;
import art.arcane.wormholes.network.client.LocalDestination;
import art.arcane.wormholes.network.client.LocalDestinationExtension;
import art.arcane.wormholes.network.client.RootSource;
import art.arcane.wormholes.network.client.RootSourceExtension;
import art.arcane.optics.plate.PlateLease;
import art.arcane.optics.plate.ViewPlate;
import art.arcane.optics.math.BlockBox;
import art.arcane.optics.view.ContentView;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import art.arcane.wormholes.portal.ApertureKind;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.server.level.ServerLevel;
import art.arcane.wormholes.modded.seamless.RemoteRoute;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.security.SecureRandom;
import java.util.List;
import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;

public final class MinecraftClientViewPortalAccess implements ViewStreamEndpoints<MinecraftClientViewPeer, BlockState> {
    private static final String UNIVERSAL_TUNNEL = "UNIVERSAL";

    private final WormholesModRuntime runtime;
    private final long identitySecret;
    private final MinecraftClientViewScene scene;
    private List<MinecraftPortal> candidates;
    private MinecraftSeamlessTravel returns;

    public MinecraftClientViewPortalAccess(WormholesModRuntime runtime) {
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.identitySecret = new SecureRandom().nextLong();
        this.candidates = List.of();
        this.scene = new MinecraftClientViewScene(runtime, this);
    }

    public MinecraftClientViewScene scene() {
        return scene;
    }

    void returns(MinecraftSeamlessTravel travel) {
        returns = travel;
    }

    /**
     * The eye a root view through {@code portal} is seen from: the player's in its own level, or, for a return view of a
     * crossing into another level, the eye that crossing carries to the side it arrives on. Null for any other portal.
     */
    Vec3d viewEye(MinecraftClientViewPeer peer, ServerPlayer player, MinecraftPortal portal) {
        MinecraftProjectorPortalAccess access = peer.portals();
        if (access == null) {
            return null;
        }
        if (access.world(portal) == player.level()) {
            Vec3 eye = player.getEyePosition();
            return new Vec3d(eye.x, eye.y, eye.z);
        }
        return returns == null || peer.meshDepth() == 0 ? null : returns.returnEye(peer, player, portal);
    }

    /** Whether the root view through {@code portal} is seen from its front side. */
    boolean viewFront(MinecraftClientViewPeer peer, ServerPlayer player, MinecraftPortal portal) {
        Vec3d eye = viewEye(peer, player, portal);
        return eye == null ? front(player, portal) : front(eye.x(), eye.y(), eye.z(), portal);
    }

    /**
     * Whether {@code portalId} is a root view in another level than the player's, a return view: its effects, sounds and
     * entities do not belong in the level the client shows.
     */
    boolean elsewhere(MinecraftClientViewPeer peer, UUID portalId) {
        ServerPlayer player = peer.player();
        MinecraftProjectorPortalAccess access = peer.portals();
        MinecraftPortal portal = peer.nestedContext(portalId) == null ? portal(peer, portalId) : null;
        return portal != null && player != null && access != null && access.world(portal) != player.level();
    }

    public void frame(List<MinecraftPortal> portals) {
        candidates = Objects.requireNonNull(portals, "portals");
    }

    public static boolean ownable(MinecraftPortal portal) {
        return portal.isMirrorMode() || !UNIVERSAL_TUNNEL.equals(portal.getTunnelType());
    }

    MinecraftPortal portal(MinecraftClientViewPeer peer, UUID id) {
        MinecraftClientViewPeer.NestedContext context = peer.nestedContext(id);
        id = context == null ? id : context.portal();
        MinecraftPortal portal = runtime.portals().get(id);
        return portal == null ? peer.door(id) : portal;
    }

    float viewScale(MinecraftClientViewPeer peer, UUID portalId) {
        MinecraftPortal source = portal(peer, portalId);
        MinecraftProjectorPortalAccess access = peer.portals();
        MinecraftPortal destination = source == null || source.isMirrorMode() || access == null ? null : access.projectionDestination(source);
        return destination == null ? 1.0F : (float) (1.0D / MinecraftPortalRegistry.travelScale(source, destination));
    }

    private static List<ViewStreamMessage> geometryMetadata(int portalKey, int revision, String sourceWorld, String destinationWorld) {
        List<ViewStreamMessage> metadata = new ArrayList<>(2);
        if (sourceWorld != null) {
            metadata.add(RootSourceExtension.INSTANCE.wrap(new RootSource(portalKey, revision, sourceWorld)));
        }
        if (destinationWorld != null) {
            metadata.add(LocalDestinationExtension.INSTANCE.wrap(new LocalDestination(portalKey, revision, destinationWorld)));
        }
        return List.copyOf(metadata);
    }

    private List<MinecraftPortal> candidates(MinecraftClientViewPeer peer) {
        List<MinecraftPortal> doors = peer.doors();
        if (doors.isEmpty()) {
            return candidates;
        }
        ArrayList<MinecraftPortal> frame = new ArrayList<>(candidates.size() + doors.size());
        frame.addAll(candidates);
        frame.addAll(doors);
        return frame;
    }

    @Override
    public void interested(MinecraftClientViewPeer peer, List<UUID> out) {
        attended(peer, out);
        ServerPlayer player = peer.player();
        if (player != null && peer.portals() != null && returns != null && peer.meshDepth() > 0) {
            returns.returnViews(peer, player, out);
        }
    }

    /** The portals the player can travel through from where it stands, without the return views of {@link #interested}. */
    void attended(MinecraftClientViewPeer peer, List<UUID> out) {
        ServerPlayer player = peer.player();
        MinecraftProjectorPortalAccess portals = peer.portals();
        if (player == null || portals == null) {
            return;
        }
        MinecraftProjectionService projections = runtime.projections();
        peer.updateDoors(runtime);
        List<MinecraftPortal> frame = candidates(peer);
        for (int i = 0; i < frame.size(); i++) {
            MinecraftPortal portal = frame.get(i);
            if (ownable(portal) && projections.attendable(player, portal, portals)) {
                out.add(portal.getId());
            }
        }
    }

    @Override
    public long geometryRevision(MinecraftClientViewPeer peer, UUID portalId) {
        MinecraftPortal portal = portal(peer, portalId);
        ServerPlayer player = peer.player();
        if (portal == null || player == null) {
            return 0L;
        }
        return revision(peer, player, portal, viewFront(peer, player, portal));
    }

    @Override
    public ApertureDescriptor geometry(MinecraftClientViewPeer peer, UUID portalId, SessionPalette palette) {
        MinecraftPortal portal = portal(peer, portalId);
        ServerPlayer player = peer.player();
        MinecraftProjectorPortalAccess access = peer.portals();
        return portal == null || player == null || access == null || viewEye(peer, player, portal) == null
            ? null : geometry(peer, player, portal, palette, viewFront(peer, player, portal));
    }

    @Override
    public ApertureCoating coating(MinecraftClientViewPeer peer, UUID portalId) {
        MinecraftPortal portal = portal(peer, portalId);
        return portal == null || portal.getCoating().isNone(portal.isMirrorMode()) ? ApertureCoating.NONE : portal.getCoating();
    }

    @Override
    public ViewStyle style(MinecraftClientViewPeer peer, UUID portalId) {
        MinecraftPortal portal = portal(peer, portalId);
        return portal == null || portal.getStyle().isNone() ? ViewStyle.NONE : portal.getStyle();
    }

    @Override
    public GeometryMetadata geometryMetadata(MinecraftClientViewPeer peer, UUID portalId, GeometryMetadataContext context) {
        String sourceWorld = null;
        if (context.geometry().parentPortalKey() == 0 && (context.caps() & ClientViewExtensions.ROOT_SOURCE) != 0L) {
            MinecraftPortal portal = portal(peer, portalId);
            MinecraftProjectorPortalAccess access = peer.portals();
            ServerLevel source = portal == null || access == null ? null : access.world(portal);
            if (source == null) {
                throw new IllegalStateException("Missing source world for portal " + portalId);
            }
            sourceWorld = source.dimension().identifier().toString();
        }
        MinecraftClientViewScene.Destination destination = (context.caps() & ClientViewExtensions.LOCAL_DESTINATION) == 0L
            ? null : scene.destination(peer, portalId, context.geometry().frontSide());
        String destinationWorld = destination == null ? null : destination.world().dimension().identifier().toString();
        if (sourceWorld == null && destinationWorld == null) {
            return GeometryMetadata.NONE;
        }
        String rootWorld = sourceWorld;
        return revision -> geometryMetadata(context.portalKey(), revision, rootWorld, destinationWorld);
    }

    @Override
    public ViewPlate<BlockState> plate(MinecraftClientViewPeer peer, UUID portalId, boolean firstAttendance) {
        MinecraftPortal portal = portal(peer, portalId);
        ServerPlayer player = peer.player();
        return portal == null || player == null ? null : plate(peer, portal, viewFront(peer, player, portal), firstAttendance);
    }

    @Override
    public int meshDistanceBlocks(MinecraftClientViewPeer peer) {
        ServerPlayer player = peer.player();
        return player == null ? 0 : Math.clamp(player.requestedViewDistance(), 2, 32) * 16;
    }

    @Override
    public Vec3d meshEye(MinecraftClientViewPeer peer) {
        ServerPlayer player = peer.player();
        if (player == null) {
            return null;
        }
        Vec3 eye = player.getEyePosition();
        return new Vec3d(eye.x, eye.y, eye.z);
    }

    @Override
    public Vec3d meshEye(MinecraftClientViewPeer peer, UUID portalId) {
        MinecraftPortal portal = portal(peer, portalId);
        ServerPlayer player = peer.player();
        Vec3d eye = portal == null || player == null ? null : viewEye(peer, player, portal);
        return PortalTransforms.meshEye(portal, eye == null ? meshEye(peer) : eye);
    }

    @Override
    public WorldChangeTracker meshChanges(MinecraftClientViewPeer observer) {
        return runtime.projections().changes();
    }

    @Override
    public boolean localMeshWorld(MinecraftClientViewPeer peer, UUID contextId) {
        ServerPlayer player = peer.player();
        if (player == null) {
            return false;
        }
        MinecraftClientViewPeer.NestedContext context = peer.nestedContext(contextId);
        if (context != null) {
            return context.destinationWorld() == player.level();
        }
        MinecraftPortal portal = portal(peer, contextId);
        MinecraftProjectorPortalAccess portals = peer.portals();
        MinecraftPortal destination = portal == null || portals == null ? null
            : portal.isMirrorMode() ? portal : portals.projectionDestination(portal);
        ServerLevel world = destination == null ? null : portals.world(destination);
        if (world == null) {
            return false;
        }
        if (world == player.level()) {
            return true;
        }
        for (RemoteRoute route : runtime.remoteRoutes().routes(player.getUUID())) {
            if (route.level() == world) {
                return true;
            }
        }
        return false;
    }

    @Override
    public PlateLease holdMeshSection(MinecraftClientViewPeer peer, ViewPlate<BlockState> plate) {
        return runtime.projections().plates().hold(plate.key());
    }

    @Override
    public ViewPlate<BlockState> meshSection(MinecraftClientViewPeer peer, UUID portalId, BlockBox clip, int distance) {
        MinecraftPortal portal = portal(peer, portalId);
        ServerPlayer player = peer.player();
        MinecraftViewPlates.Target target = portal == null || player == null ? null : target(peer, portal, viewFront(peer, player, portal));
        MinecraftViewPlates.Resolved resolved = target == null ? null : MinecraftViewPlates.resolve(runtime, target);
        return resolved == null ? null : MinecraftViewPlates.acquireSection(runtime, runtime.projections().plates(), target, resolved, clip, distance);
    }

    @Override
    public MeshPlan.Extent meshExtent(MinecraftClientViewPeer peer, UUID portalId) {
        MinecraftPortal portal = portal(peer, portalId);
        ServerPlayer player = peer.player();
        return portal == null || player == null ? MeshPlan.Extent.NONE : extent(target(peer, portal, viewFront(peer, player, portal)));
    }

    @Override
    public MeshPlan.Extent nestedMeshExtent(MinecraftClientViewPeer peer, UUID parent, UUID child) {
        MinecraftPortal portal = portal(peer, child);
        ServerPlayer player = peer.player();
        return portal == null || player == null ? MeshPlan.Extent.NONE
            : extent(target(peer, portal, reflectedFront(peer, player, parent, portal)));
    }

    private static MeshPlan.Extent extent(MinecraftViewPlates.Target target) {
        if (target == null) {
            return MeshPlan.Extent.NONE;
        }
        MinecraftPortal portal = target.portal();
        OpticTransform viewToSource = ViewWindow.of(target.mirrorMode(), QuarterTurn.of(target.mirrorQuarterTurns()), portal.getOrigin(),
            portal.getFrame(), new Vec3d(target.originX(), target.originY(), target.originZ()), target.remoteFrame(), target.front(), 0.0D).toward();
        return MeshPlan.Extent.vertical(viewToSource, target.destView().getMinHeight(), target.destView().getMaxHeight());
    }

    @Override
    public boolean meshSectionQueued(MinecraftClientViewPeer peer, UUID portalId, BlockBox clip) {
        MinecraftPortal portal = portal(peer, portalId);
        ServerPlayer player = peer.player();
        return portal != null && player != null && sectionQueued(peer, portal, clip, viewFront(peer, player, portal));
    }

    @Override
    public boolean nestedMeshSectionQueued(MinecraftClientViewPeer peer, UUID parent, UUID child, BlockBox clip) {
        MinecraftPortal portal = portal(peer, child);
        ServerPlayer player = peer.player();
        return portal != null && player != null && sectionQueued(peer, portal, clip, reflectedFront(peer, player, parent, portal));
    }

    private boolean sectionQueued(MinecraftClientViewPeer peer, MinecraftPortal portal, BlockBox clip, boolean front) {
        MinecraftViewPlates.Target target = target(peer, portal, front);
        MinecraftViewPlates.Resolved resolved = target == null ? null : MinecraftViewPlates.resolve(runtime, target);
        return resolved != null && MinecraftViewPlates.sectionQueued(runtime.projections().plates(), resolved, clip);
    }

    @Override
    public void prepareNested(MinecraftClientViewPeer peer, UUID context, UUID parentContext, UUID portalId) {
        MinecraftClientViewPeer.NestedContext parent = parentContext == null ? null : peer.nestedContext(parentContext);
        MinecraftPortal portal = portal(peer, portalId);
        ServerPlayer player = peer.player();
        Vec3d eye = parentContext == null ? portal == null || player == null ? null : viewEye(peer, player, portal)
            : parent == null ? null : parent.destinationEye();
        if (eye == null || portal == null || parent != null && peer.portals().world(portal) != parent.destinationWorld()) {
            peer.nestedContext(context, null);
            return;
        }
        MinecraftClientViewScene.Destination destination = scene.destination(peer, portalId, front(eye.x(), eye.y(), eye.z(), portal));
        if (destination == null) {
            peer.nestedContext(context, null);
            return;
        }
        OpticTransform affine = destination.frame().transform().normalized();
        float scale = viewScale(peer, portalId);
        Similarity content = Similarity.between(portal.getFrame(), portal.getOrigin(), portal.getFrame(), portal.getOrigin(), scale);
        var sample = PortalTransforms.sample(portal, PortalTransforms.destination(peer, portal), 1, 0);
        Vec3d destinationEye = sample != null ? sample.sourceToDestination().point(eye)
            : content.compose(Similarity.of(affine, 1.0D)).inverse().point(eye);
        peer.nestedContext(context, new MinecraftClientViewPeer.NestedContext(portalId, eye, destinationEye, destination.world(), affine));
    }

    @Override
    public void releaseNested(MinecraftClientViewPeer peer, UUID context) {
        peer.nestedContext(context, null);
    }

    @Override
    public Vec3d nestedEye(MinecraftClientViewPeer peer, UUID context) {
        MinecraftClientViewPeer.NestedContext branch = peer.nestedContext(context);
        return branch == null ? null : branch.destinationEye();
    }

    @Override
    public void nested(MinecraftClientViewPeer peer, UUID parent, ApertureDescriptor parentGeometry, List<UUID> out) {
        MinecraftPortal mirror = portal(peer, parent);
        ServerPlayer player = peer.player();
        MinecraftProjectorPortalAccess portals = peer.portals();
        if (peer.meshDepth() > 0) {
            nestedMesh(peer, parent, parentGeometry, out);
            return;
        }
        if (!parentGeometry.mirror() || mirror == null || player == null || portals == null) {
            return;
        }
        MinecraftClientViewScene.Destination destination = scene.destination(peer, parent, front(player, mirror));
        if (destination == null) {
            return;
        }
        OpticTransform transform = destination.frame().transform().normalized();
        List<MinecraftPortal> frame = candidates(peer);
        for (int i = 0; i < frame.size(); i++) {
            MinecraftPortal portal = frame.get(i);
            if (portal == mirror || portal.isMirrorMode() || !ownable(portal) || !portals.eligible(portal) || portals.world(portal) != player.level()
                || portal.getType() != PortalType.RTP && !portals.hasDestination(portal)) {
                continue;
            }
            Box area = portal.hasPose() ? portal.placedArea() : portal.getGeometry().getArea();
            if (ClientRecursionPlanner.destinationReaches(parentGeometry, transform, area)) {
                out.add(portal.getId());
            }
        }
    }

    private void nestedMesh(MinecraftClientViewPeer peer, UUID parent, ApertureDescriptor parentGeometry, List<UUID> out) {
        MinecraftClientViewPeer.NestedContext context = peer.nestedContext(parent);
        if (context == null) {
            return;
        }
        MinecraftProjectorPortalAccess portals = peer.portals();
        for (MinecraftPortal child : candidates(peer)) {
            if (child.getId().equals(context.portal()) || !ownable(child) || !portals.eligible(child)
                || portals.world(child) != context.destinationWorld()
                || !child.isMirrorMode() && child.getType() != PortalType.RTP && !portals.hasDestination(child)) {
                continue;
            }
            if (ClientRecursionPlanner.destinationReaches(parentGeometry, context.transform(),
                child.hasPose() ? child.placedArea() : child.getGeometry().getArea())) {
                out.add(child.getId());
            }
        }
    }

    @Override
    public long nestedGeometryRevision(MinecraftClientViewPeer peer, UUID parent, UUID child) {
        MinecraftPortal portal = portal(peer, child);
        ServerPlayer player = peer.player();
        if (portal == null || player == null) {
            return 0L;
        }
        return revision(peer, player, portal, reflectedFront(peer, player, parent, portal));
    }

    @Override
    public ApertureDescriptor nestedGeometry(MinecraftClientViewPeer peer, UUID parent, UUID child, SessionPalette palette) {
        MinecraftPortal portal = portal(peer, child);
        ServerPlayer player = peer.player();
        if (portal == null || player == null) {
            return null;
        }
        boolean front = reflectedFront(peer, player, parent, portal);
        MinecraftViewPlates.Target target = target(peer, portal, front);
        if (target == null || MinecraftViewPlates.resolve(runtime, target) == null) {
            return null;
        }
        return geometry(peer, player, portal, palette, front);
    }

    @Override
    public ViewPlate<BlockState> nestedPlate(MinecraftClientViewPeer peer, UUID parent, UUID child) {
        MinecraftPortal portal = portal(peer, child);
        ServerPlayer player = peer.player();
        return portal == null || player == null ? null : plate(peer, portal, reflectedFront(peer, player, parent, portal), false);
    }

    @Override
    public ViewPlate<BlockState> nestedMeshSection(MinecraftClientViewPeer peer, UUID parent, UUID child, BlockBox clip, int distance) {
        MinecraftPortal portal = portal(peer, child);
        ServerPlayer player = peer.player();
        MinecraftViewPlates.Target target = portal == null || player == null ? null
            : target(peer, portal, reflectedFront(peer, player, parent, portal));
        MinecraftViewPlates.Resolved resolved = target == null ? null : MinecraftViewPlates.resolve(runtime, target);
        return resolved == null ? null : MinecraftViewPlates.acquireSection(runtime, runtime.projections().plates(), target, resolved, clip, distance);
    }

    private long revision(MinecraftClientViewPeer peer, ServerPlayer player, MinecraftPortal portal, boolean front) {
        long stamp = PassRevision.mix(portal.getGeometry().getRevision(), front ? 1L : 2L);
        // Reset the stream once when switching between a template and a movable surface.
        if (PortalTransforms.moved(portal, PortalTransforms.destination(peer, portal))) {
            stamp = PassRevision.mix(stamp, 0x504F5345L);
        }
        stamp = PassRevision.mix(stamp, portal.getApertureShape().hashCode());
        stamp = PassRevision.mix(stamp, peer.portals().routeIdentity(portal));
        if (peer.meshDepth() > 0) {
            stamp = PassRevision.mix(stamp, meshTargetRevision(peer, portal, front));
        }
        stamp = PassRevision.mix(stamp, portal.isMirrorMode() ? mirrorQuarterTurns(peer, portal) + 1L : 0L);
        ApertureCoating coating = portal.getCoating();
        stamp = PassRevision.mix(stamp, coating.isNone(portal.isMirrorMode()) ? 0L : coating.hashCode());
        ViewStyle style = portal.getStyle();
        stamp = PassRevision.mix(stamp, style.isNone() ? 0L : style.hashCode());
        if (peer.meshDepth() == 0) {
            stamp = PassRevision.mix(stamp, portal.isBlackoutBackground() ? 1L : 0L);
            stamp = PassRevision.mix(stamp, portal.getBlackoutColor().ordinal());
        }
        stamp = PassRevision.mix(stamp, portal.getNetworkViewDepth());
        stamp = PassRevision.mix(stamp, portal.isOpen() ? 1L : 0L);
        stamp = PassRevision.mix(stamp, MinecraftViewPlates.atmosphereMode(portal).ordinal());
        stamp = PassRevision.mix(stamp, Objects.hashCode(MinecraftViewPlates.stringSetting(portal, "fidelity.acoustics")));
        stamp = PassRevision.mix(stamp, Objects.hashCode(portal.getDestinationId()));
        stamp = PassRevision.mix(stamp, portal.getType() == PortalType.RTP ? runtime.rtp().plateIdentity(player, portal) : 0L);
        stamp = PassRevision.mix(stamp, System.identityHashCode(player.level()));
        return PassRevision.mix(stamp, System.identityHashCode(runtime.configuration().settings()));
    }

    private ApertureDescriptor geometry(MinecraftClientViewPeer peer, ServerPlayer player, MinecraftPortal portal, SessionPalette palette,
                                          boolean front) {
        MinecraftProjectorPortalAccess portals = peer.portals();
        if (portals == null || !ownable(portal) || peer.meshDepth() == 0 && portals.world(portal) != player.level()) {
            return null;
        }
        WormholesSettings settings = runtime.configuration().settings();
        ProjectionConfig projection = settings.getProjection();
        RenderConfig render = settings.getRender();
        boolean blackout = peer.meshDepth() == 0 && portal.isBlackoutBackground();
        int blackoutState = blackout
            ? palette.id(BlockStateParser.serialize(MinecraftViewPlates.blackoutState(portal, geometryDestination(peer, player, portal))))
            : ViewStreamLimits.PALETTE_AIR;
        long targetIdentity = opaque(portal.getType() == PortalType.RTP ? runtime.rtp().plateIdentity(player, portal) : portals.routeIdentity(portal));
        if (peer.meshDepth() > 0) {
            targetIdentity = opaque(PassRevision.mix(targetIdentity, meshTargetRevision(peer, portal, front)));
            if (PortalTransforms.moved(portal, PortalTransforms.destination(peer, portal))) {
                targetIdentity = opaque(PassRevision.mix(targetIdentity, 0x504F5345L));
            }
        }
        BlockClaim.LightingPolicy lighting = peer.meshDepth() > 0 || render.lightingFidelity
            ? BlockClaim.LightingPolicy.SOURCE : BlockClaim.LightingPolicy.LOCAL;
        int kind = kind(peer, portal);
        int recursion = Math.max(0, projection.recursivePortalDepth);
        if (peer.meshDepth() > 0 && portal.isMirrorMode() && recursion > 0) {
            recursion = Math.max(1, Math.min(projection.recursiveMirrorDepth, ViewStreamLimits.MAX_MIRROR_REFLECTIONS));
        }
        ApertureDescriptor.Source source = new ApertureDescriptor.Source(portal.getGeometry(), portal.getFrame(), front,
            portal.isMirrorMode(), portal.isMirrorMode() ? mirrorQuarterTurns(peer, portal) : 0, projection.nearPlanePadding,
            projection.aperturePaddingBlocks, projection.frustumCullingRatio, portal.getNetworkViewDepth(), recursion,
            blackout ? ApertureDescriptor.BLACKOUT_SHELL : ApertureDescriptor.BLACKOUT_OFF,
            blackoutState, ApertureDescriptor.MASK_AIR_PROJECT, lighting, fidelity(portal, render), kind,
            DoorApertureFrames.geometryPlaneOffset(kind, portal.getFrame()), 0,
            targetIdentity, portal.getApertureShape(), List.of());
        return ApertureDescriptor.fromPortal(source).orElse(null);
    }

    private ViewPlate<BlockState> plate(MinecraftClientViewPeer peer, MinecraftPortal portal, boolean front, boolean urgent) {
        MinecraftViewPlates.Target target = target(peer, portal, front);
        if (target == null) {
            return null;
        }
        MinecraftViewPlates.Resolved resolved = MinecraftViewPlates.resolve(runtime, target);
        return resolved == null ? null : MinecraftViewPlates.acquire(runtime, runtime.projections().plates(), target, resolved, urgent);
    }

    @Override
    public void effects(MinecraftClientViewPeer peer, List<UUID> out) {
        ServerPlayer player = peer.player();
        MinecraftProjectorPortalAccess portals = peer.portals();
        if (player == null || portals == null || !runtime.configuration().settings().getMain().enableParticles) {
            return;
        }
        List<MinecraftPortal> frame = candidates;
        for (int i = 0; i < frame.size(); i++) {
            MinecraftPortal portal = frame.get(i);
            if ((portal.getAmbientStyle() != AmbientParticleStyle.OFF || portal.getType() == PortalType.RTP) && portals.world(portal) == player.level()
                && portals.view(portal).containsPrimitive(player.getX(), player.getY(), player.getZ())) {
                out.add(portal.getId());
            }
        }
    }

    @Override
    public long effectGeometryRevision(MinecraftClientViewPeer peer, UUID portalId) {
        MinecraftPortal portal = portal(peer, portalId);
        ServerPlayer player = peer.player();
        if (portal == null || player == null) {
            return 0L;
        }
        long stamp = PassRevision.mix(portal.getGeometry().getRevision(), front(player, portal) ? 1L : 2L);
        stamp = PassRevision.mix(stamp, portal.getApertureShape().hashCode());
        stamp = PassRevision.mix(stamp, portal.getNetworkViewDepth());
        stamp = PassRevision.mix(stamp, kind(peer, portal));
        // Cancelling a first grab must also clear the placement of an effects-only slot.
        stamp = PassRevision.mix(stamp, portal.hasPose() ? 1 : 0);
        stamp = PassRevision.mix(stamp, System.identityHashCode(player.level()));
        return PassRevision.mix(stamp, System.identityHashCode(runtime.configuration().settings()));
    }

    @Override
    public ApertureDescriptor effectGeometry(MinecraftClientViewPeer peer, UUID portalId, SessionPalette palette) {
        MinecraftPortal portal = portal(peer, portalId);
        ServerPlayer player = peer.player();
        return portal == null || player == null ? null : travelGeometry(peer, portal, front(player, portal));
    }

    ApertureDescriptor travelGeometry(MinecraftClientViewPeer peer, MinecraftPortal portal, boolean front) {
        ServerPlayer player = peer.player();
        MinecraftProjectorPortalAccess portals = peer.portals();
        if (player == null || portals == null || portals.world(portal) != player.level()) {
            return null;
        }
        return interactionGeometry(peer, portal, front);
    }

    /** A ray cannot pass through a read-only projection or a second opening. */
    boolean blocked(MinecraftClientViewPeer peer, ServerLevel world, UUID except, Vec3d from, Vec3d to) {
        var access = peer.portals();
        for (var portal : candidates(peer)) {
            if (portal.getId().equals(except) || !portal.isOpen() || access.world(portal) != world) {
                continue;
            }
            boolean front = front(from.x(), from.y(), from.z(), portal);
            if (front == front(to.x(), to.y(), to.z(), portal) || !access.eligible(portal)) {
                continue;
            }
            var surface = interactionGeometry(peer, portal, front);
            if (surface != null && ViewPick.Opening.readOnly(portal.getId(), 0, surface)
                .withAffine(PortalTransforms.sample(portal, PortalTransforms.destination(peer, portal), 1, 0))
                .crossingFraction(from, to) < 1) {
                return true;
            }
        }
        return false;
    }

    private ApertureDescriptor interactionGeometry(MinecraftClientViewPeer peer, MinecraftPortal portal, boolean front) {
        ProjectionConfig projection = runtime.configuration().settings().getProjection();
        int kind = kind(peer, portal);
        ApertureDescriptor.Source source = new ApertureDescriptor.Source(portal.getGeometry(), portal.getFrame(), front, false, 0,
            projection.nearPlanePadding, projection.aperturePaddingBlocks, projection.frustumCullingRatio, portal.getNetworkViewDepth(), 0,
            ApertureDescriptor.BLACKOUT_OFF, ViewStreamLimits.PALETTE_AIR, ApertureDescriptor.MASK_AIR_PROJECT,
            BlockClaim.LightingPolicy.LOCAL, 0, kind, DoorApertureFrames.geometryPlaneOffset(kind, portal.getFrame()), 0, 0L,
            portal.getApertureShape(), List.of());
        return ApertureDescriptor.fromPortal(source).orElse(null);
    }

    @Override
    public boolean plateless(MinecraftClientViewPeer peer, UUID portalId) {
        MinecraftPortal portal = portal(peer, portalId);
        return portal == null || !ownable(portal) || !FidelitySettings.sharedPlate
            || portal.getType() == PortalType.RTP && !FidelitySettings.rtpPlates;
    }

    @Override
    public ViewPlate<BlockState> standbyPlate(MinecraftClientViewPeer peer, UUID portalId) {
        return null;
    }

    @Override
    public SectionBiomes meshBiomes(MinecraftClientViewPeer peer, UUID portalId, ViewPlate<BlockState> plate) {
        if (plate.environment() == null) {
            throw new IllegalStateException("native mesh section has no captured destination light and biomes for " + portalId);
        }
        return plate.environment().biomes();
    }

    @Override
    public BrickLightSource lightBaseline(MinecraftClientViewPeer peer, UUID portalId, ViewPlate<BlockState> plate) {
        return peer.meshDepth() > 0 && plate.environment() != null ? plate.environment() : scene.light(peer, portalId, plate);
    }

    @Override
    public void releaseVanilla(MinecraftClientViewPeer peer, UUID portalId) {
    }

    MinecraftViewPlates.Target target(MinecraftClientViewPeer peer, MinecraftPortal portal, boolean front) {
        ServerPlayer player = peer.player();
        MinecraftProjectorPortalAccess portals = peer.portals();
        if (player == null || portals == null || !ownable(portal)) {
            return null;
        }
        ServerLevel sourceWorld = portals.world(portal);
        if (sourceWorld == null || peer.meshDepth() == 0 && sourceWorld != player.level()) {
            return null;
        }
        MinecraftPortal destination = portal.isMirrorMode() ? portal : portals.projectionDestination(portal);
        ServerLevel destinationWorld = destination == null ? null : portals.world(destination);
        if (destinationWorld == null) {
            return null;
        }
        MinecraftProjectionWorldView destinationView = runtime.projections().view(destinationWorld);
        // A moved mirror samples the same world at its new plane. The affine
        // render transform already supplies the reflection and the exact rotation.
        boolean mirror = portal.isMirrorMode();
        boolean movedMirror = mirror && destination.hasPose() && peer.meshDepth() > 0;
        Frame remoteFrame = mirror ? destination.meshFrame().flipNormal() : destination.meshFrame();
        Vec3d origin = destination.meshOrigin(movedMirror ? !front : front);
        return new MinecraftViewPlates.Target(player, portal, destinationView, () -> destinationView, remoteFrame, origin.x(), origin.y(),
            origin.z(), mirror && !movedMirror, mirrorQuarterTurns(peer, portal), front,
            portal.getRenderMode().scanMode().buriedCellCulling(), MinecraftViewPlates.blockEntities(portal), MinecraftProjectorBlocks.INSTANCE.air(), portals.routeIdentity(portal));
    }

    private ContentView<BlockState, BlockState> geometryDestination(MinecraftClientViewPeer peer, ServerPlayer player, MinecraftPortal portal) {
        MinecraftProjectorPortalAccess portals = peer.portals();
        MinecraftPortal destination = portal.isMirrorMode() ? portal
            : portal.getType() == PortalType.RTP ? runtime.rtp().knownDestination(player, portal) : portals.projectionDestination(portal);
        ServerLevel world = destination == null ? null : portals.world(destination);
        return world == null ? null : runtime.projections().view(world);
    }

    private long opaque(long identity) {
        return identity == 0L ? 0L : PassRevision.mix(PassRevision.mix(identitySecret, identity), identitySecret);
    }

    private static int kind(MinecraftClientViewPeer peer, MinecraftPortal portal) {
        if (peer.door(portal.getId()) == portal) {
            return ApertureKind.DOOR;
        }
        if (portal.getType() == PortalType.RTP) {
            return ApertureKind.RTP;
        }
        return portal.isManaged() ? ApertureKind.VANILLA_REPLACEMENT : ApertureKind.FRAME;
    }

    private static int fidelity(MinecraftPortal portal, RenderConfig render) {
        int flags = 0;
        if (render.lightingFidelity) {
            flags |= ApertureDescriptor.FIDELITY_LIGHTING;
        }
        if (FidelitySettings.weather && MinecraftViewPlates.atmosphereMode(portal).relaysWeather()) {
            flags |= ApertureDescriptor.FIDELITY_WEATHER;
        }
        if (AcousticsProfile.parse(MinecraftViewPlates.stringSetting(portal, "fidelity.acoustics"), FidelitySettings.acousticsProfileDefault)
            != AcousticsProfile.OFF) {
            flags |= ApertureDescriptor.FIDELITY_SOUNDS;
        }
        return flags;
    }

    boolean reflectedFront(MinecraftClientViewPeer peer, ServerPlayer player, UUID parent, MinecraftPortal portal) {
        MinecraftClientViewPeer.NestedContext context = peer.nestedContext(parent);
        if (peer.meshDepth() > 0 && context != null) {
            Vec3d eye = context.destinationEye();
            return front(eye.x(), eye.y(), eye.z(), portal);
        }
        MinecraftPortal mirror = portal(peer, parent);
        MinecraftProjectorPortalAccess portals = peer.portals();
        Vec3 eye = player.getEyePosition();
        if (mirror == null || portals == null) {
            return front(eye.x, eye.y, eye.z, portal);
        }
        Vec3d origin = mirror.getOrigin();
        double[] reflected = new double[3];
        OpticTransform.mirror(mirror.getFrame(), origin, QuarterTurn.of(mirrorQuarterTurns(peer, mirror))).inverse()
            .pointInto(eye.x, eye.y, eye.z, reflected);
        return front(reflected[0], reflected[1], reflected[2], portal);
    }

    private long meshTargetRevision(MinecraftClientViewPeer peer, MinecraftPortal portal, boolean front) {
        MinecraftViewPlates.Target target = target(peer, portal, front);
        MinecraftViewPlates.Resolved resolved = target == null ? null : MinecraftViewPlates.resolve(runtime, target);
        return resolved == null ? 0L : PassRevision.mix(resolved.transformRevision(), System.identityHashCode(target.destView()));
    }

    private static int mirrorQuarterTurns(MinecraftClientViewPeer peer, MinecraftPortal portal) {
        if (!portal.isMirrorMode()) {
            return 0;
        }
        return peer.portals().mirrorTurns(portal).getQuarterTurns();
    }

    static boolean front(ServerPlayer player, MinecraftPortal portal) {
        Vec3 eye = player.getEyePosition();
        return front(eye.x, eye.y, eye.z, portal);
    }

    static boolean front(double eyeX, double eyeY, double eyeZ, MinecraftPortal portal) {
        if (portal.hasPose()) {
            var pose = portal.pose();
            return pose.signedDistance(new Vec3d(eyeX, eyeY, eyeZ)) >= 0;
        }
        Vec3d origin = portal.getOrigin();
        Face normal = portal.getFrame().getNormal();
        return (eyeX - origin.x()) * normal.x() + (eyeY - origin.y()) * normal.y() + (eyeZ - origin.z()) * normal.z() >= 0.0D;
    }
}
