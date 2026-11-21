package art.arcane.wormholes.modded.client.render;

import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongPredicate;
import net.minecraft.core.SectionPos;

import java.util.BitSet;

/**
 * Which sections of a view can be seen, walked outward from seed sections through the section faces each section's
 * blocks connect, the way the game culls its own chunk sections. Directions follow {@code Direction} order (down, up,
 * north, south, west, east). A section's visibility is a mask of 36 bits, bit {@code from * 6 + to} set when its open
 * space links face {@code from} to face {@code to}. The walk only moves away from the camera's section, so it never
 * reaches a section through a loop behind it, and seeds are entered from every face.
 */
final class PortalOcclusionWalk {
    /** Every face links to every other: a section with no blocks, or one not built yet. */
    static final long OPEN = (1L << 36) - 1L;
    private static final byte ALL_FACES = 0x3F;
    private static final int[] STEP_X = {0, 0, 0, 0, -1, 1};
    private static final int[] STEP_Y = {-1, 1, 0, 0, 0, 0};
    private static final int[] STEP_Z = {0, 0, -1, 1, 0, 0};

    private PortalOcclusionWalk() {
    }

    /** The section's face links, {@link #OPEN} when it has none recorded. */
    @FunctionalInterface
    interface Visibility {
        long of(long section);
    }

    /** The inclusive section range the walk stays within. */
    record Bounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        private int sizeY() {
            return maxY - minY + 1;
        }

        private int sizeZ() {
            return maxZ - minZ + 1;
        }

        private int volume() {
            return (maxX - minX + 1) * sizeY() * sizeZ();
        }

        private int index(int x, int y, int z) {
            return ((x - minX) * sizeY() + (y - minY)) * sizeZ() + (z - minZ);
        }
    }

    /** The sections a walk reached. Sections outside its bounds were never walked and count as visible. */
    static final class Result {
        private final Bounds bounds;
        private final BitSet reached;

        private Result(Bounds bounds, BitSet reached) {
            this.bounds = bounds;
            this.reached = reached;
        }

        boolean contains(long section) {
            int x = SectionPos.x(section);
            int y = SectionPos.y(section);
            int z = SectionPos.z(section);
            return !bounds.contains(x, y, z) || reached.get(bounds.index(x, y, z));
        }

        /** How many sections within the bounds were reached. */
        int count() {
            return reached.cardinality();
        }
    }

    /**
     * The sections reachable from {@code seeds} for a camera in section ({@code cameraX}, {@code cameraY},
     * {@code cameraZ}). Sections {@code allowed} rejects are neither shown nor walked through.
     */
    static Result visible(LongCollection seeds, int cameraX, int cameraY, int cameraZ, Bounds bounds, Visibility visibility,
                          LongPredicate allowed) {
        int volume = bounds.volume();
        byte[] entered = new byte[volume];
        // 0 unknown, 1 allowed, 2 rejected.
        byte[] admitted = new byte[volume];
        BitSet reached = new BitSet(volume);
        int[] queue = new int[volume];
        int head = 0;
        int tail = 0;
        int sizeY = bounds.sizeY();
        int sizeZ = bounds.sizeZ();
        for (LongIterator iterator = seeds.iterator(); iterator.hasNext();) {
            long seed = iterator.nextLong();
            int x = SectionPos.x(seed);
            int y = SectionPos.y(seed);
            int z = SectionPos.z(seed);
            if (!bounds.contains(x, y, z)) {
                continue;
            }
            int index = bounds.index(x, y, z);
            if (entered[index] == 0 && admit(admitted, index, seed, allowed)) {
                entered[index] = ALL_FACES;
                queue[tail++] = index;
            }
        }
        while (head < tail) {
            int index = queue[head++];
            reached.set(index);
            int x = bounds.minX() + index / (sizeY * sizeZ);
            int y = bounds.minY() + index / sizeZ % sizeY;
            int z = bounds.minZ() + index % sizeZ;
            int faces = entered[index];
            long links = faces == ALL_FACES ? OPEN : visibility.of(SectionPos.asLong(x, y, z));
            for (int direction = 0; direction < 6; direction++) {
                if (!awayFromCamera(direction, x, y, z, cameraX, cameraY, cameraZ) || !linked(links, faces, direction)) {
                    continue;
                }
                int nextX = x + STEP_X[direction];
                int nextY = y + STEP_Y[direction];
                int nextZ = z + STEP_Z[direction];
                if (!bounds.contains(nextX, nextY, nextZ)) {
                    continue;
                }
                int next = bounds.index(nextX, nextY, nextZ);
                if (reached.get(next) || !admit(admitted, next, SectionPos.asLong(nextX, nextY, nextZ), allowed)) {
                    continue;
                }
                if (entered[next] == 0) {
                    queue[tail++] = next;
                }
                entered[next] |= (byte) (1 << (direction ^ 1));
            }
        }
        return new Result(bounds, reached);
    }

    private static boolean admit(byte[] admitted, int index, long section, LongPredicate allowed) {
        if (admitted[index] == 0) {
            admitted[index] = allowed.test(section) ? (byte) 1 : (byte) 2;
        }
        return admitted[index] == 1;
    }

    /** Whether the open space links any face the walk entered through to face {@code direction}. */
    private static boolean linked(long links, int faces, int direction) {
        for (int face = 0; face < 6; face++) {
            if ((faces & 1 << face) != 0 && (links & 1L << (face * 6 + direction)) != 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean awayFromCamera(int direction, int x, int y, int z, int cameraX, int cameraY, int cameraZ) {
        return switch (direction) {
            case 0 -> y <= cameraY;
            case 1 -> y >= cameraY;
            case 2 -> z <= cameraZ;
            case 3 -> z >= cameraZ;
            case 4 -> x <= cameraX;
            default -> x >= cameraX;
        };
    }
}
