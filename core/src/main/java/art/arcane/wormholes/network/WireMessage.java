package art.arcane.wormholes.network;

import art.arcane.optics.math.BlockBox;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.EnvironmentStateCodec;
import art.arcane.optics.stream.ViewStreamReader;
import art.arcane.optics.stream.ViewStreamWriter;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import art.arcane.wormholes.network.convoy.ConvoyManifest;
import art.arcane.wormholes.network.replication.ChunkBulk;
import art.arcane.wormholes.network.replication.ChunkDiffBatch;
import art.arcane.wormholes.network.replication.ChunkHashProbe;
import art.arcane.wormholes.network.replication.ChunkResyncRequest;
import art.arcane.wormholes.network.mesh.LoadBeacon;
import art.arcane.wormholes.network.mesh.PeerAnnounce;
import art.arcane.wormholes.network.mesh.PeerTombstone;
import art.arcane.wormholes.network.replication.ReplicationVarint;
import art.arcane.optics.entity.EntitySnapshot;
import art.arcane.wormholes.network.view.ViewSide;
import art.arcane.wormholes.network.view.ViewSlice;

public sealed interface WireMessage {
    WireMessageType type();

    void write(DataOutputStream out) throws IOException;

    record Hello(int protocolVersion, String mcVersion, String pluginVersion, String serverName, String advertiseHost, int wormholePort, GameEndpoint gameEndpoint, GameEndpoint privateGameEndpoint, byte[] nonce, byte[] publicKey, boolean compressionSupported, byte[] currentDictHash, int currentDictVersion, long capabilities) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.HELLO;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeTranscript(out, WireCodec.PROTOCOL_VERSION);
        }

        /**
         * Writes the fields defined at or below {@code wireVersion}. Both handshake sides sign this layout
         * at the negotiated version, so a newer peer's trailing fields never enter an older peer's transcript.
         */
        public void writeTranscript(DataOutputStream out, int wireVersion) throws IOException {
            out.writeInt(protocolVersion);
            out.writeUTF(mcVersion);
            out.writeUTF(pluginVersion);
            out.writeUTF(serverName);
            out.writeUTF(advertiseHost);
            out.writeShort(wormholePort);
            GameEndpoint.write(out, gameEndpoint);
            GameEndpoint.write(out, privateGameEndpoint);
            WireCodec.writeFixedBytes(out, nonce, Handshake.NONCE_LENGTH);
            WireCodec.writeByteArray(out, publicKey, Handshake.PUBLIC_KEY_MAX_LENGTH);
            out.writeBoolean(compressionSupported);
            WireCodec.writeFixedBytes(out, currentDictHash, CompressionDictionary.HASH_LENGTH);
            out.writeInt(currentDictVersion);
            out.writeLong(capabilities);
            // Fields introduced after protocol 21 go below, each guarded by "if (wireVersion >= N)".
        }

        public static Hello read(DataInputStream in) throws IOException {
            int protocolVersion = in.readInt();
            String mcVersion = in.readUTF();
            String pluginVersion = in.readUTF();
            String serverName = in.readUTF();
            String advertiseHost = in.readUTF();
            int wormholePort = in.readUnsignedShort();
            GameEndpoint gameEndpoint = GameEndpoint.read(in);
            GameEndpoint privateGameEndpoint = GameEndpoint.read(in);
            if (gameEndpoint == null) {
                throw new IOException("Peer game endpoint is required");
            }
            byte[] nonce = WireCodec.readFixedBytes(in, Handshake.NONCE_LENGTH);
            byte[] publicKey = WireCodec.readByteArray(in, Handshake.PUBLIC_KEY_MAX_LENGTH);
            boolean compressionSupported = in.readBoolean();
            byte[] currentDictHash = WireCodec.readFixedBytes(in, CompressionDictionary.HASH_LENGTH);
            int currentDictVersion = in.readInt();
            long capabilities = in.readLong();
            return new Hello(protocolVersion, mcVersion, pluginVersion, serverName, advertiseHost, wormholePort, gameEndpoint, privateGameEndpoint, nonce, publicKey, compressionSupported, currentDictHash, currentDictVersion, capabilities);
        }
    }

    record Challenge(String serverName, String advertiseHost, int wormholePort, GameEndpoint gameEndpoint, GameEndpoint privateGameEndpoint, byte[] nonce, byte[] publicKey, byte[] signature, boolean compressionSupported, byte[] currentDictHash, int currentDictVersion, long capabilities) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.CHALLENGE;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeTranscript(out, WireCodec.PROTOCOL_VERSION);
        }

        /** Same rule as {@link Hello#writeTranscript}: only fields defined at or below {@code wireVersion}. */
        public void writeTranscript(DataOutputStream out, int wireVersion) throws IOException {
            out.writeUTF(serverName);
            out.writeUTF(advertiseHost);
            out.writeShort(wormholePort);
            GameEndpoint.write(out, gameEndpoint);
            GameEndpoint.write(out, privateGameEndpoint);
            WireCodec.writeFixedBytes(out, nonce, Handshake.NONCE_LENGTH);
            WireCodec.writeByteArray(out, publicKey, Handshake.PUBLIC_KEY_MAX_LENGTH);
            WireCodec.writeByteArray(out, signature, Handshake.SIGNATURE_MAX_LENGTH);
            out.writeBoolean(compressionSupported);
            WireCodec.writeFixedBytes(out, currentDictHash, CompressionDictionary.HASH_LENGTH);
            out.writeInt(currentDictVersion);
            out.writeLong(capabilities);
            // Fields introduced after protocol 21 go below, each guarded by "if (wireVersion >= N)".
        }

        public static Challenge read(DataInputStream in) throws IOException {
            String serverName = in.readUTF();
            String advertiseHost = in.readUTF();
            int wormholePort = in.readUnsignedShort();
            GameEndpoint gameEndpoint = GameEndpoint.read(in);
            GameEndpoint privateGameEndpoint = GameEndpoint.read(in);
            if (gameEndpoint == null) {
                throw new IOException("Peer game endpoint is required");
            }
            byte[] nonce = WireCodec.readFixedBytes(in, Handshake.NONCE_LENGTH);
            byte[] publicKey = WireCodec.readByteArray(in, Handshake.PUBLIC_KEY_MAX_LENGTH);
            byte[] signature = WireCodec.readByteArray(in, Handshake.SIGNATURE_MAX_LENGTH);
            boolean compressionSupported = in.readBoolean();
            byte[] currentDictHash = WireCodec.readFixedBytes(in, CompressionDictionary.HASH_LENGTH);
            int currentDictVersion = in.readInt();
            long capabilities = in.readLong();
            return new Challenge(serverName, advertiseHost, wormholePort, gameEndpoint, privateGameEndpoint, nonce, publicKey, signature, compressionSupported, currentDictHash, currentDictVersion, capabilities);
        }
    }

    record Auth(byte[] signature) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.AUTH;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            WireCodec.writeByteArray(out, signature, Handshake.SIGNATURE_MAX_LENGTH);
        }

        public static Auth read(DataInputStream in) throws IOException {
            return new Auth(WireCodec.readByteArray(in, Handshake.SIGNATURE_MAX_LENGTH));
        }
    }

    record Ready() implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.READY;
        }

        @Override
        public void write(DataOutputStream out) {
        }

        public static Ready read(DataInputStream in) {
            return new Ready();
        }
    }

    record Ping(long sentAtMillis) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.PING;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            out.writeLong(sentAtMillis);
        }

        public static Ping read(DataInputStream in) throws IOException {
            return new Ping(in.readLong());
        }
    }

    record Pong(long echoMillis) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.PONG;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            out.writeLong(echoMillis);
        }

        public static Pong read(DataInputStream in) throws IOException {
            return new Pong(in.readLong());
        }
    }

    record Routed(String sourceServer, String targetServer, int ttl, WireMessageType innerType, byte[] payload, byte[] signature) implements WireMessage {
        private static final String SIGNATURE_DOMAIN = "wormholes:routed:v1";
        private static final String RELAY_AUDIENCE = "*";

        @Override
        public WireMessageType type() {
            return WireMessageType.ROUTED;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            out.writeUTF(sourceServer);
            out.writeUTF(targetServer);
            out.writeByte(ttl);
            out.writeByte(innerType.id());
            WireCodec.writeByteArray(out, payload, WireCodec.MAX_FRAME_BYTES);
            WireCodec.writeByteArray(out, signature, Handshake.SIGNATURE_MAX_LENGTH);
        }

        public static Routed read(DataInputStream in) throws IOException {
            String sourceServer = in.readUTF();
            String targetServer = in.readUTF();
            int ttl = in.readUnsignedByte();
            WireMessageType innerType = WireMessageType.byId(in.readByte());
            if (innerType == null || innerType == WireMessageType.ROUTED) {
                throw new IOException("Invalid routed message type");
            }
            byte[] payload = WireCodec.readByteArray(in, WireCodec.MAX_FRAME_BYTES);
            byte[] signature = WireCodec.readByteArray(in, Handshake.SIGNATURE_MAX_LENGTH);
            return new Routed(sourceServer, targetServer, ttl, innerType, payload, signature);
        }

        public static Routed sign(String sourceServer, String targetServer, int ttl, WireMessage message, PrivateKey privateKey) throws IOException {
            if (message instanceof Routed) {
                throw new IllegalArgumentException("Nested routed messages are not supported");
            }
            byte[] payload = WireCodec.encodePayload(message);
            byte[] signature = Handshake.sign(
                privateKey,
                authenticationHeader(sourceServer, targetServer, message.type(), payload.length),
                payload
            );
            return new Routed(sourceServer, targetServer, ttl, message.type(), payload, signature);
        }

        public boolean authenticates(PublicKey publicKey) {
            try {
                return Handshake.verify(
                    publicKey,
                    signature,
                    authenticationHeader(sourceServer, targetServer, innerType, payload.length),
                    payload
                );
            } catch (IOException | RuntimeException e) {
                return false;
            }
        }

        public Routed withTarget(String targetServer) {
            return new Routed(sourceServer, targetServer, ttl, innerType, payload, signature);
        }

        public Routed withTtl(int ttl) {
            return new Routed(sourceServer, targetServer, ttl, innerType, payload, signature);
        }

        public static boolean isRelayAnnouncement(WireMessageType type) {
            return type == WireMessageType.PORTAL_DIRECTORY
                || type == WireMessageType.PORTAL_UPSERT
                || type == WireMessageType.PORTAL_REMOVE
                || type == WireMessageType.PEER_ANNOUNCE
                || type == WireMessageType.PEER_TOMBSTONE;
        }

        private static byte[] authenticationHeader(String sourceServer, String targetServer, WireMessageType innerType, int payloadLength) throws IOException {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream(128);
            DataOutputStream out = new DataOutputStream(buffer);
            out.writeUTF(SIGNATURE_DOMAIN);
            out.writeUTF(sourceServer);
            out.writeUTF(isRelayAnnouncement(innerType) ? RELAY_AUDIENCE : targetServer);
            out.writeByte(innerType.id());
            out.writeInt(payloadLength);
            out.flush();
            return buffer.toByteArray();
        }
    }

    record DictOffer(int version, byte[] hash, int sizeBytes) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.DICT_OFFER;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            out.writeInt(version);
            WireCodec.writeFixedBytes(out, hash, CompressionDictionary.HASH_LENGTH);
            out.writeInt(sizeBytes);
        }

        public static DictOffer read(DataInputStream in) throws IOException {
            int version = in.readInt();
            byte[] hash = WireCodec.readFixedBytes(in, CompressionDictionary.HASH_LENGTH);
            int sizeBytes = in.readInt();
            return new DictOffer(version, hash, sizeBytes);
        }
    }

    record DictRequest(int version) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.DICT_REQUEST;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            out.writeInt(version);
        }

        public static DictRequest read(DataInputStream in) throws IOException {
            return new DictRequest(in.readInt());
        }
    }

    record DictData(int version, int chunkIndex, int chunkTotal, byte[] hash, byte[] chunk) implements WireMessage {
        public static final int MAX_CHUNK_BYTES = 64 * 1024;
        public static final int MAX_CHUNKS = 16;
        public static final int MAX_DICTIONARY_BYTES = MAX_CHUNK_BYTES * MAX_CHUNKS;

        @Override
        public WireMessageType type() {
            return WireMessageType.DICT_DATA;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            out.writeInt(version);
            out.writeInt(chunkIndex);
            out.writeInt(chunkTotal);
            WireCodec.writeFixedBytes(out, hash, CompressionDictionary.HASH_LENGTH);
            WireCodec.writeByteArray(out, chunk, MAX_CHUNK_BYTES);
        }

        public static DictData read(DataInputStream in) throws IOException {
            int version = in.readInt();
            int chunkIndex = in.readInt();
            int chunkTotal = in.readInt();
            if (chunkTotal <= 0 || chunkTotal > MAX_CHUNKS || chunkIndex < 0 || chunkIndex >= chunkTotal) {
                throw new IOException("Invalid dictionary chunk coordinates: " + chunkIndex + "/" + chunkTotal);
            }
            byte[] hash = WireCodec.readFixedBytes(in, CompressionDictionary.HASH_LENGTH);
            byte[] chunk = WireCodec.readByteArray(in, MAX_CHUNK_BYTES);
            return new DictData(version, chunkIndex, chunkTotal, hash, chunk);
        }
    }

    record PortalDirectory(List<PortalInfo> portals) implements WireMessage {
        private static final int MAX_PORTALS = 4096;

        @Override
        public WireMessageType type() {
            return WireMessageType.PORTAL_DIRECTORY;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            out.writeInt(portals.size());
            for (PortalInfo portal : portals) {
                portal.write(out);
            }
        }

        public static PortalDirectory read(DataInputStream in) throws IOException {
            int count = in.readInt();
            if (count < 0 || count > MAX_PORTALS) {
                throw new IOException("Invalid portal directory size: " + count);
            }
            List<PortalInfo> portals = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                portals.add(PortalInfo.read(in));
            }
            return new PortalDirectory(portals);
        }
    }

    record PortalUpsert(PortalInfo portal) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.PORTAL_UPSERT;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            portal.write(out);
        }

        public static PortalUpsert read(DataInputStream in) throws IOException {
            return new PortalUpsert(PortalInfo.read(in));
        }
    }

    record PortalRemove(UUID portalId) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.PORTAL_REMOVE;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            out.writeLong(portalId.getMostSignificantBits());
            out.writeLong(portalId.getLeastSignificantBits());
        }

        public static PortalRemove read(DataInputStream in) throws IOException {
            return new PortalRemove(new UUID(in.readLong(), in.readLong()));
        }
    }

    record PeerAnnounceMessage(PeerAnnounce announce) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.PEER_ANNOUNCE;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            announce.write(out);
        }

        public static PeerAnnounceMessage read(DataInputStream in) throws IOException {
            return new PeerAnnounceMessage(PeerAnnounce.read(in));
        }
    }

    record PeerTombstoneMessage(PeerTombstone tombstone) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.PEER_TOMBSTONE;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            tombstone.write(out);
        }

        public static PeerTombstoneMessage read(DataInputStream in) throws IOException {
            return new PeerTombstoneMessage(PeerTombstone.read(in));
        }
    }

    record LoadBeaconMessage(LoadBeacon beacon) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.LOAD_BEACON;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            beacon.write(out);
        }

        public static LoadBeaconMessage read(DataInputStream in) throws IOException {
            return new LoadBeaconMessage(LoadBeacon.read(in));
        }
    }

    /** On-demand directory pull: name filter (blank or glob with a trailing '*') and a result cap. */
    record PortalQuery(String filter, int limit) implements WireMessage {
        public static final int MAX_LIMIT = 256;
        private static final int MAX_FILTER_CHARS = 128;

        @Override
        public WireMessageType type() {
            return WireMessageType.PORTAL_QUERY;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            out.writeUTF(filter == null ? "" : filter);
            out.writeInt(limit);
        }

        public static PortalQuery read(DataInputStream in) throws IOException {
            String filter = in.readUTF();
            int limit = in.readInt();
            if (filter.length() > MAX_FILTER_CHARS || limit < 0 || limit > MAX_LIMIT) {
                throw new IOException("Invalid portal query");
            }
            return new PortalQuery(filter, limit);
        }
    }

    record PortalQueryResult(List<PortalInfo> portals, boolean truncated) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.PORTAL_QUERY_RESULT;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            out.writeInt(portals.size());
            for (PortalInfo portal : portals) {
                portal.write(out);
            }
            out.writeBoolean(truncated);
        }

        public static PortalQueryResult read(DataInputStream in) throws IOException {
            int count = in.readInt();
            if (count < 0 || count > PortalQuery.MAX_LIMIT) {
                throw new IOException("Invalid portal query result size: " + count);
            }
            List<PortalInfo> portals = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                portals.add(PortalInfo.read(in));
            }
            return new PortalQueryResult(portals, in.readBoolean());
        }
    }

    /** Queue feedback for a traveler held behind a full destination policy. */
    record HandoffQueueStatus(UUID transferId, int position, long etaMillis) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.HANDOFF_QUEUE_STATUS;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, transferId);
            out.writeInt(position);
            out.writeLong(etaMillis);
        }

        public static HandoffQueueStatus read(DataInputStream in) throws IOException {
            UUID transferId = readUuid(in);
            int position = in.readInt();
            long etaMillis = in.readLong();
            if (position < 0) {
                throw new IOException("Invalid handoff queue position: " + position);
            }
            return new HandoffQueueStatus(transferId, position, etaMillis);
        }
    }

    /**
     * {@code groupId} is the transit lane's optional convoy correlation: a trailing field written only
     * when set (the sender gates convoys on {@link WireCapability#CONVOY}), so the seam layout is
     * unchanged when it is null and readers tolerate both shapes.
     */
    record HandoffRequest(UUID transferId, UUID playerId, String playerName, UUID destPortalId, boolean directTransfer,
                          boolean onlineMode, boolean accessBypass, WireTraversive traversive, UUID groupId,
                          boolean lastLocation) implements WireMessage {
        public HandoffRequest(UUID transferId, UUID playerId, String playerName, UUID destPortalId, boolean directTransfer,
                              boolean onlineMode, boolean accessBypass, WireTraversive traversive) {
            this(transferId, playerId, playerName, destPortalId, directTransfer, onlineMode, accessBypass, traversive, null, false);
        }

        public HandoffRequest(UUID transferId, UUID playerId, String playerName, UUID destPortalId, boolean directTransfer,
                              boolean onlineMode, boolean accessBypass, WireTraversive traversive, UUID groupId) {
            this(transferId, playerId, playerName, destPortalId, directTransfer, onlineMode, accessBypass, traversive, groupId, false);
        }

        @Override
        public WireMessageType type() {
            return WireMessageType.HANDOFF_REQUEST;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, transferId);
            writeUuid(out, playerId);
            out.writeUTF(playerName);
            out.writeBoolean(destPortalId != null);
            if (destPortalId != null) {
                writeUuid(out, destPortalId);
            }
            out.writeBoolean(directTransfer);
            out.writeBoolean(onlineMode);
            out.writeBoolean(accessBypass);
            if (destPortalId != null) {
                traversive.write(out);
            }
            if (groupId != null) {
                out.writeBoolean(true);
                writeUuid(out, groupId);
            } else if (lastLocation) {
                out.writeBoolean(false);
            }
            if (lastLocation) {
                out.writeBoolean(true);
            }
        }

        public static HandoffRequest read(DataInputStream in) throws IOException {
            UUID transferId = readUuid(in);
            UUID playerId = readUuid(in);
            String playerName = in.readUTF();
            UUID portalId = in.readBoolean() ? readUuid(in) : null;
            boolean direct = in.readBoolean();
            boolean online = in.readBoolean();
            boolean accessBypass = in.readBoolean();
            WireTraversive traversive = portalId == null ? null : WireTraversive.read(in);
            UUID groupId = in.available() > 0 && in.readBoolean() ? readUuid(in) : null;
            boolean lastLocation = in.available() > 0 && in.readBoolean();
            return new HandoffRequest(transferId, playerId, playerName, portalId, direct, online, accessBypass, traversive, groupId,
                lastLocation);
        }
    }

    /** Transit lane: a whole rig offered to the destination ahead of the player's handoff. Gated on CONVOY. */
    record ConvoyTransfer(ConvoyManifest manifest) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.CONVOY_TRANSFER;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            manifest.write(out);
        }

        public static ConvoyTransfer read(DataInputStream in) throws IOException {
            return new ConvoyTransfer(ConvoyManifest.read(in));
        }
    }

    /** Transit lane: the destination's all-or-nothing answer to a ConvoyTransfer, or its later timeout. */
    record ConvoyAck(UUID groupId, boolean accepted, String reason) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.CONVOY_ACK;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, groupId);
            out.writeBoolean(accepted);
            out.writeUTF(reason == null ? "" : reason);
        }

        public static ConvoyAck read(DataInputStream in) throws IOException {
            return new ConvoyAck(readUuid(in), in.readBoolean(), in.readUTF());
        }
    }

    record HandoffAck(UUID transferId) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.HANDOFF_ACK;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, transferId);
        }

        public static HandoffAck read(DataInputStream in) throws IOException {
            return new HandoffAck(readUuid(in));
        }
    }

    record HandoffDeny(UUID transferId, String reason, long retryAfterMillis) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.HANDOFF_DENY;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, transferId);
            out.writeUTF(reason);
            out.writeLong(retryAfterMillis);
        }

        public static HandoffDeny read(DataInputStream in) throws IOException {
            return new HandoffDeny(readUuid(in), in.readUTF(), in.readLong());
        }
    }

    record HandoffResult(UUID transferId, UUID playerId, boolean arrived, String detail) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.HANDOFF_RESULT;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, transferId);
            writeUuid(out, playerId);
            out.writeBoolean(arrived);
            out.writeUTF(detail);
        }

        public static HandoffResult read(DataInputStream in) throws IOException {
            return new HandoffResult(readUuid(in), readUuid(in), in.readBoolean(), in.readUTF());
        }
    }

    record HandoffStatus(UUID transferId, UUID playerId) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.HANDOFF_STATUS;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, transferId);
            writeUuid(out, playerId);
        }

        public static HandoffStatus read(DataInputStream in) throws IOException {
            return new HandoffStatus(readUuid(in), readUuid(in));
        }
    }

    record HandoffCancel(UUID transferId, UUID playerId) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.HANDOFF_CANCEL;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, transferId);
            writeUuid(out, playerId);
        }

        public static HandoffCancel read(DataInputStream in) throws IOException {
            return new HandoffCancel(readUuid(in), readUuid(in));
        }
    }

    record EntityTransfer(UUID transferId, UUID destPortalId, byte[] entitySnapshot, WireTraversive traversive) implements WireMessage {
        public static final int MAX_SNAPSHOT_BYTES = 256 * 1024;

        @Override
        public WireMessageType type() {
            return WireMessageType.ENTITY_TRANSFER;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, transferId);
            writeUuid(out, destPortalId);
            WireCodec.writeByteArray(out, entitySnapshot, MAX_SNAPSHOT_BYTES);
            traversive.write(out);
        }

        public static EntityTransfer read(DataInputStream in) throws IOException {
            return new EntityTransfer(readUuid(in), readUuid(in), WireCodec.readByteArray(in, MAX_SNAPSHOT_BYTES), WireTraversive.read(in));
        }
    }

    record EntityTransferAck(UUID transferId, boolean accepted) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.ENTITY_TRANSFER_ACK;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, transferId);
            out.writeBoolean(accepted);
        }

        public static EntityTransferAck read(DataInputStream in) throws IOException {
            return new EntityTransferAck(readUuid(in), in.readBoolean());
        }
    }

    /**
     * The half-space and reach a subscriber asks for, sent only to peers with VIEW_DEMAND. Reach is a
     * scale in 1..255 where 255 is the serving portal's full depth and lateral pad.
     */
    record ViewDemand(ViewSide side, int reach) {
        public static final int FULL_REACH = 255;
        public static final ViewDemand FULL = new ViewDemand(ViewSide.BOTH, FULL_REACH);

        public ViewDemand {
            side = side == null ? ViewSide.BOTH : side;
            reach = Math.clamp(reach, 1, FULL_REACH);
        }

        void write(DataOutputStream out) throws IOException {
            out.writeByte(side.code());
            out.writeByte(reach);
        }

        static ViewDemand read(DataInputStream in) throws IOException {
            if (in.available() < 2) {
                return null;
            }
            return new ViewDemand(ViewSide.ofCode(in.readUnsignedByte()), in.readUnsignedByte());
        }
    }

    /** Demand is null for a peer without VIEW_DEMAND, which then serves both sides at full reach. */
    record ViewSubscribe(UUID portalId, int meshDistance, ViewDemand demand) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.VIEW_SUBSCRIBE;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, portalId);
            out.writeInt(meshDistance);
            if (demand != null) {
                demand.write(out);
            }
        }

        public static ViewSubscribe read(DataInputStream in) throws IOException {
            return new ViewSubscribe(readUuid(in), Math.clamp(in.readInt(), 0, 512), ViewDemand.read(in));
        }
    }

    /** Asks for the view a player would see at their last location on the peer; viewId names the stream. */
    record ViewSubscribePersonal(UUID viewId, UUID portalId, UUID playerId, int meshDistance, ViewDemand demand) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.VIEW_SUBSCRIBE_PERSONAL;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, viewId);
            writeUuid(out, portalId);
            writeUuid(out, playerId);
            out.writeInt(meshDistance);
            if (demand != null) {
                demand.write(out);
            }
        }

        public static ViewSubscribePersonal read(DataInputStream in) throws IOException {
            return new ViewSubscribePersonal(readUuid(in), readUuid(in), readUuid(in), Math.clamp(in.readInt(), 0, 512),
                ViewDemand.read(in));
        }
    }

    /**
     * Where a view is anchored: for a personal view, the exit portal's origin moved to the player's last
     * location. The box, sent only to peers with VIEW_DEMAND and also for shared views, is the region the
     * stream now covers; the subscriber drops terrain outside it.
     */
    record ViewAnchor(UUID viewId, boolean found, double originX, double originY, double originZ, BlockBox box) implements WireMessage {
        public static ViewAnchor missing(UUID viewId) {
            return new ViewAnchor(viewId, false, 0.0D, 0.0D, 0.0D, null);
        }

        public boolean sameOrigin(ViewAnchor other) {
            return other != null && found == other.found && originX == other.originX && originY == other.originY
                && originZ == other.originZ;
        }

        @Override
        public WireMessageType type() {
            return WireMessageType.VIEW_ANCHOR;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, viewId);
            out.writeBoolean(found);
            out.writeDouble(originX);
            out.writeDouble(originY);
            out.writeDouble(originZ);
            if (box != null) {
                out.writeInt(box.minX());
                out.writeInt(box.minY());
                out.writeInt(box.minZ());
                out.writeInt(box.maxX());
                out.writeInt(box.maxY());
                out.writeInt(box.maxZ());
            }
        }

        public static ViewAnchor read(DataInputStream in) throws IOException {
            UUID viewId = readUuid(in);
            boolean found = in.readBoolean();
            double x = in.readDouble();
            double y = in.readDouble();
            double z = in.readDouble();
            BlockBox box = in.available() >= 24
                ? BlockBox.spanning(in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt())
                : null;
            return new ViewAnchor(viewId, found, x, y, z, box);
        }
    }

    record ViewUnsubscribe(UUID portalId) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.VIEW_UNSUBSCRIBE;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, portalId);
        }

        public static ViewUnsubscribe read(DataInputStream in) throws IOException {
            return new ViewUnsubscribe(readUuid(in));
        }
    }

    record ViewEntities(UUID portalId, List<EntitySnapshot> entities, List<UUID> presentIds) implements WireMessage {
        private static final int MAX_ENTITIES = 64;
        private static final int MAX_PRESENT = 1024;

        @Override
        public WireMessageType type() {
            return WireMessageType.VIEW_ENTITIES;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, portalId);
            out.writeByte(entities.size());
            for (EntitySnapshot entity : entities) {
                entity.write(out);
            }
            out.writeShort(presentIds.size());
            for (UUID id : presentIds) {
                writeUuid(out, id);
            }
        }

        public static ViewEntities read(DataInputStream in) throws IOException {
            UUID portalId = readUuid(in);
            int count = in.readUnsignedByte();
            if (count > MAX_ENTITIES) {
                throw new IOException("Invalid view entity count: " + count);
            }
            List<EntitySnapshot> entities = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                entities.add(EntitySnapshot.read(in));
            }
            int presentCount = in.readUnsignedShort();
            if (presentCount > MAX_PRESENT) {
                throw new IOException("Invalid present-id count: " + presentCount);
            }
            List<UUID> presentIds = new ArrayList<>(presentCount);
            for (int i = 0; i < presentCount; i++) {
                presentIds.add(readUuid(in));
            }
            return new ViewEntities(portalId, entities, presentIds);
        }
    }

    record ViewEntityAnimation(UUID portalId, UUID entityId, boolean hurt, int animationOrdinal, float yaw) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.VIEW_ENTITY_ANIMATION;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, portalId);
            writeUuid(out, entityId);
            out.writeBoolean(hurt);
            out.writeByte(animationOrdinal);
            out.writeFloat(yaw);
        }

        public static ViewEntityAnimation read(DataInputStream in) throws IOException {
            return new ViewEntityAnimation(readUuid(in), readUuid(in), in.readBoolean(), in.readUnsignedByte(), in.readFloat());
        }
    }

    record ViewEnvironment(UUID portalId, EnvironmentState environment) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.VIEW_ENVIRONMENT;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, portalId);
            ViewStreamWriter encoded = new ViewStreamWriter();
            EnvironmentStateCodec.write(encoded, environment);
            WireCodec.writeByteArray(out, encoded.toByteArray(), 1024);
        }

        public static ViewEnvironment read(DataInputStream in) throws IOException {
            UUID portal = readUuid(in);
            ViewStreamReader encoded = new ViewStreamReader(WireCodec.readByteArray(in, 1024));
            EnvironmentState environment = EnvironmentStateCodec.read(encoded);
            encoded.expectEnd();
            return new ViewEnvironment(portal, environment);
        }
    }

    record ViewTime(UUID portalId, int skyDarken) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.VIEW_TIME;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, portalId);
            out.writeByte(skyDarken);
        }

        public static ViewTime read(DataInputStream in) throws IOException {
            return new ViewTime(readUuid(in), in.readUnsignedByte());
        }
    }

    /** A destination-side sound relayed to the observers of a subscribed portal; gated on VIEW_ACOUSTICS. */
    record ViewSound(UUID portalId, String soundKey, double x, double y, double z, float volume, float pitch,
                     byte soundClass) implements WireMessage {
        private static final int MAX_KEY_LENGTH = 256;

        @Override
        public WireMessageType type() {
            return WireMessageType.VIEW_SOUND;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            if (soundKey.length() > MAX_KEY_LENGTH) {
                throw new IOException("Sound key too long: " + soundKey.length());
            }
            writeUuid(out, portalId);
            out.writeUTF(soundKey);
            out.writeDouble(x);
            out.writeDouble(y);
            out.writeDouble(z);
            out.writeFloat(volume);
            out.writeFloat(pitch);
            out.writeByte(soundClass);
        }

        public static ViewSound read(DataInputStream in) throws IOException {
            UUID portalId = readUuid(in);
            String soundKey = in.readUTF();
            if (soundKey.length() > MAX_KEY_LENGTH) {
                throw new IOException("Sound key too long: " + soundKey.length());
            }
            return new ViewSound(portalId, soundKey, in.readDouble(), in.readDouble(), in.readDouble(),
                in.readFloat(), in.readFloat(), in.readByte());
        }
    }

    /** Destination weather for a subscribed portal, sent beside VIEW_TIME; gated on VIEW_ATMOSPHERE. */
    record ViewWeather(UUID portalId, boolean storm, boolean thunder) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.VIEW_WEATHER;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, portalId);
            out.writeByte((storm ? 1 : 0) | (thunder ? 2 : 0));
        }

        public static ViewWeather read(DataInputStream in) throws IOException {
            UUID portalId = readUuid(in);
            int flags = in.readUnsignedByte();
            return new ViewWeather(portalId, (flags & 1) != 0, (flags & 2) != 0);
        }
    }

    record ChunkBulkBatch(List<ChunkBulk> chunks) implements WireMessage {
        private static final int MAX_CHUNKS = 1024;

        @Override
        public WireMessageType type() {
            return WireMessageType.CHUNK_BULK;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            ReplicationVarint.writeUInt(out, chunks.size());
            for (ChunkBulk chunk : chunks) {
                chunk.writeTo(out);
            }
        }

        public static ChunkBulkBatch read(DataInputStream in) throws IOException {
            int count = ReplicationVarint.readUInt(in);
            if (count < 0 || count > MAX_CHUNKS) {
                throw new IOException("Invalid chunk bulk batch count: " + count);
            }
            List<ChunkBulk> chunks = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                chunks.add(ChunkBulk.read(in));
            }
            return new ChunkBulkBatch(chunks);
        }
    }

    record ChunkDiff(List<ChunkDiffBatch> batches) implements WireMessage {
        private static final int MAX_BATCHES = 8192;

        @Override
        public WireMessageType type() {
            return WireMessageType.CHUNK_DIFF;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            ReplicationVarint.writeUInt(out, batches.size());
            for (ChunkDiffBatch batch : batches) {
                batch.writeTo(out);
            }
        }

        public static ChunkDiff read(DataInputStream in) throws IOException {
            int count = ReplicationVarint.readUInt(in);
            if (count < 0 || count > MAX_BATCHES) {
                throw new IOException("Invalid chunk diff batch count: " + count);
            }
            List<ChunkDiffBatch> batches = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                batches.add(ChunkDiffBatch.read(in));
            }
            return new ChunkDiff(batches);
        }
    }

    record ChunkHashProbeMessage(ChunkHashProbe probe) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.CHUNK_HASH_PROBE;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            probe.writeTo(out);
        }

        public static ChunkHashProbeMessage read(DataInputStream in) throws IOException {
            return new ChunkHashProbeMessage(ChunkHashProbe.read(in));
        }
    }

    record TerrainCredit(long bytes) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.TERRAIN_CREDIT;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            out.writeLong(bytes);
        }

        public static TerrainCredit read(DataInputStream in) throws IOException {
            long bytes = in.readLong();
            if (bytes <= 0L) {
                throw new IOException("Invalid terrain credit: " + bytes);
            }
            return new TerrainCredit(bytes);
        }
    }

    record ViewBulkComplete(UUID portalId) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.VIEW_BULK_COMPLETE;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, portalId);
        }

        public static ViewBulkComplete read(DataInputStream in) throws IOException {
            return new ViewBulkComplete(readUuid(in));
        }
    }

    record PortalSettingsUpdate(UUID portalId, Map<String, String> settings) implements WireMessage {
        private static final int MAX_ENTRIES = 64;
        private static final int MAX_KEY_BYTES = 64;
        private static final int MAX_VALUE_BYTES = 1024;

        @Override
        public WireMessageType type() {
            return WireMessageType.PORTAL_SETTINGS_UPDATE;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            writeUuid(out, portalId);
            if (settings.size() > MAX_ENTRIES) {
                throw new IOException("Portal settings update too large: " + settings.size() + " > " + MAX_ENTRIES);
            }
            out.writeInt(settings.size());
            for (Map.Entry<String, String> entry : settings.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue() == null ? "" : entry.getValue();
                if (key == null || key.isEmpty()) {
                    throw new IOException("Portal settings key must be non-empty");
                }
                if (key.length() > MAX_KEY_BYTES) {
                    throw new IOException("Portal settings key too long: " + key.length() + " > " + MAX_KEY_BYTES);
                }
                if (value.length() > MAX_VALUE_BYTES) {
                    throw new IOException("Portal settings value too long: " + value.length() + " > " + MAX_VALUE_BYTES);
                }
                out.writeUTF(key);
                out.writeUTF(value);
            }
        }

        public static PortalSettingsUpdate read(DataInputStream in) throws IOException {
            UUID portalId = readUuid(in);
            int count = in.readInt();
            if (count < 0 || count > MAX_ENTRIES) {
                throw new IOException("Invalid portal settings entry count: " + count);
            }
            Map<String, String> settings = new LinkedHashMap<>(count);
            for (int i = 0; i < count; i++) {
                String key = in.readUTF();
                String value = in.readUTF();
                if (key.length() > MAX_KEY_BYTES) {
                    throw new IOException("Portal settings key too long: " + key.length() + " > " + MAX_KEY_BYTES);
                }
                if (value.length() > MAX_VALUE_BYTES) {
                    throw new IOException("Portal settings value too long: " + value.length() + " > " + MAX_VALUE_BYTES);
                }
                settings.put(key, value);
            }
            return new PortalSettingsUpdate(portalId, settings);
        }
    }

    record ChunkResyncRequestMessage(ChunkResyncRequest request) implements WireMessage {
        @Override
        public WireMessageType type() {
            return WireMessageType.CHUNK_RESYNC_REQUEST;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            request.writeTo(out);
        }

        public static ChunkResyncRequestMessage read(DataInputStream in) throws IOException {
            return new ChunkResyncRequestMessage(ChunkResyncRequest.read(in));
        }
    }

    record SidebandFragment(long messageId, int index, int total, int frameLength, byte[] chunk) implements WireMessage {
        private static final int MAX_CHUNK_BYTES = 16 * 1024;

        @Override
        public WireMessageType type() {
            return WireMessageType.SIDEBAND_FRAGMENT;
        }

        @Override
        public void write(DataOutputStream out) throws IOException {
            out.writeLong(messageId);
            out.writeInt(index);
            out.writeInt(total);
            out.writeInt(frameLength);
            WireCodec.writeByteArray(out, chunk, MAX_CHUNK_BYTES);
        }

        public static SidebandFragment read(DataInputStream in) throws IOException {
            long messageId = in.readLong();
            int index = in.readInt();
            int total = in.readInt();
            int frameLength = in.readInt();
            byte[] chunk = WireCodec.readByteArray(in, MAX_CHUNK_BYTES);
            return new SidebandFragment(messageId, index, total, frameLength, chunk);
        }
    }

    private static void writeUuid(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }
}
