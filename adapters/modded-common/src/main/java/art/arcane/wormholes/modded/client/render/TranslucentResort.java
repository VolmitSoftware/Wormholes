package art.arcane.wormholes.modded.client.render;

/**
 * When a translucent section mesh needs its faces sorted again, by the rule the game uses for its own sections: when
 * the camera's point of view of the section changes (per axis, before, inside or past the section), or when the camera
 * enters another block while it is in line with the section on some axis or the section is next to the camera's. Off
 * axis and farther away, a step to the next block cannot reorder the faces.
 */
final class TranslucentResort {
    private static final int SECTION_SHIFT = 4;

    private boolean sorted;
    private int blockX;
    private int blockY;
    private int blockZ;
    private int viewX;
    private int viewY;
    private int viewZ;

    /**
     * Whether a sort is due for the camera at this position relative to the section's minimum corner, called once per
     * frame the section draws; records the point of view it is sorted for when it is.
     */
    boolean due(float x, float y, float z) {
        int nextX = (int) Math.floor(x);
        int nextY = (int) Math.floor(y);
        int nextZ = (int) Math.floor(z);
        boolean moved = !sorted || nextX != blockX || nextY != blockY || nextZ != blockZ;
        blockX = nextX;
        blockY = nextY;
        blockZ = nextZ;
        if (!moved) {
            return false;
        }
        int sectionX = nextX >> SECTION_SHIFT;
        int sectionY = nextY >> SECTION_SHIFT;
        int sectionZ = nextZ >> SECTION_SHIFT;
        int pointX = pointOfView(sectionX);
        int pointY = pointOfView(sectionY);
        int pointZ = pointOfView(sectionZ);
        boolean due = !sorted || pointX != viewX || pointY != viewY || pointZ != viewZ
            || pointX == 0 || pointY == 0 || pointZ == 0
            || Math.abs(sectionX) <= 1 && Math.abs(sectionY) <= 1 && Math.abs(sectionZ) <= 1;
        if (due) {
            sorted = true;
            viewX = pointX;
            viewY = pointY;
            viewZ = pointZ;
        }
        return due;
    }

    private static int pointOfView(int sectionOffset) {
        return Math.max(-1, Math.min(1, sectionOffset));
    }
}
