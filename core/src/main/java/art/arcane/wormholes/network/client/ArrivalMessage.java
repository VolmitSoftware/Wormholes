package art.arcane.wormholes.network.client;

import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

import art.arcane.optics.stream.ViewStreamWriter;

public sealed interface ArrivalMessage {
    int PREPARE = 66;
    int CHUNK = 67;
    int READY = 68;
    int COMMIT = 69;
    int CANCEL = 70;
    int FRAGMENT_BYTES = 24 * 1024;
    int MAX_CHUNK_BYTES = 2 * 1024 * 1024;
    int MAX_RADIUS = 3;
    int MAX_LIFETIME_TICKS = 200;

    UUID token();

    long revision();

    int id();

    private static void identity(UUID token, long revision) {
        Objects.requireNonNull(token, "token");
        if (revision <= 0) {
            throw new IllegalArgumentException("Arrival revision must be positive");
        }
    }

    record Prepare(UUID token, long revision, UUID worldId, TravelMessage.TravelWorld world,
                   TravelMessage.TravelPose arrival, int radius, String registryFingerprint, long gameTime, long clockTime,
                   float rain, float thunder, int lifetimeTicks) implements ArrivalMessage {
        public Prepare {
            identity(token, revision);
            Objects.requireNonNull(worldId, "worldId");
            Objects.requireNonNull(world, "world");
            Objects.requireNonNull(arrival, "arrival");
            Objects.requireNonNull(registryFingerprint, "registryFingerprint");
            if (radius < 1 || radius > MAX_RADIUS || lifetimeTicks < 1 || lifetimeTicks > MAX_LIFETIME_TICKS
                || !registryFingerprint.matches("[0-9a-f]{64}") || !Float.isFinite(rain) || !Float.isFinite(thunder)
                || rain < 0 || rain > 1 || thunder < 0 || thunder > 1) {
                throw new IllegalArgumentException("Invalid arrival preparation");
            }
        }

        public int centerX() {
            return (int) Math.floor(arrival.x()) >> 4;
        }

        public int centerZ() {
            return (int) Math.floor(arrival.z()) >> 4;
        }

        public boolean contains(int x, int z) {
            return Math.abs((long) x - centerX()) <= radius && Math.abs((long) z - centerZ()) <= radius;
        }

        public int chunkCount() {
            return (radius * 2 + 1) * (radius * 2 + 1);
        }

        public int renderRadius() {
            return radius - 1;
        }

        @Override
        public int id() {
            return PREPARE;
        }
    }

    /** Only the envelope belongs to a viewer. A captured fragment can be reused for every reader. */
    record Chunk(UUID token, long revision, int x, int z, Fragment fragment) implements ArrivalMessage {
        public Chunk {
            identity(token, revision);
            Objects.requireNonNull(fragment, "fragment");
            if (Math.abs((long) x) > 1_875_000 || Math.abs((long) z) > 1_875_000) {
                throw new IllegalArgumentException("Invalid arrival chunk position");
            }
        }

        public Chunk(UUID token, long revision, int x, int z, int fragmentIndex, int fragmentCount, int totalBytes, byte[] payload) {
            this(token, revision, x, z, new Fragment(fragmentIndex, fragmentCount, totalBytes, payload, 0, payload.length));
        }

        public int fragmentIndex() {
            return fragment.index;
        }

        public int fragmentCount() {
            return fragment.count;
        }

        public int totalBytes() {
            return fragment.totalBytes;
        }

        void writePayload(ViewStreamWriter out) {
            out.u16(fragment.length());
            out.bytes(fragment.payload);
        }

        void copyPayloadTo(byte[] destination) {
            System.arraycopy(fragment.payload, 0, destination, fragment.index * FRAGMENT_BYTES, fragment.length());
        }

        public byte[] payload() {
            return fragment.payload.clone();
        }

        @Override
        public int id() {
            return CHUNK;
        }

        public static final class Fragment {
            private final int index;
            private final int count;
            private final int totalBytes;
            private final byte[] payload;

            private Fragment(int index, int count, int totalBytes, byte[] source, int offset, int length) {
                if (totalBytes < 1 || totalBytes > MAX_CHUNK_BYTES
                    || count != (totalBytes + FRAGMENT_BYTES - 1) / FRAGMENT_BYTES
                    || index < 0 || index >= count || length != Math.min(FRAGMENT_BYTES, totalBytes - index * FRAGMENT_BYTES)) {
                    throw new IllegalArgumentException("Invalid arrival chunk fragment");
                }
                this.index = index;
                this.count = count;
                this.totalBytes = totalBytes;
                this.payload = Arrays.copyOfRange(source, offset, offset + length);
            }

            public static Fragment[] split(byte[] column) {
                if (column.length < 1 || column.length > MAX_CHUNK_BYTES) {
                    throw new IllegalArgumentException("Invalid arrival chunk size " + column.length);
                }
                int count = (column.length + FRAGMENT_BYTES - 1) / FRAGMENT_BYTES;
                Fragment[] fragments = new Fragment[count];
                for (int i = 0; i < count; i++) {
                    int offset = i * FRAGMENT_BYTES;
                    int length = Math.min(FRAGMENT_BYTES, column.length - offset);
                    fragments[i] = new Fragment(i, count, column.length, column, offset, length);
                }
                return fragments;
            }

            public int length() {
                return payload.length;
            }
        }
    }

    record Ready(UUID token, long revision, Readiness readiness) implements ArrivalMessage {
        public Ready {
            identity(token, revision);
            Objects.requireNonNull(readiness, "readiness");
        }

        @Override
        public int id() {
            return READY;
        }
    }

    record Commit(UUID token, long revision, TravelMessage.TravelPose arrival) implements ArrivalMessage {
        public Commit {
            identity(token, revision);
            Objects.requireNonNull(arrival, "arrival");
        }

        @Override
        public int id() {
            return COMMIT;
        }
    }

    record Cancel(UUID token, long revision) implements ArrivalMessage {
        public Cancel {
            identity(token, revision);
        }

        @Override
        public int id() {
            return CANCEL;
        }
    }

    enum Readiness {
        DATA, RENDER, REJECTED
    }
}
