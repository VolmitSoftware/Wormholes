package art.arcane.wormholes.modded.clientview;

import art.arcane.optics.aperture.ApertureCells;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.aperture.SizeRatio;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.PlaneCrossing;
import art.arcane.optics.crossing.Pose;
import art.arcane.optics.fidelity.AcousticsBridge;
import art.arcane.optics.fidelity.AcousticsProfile;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.gravity.MinecraftGravity;
import art.arcane.optics.interaction.InteractionContext;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.wormholes.modded.MinecraftAcoustics;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.MinecraftPortalRegistry;
import art.arcane.wormholes.modded.MinecraftPortalTools;
import art.arcane.wormholes.modded.MinecraftScaleAccess;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.gravity.MinecraftGravityTransit;
import art.arcane.wormholes.modded.mixin.SeamlessListenerAccess;
import art.arcane.wormholes.modded.seamless.HeldChunkSender;
import art.arcane.wormholes.modded.seamless.MinecraftSeamlessMove;
import art.arcane.wormholes.modded.seamless.RemoteRoute;
import art.arcane.wormholes.modded.seamless.RemoteRoutes;
import art.arcane.wormholes.modded.seamless.StraddleCollision;
import art.arcane.wormholes.network.MinecraftGatewayPolicies;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.nexus.NetworkMember;
import art.arcane.wormholes.portal.ApertureKind;
import art.arcane.wormholes.portal.DimensionalPortalKind;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.portal.vanilla.EndPortalContact;
import art.arcane.wormholes.render.client.session.ClientViewTravel;
import art.arcane.wormholes.render.client.session.SeamlessCrossCheck;
import art.arcane.wormholes.transit.TransitOrientation;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromEntityPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

final class MinecraftSeamlessTravel {
    private static final Logger LOGGER = LoggerFactory.getLogger("Wormholes");
    private static final int CLAIM_GRACE_TICKS = 3;
    private static final int MAX_CROSSINGS_PER_TICK = 4;
    private static final int LATE_CLAIM_TICKS = 40;
    private static final int RETIRED_ARM_TICKS = 40;
    private static final double SIDE_HYSTERESIS_BLOCKS = 2.0D;
    private static final double SIDE_HYSTERESIS_TICKS = 2.0D;
    private static final long ACCEPT_REVISION = 1L;
    private static final double PLANE_SIDE_NUDGE = 1.0E-3D;

    private final WormholesModRuntime runtime;
    private final MinecraftClientViewPortalAccess portals;
    final PortalMenus menus = new PortalMenus();
    private final Map<UUID, Traveler> travelers = new HashMap<>();
    private final List<UUID> interested = new ArrayList<>();
    private long generation;
    MinecraftClientViewService.InteractionHook hook = (player, hand, hit, attack) -> InteractionResult.PASS;

    MinecraftSeamlessTravel(WormholesModRuntime runtime, MinecraftClientViewPortalAccess portals) {
        this.runtime = runtime;
        this.portals = portals;
        portals.returns(this);
    }

    void tick(ClientViewTravel<MinecraftClientViewPeer> travel, ServerPlayer player) {
        UUID playerId = player.getUUID();
        RemoteRoutes routes = runtime.remoteRoutes();
        travel.drainAcks(ack -> routes.ack(playerId, ack));
        travel.drainReopens(reopen -> routes.reopen(playerId, reopen.levelHandle()));
        Traveler traveler = travelers.get(playerId);
        if (traveler != null && traveler.flight != null && runtime.server().getTickCount() > traveler.flight.started + 1
            && !runtime.portals().travelling(playerId) && !runtime.doors().travelling(playerId)) {
            finish(travel, player, null);
        }
        arm(travel, player);
        Traveler current = travelers.get(playerId);
        var menu = menus.target(player);
        if (menu != null && resolve(travel.player(), player, current, menu) == null) {
            menus.forget(playerId);
            player.closeContainer();
            menu = null;
        }
        if (menu == null && current.useTick < runtime.server().getTickCount()) {
            current.feedback = null;
        }
        current.mining.tick(travel, player, runtime.server().getTickCount(), hook,
            target -> resolve(travel.player(), player, current, target));
    }

    void settle(ClientViewTravel<MinecraftClientViewPeer> travel, ServerPlayer player) {
        for (TravelMessage.TravelCross cross; (cross = travel.takeSeamlessCross()) != null;) {
            cross(travel, player, cross);
        }
        Traveler traveler = travelers.get(player.getUUID());
        long tick = runtime.server().getTickCount();
        for (TravelMessage.PortalAction action; (action = travel.takeAction()) != null;) {
            if (traveler != null && player.containerMenu == player.inventoryMenu) {
                traveler.mining.input(travel, action, tick);
                if (action.input() == TravelMessage.Input.START) {
                    traveler.mining.tick(travel, player, tick, hook, target -> resolve(travel.player(), player, traveler, target));
                }
            }
        }
        var pick = travel.takePick();
        var use = travel.takeUse();
        var request = pick == null ? use : pick.target();
        if (request == null || traveler == null || traveler.useTick == tick || player.containerMenu != player.inventoryMenu) {
            return;
        }
        traveler.useTick = tick;
        traveler.mining.cancel(travel);
        var fluid = pick == null ? PortalPick.useFluid(player) : ClipContext.Fluid.NONE;
        var target = resolve(travel.player(), player, traveler, request, fluid);
        if (target == null) {
            return;
        }
        if (pick != null) {
            target.run(player, () -> pickItem(player, target.pick(), pick.includeData()));
            return;
        }
        target.run(player, () -> {
            traveler.feedback = PortalInteractionContext.current(player).view();
            interact(player, target.level(), target.pick());
        });
        if (target.pick().hit() instanceof BlockHitResult block) {
            target.update(player, block.getBlockPos());
            target.update(player, block.getBlockPos().relative(block.getDirection()));
        }
        if (player.containerMenu != player.inventoryMenu && !request.entity()) {
            menus.open(player, target.level(), request);
        }
    }

    // Keep vanilla's survival slot selection and creative item data permissions.
    private static void pickItem(ServerPlayer player, PortalPick pick, boolean includeData) {
        if (pick.hit() instanceof BlockHitResult block) {
            player.connection.handlePickItemFromBlock(new ServerboundPickItemFromBlockPacket(block.getBlockPos(), includeData));
        } else if (pick.hit() instanceof EntityHitResult entity) {
            player.connection.handlePickItemFromEntity(new ServerboundPickItemFromEntityPacket(entity.getEntity().getId(), includeData));
        }
    }

