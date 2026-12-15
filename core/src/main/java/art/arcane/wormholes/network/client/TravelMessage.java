package art.arcane.wormholes.network.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.crossing.MomentumRule;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.OrientationRule;
import art.arcane.optics.crossing.ScaleRule;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamWriter;
import art.arcane.wormholes.transit.MomentumPolicy;
import art.arcane.wormholes.transit.OrientationPolicy;

public sealed interface TravelMessage {
    int TRAVEL_BEGIN = 41;
    int TRAVEL_CANCEL = 46;
    int TRAVEL_CROSS = 47;
    int REMOTE_LEVEL_OPEN = 51;
    int REMOTE_LEVEL_CLOSE = 52;
    int ROUTED_PACKET = 53;
    int TRAVEL_ACCEPT = 54;
    int REMOTE_VIEW_ACK = 55;
    int REMOTE_LEVEL_REOPEN = 56;
    int ENTITY_CROSSED = 57;
    int ENTITY_GRAVITY = 58;
    int PORTAL_USE = 59;
    int PORTAL_ACTION = 60;
    int BREAK_PROGRESS = 61;
    int BLOCK_BROKEN = 62;
    int PORTAL_PICK = 63;
    int FIRST_ID = 41;
    int LAST_ID = 63;

    int TRAVEL_FRAGMENT_BYTES = 48 * 1024;
    int MAX_LEVEL_HANDLE = 255;
    int MAX_REMOTE_VIEW_RADIUS = 32;
    int MAX_ROUTED_PACKET_BYTES = 2 * 1024 * 1024;
    int MAX_CHUNKS_PER_TICK_HINT = 64;

    int id();

    private static boolean residentHandle(int levelHandle) {
        return levelHandle >= 1 && levelHandle <= MAX_LEVEL_HANDLE;
    }

    private static void travelVector(Vec3d vector) {
        Objects.requireNonNull(vector, "vector");
        if (!Double.isFinite(vector.x()) || !Double.isFinite(vector.y()) || !Double.isFinite(vector.z())) {
            throw new IllegalArgumentException("Travel vector");
        }
    }

    private static void travelIdentity(UUID token, long generation) {
        Objects.requireNonNull(token, "token");
        if (generation <= 0) {
            throw new IllegalArgumentException("Travel generation");
        }
    }

    record TravelWorld(String dimension, String dimensionType, long seed, boolean debug, boolean flat,
                       int seaLevel, int minY, int height) {
        public TravelWorld {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(dimensionType, "dimensionType");
            if (dimension.isEmpty() || dimensionType.isEmpty() || dimension.length() > 256 || dimensionType.length() > 256
                || height <= 0 || height > 4096 || (height & 15) != 0 || (minY & 15) != 0) {
                throw new IllegalArgumentException("Travel world");
            }
        }
    }

