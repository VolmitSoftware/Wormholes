package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.frame.OpticTransform;
import art.arcane.wormholes.modded.client.ClientMeshWorld;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;

/**
 * Where a view's clip plane cuts the destination: the plane {@code n . p + w = 0} with the kept content on its positive
 * side, and the box around the aperture inside which the cut can be seen, both in the coordinates the view's meshes are
 * built in. A block the plane passes through is capped there with the face it shows the viewer.
 */
record PortalCut(double nx, double ny, double nz, double w, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
    /** How far into the kept side the cap lies, so the clip never discards it and never lets the cut show past it. */
    static final double OFFSET = 1.0D / 512.0D;

    PortalCut {
        double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (!(length > 1.0E-9D) || !Double.isFinite(w) || !(minX <= maxX && minY <= maxY && minZ <= maxZ)) {
            throw new IllegalArgumentException("A cut needs a finite plane and a box");
        }
        nx /= length;
        ny /= length;
        nz /= length;
        w /= length;
    }

    /** Whether the cap plane passes through the box from {@code (x, y, z)} to {@code (x + sx, y + sy, z + sz)} inside the aperture box. */
    boolean crosses(double x, double y, double z, double sx, double sy, double sz) {
        if (x > maxX || y > maxY || z > maxZ || x + sx < minX || y + sy < minY || z + sz < minZ) {
            return false;
        }
        double centre = nx * (x + sx * 0.5D) + ny * (y + sy * 0.5D) + nz * (z + sz * 0.5D) + w - OFFSET;
        double reach = 0.5D * (Math.abs(nx) * sx + Math.abs(ny) * sy + Math.abs(nz) * sz);
        return centre - reach < 0.0D && centre + reach > 0.0D;
    }

    /**
     * This cut in the coordinates of the snapshot cells that hold the blocks. A view transform that moves by a fraction of
     * a block draws each block that far from its cell, so a cell the plane crosses is not always a drawn block it crosses.
     */
    PortalCut inCells(OpticTransform transform) {
        OpticTransform cells = transform.cellAligned();
        double dx = transform.translationX() - cells.translationX();
        double dy = transform.translationY() - cells.translationY();
        double dz = transform.translationZ() - cells.translationZ();
        if (dx == 0 && dy == 0 && dz == 0) {
            return this;
        }
        return new PortalCut(nx, ny, nz, w + nx * dx + ny * dy + nz * dz, minX - dx, minY - dy, minZ - dz, maxX - dx, maxY - dy, maxZ - dz);
    }

    /** Whether the plane passes through any block of {@code world} in {@code section}, so a cap built there has something to cap. */
    boolean capsAny(long section, BlockGetter world) {
        if (world instanceof ClientMeshWorld snapshot) {
            return inCells(snapshot.transform()).capsAnyCell(section, world);
        }
        return capsAnyCell(section, world);
    }

    /** Inclusive section-local limits. A cell ending exactly at the lower bound still touches the aperture. */
    CellRange range(int x, int y, int z) {
        return new CellRange(first(minX, x), first(minY, y), first(minZ, z),
            last(maxX, x), last(maxY, y), last(maxZ, z));
    }

    private static int first(double min, int base) {
        return Math.max(0, (int) Math.ceil(min) - base - 1);
    }

    private static int last(double max, int base) {
        return Math.min(15, (int) Math.floor(max) - base);
    }

    record CellRange(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}

    private boolean capsAnyCell(long section, BlockGetter world) {
        int baseX = SectionPos.x(section) << 4;
        int baseY = SectionPos.y(section) << 4;
        int baseZ = SectionPos.z(section) << 4;
        BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        CellRange range = range(baseX, baseY, baseZ);
        for (int y = range.minY(); y <= range.maxY(); y++) {
            for (int z = range.minZ(); z <= range.maxZ(); z++) {
                for (int x = range.minX(); x <= range.maxX(); x++) {
                    if (crosses(baseX + x, baseY + y, baseZ + z, 1.0D, 1.0D, 1.0D) && !world.getBlockState(position.set(baseX + x, baseY + y, baseZ + z)).isAir()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    boolean crossesSection(long section) {
        return crosses(SectionPos.x(section) << 4, SectionPos.y(section) << 4, SectionPos.z(section) << 4, 16.0D, 16.0D, 16.0D);
    }

    /** Choose snapshot sections in the same cell space used by capsAny and the mesh compiler. */
    LongArrayList sections(OpticTransform transform) {
        return inCells(transform).sections();
    }

    /** Every section the cap can reach. */
    LongArrayList sections() {
        LongArrayList sections = new LongArrayList();
        int fromX = (int) Math.floor(minX) >> 4;
        int fromY = (int) Math.floor(minY) >> 4;
        int fromZ = (int) Math.floor(minZ) >> 4;
        int toX = (int) Math.floor(maxX) >> 4;
        int toY = (int) Math.floor(maxY) >> 4;
        int toZ = (int) Math.floor(maxZ) >> 4;
        for (int y = fromY; y <= toY; y++) {
            for (int z = fromZ; z <= toZ; z++) {
                for (int x = fromX; x <= toX; x++) {
                    long section = SectionPos.asLong(x, y, z);
                    if (crossesSection(section)) {
                        sections.add(section);
                    }
                }
            }
        }
        return sections;
    }
}