    /** Relocate the sound of the click or its container once, preserving the block's own sound and pitch. */
    boolean interactionSound(ServerPlayer player, ServerLevel level, AcousticsBridge.Playback sound) {
        Traveler traveler = travelers.get(player.getUUID());
        var feedback = traveler == null ? null : traveler.feedback;
        if (feedback == null || feedback.world() != level || traveler.flight != null
            || sound.soundClass() == AcousticsProfile.SoundClass.AMBIENT
            || feedback.target().hit().getLocation().distanceToSqr(sound.x(), sound.y(), sound.z()) > 3.0D) {
            return false;
        }
        Arm arm = traveler.arms.get(feedback.target().portal().sourcePortal());
        if (arm == null || arm.begin() != feedback.target().portal()) {
            return false;
        }
        var at = feedback.toSource(new Vec3d(sound.x(), sound.y(), sound.z()));
        MinecraftAcoustics.play(player, new AcousticsBridge.Playback(sound.soundKey(), sound.soundClass(),
            at.x(), at.y(), at.z(), sound.volume(), sound.pitch()));
        return true;
    }

    private PortalPick.Target resolve(MinecraftClientViewPeer peer, ServerPlayer player, Traveler traveler,
                                        TravelMessage.PortalUse request) {
        return resolve(peer, player, traveler, request, ClipContext.Fluid.NONE);
    }

    private PortalPick.Target resolve(MinecraftClientViewPeer peer, ServerPlayer player, Traveler traveler,
                                      TravelMessage.PortalUse request, ClipContext.Fluid fluid) {
        if (traveler.flight != null || !player.connection.hasClientLoaded()
            || player.isSpectator() || !player.isAlive() || player.isUsingItem() || player.isChangingDimension()
            || ((SeamlessListenerAccess) player.connection).wormholesAwaitingPosition() != null
            || MinecraftPortalTools.isWand(player.getMainHandItem())) {
            return null;
        }
        PortalPick pick = PortalPick.aim(player, traveler.arms.values().stream().map(Arm::begin).toList(),
            begin -> traveler.arms.get(begin.sourcePortal()).world(), List.of(), fluid, begin -> {
                Arm arm = traveler.arms.get(begin.sourcePortal());
                return PortalTransforms.sample(arm.source(), arm.destination(), 1, 0);
            }).target();
        if (pick == null || !request.equals(pick.request())) {
            return null;
        }
        Arm arm = traveler.arms.get(pick.portal().sourcePortal());
        RemoteRoute route = interactionRoute(peer, player, arm);
        if (route == null || !arm.source().isOpen() || !arm.destination().isOpen()) {
            return null;
        }
        ServerLevel world = arm.world();
        Vec3d eye = PortalPick.vector(player.getEyePosition());
        Vec3d end = PortalPick.vector(pick.hit().getLocation());
        var transform = pick.transform();
        Vec3d entry = pick.entry();
        if (portals.blocked(peer, player.level(), arm.source().getId(), eye, entry)
            || portals.blocked(peer, world, arm.destination().getId(), transform.point(entry), end)) {
            return null;
        }
        BlockPos pos = pick.hit() instanceof BlockHitResult block ? block.getBlockPos() : ((EntityHitResult) pick.hit()).getEntity().blockPosition();
        if (!world.isInWorldBounds(pos) || !world.getWorldBorder().isWithinBounds(pos) || !world.mayInteract(player, pos)
            || !interactionColumn(route, player, pos, request.equals(menus.target(player)))) {
            return null;
        }
        if (pick.hit() instanceof EntityHitResult target && route.resident() && !route.paired().contains(target.getEntity().getId())) {
            return null;
        }
        return new PortalPick.Target(route, pick);
    }

    private RemoteRoute interactionRoute(MinecraftClientViewPeer peer, ServerPlayer player, Arm arm) {
        RemoteRoute route = runtime.remoteRoutes().route(player.getUUID(), arm.source().getId());
        if (route == null || route.closed() || route.resident() && !route.opened() || !route.destinationId().equals(arm.destination().getId())
            || route.level() != arm.world() || route.handle() != arm.handle() || !arm.geometryMatches(arm.source(), arm.destination())
            || peer.portals().projectionDestination(arm.source()) != arm.destination() || peer.portals().routeIdentity(arm.source()) != arm.identity()
            || !armedWith(arm.begin().rules(), arm.begin().scale(), rules(peer, arm.source()),
                MinecraftPortalRegistry.travelScale(arm.source(), arm.destination()))
            || player.level() != runtime.portals().resolveLevel(arm.source()) || arm.world() != runtime.portals().resolveLevel(arm.destination())
            || !eligible(peer, player, arm.source(), arm.destination())
            || !SeamlessCrossCheck.sameSurface(arm.begin().sourceGeometry(), portals.travelGeometry(peer, arm.source(), arm.front()))) {
            return null;
        }
        return route;
    }

