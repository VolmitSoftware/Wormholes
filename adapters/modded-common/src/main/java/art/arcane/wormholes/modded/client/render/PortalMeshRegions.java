package art.arcane.wormholes.modded.client.render;

import java.nio.ByteBuffer;

/**
 * Cubes of chunk sections whose opaque meshes are stored relative to the cube's origin instead of each section's own,
 * so every section of a cube draws with one chunk offset and the whole cube goes to the GPU in one multi-draw call.
 * The grid is fixed in world coordinates, so a mesh keeps its origin whichever view draws it.
 */
final class PortalMeshRegions {
    /**
     * Sections along a region's edge, as a shift: 32 sections, 512 blocks. Stored positions stay below 528, where a
     * float still resolves 1/16384 of a block.
     */
    static final int SECTION_SHIFT = 5;

    private PortalMeshRegions() {
    }

    /** The region coordinate of a section coordinate. */
    static int region(int section) {
        return section >> SECTION_SHIFT;
    }

    /** The block coordinate of the origin of region {@code region}. */
    static int originBlock(int region) {
        return region << SECTION_SHIFT + 4;
    }

    /** The block offset of section coordinate {@code section} from the origin of its region. */
    static int sectionOffset(int section) {
        return (section << 4) - originBlock(region(section));
    }

    /**
     * Moves {@code vertexCount} vertices of {@code stride} bytes, whose first element is a three-float position, by
     * ({@code x}, {@code y}, {@code z}). Reads and writes absolutely from the buffer's start.
     */
    static void translate(ByteBuffer vertices, int vertexCount, int stride, float x, float y, float z) {
        for (int vertex = 0; vertex < vertexCount; vertex++) {
            int offset = vertex * stride;
            vertices.putFloat(offset, vertices.getFloat(offset) + x);
            vertices.putFloat(offset + 4, vertices.getFloat(offset + 4) + y);
            vertices.putFloat(offset + 8, vertices.getFloat(offset + 8) + z);
        }
    }
}
