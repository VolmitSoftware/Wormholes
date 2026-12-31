package art.arcane.wormholes.modded.client;

import art.arcane.optics.gravity.GravityRuntime;
import art.arcane.wormholes.modded.gravity.PortalGravity;
import art.arcane.optics.aperture.Aperture;
import art.arcane.optics.aperture.ApertureCells;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.aperture.SizeRatio;
import art.arcane.optics.crossing.Pose;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.gravity.MinecraftGravity;
import art.arcane.optics.crossing.ScaleRule;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.render.dh.DhPortalRendering;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalViews;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import art.arcane.wormholes.modded.client.world.SceneArrivals;
import art.arcane.wormholes.modded.client.world.SceneDiscovery;
import art.arcane.wormholes.modded.MinecraftScaleAccess;
import art.arcane.wormholes.modded.seamless.StraddleCollision;
import art.arcane.wormholes.modded.seamless.StraddleTracker;
import art.arcane.wormholes.render.client.session.SeamlessCrossCheck;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.portal.ArrivalClearance;
import art.arcane.wormholes.portal.OpeningRest;
import art.arcane.wormholes.portal.vanilla.EndPortalContact;
import art.arcane.wormholes.transit.TravellerScale;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.invoke.MethodHandles;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

public final class ClientSeamlessTravel {
    private static final Logger LOGGER = LoggerFactory.getLogger("Wormholes");
    private static final long ACCEPT_TIMEOUT_MILLIS = 2_000L;
    private static final int MAX_CROSSINGS_PER_FRAME = 3;
    private static final double CHECKPOINT_NUDGE = 0.001D;
    private static final double POSITION_TOLERANCE = 1.0E-3D;
    private static final float LOOK_TOLERANCE = 0.5F;
    private static final long CROSS_REVISION = 1L;
    private static final float TICK_END_PARTIAL = 0.0F;
    private static final double TICKS_PER_SECOND = 20.0D;
    private static final TravellerScale<Entity> TRAVELLER_SCALE = new TravellerScale<>(MinecraftScaleAccess.scaleAttribute());

    private final Consumer<TravelMessage> sender;
    private final ResidentLevels residents;
    private final ClientPortalInteraction interaction;
    private final Map<UUID, TravelMessage.TravelBegin> arms = new LinkedHashMap<>();
    private final ArrayDeque<Crossing> pending = new ArrayDeque<>();
    private final ClientEntityCrossings entities = new ClientEntityCrossings();
    private final ClientEntityGravity gravity = new ClientEntityGravity();
    private final ClientCameraRoll cameraRoll = new ClientCameraRoll();
    private final CrossingFrame view;
    private Vec3 previousEye;
    private UUID declined;
    private StraddleTracker.Straddle returning;
    private boolean straddling;
    private static boolean swapPrepared;

    public ClientSeamlessTravel(Consumer<TravelMessage> sender, ResidentLevels residents) {
        this.sender = sender;
        this.interaction = new ClientPortalInteraction(this, sender);
        this.residents = residents;
        this.view = new CrossingFrame(residents);
    }

    public ResidentLevels residents() {
        return residents;
    }

    public CrossingFrame view() {
        return view;
    }