    private void interact(ServerPlayer player, ServerLevel world, PortalPick pick) {
        player.resetLastActionTime();
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack stack = player.getItemInHand(hand);
            if (!stack.isItemEnabled(world.enabledFeatures())) {
                return;
            }
            InteractionResult result;
            if (pick.hit() instanceof EntityHitResult target) {
                result = hook.interact(player, hand, target, false);
                if (result == InteractionResult.PASS) {
                    result = player.interactOn(target.getEntity(), hand, target.getLocation().subtract(target.getEntity().position()));
                }
            } else {
                result = player.gameMode.useItemOn(player, world, stack, hand, (BlockHitResult) pick.hit());
                if (result == InteractionResult.PASS && PortalPick.usesItemRay(stack)) {
                    result = player.gameMode.useItem(player, world, stack, hand);
                }
            }
            if (result.consumesAction() || result == InteractionResult.FAIL) {
                return;
            }
        }
    }

    boolean defer(ServerPlayer player, UUID source) {
        Traveler traveler = travelers.get(player.getUUID());
        if (traveler == null) {
            return false;
        }
        if (traveler.flight != null) {
            return true;
        }
        Arm arm = traveler.arms.get(source);
        if (arm == null || !arm.geometryMatches(arm.source(), arm.destination())) {
            return false;
        }
        long tick = runtime.server().getTickCount();
        if (traveler.grace.waiting(source, tick)) {
            return true;
        }
        traveler.flight = new Flight(arm, null, null, tick);
        return false;
    }

    /** Called only after the server has detected the crossing and resolved the exact affine landing.
     * No prediction, grace period or client-supplied position is involved. */
    boolean preparePlaced(MinecraftClientViewPeer peer, ServerPlayer player, MinecraftPortal source, MinecraftPortal destination,
                          ServerLevel level, Vec3d feet) {
        Traveler traveler = travelers.get(player.getUUID());
        if (traveler == null || traveler.flight != null || player.isPassenger() || !player.getPassengers().isEmpty()
            || !PortalTransforms.moved(source, destination)) {
            return false;
        }
        Arm arm = traveler.arms.get(source.getId());
        RemoteRoute route = runtime.remoteRoutes().route(player.getUUID(), source.getId());
        if (arm == null || route == null || arm.source() != source || arm.destination() != destination
            || arm.world() != level || route.level() != level || route.handle() != arm.handle()
            || !route.destinationId().equals(destination.getId()) || !arm.geometryMatches(source, destination)
            || peer.portals().projectionDestination(source) != destination || peer.portals().routeIdentity(source) != arm.identity()
            || !armedWith(arm.begin().rules(), arm.begin().scale(), rules(peer, source), MinecraftPortalRegistry.travelScale(source, destination))
            || !residentArrival(route, player, feet)) {
            return false;
        }
        traveler.flight = new Flight(arm, null, null, runtime.server().getTickCount());
        return true;
    }

    boolean armed(UUID player, UUID source) {
        return armedGeometry(player, source) != null;
    }

    ApertureDescriptor armedGeometry(UUID player, UUID source) {
        Traveler traveler = travelers.get(player);
        if (traveler == null) {
            return null;
        }
        Arm arm = traveler.arms.get(source);
        if (arm != null) {
            return arm.begin().sourceGeometry();
        }
        return traveler.flight != null && traveler.flight.arm.source().getId().equals(source) ? traveler.flight.arm.begin().sourceGeometry() : null;
    }

    boolean awaitingArrival(UUID player) {
        Traveler traveler = travelers.get(player);
        Flight flight = traveler == null ? null : traveler.flight;
        return flight != null && flight.request != null && !flight.accepted;
    }

    boolean crossing(UUID player) {
        Traveler traveler = travelers.get(player);
        return traveler != null && traveler.flight != null;
    }

    TravelMessage.TravelBegin attempted(UUID player) {
        Traveler traveler = travelers.get(player);
        return traveler == null || traveler.flight == null ? null : traveler.flight.arm.begin();
    }

    boolean owns(UUID player, TravelMessage.TravelBegin begin) {
        Traveler traveler = travelers.get(player);
        return begin != null && traveler != null && traveler.flight != null && traveler.flight.arm.begin().token().equals(begin.token());
    }

    MinecraftSeamlessMove.Context arrival(ClientViewTravel<MinecraftClientViewPeer> travel, ServerPlayer player, UUID source, ServerLevel world,
                                          TravelMessage.TravelPose arrival, Vec3d velocity) {
        Traveler traveler = travelers.get(player.getUUID());
        Flight flight = traveler == null ? null : traveler.flight;
        if (flight == null || !flight.arm.geometryMatches(flight.arm.source(), flight.arm.destination())
            || !flight.arm.source().getId().equals(source) || flight.arm.world() != world) {
            return null;
        }
        RemoteRoute route = runtime.remoteRoutes().route(player.getUUID(), source);
        boolean changed = world != player.level();
        if (route == null || route.level() != world || route.handle() != flight.arm.handle() || changed && !route.resident()) {
            return null;
        }
        if (flight.request == null && !residentArrival(route, player, new Vec3d(arrival.x(), arrival.y(), arrival.z()))) {
            LOGGER.info("Crossing held {}: the arrival column has not reached the client yet", player.getScoreboardName());
            return null;
        }
        long tick = runtime.server().getTickCount();
        TravelMessage.TravelPose pose = flight.request == null ? arrival : pose(arrival, flight.request, flight.crossing,
            flight.arm.begin().rules(), flight.arm.destination().getFrame(), flight.arm.destination().getOrigin(), MinecraftGravity.frame(player));
        GravityFrame departureGravity = MinecraftGravity.frame(player);
        TravelMessage.ArrivalRules rules = flight.arm.begin().rules();
        GravityFrame arrivalGravity = rules.rotateGravity()
            ? departureGravity.transformed(flight.arm.begin().sourceToDestination().rigid().permutation()) : departureGravity;
        double entityScale = rules.scale().entityFactor(MinecraftScaleAccess.scaleAttribute().scale(player), new SizeRatio(flight.arm.begin().scale(), true));
        TravelMessage.TravelAccept accept = new TravelMessage.TravelAccept(flight.arm.begin().token(), flight.arm.begin().generation(),
            ACCEPT_REVISION, pose, velocity, route.handle(), changed, tick, arrivalGravity, entityScale);
        return new MinecraftSeamlessMove.Context(runtime, player, world, new PositionMoveRotation(new Vec3(pose.x(), pose.y(), pose.z()),
            new Vec3(velocity.x(), velocity.y(), velocity.z()), pose.yaw(), pose.pitch()), route,
            route.resident() ? returnRoute(travel, player, flight.arm, route.handle()) : null, accept, travel::sendTravel, tick);
    }

    void moved(ServerPlayer player, boolean moved) {
        Traveler traveler = travelers.get(player.getUUID());
        if (traveler == null || traveler.flight == null) {
            return;
        }
        traveler.flight.accepted = moved;
        if (moved) {
            Arm arm = traveler.flight.arm;
            traveler.landed = runtime.portals().resolveLevel(arm.source()) != arm.world() && registered(arm.destination()) ? arm : null;
        }
        if (moved && traveler.flight.request == null) {
            traveler.lateToken = traveler.flight.arm.begin().token();
            traveler.lateUntil = runtime.server().getTickCount() + LATE_CLAIM_TICKS;
            traveler.lateTeleport = awaitSwap(player);
        }
    }

    void finish(ClientViewTravel<MinecraftClientViewPeer> travel, ServerPlayer player, TravelMessage.TravelBegin attempted) {
        Traveler traveler = travelers.get(player.getUUID());
        Flight flight = traveler == null ? null : traveler.flight;
        if (flight == null || attempted != null && !flight.arm.begin().token().equals(attempted.token())) {
            return;
        }
        traveler.flight = null;
        traveler.grace.settled();
        if (flight.accepted) {
            return;
        }
        if (flight.request == null) {
            LOGGER.info("Crossing abandoned {}: the server crossing could not land", player.getScoreboardName());
            return;
        }
        reject(travel, player, flight.request, "the crossing could not land");
    }

    void rearm(ClientViewTravel<MinecraftClientViewPeer> travel, ServerPlayer player) {
        arm(travel, player);
    }

    void relocated(UUID player) {
        Traveler traveler = travelers.get(player);
        if (traveler != null) {
            traveler.sides.relocated();
        }
    }

    void forget(UUID player) {
        menus.forget(player);
        Traveler previous = travelers.remove(player);
        if (previous != null) {
            previous.mining.discard();
        }
    }

    /**
     * Adds the return views the traveller should hold before it needs them: the aperture each armed crossing into another
     * level arrives through, and, while the traveller stays at the aperture it just arrived through, the aperture it left
     * by. Each is seen from {@link #returnEye}, so its view is streamed and meshed before the level swap shows it.
     */
    void returnViews(MinecraftClientViewPeer peer, ServerPlayer player, List<UUID> out) {
        Traveler traveler = travelers.get(player.getUUID());
        if (traveler == null) {
            return;
        }
        for (Arm arm : traveler.arms.values()) {
            if (returnArm(peer, player, arm) && !out.contains(arm.destination().getId())) {
                out.add(arm.destination().getId());
            }
        }
        Arm landed = landed(traveler, player);
        if (landed != null && returnLanded(peer, player, landed) && !out.contains(landed.source().getId())) {
            out.add(landed.source().getId());
        }
    }

    /** The eye a return view through {@code portal} is seen from, or null when it is not one of {@link #returnViews}. */
    Vec3d returnEye(MinecraftClientViewPeer peer, ServerPlayer player, MinecraftPortal portal) {
        Traveler traveler = travelers.get(player.getUUID());
        if (traveler == null) {
            return null;
        }
        for (Arm arm : traveler.arms.values()) {
            if (arm.destination() == portal && returnArm(peer, player, arm)) {
                return returnEye(arm.begin().sourceToDestination(), arm.source(), arm.front(), arm.destination(), eye(player));
            }
        }
        Arm landed = landed(traveler, player);
        if (landed != null && landed.source() == portal && returnLanded(peer, player, landed)) {
            if (PortalTransforms.moved(landed.source(), landed.destination())) {
                return placedReturnEye(landed.source(), landed.destination(), landed.front(), eye(player), true);
            }
            return arrivalEye(landed.begin().sourceToDestination().inverse(), landed.source(), landed.front(), eye(player));
        }
        return null;
    }

    private static Vec3d eye(ServerPlayer player) {
        Vec3 position = player.getEyePosition();
        return new Vec3d(position.x, position.y, position.z);
    }

    /**
     * {@code eye} carried through a crossing from {@code source}, armed on its {@code front} side, to {@code arrival}: the
     * carried eye lies behind the aperture it will come out of, so it is placed on the side that crossing arrives on, as
     * far from the aperture as before.
     */
    static Vec3d returnEye(Similarity toward, MinecraftPortal source, boolean front, MinecraftPortal arrival, Vec3d eye) {
        if (PortalTransforms.moved(source, arrival)) {
            return placedReturnEye(source, arrival, front, eye, false);
        }
        Face normal = source.getFrame().getNormal();
        double side = front ? 1.0D : -1.0D;
        Vec3d entry = source.getOrigin().add(new Vec3d(normal.x() * side, normal.y() * side, normal.z() * side));
        Vec3d carried = toward.point(entry);
        return arrivalEye(toward, arrival, !MinecraftClientViewPortalAccess.front(carried.x(), carried.y(), carried.z(), arrival), eye);
    }

    // A placed link maps the entry normal onto the exit normal. Use its live plane even when
    // only one endpoint moved. The travel arm's block-aligned transform describes the old site.
    static Vec3d placedReturnEye(MinecraftPortal source, MinecraftPortal arrival, boolean front, Vec3d eye, boolean returning) {
        var toward = MinecraftPortalRegistry.affineToward(source, arrival);
        var end = returning ? source.pose() : arrival.pose();
        Vec3d carried = (returning ? toward.inverse() : toward).point(eye);
        double distance = end.signedDistance(carried);
        double magnitude = Math.max(Math.abs(distance), PLANE_SIDE_NUDGE);
        double placed = (returning ? front : !front) ? magnitude : -magnitude;
        return carried.add(end.normal().multiply(placed - distance));
    }

    /** {@code eye} carried through {@code toward}, placed on the {@code arrivalFront} side of {@code arrival} at the same distance. */
    static Vec3d arrivalEye(Similarity toward, MinecraftPortal arrival, boolean arrivalFront, Vec3d eye) {
        Vec3d carried = toward.point(eye);
        Face normal = arrival.getFrame().getNormal();
        Vec3d origin = arrival.getOrigin();
        double distance = (carried.x() - origin.x()) * normal.x() + (carried.y() - origin.y()) * normal.y()
            + (carried.z() - origin.z()) * normal.z();
        double placed = arrivalFront ? Math.abs(distance) : -Math.max(Math.abs(distance), PLANE_SIDE_NUDGE);
        double shift = placed - distance;
        return carried.add(new Vec3d(normal.x() * shift, normal.y() * shift, normal.z() * shift));
    }

    private boolean returnArm(MinecraftClientViewPeer peer, ServerPlayer player, Arm arm) {
        return arm.world() != player.level() && arm.begin().resident() && runtime.portals().resolveLevel(arm.source()) == player.level()
            && peer.door(arm.source().getId()) != arm.source() && returnable(peer, arm.destination());
    }

    /**
     * The landing still offering a return view, or null. Only a registered arrival is ever recorded (a door lands on its
     * projection anchor, which has no cells), and the landing is dropped once the traveller leaves its level or the arrival
     * portal is removed or replaced.
     */
    private Arm landed(Traveler traveler, ServerPlayer player) {
        Arm landed = traveler.landed;
        if (landed != null && (player.level() != landed.world() || !registered(landed.destination()))) {
            traveler.landed = null;
            return null;
        }
        return landed;
    }

    private boolean registered(MinecraftPortal portal) {
        return runtime.portals().get(portal.getId()) == portal;
    }

    private boolean returnLanded(MinecraftClientViewPeer peer, ServerPlayer player, Arm landed) {
        MinecraftPortal arrival = landed.destination();
        return runtime.portals().resolveLevel(arrival) == landed.world()
            && peer.portals().view(arrival).containsPrimitive(player.getX(), player.getY(), player.getZ()) && returnable(peer, landed.source());
    }

    private boolean returnable(MinecraftClientViewPeer peer, MinecraftPortal portal) {
        return runtime.portals().get(portal.getId()) == portal && portal.getType() != PortalType.RTP && MinecraftClientViewPortalAccess.ownable(portal)
            && peer.portals().eligible(portal) && (portal.isMirrorMode() || peer.portals().hasDestination(portal));
    }

    void clear() {
        travelers.values().forEach(traveler -> traveler.mining.discard());
        travelers.clear();
        menus.clear();
    }

    static TravelMessage.TravelPose pose(TravelMessage.TravelPose arrival, TravelMessage.TravelCross cross, PlaneCrossing crossing,
                                         TravelMessage.ArrivalRules rules, Frame destination, Vec3d destinationOrigin, GravityFrame gravity) {
        TravelMessage.TravelPose source = cross.sourcePose();
        Vec3d position = new Vec3d(source.x(), source.y(), source.z());
        Pose departed = new Pose(position, position, position, crossing.velocity(), source.yaw(), source.pitch(),
            source.yaw(), source.pitch(), source.yaw(), source.yaw(), source.yaw(), source.yaw());
        Pose arrived = MinecraftGravityTransit.arrive(departed, gravity, new MinecraftGravityTransit.Passage(crossing,
            Similarity.of(crossing.toward(destination, destinationOrigin), 1.0D), destination, rules)).pose();
        return new TravelMessage.TravelPose(arrival.x(), arrival.y(), arrival.z(), arrived.yaw(), arrived.pitch());
    }

    static SeamlessCrossCheck.Server authority(ServerPlayer player, ApertureDescriptor geometry, Vec3d velocity) {
        AABB bounds = player.getBoundingBox();
        return new SeamlessCrossCheck.Server(player.level().dimension().identifier().toString(), geometry,
            new TravelMessage.TravelPose(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot()), velocity,
            player.getEyeHeight(), new Box(bounds.minX, bounds.maxX, bounds.minY, bounds.maxY, bounds.minZ, bounds.maxZ), MinecraftGravity.frame(player),
            ((SeamlessListenerAccess) player.connection).wormholesAwaitingPosition() != null, player.isChangingDimension(),
            box -> StraddleCollision.obstructed(player.level(), player, box));
    }

    static int awaitSwap(ServerPlayer player) {
        SeamlessListenerAccess listener = (SeamlessListenerAccess) player.connection;
        int teleport = listener.wormholesAwaitingTeleport() + 1 == Integer.MAX_VALUE ? 0 : listener.wormholesAwaitingTeleport() + 1;
        listener.wormholesAwaitingTeleport(teleport);
        listener.wormholesAwaitingTeleportTime(listener.wormholesTickCount());
        listener.wormholesAwaitingPosition(player.position());
        return teleport;
    }

    static void swapped(ServerPlayer player, int teleport) {
        SeamlessListenerAccess listener = (SeamlessListenerAccess) player.connection;
        if (listener.wormholesAwaitingTeleport() != teleport || listener.wormholesAwaitingPosition() == null) {
            return;
        }
        listener.wormholesAwaitingPosition(null);
        player.connection.resetPosition();
    }

    static boolean interactionColumn(RemoteRoute route, ServerPlayer player, BlockPos pos, boolean openMenu) {
        // Slot changes dirty the column until the next snapshot. The live container remains valid.
        if (openMenu || !route.resident()) {
            return visibleColumn(route, player, pos);
        }
        long key = ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4);
        return route.stream().retained().contains(key) && route.stream().delivered(key);
    }

    static boolean visibleColumn(RemoteRoute route, ServerPlayer player, BlockPos pos) {
        if (route.resident()) {
            long column = ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4);
            return route.stream().present(column) && route.stream().retained().contains(column);
        }
        return residentArrival(route, player, new Vec3d(pos.getX(), pos.getY(), pos.getZ()));
    }

    static boolean residentArrival(RemoteRoute route, ServerPlayer player, Vec3d arrival) {
        int chunkX = arrival.blockX() >> 4;
        int chunkZ = arrival.blockZ() >> 4;
        long key = ChunkPos.pack(chunkX, chunkZ);
        return route.resident() ? route.stream().canHandOver(key)
            : player.getChunkTrackingView().contains(chunkX, chunkZ)
                && ((HeldChunkSender) player.connection.chunkSender).wormholesHeldChunks().delivered(key);
    }

    private void arm(ClientViewTravel<MinecraftClientViewPeer> travel, ServerPlayer player) {
        UUID playerId = player.getUUID();
        RemoteRoutes routes = runtime.remoteRoutes();
        routes.update(player, travel, candidates(travel, player), runtime.server().getTickCount());
        Traveler traveler = travelers.computeIfAbsent(playerId, ignored -> new Traveler());
        long tick = runtime.server().getTickCount();
        List<RemoteRoute> active = routes.routes(playerId);
        Set<UUID> live = new HashSet<>(active.size() * 2);
        MinecraftClientViewPeer peer = travel.player();
        double speed = runtime.portals().observedVelocity(player).distance(new Vec3d(0.0D, 0.0D, 0.0D));
        for (int index = 0; index < active.size(); index++) {
            RemoteRoute route = active.get(index);
            MinecraftPortal source = portals.portal(peer, route.sourceId());
            MinecraftPortal destination = source == null ? null : peer.portals().projectionDestination(source);
            if (destination == null || !destination.getId().equals(route.destinationId()) || route.resident() && !route.opened()
                || runtime.portals().resolveLevel(source) != player.level() && peer.door(source.getId()) != source
                || !eligible(peer, player, source, destination)) {
                continue;
            }
            UUID sourceId = source.getId();
            Arm current = traveler.arms.get(sourceId);
            boolean unchanged = current != null && current.geometryMatches(source, destination);
            Vec3 eye = player.getEyePosition();
            boolean withinAperture = unchanged && projectsIntoAperture(current.begin().sourceGeometry(), new Vec3d(eye.x, eye.y, eye.z));
            boolean front = source.hasPose() ? MinecraftClientViewPortalAccess.front(player, source)
                : armedFront(source.getDimensionalKind(), source.getFrame().getNormal(),
                traveler.sides.front(unchanged, unchanged && current.front(), planeDistance(eye, source), speed, withinAperture));
            long identity = peer.portals().routeIdentity(source);
            TravelMessage.DoorCollisionTarget doorCollision = collisionTarget(peer, source, destination);
            boolean returnTraversable = returnTraversable(peer, player, source, destination);
            if (current != null && current.matches(source, destination, route, front, identity, doorCollision, returnTraversable)
                && armedWith(current.begin().rules(), current.begin().scale(), rules(peer, source),
                MinecraftPortalRegistry.travelScale(source, destination))) {
                live.add(sourceId);
                continue;
            }
            Arm next = arm(travel, player, source, destination, route, front, identity, doorCollision, returnTraversable);
            if (next != null && travel.sendTravel(next.begin())) {
                if (current != null) {
                    traveler.retire(current, tick);
                }
                traveler.arms.put(sourceId, next);
                live.add(sourceId);
            }
        }
        Iterator<Map.Entry<UUID, Arm>> iterator = traveler.arms.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Arm> entry = iterator.next();
            if (live.contains(entry.getKey()) || traveler.flight != null && traveler.flight.arm == entry.getValue()) {
                continue;
            }
            iterator.remove();
            traveler.retire(entry.getValue(), tick);
            travel.sendTravel(new TravelMessage.TravelCancel(entry.getValue().begin().token(), entry.getValue().begin().generation()));
        }
        traveler.retired.removeIf(retired -> retired.until() < tick);
        traveler.sides.evaluated();
    }

    private static double planeDistance(Vec3 eye, MinecraftPortal portal) {
        Vec3d origin = portal.getOrigin();
        return (eye.x - origin.x()) * portal.getFrame().getNormal().x() + (eye.y - origin.y()) * portal.getFrame().getNormal().y()
            + (eye.z - origin.z()) * portal.getFrame().getNormal().z();
    }

    static boolean armedWith(TravelMessage.ArrivalRules armed, float armedScale, TravelMessage.ArrivalRules rules, double travelScale) {
        return armed.equals(rules) && armedScale == (float) travelScale;
    }

    static boolean armedFront(DimensionalPortalKind kind, Face normal, boolean front) {
        return kind == DimensionalPortalKind.END_ARRIVAL && normal.axisIndex() == 1 ? EndPortalContact.underside(normal) : front;
    }

    static boolean keepsSide(double distance, double speed) {
        return Math.abs(distance) < SIDE_HYSTERESIS_BLOCKS + speed * SIDE_HYSTERESIS_TICKS;
    }

    static boolean projectsIntoAperture(ApertureDescriptor geometry, Vec3d eye) {
        Face normal = geometry.facingDirection();
        double distance = geometry.signedDistance(eye.x(), eye.y(), eye.z());
        return geometry.containsPoint(eye.x() - distance * normal.x(), eye.y() - distance * normal.y(), eye.z() - distance * normal.z());
    }

    private Arm arm(ClientViewTravel<MinecraftClientViewPeer> travel, ServerPlayer player, MinecraftPortal source, MinecraftPortal destination,
                    RemoteRoute route, boolean front, long identity, TravelMessage.DoorCollisionTarget doorCollision, boolean returnTraversable) {
        MinecraftClientViewPeer peer = travel.player();
        ServerLevel world = route.level();
        ApertureDescriptor geometry = portals.travelGeometry(peer, source, front);
        TravelMessage.TravelWorld metadata = RemoteRoutes.travelWorld(world).orElse(null);
        if (geometry == null || metadata == null || geometry.mirror()) {
            return null;
        }
        Vec3d feet = PortalTransforms.moved(source, destination)
            ? MinecraftPortalRegistry.affineToward(source, destination).point(new Vec3d(player.getX(), player.getY(), player.getZ()))
            : PlaneCrossing.planePoint(source.getFrame(), source.getOrigin(), new Vec3d(player.getX(), player.getY(), player.getZ()),
            destination.getFrame(), destination.getOrigin());
        Similarity toward = MinecraftPortalRegistry.towardDestination(source, destination, front);
        TravelMessage.ArrivalRules arrivalRules = rules(peer, source);
        GravityFrame gravity = MinecraftGravity.frame(player);
        if (arrivalRules.rotateGravity()) {
            gravity = gravity.transformed(toward.rigid().permutation());
        }
        Vec3d eye = gravity.eyePosition(feet, player.getEyeHeight());
        OpticTransform destinationToSource = TravelMessage.TravelBegin.destinationToSource(toward);
        TravelMessage.TravelBegin begin = new TravelMessage.TravelBegin(UUID.randomUUID(), ++generation, source.getId(),
            player.level().dimension().identifier().toString(), geometry, destinationToSource, (float) toward.scale(), metadata,
            new TravelMessage.TravelPose(feet.x(), feet.y(), feet.z(), player.getYRot(), player.getXRot()),
            MinecraftPortalEnvironment.capture(world, eye, OpticTransform.IDENTITY, world.isFlat()), arrivalRules, route.resident(),
            route.handle(), doorCollision, returnTraversable);
        return new Arm(source, destination, world, front, identity, route.handle(), begin, PortalState.capture(source), PortalState.capture(destination));
    }

    private List<RemoteRoutes.Candidate> candidates(ClientViewTravel<MinecraftClientViewPeer> travel, ServerPlayer player) {
        interested.clear();
        portals.attended(travel.player(), interested);
        List<RemoteRoutes.Candidate> candidates = new ArrayList<>(interested.size());
        Vec3d feet = new Vec3d(player.getX(), player.getY(), player.getZ());
        for (UUID id : interested) {
            MinecraftPortal source = portals.portal(travel.player(), id);
            if (source == null || source.isMirrorMode() || !source.isOpen() || source.getType() == PortalType.RTP
                || MinecraftGatewayPolicies.active(source)) {
                continue;
            }
            MinecraftPortal destination = travel.player().portals().projectionDestination(source);
            ServerLevel world = destination == null ? null : runtime.portals().resolveLevel(destination);
            if (world == null || RemoteRoutes.travelWorld(world).isEmpty() || !eligible(travel.player(), player, source, destination)) {
                continue;
            }
            Box area = source.hasPose() ? source.placedArea() : source.getGeometry().getArea();
            candidates.add(new RemoteRoutes.Candidate(source, destination, world,
                area == null ? source.getOrigin().distance(feet) : RemoteRoutes.distance(area, feet),
                collisionTarget(travel.player(), source, destination)));
        }
        return candidates;
    }

    private void cross(ClientViewTravel<MinecraftClientViewPeer> travel, ServerPlayer player, TravelMessage.TravelCross request) {
        Traveler traveler = travelers.computeIfAbsent(player.getUUID(), ignored -> new Traveler());
        long tick = runtime.server().getTickCount();
        traveler.mining.cancel(travel);
        if (request.token().equals(traveler.lateToken) && tick <= traveler.lateUntil) {
            swapped(player, traveler.lateTeleport);
            return;
        }
        Arm arm = traveler.find(request.token(), request.generation());
        if (arm == null) {
            reject(travel, player, request, "route not armed");
            return;
        }
        if (traveler.flight != null) {
            reject(travel, player, request, "another crossing is in flight");
            return;
        }
        if (traveler.crossingTick != tick) {
            traveler.crossingTick = tick;
            traveler.crossings = 0;
        }
        if (++traveler.crossings > MAX_CROSSINGS_PER_TICK) {
            reject(travel, player, request, "more than " + MAX_CROSSINGS_PER_TICK + " crossings in one tick");
            return;
        }
        Refused refused = refusal(travel, player, arm, request);
        if (refused.reason() != null) {
            reject(travel, player, request, refused.reason());
            return;
        }
        traveler.flight = new Flight(arm, request, refused.crossing(), tick);
        traveler.grace.settled();
        boolean dispatched = dispatchCross(travel.player(), player, arm.source(), arm.destination(), arm.begin().sourceGeometry().kind(),
            refused.crossing());
        Flight flight = traveler.flight;
        if (flight == null) {
            rearm(travel, player);
            return;
        }
        if (!dispatched || !runtime.portals().travelling(player.getUUID()) && !runtime.doors().travelling(player.getUUID())) {
            traveler.flight = null;
            if (flight.accepted) {
                rearm(travel, player);
                return;
            }
            reject(travel, player, request, dispatched ? "the departure was refused" : "admission refused the crossing");
        }
    }

    private Refused refusal(ClientViewTravel<MinecraftClientViewPeer> travel, ServerPlayer player, Arm arm, TravelMessage.TravelCross request) {
        if (PortalTransforms.moved(arm.source(), arm.destination())) {
            return new Refused(null, "server handles moving portals");
        }
        if (!arm.geometryMatches(arm.source(), arm.destination())) {
            return new Refused(null, "portal geometry changed");
        }
        MinecraftClientViewPeer peer = travel.player();
        RemoteRoute route = runtime.remoteRoutes().route(player.getUUID(), arm.source().getId());
        if (route == null || route.level() != arm.world() || route.handle() != arm.handle()) {
            return new Refused(null, "route changed");
        }
        if (player.level() != runtime.portals().resolveLevel(arm.source()) || peer.portals().projectionDestination(arm.source()) != arm.destination()
            || peer.portals().routeIdentity(arm.source()) != arm.identity()) {
            return new Refused(null, "destination changed");
        }
        if (player.getVehicle() != null || !player.getPassengers().isEmpty()) {
            return new Refused(null, "riding");
        }
        Vec3d feet = new Vec3d(player.getX(), player.getY(), player.getZ());
        Vec3d velocity = runtime.portals().observedVelocity(player);
        SeamlessCrossCheck.Server authority = authority(player, portals.travelGeometry(peer, arm.source(), arm.front()), velocity);
        SeamlessCrossCheck.Refusal check = SeamlessCrossCheck.check(request, arm.begin(), authority);
        if (check != SeamlessCrossCheck.Refusal.NONE) {
            return new Refused(null, check.name().toLowerCase(Locale.ROOT).replace('_', ' ') + String.format(Locale.ROOT,
                " (claimed %.2f %.2f %.2f, server %.2f %.2f %.2f, speed %.2f)", request.sourcePose().x(), request.sourcePose().y(),
                request.sourcePose().z(), feet.x(), feet.y(), feet.z(), velocity.distance(new Vec3d(0, 0, 0))));
        }
        boolean front = arm.begin().sourceGeometry().frontSide();
        Vec3 look = Vec3.directionFromRotation(request.sourcePose().pitch(), request.sourcePose().yaw());
        Vec3d point = SeamlessCrossCheck.crossingPoint(request, arm.begin(), authority);
        PlaneCrossing crossing = new PlaneCrossing(arm.source().getFrame().view(front), arm.source().getOrigin(), point, velocity,
            new Vec3d(look.x, look.y, look.z), front);
        if (!residentArrival(route, player, MinecraftPortalRegistry.passage(arm.source(), arm.destination(), crossing).toward().point(crossing.point()))) {
            return new Refused(null, "arrival column not delivered");
        }
        return destinationMatches(peer, player, arm.source(), arm.destination(), crossing)
            ? new Refused(crossing, null) : new Refused(null, "destination resolves elsewhere");
    }

    boolean destinationMatches(MinecraftClientViewPeer peer, ServerPlayer player, MinecraftPortal source, MinecraftPortal destination,
                                       PlaneCrossing crossing) {
        if (peer.door(source.getId()) == source) {
            return true;
        }
        NetworkMember selected = runtime.portals().resolveDestination(source, player, crossing);
        return selected != null && selected.isLocal() && selected.portalId().equals(destination.getId());
    }

    boolean returnTraversable(MinecraftClientViewPeer peer, ServerPlayer player, MinecraftPortal source, MinecraftPortal destination) {
        return peer.door(source.getId()) == source || returnDestination(peer, player, destination) != null;
    }

    TravelMessage.ArrivalRules rules(MinecraftClientViewPeer peer, MinecraftPortal source) {
        return peer.door(source.getId()) == source ? runtime.portals().doorArrivalRules() : runtime.portals().arrivalRules(source);
    }

    boolean eligible(MinecraftClientViewPeer peer, ServerPlayer player, MinecraftPortal source, MinecraftPortal destination) {
        if (peer.door(source.getId()) == source) {
            return destination != null && runtime.doors().canArm(player, source.getId(), destination.getId());
        }
        return runtime.portals().get(source.getId()) == source
            && runtime.portals().canDepart(player, source) && runtime.portals().canArrive(player, destination);
    }

    private TravelMessage.DoorCollisionTarget collisionTarget(MinecraftClientViewPeer peer, MinecraftPortal source,
                                                              MinecraftPortal destination) {
        return peer.door(source.getId()) == source ? runtime.doors().collisionTarget(destination.getId()) : null;
    }

    private boolean dispatchCross(MinecraftClientViewPeer peer, ServerPlayer player, MinecraftPortal source, MinecraftPortal destination,
                                  int kind, PlaneCrossing crossing) {
        boolean door = peer.door(source.getId()) == source;
        if (door != (kind == ApertureKind.DOOR) || !eligible(peer, player, source, destination)) {
            return false;
        }
        return door ? runtime.doors().crossSeamless(player, source.getId(), crossing)
            : runtime.portals().crossSeamless(player, source.getId(), destination, crossing);
    }

    private void reject(ClientViewTravel<MinecraftClientViewPeer> travel, ServerPlayer player, TravelMessage.TravelCross request, String reason) {
        LOGGER.info("Crossing rejected {}: {}", player.getScoreboardName(), reason);
        travel.sendTravel(new TravelMessage.TravelCancel(request.token(), request.generation()));
        // Vanilla holds movement until this correction is acknowledged. A cancellation
        // alone would still allow already queued destination packets into the source world.
        player.connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
    }

    private RemoteRoutes.Return returnRoute(ClientViewTravel<MinecraftClientViewPeer> travel, ServerPlayer player, Arm arm, int handle) {
        MinecraftPortal arrival = arm.destination();
        MinecraftPortal back = returnDestination(travel.player(), player, arrival);
        MinecraftPortal anchor = back == null ? arm.source() : back;
        TravelMessage.RemoteLevelOpen open = RemoteRoutes.openReturn(player.level(), anchor, handle,
            RemoteRoutes.fullRadius(player.requestedViewDistance(), runtime.server().getPlayerList().getViewDistance()));
        return open == null ? null : new RemoteRoutes.Return(arrival, anchor, open, back != null);
    }

    private MinecraftPortal returnDestination(MinecraftClientViewPeer peer, ServerPlayer player, MinecraftPortal arrival) {
        MinecraftPortal back = peer.portals().projectionDestination(arrival);
        MinecraftPortalRegistry registry = runtime.portals();
        boolean traversable = back != null && registry.get(arrival.getId()) == arrival && arrival.isOpen() && !arrival.isMirrorMode()
            && registry.get(back.getId()) == back && registry.resolveLevel(back) == player.level() && back.isOpen() && !back.isMirrorMode()
            && registry.canDepart(player, arrival) && registry.canArrive(player, back);
        return traversable ? back : null;
    }

    private record Arm(MinecraftPortal source, MinecraftPortal destination, ServerLevel world, boolean front, long identity, int handle,
                       TravelMessage.TravelBegin begin, PortalState sourceState, PortalState destinationState) {
        private boolean matches(MinecraftPortal nextSource, MinecraftPortal nextDestination, RemoteRoute route, boolean nextFront,
                                long nextIdentity, TravelMessage.DoorCollisionTarget nextDoorCollision, boolean nextReturnTraversable) {
            return source == nextSource && destination == nextDestination && world == route.level() && front == nextFront
                && identity == nextIdentity && handle == route.handle() && Objects.equals(begin.doorCollision(), nextDoorCollision)
                && begin.returnTraversable() == nextReturnTraversable && geometryMatches(nextSource, nextDestination);
        }

        private boolean geometryMatches(MinecraftPortal nextSource, MinecraftPortal nextDestination) {
            return sourceState.matches(nextSource) && destinationState.matches(nextDestination);
        }
    }

    private record PortalState(Frame frame, Vec3d origin, ApertureCells geometry, long revision, ShapeDescriptor shape) {
        private static PortalState capture(MinecraftPortal portal) {
            ApertureCells geometry = portal.getGeometry();
            return new PortalState(portal.getFrame(), portal.getOrigin(), geometry, geometry.getRevision(), portal.getApertureShape());
        }

        private boolean matches(MinecraftPortal portal) {
            return frame.equals(portal.getFrame()) && origin.equals(portal.getOrigin()) && geometry == portal.getGeometry()
                && revision == geometry.getRevision() && shape.equals(portal.getApertureShape());
        }
    }

    private record Refused(PlaneCrossing crossing, String reason) {
    }

    private record Retired(Arm arm, long until) {
    }

    static final class ClaimGrace {
        private UUID source;
        private long until;

        boolean waiting(UUID next, long tick) {
            if (!next.equals(source)) {
                source = next;
                until = tick + CLAIM_GRACE_TICKS;
            }
            if (tick < until) {
                return true;
            }
            source = null;
            return false;
        }

        void settled() {
            source = null;
        }
    }

    static final class SideMemory {
        private boolean relocated;

        boolean front(boolean armed, boolean remembered, double distance, double speed, boolean withinAperture) {
            return armed && !relocated && withinAperture && keepsSide(distance, speed) ? remembered : distance >= 0.0D;
        }

        void relocated() {
            relocated = true;
        }

        void evaluated() {
            relocated = false;
        }
    }

    private static final class Flight {
        private final Arm arm;
        private final TravelMessage.TravelCross request;
        private final PlaneCrossing crossing;
        private final long started;
        private boolean accepted;

        private Flight(Arm arm, TravelMessage.TravelCross request, PlaneCrossing crossing, long started) {
            this.arm = arm;
            this.request = request;
            this.crossing = crossing;
            this.started = started;
        }
    }

    private static final class Traveler {
        private final Map<UUID, Arm> arms = new HashMap<>();
        private final List<Retired> retired = new ArrayList<>();
        private final ClaimGrace grace = new ClaimGrace();
        private final SideMemory sides = new SideMemory();
        private Flight flight;
        private Arm landed;
        private InteractionContext<ServerLevel, PortalPick> feedback;
        private final PortalMining mining = new PortalMining();
        private long useTick = Long.MIN_VALUE;
        private long crossingTick = Long.MIN_VALUE;
        private int crossings;
        private UUID lateToken;
        private long lateUntil;
        private int lateTeleport;

        private Arm find(UUID token, long generation) {
            for (Arm arm : arms.values()) {
                if (arm.begin().token().equals(token) && arm.begin().generation() == generation) {
                    return arm;
                }
            }
            for (int index = 0; index < retired.size(); index++) {
                Arm arm = retired.get(index).arm();
                if (arm.begin().token().equals(token) && arm.begin().generation() == generation) {
                    return arm;
                }
            }
            return null;
        }

        private void retire(Arm arm, long tick) {
            retired.add(new Retired(arm, tick + RETIRED_ARM_TICKS));
        }
    }
}