    record TravelPose(double x, double y, double z, float yaw, float pitch) {
        public TravelPose {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Float.isFinite(yaw) || !Float.isFinite(pitch)
                || Math.abs(x) > 30_000_000 || Math.abs(z) > 30_000_000 || Math.abs(y) > 20_000_000) {
                throw new IllegalArgumentException("Travel pose");
            }
        }
    }

    record TravelCoordinate(int x, int z) {
    }

    record ArrivalRules(OrientationRule orientation, boolean gravityFlip, MomentumRule momentum, ScaleRule scale, boolean rotateGravity) {
        public static final ArrivalRules FRAME = new ArrivalRules(OrientationRule.FRAME, false,
            new MomentumRule(MomentumRule.Mode.PRESERVE, 1.0D, 0.0D, new Vec3d(0.0D, 0.0D, 0.0D)), ScaleRule.OFF, false);

        public ArrivalRules {
            Objects.requireNonNull(orientation, "orientation");
            Objects.requireNonNull(momentum, "momentum");
            Objects.requireNonNull(scale, "scale");
            travelVector(momentum.impulse());
        }

        public ArrivalRules withGravityRotation(boolean enabled) {
            return new ArrivalRules(orientation, gravityFlip, momentum, scale, enabled);
        }

        public static ArrivalRules of(OrientationPolicy orientation, MomentumPolicy momentum, boolean gravityFlip, double maxSpeed, ScaleRule scale) {
            MomentumRule rule = momentum.rule();
            return new ArrivalRules(orientation.rule(), gravityFlip,
                new MomentumRule(rule.mode(), rule.factor(), rule.maxSpeed() > 0.0D ? rule.maxSpeed() : maxSpeed, rule.impulse()), scale, false);
        }
    }

    record DoorCollisionTarget(int x, int y, int z, boolean open) {
        public DoorCollisionTarget {
            if (x < -30_000_000 || x > 30_000_000 || z < -30_000_000 || z > 30_000_000
                || y < -20_000_000 || y > 20_000_000) {
                throw new IllegalArgumentException("Door collision target");
            }
        }
    }

    record TravelBegin(UUID token, long generation, UUID sourcePortal, String sourceWorld, ApertureDescriptor sourceGeometry,
                       OpticTransform destinationToSource, float scale, TravelWorld world, TravelPose arrival, EnvironmentState environment,
                       ArrivalRules rules, boolean resident, int levelHandle, DoorCollisionTarget doorCollision, boolean returnTraversable)
        implements TravelMessage {
        public TravelBegin {
            travelIdentity(token, generation);
            Objects.requireNonNull(rules, "rules");
            if (!Float.isFinite(scale) || scale <= 0.0F) {
                throw new IllegalArgumentException("Travel scale " + scale);
            }
            if (resident ? !residentHandle(levelHandle) : levelHandle != 0) {
                throw new IllegalArgumentException("Travel level handle " + levelHandle);
            }
            Objects.requireNonNull(sourcePortal, "sourcePortal");
            Objects.requireNonNull(sourceWorld, "sourceWorld");
            Objects.requireNonNull(sourceGeometry, "sourceGeometry");
            Objects.requireNonNull(destinationToSource, "destinationToSource");
            Objects.requireNonNull(world, "world");
            Objects.requireNonNull(arrival, "arrival");
            Objects.requireNonNull(environment, "environment");
            if (sourceWorld.isEmpty() || sourceWorld.length() > 256
                || !sourceGeometry.valid() || sourceGeometry.mirror() || sourceGeometry.parentPortalKey() != 0
                || !sourceGeometry.nested().isEmpty()
                || !world.dimension().equals(environment.world().dimensionKey())
                || !environment.transform().isIdentity()) {
                throw new IllegalArgumentException("Travel preparation");
            }
        }

        public static OpticTransform destinationToSource(Similarity sourceToDestination) {
            // Round the scale before flattening the anchors. Otherwise the translation error grows with world coordinates.
            Vec3d anchor = Similarity.of(sourceToDestination.rigid(), (float) sourceToDestination.scale()).point(Vec3d.ZERO);
            return OpticTransform.of(sourceToDestination.rigid().permutation(), anchor.x(), anchor.y(), anchor.z()).inverse();
        }

        public Similarity sourceToDestination() {
            return Similarity.of(destinationToSource.inverse().normalized(), scale);
        }

        @Override
        public int id() {
            return TRAVEL_BEGIN;
        }
    }

    /** The client identifies its pick so a different target cannot receive the click when the server traces again. */
    record PortalUse(UUID token, long generation, boolean entity, long target) implements TravelMessage {
        public PortalUse {
            travelIdentity(token, generation);
        }

        @Override
        public int id() {
            return PORTAL_USE;
        }
    }

    record PortalPickItem(PortalUse target, boolean includeData) implements TravelMessage {
        public PortalPickItem {
            Objects.requireNonNull(target);
        }

        @Override
        public int id() {
            return PORTAL_PICK;
        }
    }

    enum Input { START, HOLD, CANCEL }

    record PortalAction(PortalUse target, long action, long sequence, Input input) implements TravelMessage {
        public PortalAction {
            Objects.requireNonNull(target);
            Objects.requireNonNull(input);
            if (action <= 0 || sequence < 0 || (sequence == 0) != (input == Input.START)) {
                throw new IllegalArgumentException("Invalid portal action sequence");
            }
        }

        @Override
        public int id() {
            return PORTAL_ACTION;
        }
    }

    /** The pre-break state survives a faster block update. Only the server can confirm a break. */
    record BlockBroken(PortalUse target, int state) implements TravelMessage {
        public BlockBroken {
            if (target.entity() || state < 0) {
                throw new IllegalArgumentException("Invalid broken block");
            }
        }

        @Override
        public int id() {
            return BLOCK_BROKEN;
        }
    }

    /** -1 clears the action, including denials and completion. */
    record BreakProgress(long action, int stage) implements TravelMessage {
        public BreakProgress {
            if (action <= 0 || stage < -1 || stage > 9) {
                throw new IllegalArgumentException("Invalid break progress");
            }
        }

        @Override
        public int id() {
            return BREAK_PROGRESS;
        }
    }

    record TravelCross(UUID token, long generation, long contentRevision, TravelPose sourcePose,
                       Vec3d previousEye, Vec3d currentEye) implements TravelMessage {
        public TravelCross {
            travelIdentity(token, generation);
            Objects.requireNonNull(sourcePose, "sourcePose");
            travelVector(previousEye);
            travelVector(currentEye);
            if (contentRevision <= 0 || Math.abs(previousEye.x()) > 30_000_000 || Math.abs(previousEye.z()) > 30_000_000
                || Math.abs(currentEye.x()) > 30_000_000 || Math.abs(currentEye.z()) > 30_000_000
                || Math.abs(previousEye.y()) > 20_000_000 || Math.abs(currentEye.y()) > 20_000_000) {
                throw new IllegalArgumentException("Travel crossing");
            }
        }

        @Override
        public int id() {
            return TRAVEL_CROSS;
        }
    }

    record TravelCancel(UUID token, long generation) implements TravelMessage {
        public TravelCancel {
            travelIdentity(token, generation);
        }

        @Override
        public int id() {
            return TRAVEL_CANCEL;
        }
    }

    record RemoteLevelOpen(int levelHandle, TravelWorld world, EnvironmentState environment, int viewRadius,
                           TravelCoordinate center) implements TravelMessage {
        public RemoteLevelOpen {
            Objects.requireNonNull(world, "world");
            Objects.requireNonNull(environment, "environment");
            Objects.requireNonNull(center, "center");
            if (!residentHandle(levelHandle) || viewRadius < 1 || viewRadius > MAX_REMOTE_VIEW_RADIUS
                || !world.dimension().equals(environment.world().dimensionKey()) || !environment.transform().isIdentity()) {
                throw new IllegalArgumentException("Remote level");
            }
        }

        @Override
        public int id() {
            return REMOTE_LEVEL_OPEN;
        }
    }

    record RemoteLevelClose(int levelHandle) implements TravelMessage {
        public RemoteLevelClose {
            if (!residentHandle(levelHandle)) {
                throw new IllegalArgumentException("Remote level handle " + levelHandle);
            }
        }

        @Override
        public int id() {
            return REMOTE_LEVEL_CLOSE;
        }
    }

    record RoutedPacket(int levelHandle, int sequence, int fragmentIndex, int fragmentCount, int totalBytes,
                        byte[] payload) implements TravelMessage {
        public RoutedPacket {
            Objects.requireNonNull(payload, "payload");
            if (!residentHandle(levelHandle) || sequence < 0 || totalBytes <= 0 || totalBytes > MAX_ROUTED_PACKET_BYTES
                || fragmentCount != (totalBytes + TRAVEL_FRAGMENT_BYTES - 1) / TRAVEL_FRAGMENT_BYTES
                || fragmentIndex < 0 || fragmentIndex >= fragmentCount
                || payload.length != Math.min(TRAVEL_FRAGMENT_BYTES, totalBytes - fragmentIndex * TRAVEL_FRAGMENT_BYTES)) {
                throw new IllegalArgumentException("Routed packet fragment");
            }
            payload = payload.clone();
        }

        public static List<RoutedPacket> fragments(int levelHandle, int sequence, byte[] payload) {
            Objects.requireNonNull(payload, "payload");
            if (payload.length <= TRAVEL_FRAGMENT_BYTES) {
                return List.of(new RoutedPacket(levelHandle, sequence, 0, 1, payload.length, payload));
            }
            if (payload.length > MAX_ROUTED_PACKET_BYTES) {
                throw new IllegalArgumentException("Routed packet size " + payload.length);
            }
            int count = (payload.length + TRAVEL_FRAGMENT_BYTES - 1) / TRAVEL_FRAGMENT_BYTES;
            List<RoutedPacket> fragments = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                int offset = index * TRAVEL_FRAGMENT_BYTES;
                byte[] piece = Arrays.copyOfRange(payload, offset, Math.min(payload.length, offset + TRAVEL_FRAGMENT_BYTES));
                fragments.add(new RoutedPacket(levelHandle, sequence, index, count, payload.length, piece));
            }
            return fragments;
        }

        public static byte[] join(List<RoutedPacket> fragments) {
            Objects.requireNonNull(fragments, "fragments");
            if (fragments.isEmpty()) {
                throw new IllegalArgumentException("Routed packet has no fragments");
            }
            RoutedPacket first = fragments.get(0);
            if (fragments.size() != first.fragmentCount()) {
                throw new IllegalArgumentException("Routed packet " + first.sequence() + " has " + fragments.size() + " of "
                    + first.fragmentCount() + " fragments");
            }
            byte[] payload = new byte[first.totalBytes()];
            for (int index = 0; index < fragments.size(); index++) {
                RoutedPacket fragment = fragments.get(index);
                if (fragment.levelHandle() != first.levelHandle() || fragment.sequence() != first.sequence()
                    || fragment.fragmentIndex() != index || fragment.fragmentCount() != first.fragmentCount()
                    || fragment.totalBytes() != first.totalBytes()) {
                    throw new IllegalArgumentException("Routed packet " + first.sequence() + " fragment " + index + " does not belong");
                }
                fragment.copyPayloadTo(payload);
            }
            return payload;
        }

        void writePayload(ViewStreamWriter out) {
            out.i32(payload.length);
            out.bytes(payload);
        }

        public void copyPayloadTo(byte[] destination) {
            System.arraycopy(payload, 0, destination, fragmentIndex * TRAVEL_FRAGMENT_BYTES, payload.length);
        }

        @Override
        public byte[] payload() {
            return payload.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof RoutedPacket that && levelHandle == that.levelHandle && sequence == that.sequence
                && fragmentIndex == that.fragmentIndex && fragmentCount == that.fragmentCount && totalBytes == that.totalBytes
                && Arrays.equals(payload, that.payload);
        }

        @Override
        public int hashCode() {
            return Objects.hash(levelHandle, sequence, fragmentIndex, fragmentCount, totalBytes) * 31 + Arrays.hashCode(payload);
        }

        @Override
        public int id() {
            return ROUTED_PACKET;
        }
    }

    record TravelAccept(UUID token, long generation, long contentRevision, TravelPose pose, Vec3d velocity, int levelHandle,
                        boolean dimensionChanged, long serverTick, GravityFrame gravity, double entityScale) implements TravelMessage {
        public TravelAccept {
            travelIdentity(token, generation);
            Objects.requireNonNull(pose, "pose");
            travelVector(velocity);
            Objects.requireNonNull(gravity, "gravity");
            if (contentRevision <= 0 || levelHandle < 0 || levelHandle > MAX_LEVEL_HANDLE || serverTick < 0
                || !Double.isFinite(entityScale) || entityScale <= 0.0D) {
                throw new IllegalArgumentException("Travel accept");
            }
        }

        @Override
        public int id() {
            return TRAVEL_ACCEPT;
        }
    }

    record RemoteViewAck(int levelHandle, int lastSequence, int chunksPerTickHint) implements TravelMessage {
        public RemoteViewAck {
            if (!residentHandle(levelHandle) || lastSequence < 0 || chunksPerTickHint < 1 || chunksPerTickHint > MAX_CHUNKS_PER_TICK_HINT) {
                throw new IllegalArgumentException("Remote view acknowledgement");
            }
        }

        @Override
        public int id() {
            return REMOTE_VIEW_ACK;
        }
    }

    record RemoteLevelReopen(int levelHandle) implements TravelMessage {
        public RemoteLevelReopen {
            if (!residentHandle(levelHandle)) {
                throw new IllegalArgumentException("Remote level handle " + levelHandle);
            }
        }

        @Override
        public int id() {
            return REMOTE_LEVEL_REOPEN;
        }
    }

    record EntityCrossed(int levelHandle, int entityId, OpticTransform toward, Vec3d planeOrigin, Face planeNormal, Vec3d velocity,
                         GravityFrame sourceGravity, GravityFrame destinationGravity)
        implements TravelMessage {
        public EntityCrossed {
            Objects.requireNonNull(toward, "toward");
            Objects.requireNonNull(planeNormal, "planeNormal");
            Objects.requireNonNull(sourceGravity, "sourceGravity");
            Objects.requireNonNull(destinationGravity, "destinationGravity");
            travelVector(planeOrigin);
            travelVector(velocity);
            if (levelHandle < 0 || levelHandle > MAX_LEVEL_HANDLE) {
                throw new IllegalArgumentException("Entity crossing level handle " + levelHandle);
            }
        }

        @Override
        public int id() {
            return ENTITY_CROSSED;
        }
    }

    record EntityGravity(int levelHandle, int entityId, UUID entityUuid, GravityFrame frame, boolean restoreWorldOrientation) implements TravelMessage {
        public EntityGravity {
            Objects.requireNonNull(entityUuid, "entityUuid");
            Objects.requireNonNull(frame, "frame");
            if (restoreWorldOrientation && !frame.equals(GravityFrame.WORLD)) {
                throw new IllegalArgumentException("World orientation reset requires world gravity");
            }
            if (levelHandle < 0 || levelHandle > MAX_LEVEL_HANDLE) {
                throw new IllegalArgumentException("Entity gravity level handle " + levelHandle);
            }
        }

        @Override
        public int id() {
            return ENTITY_GRAVITY;
        }
    }
}