    public void deliver(TravelMessage message) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!minecraft.isSameThread()) {
            minecraft.execute(() -> deliver(message));
            return;
        }
        try {
            receive(message);
        } catch (RuntimeException failure) {
            LOGGER.warn("Unable to apply portal travel message {}", message.getClass().getSimpleName(), failure);
        }
    }

    public boolean receive(TravelMessage message) {
        return switch (message) {
            case TravelMessage.BlockBroken broken -> {
                var route = arm(broken.target().token(), broken.target().generation());
                if (route != null && !pending()) {
                    interaction.broken(route, broken);
                }
                yield true;
            }
            case TravelMessage.BreakProgress progress -> {
                interaction.progress(progress);
                yield true;
            }
            case TravelMessage.RemoteLevelOpen open -> {
                residents.open(open);
                yield true;
            }
            case TravelMessage.RemoteLevelClose close -> {
                routeClosed(residents.close(close));
                yield true;
            }
            case TravelMessage.RoutedPacket packet -> {
                residents.route(packet);
                yield true;
            }
            case TravelMessage.TravelBegin begin -> {
                arms.put(begin.sourcePortal(), begin);
                yield true;
            }
            case TravelMessage.TravelAccept accept -> {
                accept(accept);
                yield true;
            }
            case TravelMessage.TravelCancel cancel -> cancel(cancel);
            case TravelMessage.EntityCrossed crossed -> {
                Minecraft minecraft = Minecraft.getInstance();
                entities.receive(crossed.levelHandle() == 0 ? minecraft.level : residents.level(crossed.levelHandle()), minecraft.player, crossed);
                yield true;
            }
            case TravelMessage.EntityGravity state -> {
                Minecraft minecraft = Minecraft.getInstance();
                gravity.receive(state.levelHandle() == 0 ? minecraft.level : residents.level(state.levelHandle()), minecraft.player,
                    !pending.isEmpty(), state, System.currentTimeMillis());
                yield true;
            }
            default -> false;
        };
    }

    public ClientPortalInteraction interaction() {
        return interaction;
    }

    boolean hasSurface(ApertureDescriptor surface, String sourceWorld) {
        for (var arm : arms.values()) {
            if (arm.sourceWorld().equals(sourceWorld) && SeamlessCrossCheck.sameSurface(arm.sourceGeometry(), surface)) {
                return true;
            }
        }
        return false;
    }

    public boolean useThroughPortal(ClientViewSession session) {
        return interaction.use(session);
    }

    public boolean armed() {
        return !arms.isEmpty();
    }

    public int armedCount() {
        return arms.size();
    }

    public WormholesDebugStatus.Travel travelState() {
        if (view.crossing() != null) {
            return WormholesDebugStatus.Travel.CROSSING;
        }
        if (!pending.isEmpty()) {
            return WormholesDebugStatus.Travel.AWAITING;
        }
        return arms.isEmpty() ? WormholesDebugStatus.Travel.IDLE : WormholesDebugStatus.Travel.ARMED;
    }

    /** Prediction and straddling still operate on block-aligned geometry. */
    public Collection<TravelMessage.TravelBegin> arms() {
        var client = WormholesClient.instance();
        if (client != null && client.session().hasMovingSurfaces()) {
            return arms.values().stream().filter(arm -> client.session().affine(arm.sourceGeometry(), arm.sourceWorld()) == null).toList();
        }
        return interactionArms();
    }

    Collection<TravelMessage.TravelBegin> interactionArms() {
        return Collections.unmodifiableCollection(arms.values());
    }

    public ClientCameraRoll cameraRoll() {
        return cameraRoll;
    }

    public boolean pending() {
        return !pending.isEmpty();
    }

    public boolean holdsGravity(Entity entity) {
        if (entity == Minecraft.getInstance().player && !pending.isEmpty()) {
            return true;
        }
        return entity instanceof CrossingEntity holder && holder.wormholes$crossing() != null && !holder.wormholes$crossing().crossed();
    }

    public PortalViews.Crossing crossing() {
        return view.crossing();
    }

    public boolean armed(UUID source) {
        return arms.containsKey(source);
    }

    /** The resident level an armed crossing lands in when that level is {@code dimension}, or null when none does. */
    public ClientLevel landing(String dimension) {
        for (TravelMessage.TravelBegin arm : arms.values()) {
            ClientLevel level = arm.resident() && arm.world().dimension().equals(dimension) ? residents.level(arm.levelHandle()) : null;
            if (level != null) {
                return level;
            }
        }
        return null;
    }

    public void frame(Camera camera, DeltaTracker tracker) {
        prepareArrival(camera);
        if (beforeFrame(camera, tracker)) {
            camera.update(tracker);
        }
        WormholesClient client = WormholesClient.instance();
        ClientLevel level = Minecraft.getInstance().level;
        PortalView returning = client == null ? null : client.portalViews().follow(level);
        if (level == null || !camera.isInitialized()) {
            // The camera reads its partial tick from a level, which the menus do not have.
            view.clear();
        } else {
            view.update(camera, camera.getCameraEntityPartialTicks(tracker), tracker.getRealtimeDeltaTicks() / TICKS_PER_SECOND, arms(), returning);
        }
        cameraRoll.apply(camera, System.currentTimeMillis());
    }

    public boolean beforeFrame(Camera camera, DeltaTracker tracker) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (minecraft.level == null || player == null || !camera.isInitialized() || camera.entity() != player) {
            previousEye = null;
            return false;
        }
        return detect(player, camera.getCameraEntityPartialTicks(tracker));
    }

    public void afterTick() {
        entities.tick();
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (minecraft.level == null || player == null || minecraft.getCameraEntity() != player) {
            return;
        }
        detect(player, TICK_END_PARTIAL);
    }

    public void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.getConnection() == null) {
            return;
        }
        Crossing oldest = pending.peekFirst();
        if (oldest != null && System.currentTimeMillis() >= oldest.deadline()) {
            rollback(oldest, "no server answer within " + ACCEPT_TIMEOUT_MILLIS + " ms");
        }
        gravity.tick(handle -> handle == 0 ? minecraft.level : residents.level(handle), player, !pending.isEmpty(), System.currentTimeMillis());
        if (arms.isEmpty() && returning == null) {
            if (straddling) {
                straddling = false;
                StraddleTracker.clear(player);
            }
            return;
        }
        straddle(minecraft, player);
    }

    public void serverPosition() {
        Crossing oldest = pending.peekFirst();
        if (oldest != null) {
            rollback(oldest, "server position correction");
        }
        previousEye = null;
    }

    public void clear() {
        interaction.clear();
        arms.clear();
        pending.clear();
        entities.clear();
        gravity.clear();
        cameraRoll.cancel();
        view.clear();
        residents.clear();
        previousEye = null;
        declined = null;
        returning = null;
        straddling = false;
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            PortalGravity.present(player, GravityFrame.WORLD, GravityRuntime.KEEP_LOOK);
            StraddleTracker.clear(player);
        }
    }

    static boolean crossed(ApertureDescriptor geometry, Vec3 previous, Vec3 current) {
        return Double.isFinite(geometry.crossingFraction(ClientTravelMotion.vector(previous), ClientTravelMotion.vector(current)));
    }

    static TravelMessage.TravelPose crossingPose(LocalPlayer player, float partial) {
        Vec3 feet = player.getPosition(partial);
        return new TravelMessage.TravelPose(feet.x, feet.y, feet.z, player.getYRot(), player.getXRot());
    }

    static StraddleTracker.Straddle straddle(TravelMessage.TravelBegin value, Level destination, Box stretched, Vec3d eye) {
        if (EndPortalContact.contactAperture(value.sourceGeometry())) {
            return null;
        }
        ApertureCells aperture = value.sourceGeometry().aperture();
        if (!StraddleTracker.qualifies(stretched, aperture)) {
            return null;
        }
        return StraddleTracker.create(sourceEndpoint(value, aperture), destinationEndpoint(value), destination, eye, value.scale());
    }

    static StraddleTracker.Endpoint sourceEndpoint(TravelMessage.TravelBegin value, Aperture aperture) {
        ApertureDescriptor geometry = value.sourceGeometry();
        return new StraddleTracker.Endpoint(aperture, geometry.frame(), planePoint(geometry), null);
    }

    static StraddleTracker.Endpoint destinationEndpoint(TravelMessage.TravelBegin value) {
        ApertureDescriptor geometry = value.sourceGeometry();
        Similarity toward = value.sourceToDestination();
        ApertureCells aperture = new ApertureCells();
        aperture.setArea(toward.box(geometry.apertureArea()));
        Frame exit = ClientTravelMotion.exitFrame(geometry.frame().view(geometry.frontSide()), toward.rigid(), geometry.frontSide());
        return new StraddleTracker.Endpoint(aperture, exit, toward.point(planePoint(geometry)), value.doorCollision());
    }

    private boolean detect(LocalPlayer player, float partial) {
        Minecraft minecraft = Minecraft.getInstance();
        Vec3 eye = player.getEyePosition(partial);
        Vec3 previous = previousEye;
        previousEye = eye;
        if (previous == null || arms.isEmpty() || minecraft.getConnection() == null || player.isPassenger() || player.isDeadOrDying()) {
            return false;
        }
        boolean crossedAny = false;
        for (int combo = 0; combo < MAX_CROSSINGS_PER_FRAME; combo++) {
            TravelMessage.TravelBegin arm = crossedArm(player, partial, minecraft.level, previous, eye);
            if (arm == null) {
                break;
            }
            Vec3 checkpoint = cross(minecraft, player, arm, partial, previous, eye);
            if (checkpoint == null) {
                break;
            }
            crossedAny = true;
            previous = checkpoint;
            eye = player.getEyePosition(partial);
        }
        previousEye = eye;
        return crossedAny;
    }

    private TravelMessage.TravelBegin crossedArm(LocalPlayer player, float partial, ClientLevel level, Vec3 previous, Vec3 eye) {
        String dimension = level.dimension().identifier().toString();
        TravelMessage.TravelBegin nearest = null;
        double first = Double.POSITIVE_INFINITY;
        Vec3d from = ClientTravelMotion.vector(previous);
        Vec3d to = ClientTravelMotion.vector(eye);
        Box traveller = null;
        for (TravelMessage.TravelBegin arm : arms()) {
            ApertureDescriptor geometry = arm.sourceGeometry();
            if (!arm.sourceWorld().equals(dimension)) {
                continue;
            }
            String destination = arm.world().dimension();
            double fraction = geometry.crossingFraction(from, to);
            if (EndPortalContact.contactArm(geometry, destination)) {
                traveller = traveller == null ? traveller(player, partial) : traveller;
                if (EndPortalContact.contact(geometry, destination, traveller) == null) {
                    continue;
                }
            } else if (EndPortalContact.returnArm(geometry, destination) && geometry.frontSide() != EndPortalContact.underside(geometry.facingDirection())
                || !Double.isFinite(fraction) && rest(level, player, partial, geometry, eye) == null) {
                continue;
            }
            // Body contact and resting on a horizontal opening are checked at the end of the movement.
            fraction = Math.min(1.0D, fraction);
            if (fraction < first) {
                nearest = arm;
                first = fraction;
            }
        }
        return nearest;
    }

    private Vec3 cross(Minecraft minecraft, LocalPlayer player, TravelMessage.TravelBegin arm, float partial, Vec3 previous, Vec3 eye) {
        ClientLevel source = minecraft.level;
        ClientLevel target = arm.resident() ? residents.level(arm.levelHandle()) : source;
        Pose before = ClientTravelMotion.capture(player);
        TravelMessage.TravelPose crossingPose = crossingPose(player, partial);
        Vec3d feet = new Vec3d(crossingPose.x(), crossingPose.y(), crossingPose.z());
        EndPortalContact.Hit hit = EndPortalContact.contactArm(arm.sourceGeometry(), arm.world().dimension())
            ? EndPortalContact.contact(arm.sourceGeometry(), arm.world().dimension(), traveller(player, partial)) : null;
        OpeningRest.Rest rest = hit == null && !crossed(arm.sourceGeometry(), previous, eye) ? rest(source, player, partial, arm.sourceGeometry(), eye) : null;
        Vec3d entry = hit != null ? hit.exit() : rest != null ? rest.exit(feet) : feet;
        Vec3d crossingFeet = target == null ? entry : cleared(target, player, arm, entry);
        Pose departing = before.moved(crossingFeet.subtract(feet));
        Pose after = ClientTravelMotion.arrive(arm, departing, crossingFeet, MinecraftGravity.frame(player));
        String refusal = target == null ? "resident level " + arm.levelHandle() + " is not open"
            : !arrivalLoaded(target, after.position()) ? "arrival terrain not received"
            : arrivalClear(target, player, arm, after.position()) ? null : "arrival body is obstructed";
        if (refusal != null) {
            if (!arm.token().equals(declined)) {
                declined = arm.token();
                LOGGER.info("Crossing declined {} -> {}: {}", arm.sourceWorld(), arm.world().dimension(), refusal);
            }
            return null;
        }
        Similarity toward = arm.sourceToDestination();
        Vec3 expected = ClientTravelMotion.point(toward, ClientTravelMotion.position(crossingFeet));
        ClientTravelMotion.Carry carry = ClientTravelMotion.carry(player);
        double scaleBefore = TRAVELLER_SCALE.factor(player);
        GravityFrame gravityBefore = MinecraftGravity.frame(player);
        try {
            sender.accept(new TravelMessage.TravelCross(arm.token(), arm.generation(), CROSS_REVISION, crossingPose,
                ClientTravelMotion.vector(previous), ClientTravelMotion.vector(eye)));
            ScaleRule rule = arm.rules().scale();
            if (rule.changesEntity()) {
                TRAVELLER_SCALE.cross(player, rule, new SizeRatio(arm.scale(), true));
            }
            if (arm.rules().rotateGravity()) {
                PortalGravity.present(player, gravityBefore.transformed(toward.rigid().permutation()), 0);
                cameraRoll.cancel();
            }
            ClientTravelMotion.Carry carried = carry.moved(before, after, toward);
            if (target != source) {
                LevelTransfer.activate(residents, target, after, carried);
            } else {
                ClientTravelMotion.apply(player, after);
                carried.restore(player);
            }
            SceneDiscovery.request();
        } catch (RuntimeException failure) {
            LOGGER.warn("Unable to predict seamless portal crossing", failure);
            TRAVELLER_SCALE.set(player, scaleBefore);
            PortalGravity.present(player, gravityBefore, 0);
            return null;
        }
        crossedView(arm, source, target);
        long now = System.currentTimeMillis();
        if (!arm.rules().rotateGravity() && MinecraftGravity.frame(player).equals(GravityFrame.WORLD)) {
            cameraRoll.start(ClientTravelMotion.roll(arm, departing, crossingFeet), rollSeconds(), now);
        }
        pending.addLast(new Crossing(arm, source, target, before, carry, after, expected, now + ACCEPT_TIMEOUT_MILLIS, scaleBefore, gravityBefore));
        residents.crossing(pending.peekFirst().source() == pending.peekFirst().target() ? null : pending.peekFirst().source());
        declined = null;
        returning = arm.returnTraversable() && !EndPortalContact.contactAperture(arm.sourceGeometry())
            ? StraddleTracker.create(destinationEndpoint(arm), sourceEndpoint(arm, arm.sourceGeometry().aperture()),
            source, ClientTravelMotion.vector(player.getEyePosition()), 1.0D / arm.scale()) : null;
        straddling = returning != null;
        if (straddling) {
            StraddleTracker.register(player, returning);
        } else {
            StraddleTracker.clear(player);
        }
        return crossingFeet.equals(feet) ? checkpoint(arm, toward, previous, eye) : player.getEyePosition(partial);
    }

    static OpeningRest.Rest rest(ClientLevel level, LocalPlayer player, float partial, ApertureDescriptor geometry, Vec3 eye) {
        return OpeningRest.applies(geometry) ? OpeningRest.rest(geometry, traveller(player, partial), ClientTravelMotion.vector(eye),
            box -> StraddleCollision.obstructed(level, player, box)) : null;
    }

    static Vec3d cleared(ClientLevel target, LocalPlayer player, TravelMessage.TravelBegin arm, Vec3d entry) {
        Similarity toward = arm.sourceToDestination();
        Vec3d arrival = toward.point(entry);
        if (EndPortalContact.returnArm(arm.sourceGeometry(), arm.world().dimension()) && arrivalLoaded(target, arrival)) {
            Vec3d landing = EndPortalContact.landing(toward.box(arm.sourceGeometry().apertureArea()), box(arrivalBounds(player, arm, arrival)),
                box -> !StraddleCollision.arrivalClear(target, player, new AABB(box.getXa(), box.getYa(), box.getZa(), box.getXb(), box.getYb(),
                    box.getZb()), arm.doorCollision()));
            if (landing != null) {
                return entry.add(toward.inverse().vector(landing));
            }
        }
        if (arm.doorCollision() != null || !arrivalLoaded(target, arrival) || arrivalClear(target, player, arm, arrival)) {
            return entry;
        }
        ApertureDescriptor geometry = arm.sourceGeometry();
        double lift = ArrivalClearance.lift(toward, planePoint(geometry), geometry.frame().view(geometry.frontSide()).getNormal(),
            box(arrivalBounds(player, arm, arrival)));
        if (lift == 0.0D) {
            return entry;
        }
        Vec3d lifted = entry.add(toward.inverse().vector(new Vec3d(0.0D, lift, 0.0D)));
        return arrivalClear(target, player, arm, toward.point(lifted)) ? lifted : entry;
    }

    private void accept(TravelMessage.TravelAccept accept) {
        Crossing first = pending.peekFirst();
        if (first != null && first.arm().token().equals(accept.token()) && first.arm().generation() == accept.generation()) {
            pending.removeFirst();
            confirmed(first, accept);
            return;
        }
        if (first != null) {
            rollback(first, "the server crossed through another portal");
        }
        serverCrossing(accept);
    }

    private void confirmed(Crossing crossing, TravelMessage.TravelAccept accept) {
        TravelMessage.TravelBegin arm = crossing.arm();
        LOGGER.debug("Crossing seamless {} -> {}{}", arm.sourceWorld(), arm.world().dimension(),
            accept.dimensionChanged() ? " (resident " + accept.levelHandle() + ")" : "");
        Crossing next = pending.peekFirst();
        residents.crossing(next == null || next.source() == next.target() ? null : next.source());
        if (crossing.source() != crossing.target()) {
            residents.retire(crossing.source(), accept.levelHandle());
        }
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            client.dropProjectedEntities(arm.sourceGeometry());
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || next != null) {
            return;
        }
        authoritativeTraveller(player, accept);
        TravelMessage.TravelPose authoritative = accept.pose();
        Vec3d offset = new Vec3d(authoritative.x() - crossing.expected().x, authoritative.y() - crossing.expected().y,
            authoritative.z() - crossing.expected().z);
        Pose current = ClientTravelMotion.capture(player);
        double tolerance = POSITION_TOLERANCE * Math.max(1.0D, arm.scale());
        if (offset.lengthSquared() <= tolerance * tolerance && lookMatches(authoritative, crossing.after())) {
            ClientTravelMotion.apply(player, current.moved(offset));
            return;
        }
        LOGGER.warn("Seamless crossing corrected by the server: offset {} look {} {} predicted {} {}", offset, authoritative.yaw(),
            authoritative.pitch(), crossing.after().yaw(), crossing.after().pitch());
        ClientTravelMotion.apply(player, ClientTravelMotion.turned(ClientTravelMotion.reconcile(current, offset, crossing.after().velocity(),
            accept.velocity()), Angles.unwrap(authoritative.yaw() - crossing.after().yaw(), 0.0F), authoritative.pitch() - crossing.after().pitch()));
        SceneDiscovery.request();
    }

    private static boolean lookMatches(TravelMessage.TravelPose authoritative, Pose predicted) {
        return Math.abs(Angles.unwrap(authoritative.yaw() - predicted.yaw(), 0.0F)) <= LOOK_TOLERANCE
            && Math.abs(authoritative.pitch() - predicted.pitch()) <= LOOK_TOLERANCE;
    }

    private void serverCrossing(TravelMessage.TravelAccept accept) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        TravelMessage.TravelBegin arm = arm(accept.token(), accept.generation());
        if (player == null || minecraft.level == null) {
            return;
        }
        ClientLevel source = minecraft.level;
        ClientLevel target = accept.levelHandle() > 0 ? residents.level(accept.levelHandle()) : source;
        if (target == null) {
            LOGGER.warn("Crossing seamless by the server could not swap: resident level {} is not open", accept.levelHandle());
            sender.accept(new TravelMessage.RemoteLevelReopen(accept.levelHandle()));
            return;
        }
        Pose before = ClientTravelMotion.capture(player);
        var sample = ClientPlacedTravel.sample(arm);
        Pose placed;
        ClientTravelMotion.Carry carried;
        if (sample != null) {
            placed = ClientPlacedTravel.accepted(sample, before, accept);
            carried = ClientTravelMotion.carry(player).moved(before, placed, sample.sourceToDestination());
        } else {
            Pose mapped = arm == null ? before : ClientTravelMotion.arrive(arm, before, before.position(), sourceGravity(arm, accept.gravity()));
            TravelMessage.TravelPose pose = accept.pose();
            Vec3d offset = new Vec3d(pose.x() - mapped.position().x(), pose.y() - mapped.position().y(), pose.z() - mapped.position().z());
            Pose moved = mapped.moved(offset).withVelocity(accept.velocity());
            placed = lookMatches(pose, moved) ? moved
                : ClientTravelMotion.turned(moved, Angles.unwrap(pose.yaw() - moved.yaw(), 0.0F), pose.pitch() - moved.pitch());
            carried = arm == null ? ClientTravelMotion.carry(player)
                : ClientTravelMotion.carry(player).moved(before, placed, arm.sourceToDestination());
        }
        authoritativeTraveller(player, accept);
        if (arm != null && arm.rules().rotateGravity()) {
            cameraRoll.cancel();
        }
        if (arm != null && !arm.rules().rotateGravity() && MinecraftGravity.frame(player).equals(GravityFrame.WORLD)) {
            float roll = sample == null ? ClientTravelMotion.roll(arm, before, before.position())
                : ClientPlacedTravel.facing(sample, arm, GravityFrame.WORLD, before.yaw(), before.pitch()).roll();
            cameraRoll.start(roll, rollSeconds(), System.currentTimeMillis());
        }
        Vec3d eye = ClientTravelMotion.vector(player.getEyePosition());
        if (target != source) {
            LevelTransfer.activate(residents, target, placed, carried);
            residents.retire(source, accept.levelHandle());
        } else {
            ClientTravelMotion.apply(player, placed);
            carried.restore(player);
        }
        sender.accept(new TravelMessage.TravelCross(accept.token(), accept.generation(), CROSS_REVISION, new TravelMessage.TravelPose(
            before.position().x(), before.position().y(), before.position().z(), before.yaw(), before.pitch()), eye, eye));
        SceneDiscovery.request();
        previousEye = null;
        // An axis-aligned return surface at the old template would flash in the arrival frame.
        crossedView(sample == null ? arm : null, source, target);
        LOGGER.debug("Crossing seamless {} -> {} by the server{}", arm == null ? source.dimension().identifier() : arm.sourceWorld(),
            target.dimension().identifier(), accept.dimensionChanged() ? " (resident " + accept.levelHandle() + ")" : "");
        WormholesClient client = WormholesClient.instance();
        if (client != null && arm != null) {
            client.dropProjectedEntities(arm.sourceGeometry());
        }
    }

    static GravityFrame sourceGravity(TravelMessage.TravelBegin arm, GravityFrame arrival) {
        return arm.rules().rotateGravity() ? arrival.transformed(arm.sourceToDestination().rigid().permutation().inverse()) : arrival;
    }

    private void authoritativeTraveller(LocalPlayer player, TravelMessage.TravelAccept accept) {
        TRAVELLER_SCALE.set(player, accept.entityScale());
        PortalGravity.present(player, accept.gravity(), 0);
        gravity.discard(player.getUUID());
    }

    private boolean cancel(TravelMessage.TravelCancel cancel) {
        for (Crossing crossing : pending) {
            if (crossing.arm().token().equals(cancel.token()) && crossing.arm().generation() == cancel.generation()) {
                rollback(crossing, "server rejected the crossing");
                return true;
            }
        }
        Iterator<Map.Entry<UUID, TravelMessage.TravelBegin>> iterator = arms.entrySet().iterator();
        while (iterator.hasNext()) {
            TravelMessage.TravelBegin arm = iterator.next().getValue();
            if (arm.token().equals(cancel.token()) && arm.generation() == cancel.generation()) {
                iterator.remove();
                return true;
            }
        }
        return false;
    }

    private void rollback(Crossing from, String reason) {
        LOGGER.info("Crossing rolled back {} -> {}: {}", from.arm().sourceWorld(), from.arm().world().dimension(), reason);
        while (!pending.isEmpty() && pending.peekLast() != from) {
            pending.removeLast();
        }
        pending.pollLast();
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        Crossing next = pending.peekFirst();
        residents.crossing(next == null || next.source() == next.target() ? null : next.source());
        previousEye = null;
        returning = null;
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            client.portalViews().resetReturn(from.source());
        }
        if (player == null) {
            return;
        }
        StraddleTracker.clear(player);
        cameraRoll.cancel();
        PortalGravity.present(player, from.gravityBefore(), 0);
        if (TRAVELLER_SCALE.factor(player) != from.scaleBefore()) {
            TRAVELLER_SCALE.set(player, from.scaleBefore());
        }
        if (minecraft.level != from.source()) {
            LevelTransfer.activate(residents, from.source(), from.before(), from.carry());
        } else {
            ClientTravelMotion.apply(player, from.before());
            from.carry().restore(player);
        }
        SceneDiscovery.request();
    }

    private static void routeClosed(ClientLevel level) {
        WormholesClient client = WormholesClient.instance();
        if (level != null && client != null) {
            client.portalViews().routeClosed(level);
        }
    }

    private static void crossedView(TravelMessage.TravelBegin arm, ClientLevel source, ClientLevel target) {
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            WormholesClientConfig config = client.config();
            client.portalViews().crossed(arm, source, target, config == null || config.clientRecursion);
        }
    }

    private void straddle(Minecraft minecraft, LocalPlayer player) {
        Box stretched = StraddleTracker.stretched(box(player.getBoundingBox()), ClientTravelMotion.vector(player.getDeltaMovement()),
            new Vec3d(player.xo - player.getX(), player.yo - player.getY(), player.zo - player.getZ()));
        Vec3d eye = ClientTravelMotion.vector(player.getEyePosition());
        String dimension = minecraft.level.dimension().identifier().toString();
        for (TravelMessage.TravelBegin arm : arms()) {
            ClientLevel target = arm.resident() ? residents.level(arm.levelHandle()) : minecraft.level;
            StraddleTracker.Straddle straddle = target == null || !arm.sourceWorld().equals(dimension) ? null : straddle(arm, target, stretched, eye);
            if (straddle != null) {
                StraddleTracker.register(player, straddle);
                straddling = true;
                returning = null;
                return;
            }
        }
        if (returning != null && StraddleTracker.qualifies(stretched, returning.aperture())) {
            StraddleTracker.register(player, returning);
            straddling = true;
            return;
        }
        returning = null;
        straddling = false;
        StraddleTracker.clear(player);
    }

    public String unprepared() {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        TravelMessage.TravelBegin nearest = player == null || minecraft.level == null ? null : nearestResident(minecraft.level, player);
        if (nearest == null) {
            return "no armed destination";
        }
        ClientLevel level = residents.level(nearest.levelHandle());
        return level == null ? "destination level" : null;
    }

    private TravelMessage.TravelBegin nearestResident(ClientLevel current, LocalPlayer player) {
        TravelMessage.TravelBegin nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        String dimension = current.dimension().identifier().toString();
        Vec3 eye = player.getEyePosition();
        for (TravelMessage.TravelBegin arm : arms.values()) {
            if (!arm.resident() || !arm.sourceWorld().equals(dimension) || residents.level(arm.levelHandle()) == null) {
                continue;
            }
            var sample = ClientPlacedTravel.sample(arm);
            double distance = sample != null ? ClientPlacedTravel.distance(sample, eye)
                : apertureDistance(arm.sourceGeometry(), eye.x, eye.y, eye.z);
            if (distance < nearestDistance) {
                nearest = arm;
                nearestDistance = distance;
            }
        }
        return nearest;
    }

    /** Distance from a point to the aperture's block area; coplanar neighbours share a plane distance but not this one. */
    static double apertureDistance(ApertureDescriptor geometry, double x, double y, double z) {
        Box area = geometry.apertureArea();
        double dx = Math.max(Math.max(area.getXa() - x, 0.0D), x - area.getXb());
        double dy = Math.max(Math.max(area.getYa() - y, 0.0D), y - area.getYb());
        double dz = Math.max(Math.max(area.getZa() - z, 0.0D), z - area.getZb());
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private void prepareArrival(Camera camera) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (minecraft.level == null || player == null || !camera.isInitialized() || camera.entity() != player) {
            return;
        }
        TravelMessage.TravelBegin arm = nearestResident(minecraft.level, player);
        ClientLevel target = arm == null ? null : residents.level(arm.levelHandle());
        if (target != null && target != minecraft.level) {
            prepareSwap();
            ResidentLighting.prepare(residents, target);
            var sample = ClientPlacedTravel.sample(arm);
            if (sample != null) {
                var facing = ClientPlacedTravel.facing(sample, arm, MinecraftGravity.frame(player), camera.yRot(), camera.xRot());
                SceneArrivals.prepare(target, ClientPlacedTravel.camera(sample, camera.position()),
                    ArrivalFacing.matrix(camera.getViewRotationProjectionMatrix(new Matrix4f()), camera.rotation(), facing.yaw(), facing.pitch()));
                return;
            }
            Pose looking = ClientTravelMotion.turned(ClientTravelMotion.capture(player), camera.yRot() - player.getYRot(), camera.xRot() - player.getXRot());
            Pose arriving = ClientTravelMotion.arrive(arm, looking, ClientTravelMotion.vector(player.position()), MinecraftGravity.frame(player));
            SceneArrivals.prepare(target, ClientTravelMotion.point(arm.sourceToDestination(), camera.position()),
                ArrivalFacing.matrix(camera.getViewRotationProjectionMatrix(new Matrix4f()), camera.rotation(), arriving.yaw(), arriving.pitch()));
        }
    }

    /** The swap frame is the first to run these classes; loading and verifying them there costs that frame. */
    private void prepareSwap() {
        if (swapPrepared) {
            return;
        }
        swapPrepared = true;
        LevelTransfer.prepare(residents);
        PortalBackends.pipeline();
        PortalViews.prepareCrossing();
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        try {
            lookup.ensureInitialized(Crossing.class);
            lookup.ensureInitialized(ClientTravelMotion.Carry.class);
            lookup.ensureInitialized(DhPortalRendering.class);
            lookup.ensureInitialized(StraddleCollision.class);
            lookup.ensureInitialized(StraddleTracker.Endpoint.class);
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private TravelMessage.TravelBegin arm(UUID token, long generation) {
        for (TravelMessage.TravelBegin arm : arms.values()) {
            if (arm.token().equals(token) && arm.generation() == generation) {
                return arm;
            }
        }
        return null;
    }

    static boolean arrivalClear(ClientLevel target, LocalPlayer player, TravelMessage.TravelBegin arm, Vec3d feet) {
        return StraddleCollision.arrivalClear(target, player, arrivalBounds(player, arm, feet), arm.doorCollision());
    }

    private static AABB arrivalBounds(LocalPlayer player, TravelMessage.TravelBegin arm, Vec3d feet) {
        GravityFrame gravity = MinecraftGravity.frame(player);
        if (arm.rules().rotateGravity()) {
            gravity = gravity.transformed(arm.sourceToDestination().rigid().permutation());
        }
        double scale = arm.rules().scale().entityFactor(TRAVELLER_SCALE.factor(player), new SizeRatio(arm.scale(), true));
        return PortalGravity.arrivalBounds(player, new Vec3(feet.x(), feet.y(), feet.z()), gravity, scale);
    }

    private static boolean arrivalLoaded(ClientLevel level, Vec3d feet) {
        int x = (int) Math.floor(feet.x()) >> 4;
        int z = (int) Math.floor(feet.z()) >> 4;
        return level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false) != null;
    }

    private static double rollSeconds() {
        WormholesClient client = WormholesClient.instance();
        WormholesClientConfig config = client == null ? null : client.config();
        return config == null ? WormholesClientConfig.DEFAULT_CAMERA_ROLL_EASE_SECONDS : config.cameraRollEaseSeconds;
    }

    private static Vec3 checkpoint(TravelMessage.TravelBegin value, Similarity toward, Vec3 previous, Vec3 eye) {
        ApertureDescriptor geometry = value.sourceGeometry();
        double before = geometry.signedDistance(previous.x, previous.y, previous.z);
        double after = geometry.signedDistance(eye.x, eye.y, eye.z);
        Vec3 crossing = before == after ? eye : previous.lerp(eye, before / (before - after));
        Vec3 motion = ClientTravelMotion.position(toward.vector(ClientTravelMotion.vector(eye.subtract(previous))));
        Vec3 mapped = ClientTravelMotion.point(toward, crossing);
        return motion.lengthSqr() == 0.0D ? mapped : mapped.add(motion.normalize().scale(CHECKPOINT_NUDGE));
    }

    private static Vec3d planePoint(ApertureDescriptor geometry) {
        Vec3d center = geometry.apertureArea().center();
        double plane = geometry.planeCoordinate();
        return switch (geometry.facingDirection().getAxis()) {
            case X -> new Vec3d(plane, center.y(), center.z());
            case Y -> new Vec3d(center.x(), plane, center.z());
            case Z -> new Vec3d(center.x(), center.y(), plane);
        };
    }

    private static Box box(AABB bounds) {
        return new Box(bounds.minX, bounds.maxX, bounds.minY, bounds.maxY, bounds.minZ, bounds.maxZ);
    }

    private static Box traveller(LocalPlayer player, float partial) {
        Vec3 at = player.getPosition(partial);
        Vec3 now = player.position();
        AABB bounds = player.getBoundingBox();
        double x = at.x - now.x;
        double y = at.y - now.y;
        double z = at.z - now.z;
        return new Box(bounds.minX + x, bounds.maxX + x, bounds.minY + y, bounds.maxY + y, bounds.minZ + z, bounds.maxZ + z);
    }

    private record Crossing(TravelMessage.TravelBegin arm, ClientLevel source, ClientLevel target, Pose before, ClientTravelMotion.Carry carry,
                            Pose after, Vec3 expected, long deadline, double scaleBefore, GravityFrame gravityBefore) {
    }
}
