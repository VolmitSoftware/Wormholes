package art.arcane.wormholes.network.view;

import art.arcane.optics.math.BlockBox;

import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import art.arcane.wormholes.network.WireMessage;

public final class ViewCaptureBounds {
    public static final int MIN_REACH_BLOCKS = 16;
    /** How far a one-sided stream reaches across the aperture plane so the frame surround still renders. */
    public static final int SIDE_MARGIN_BLOCKS = 4;

    private ViewCaptureBounds() {
    }

    /**
     * The box a stream serves: the mesh cube, or the aperture box with depth and pad cut to the demanded
     * reach, then cut to the exit half-space its subscribers see. Options hold the portal's full depth and pad.
     */
    public static BlockBox served(Box area, Face normal, SessionDemand demand, Options options) {
        BlockBox box = demand.meshDistance() > 0
            ? computeMesh(area, demand.meshDistance(), options.minHeight(), options.maxHeight())
            : compute(area, normal, new Options(scaledReach(options.depth(), demand.reach()),
                scaledReach(options.lateralPad(), demand.reach()), options.aperturePadding(), options.minHeight(), options.maxHeight()));
        return clip(box, area, normal, demand.side(), SIDE_MARGIN_BLOCKS);
    }

    public static BlockBox compute(Box area, Face normal, Options options) {
        int depth = Math.max(0, options.depth());
        int lateral = Math.max(0, options.lateralPad()) + (int) Math.ceil(Math.max(0.0D, options.aperturePadding()));
        int expandX = normal.x() == 0 ? lateral : depth;
        int expandY = normal.y() == 0 ? lateral : depth;
        int expandZ = normal.z() == 0 ? lateral : depth;
        int minX = (int) Math.floor(Math.min(area.getXa(), area.getXb())) - expandX;
        int minY = (int) Math.floor(Math.min(area.getYa(), area.getYb())) - expandY;
        int minZ = (int) Math.floor(Math.min(area.getZa(), area.getZb())) - expandZ;
        int maxX = (int) Math.floor(Math.max(area.getXa(), area.getXb())) + expandX;
        int maxY = (int) Math.floor(Math.max(area.getYa(), area.getYb())) + expandY;
        int maxZ = (int) Math.floor(Math.max(area.getZa(), area.getZb())) + expandZ;
        return BlockBox.spanning(minX, Math.max(minY, options.minHeight()), minZ,
            maxX, Math.min(maxY, options.maxHeight() - 1), maxZ);
    }

    public static BlockBox computeMesh(Box area, int distance, int minHeight, int maxHeight) {
        int radius = Math.clamp(distance, 32, 512) + 32;
        return compute(area, Face.N, new Options(radius, radius, 0.0D, minHeight, maxHeight));
    }

    /**
     * The part of the box on one side of the aperture plane, plus a margin across the plane so the frame
     * surround still renders. The slab the aperture itself occupies is always kept.
     */
    public static BlockBox clip(BlockBox box, Box area, Face normal, ViewSide side, int margin) {
        if (side == ViewSide.BOTH || box.isEmpty()) {
            return box;
        }
        int axis = normal.axisIndex();
        int planeMin = (int) Math.floor(area.min(axis));
        int planeMax = (int) Math.floor(area.max(axis));
        boolean positive = (normal.sign() > 0) == (side == ViewSide.FRONT);
        int[] min = {box.minX(), box.minY(), box.minZ()};
        int[] max = {box.maxX(), box.maxY(), box.maxZ()};
        if (positive) {
            min[axis] = Math.max(min[axis], planeMin - margin);
        } else {
            max[axis] = Math.min(max[axis], planeMax + margin);
        }
        return BlockBox.spanning(min[0], min[1], min[2], max[0], max[1], max[2]);
    }

    /** A depth or pad cut to the requested reach, never below 16 blocks unless the portal asks for less. */
    public static int scaledReach(int blocks, int reach) {
        if (reach >= WireMessage.ViewDemand.FULL_REACH) {
            return blocks;
        }
        int scaled = (int) Math.round(blocks * (reach / (double) WireMessage.ViewDemand.FULL_REACH));
        return Math.max(Math.min(blocks, MIN_REACH_BLOCKS), scaled);
    }

    public record Options(int depth, int lateralPad, double aperturePadding, int minHeight, int maxHeight) {
    }
}
