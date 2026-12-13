package art.arcane.wormholes.clientgametest;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.util.function.IntPredicate;

/**
 * What an aperture shows on the presented frame, as {@link FramebufferProbe} reads it back: the main target after the
 * frame, past a shader pack's final pass and the views composited after it, so a view the renderer drew but the last
 * composite rejected counts as missing.
 * Scenes put a wall of {@link #wall magenta} behind the aperture; wherever the view leaves a pixel, the wall shows.
 */
final class PresentedAperture {
    /** The wall's brighter channel is at least this in any light; obsidian's purple texels under a pack stay near 30. */
    private static final int WALL_FLOOR = 48;
    /** A channel difference no colour exceeds: the hue alone decides. */
    private static final int ANY_COLOUR = 255;

    private PresentedAperture() {
    }

    /** Aperture pixels inside the edge margin, how many match, and the box the matches span. */
    record Count(int samples, int matched, int minX, int minY, int maxX, int maxY) {
        boolean exceeds(double share) {
            return matched > samples * share;
        }

        String box() {
            return matched == 0 ? "none" : minX + "," + minY + ".." + maxX + "," + maxY;
        }
    }

    /** The screen outline of a planar aperture through its corners in order, or null when a corner is off screen. */
    static int[][] outline(Minecraft client, Vec3... corners) {
        int[][] outline = new int[corners.length][];
        for (int index = 0; index < corners.length; index++) {
            outline[index] = FramebufferProbe.screen(client, corners[index]);
            if (outline[index] == null) {
                return null;
            }
        }
        return outline;
    }

    /** The corners of a vertical aperture {@code width} by {@code height} cells whose lowest cell is at {@code x, y}, on the plane {@code z}. */
    static Vec3[] corners(double x, double y, double z, int width, int height) {
        return new Vec3[] {new Vec3(x, y, z), new Vec3(x + width, y, z), new Vec3(x + width, y + height, z), new Vec3(x, y + height, z)};
    }

    /** Pixels inside {@code outline} shrunk by {@code margin} for which {@code match} holds. */
    static Count count(FramebufferProbe frame, int[][] outline, int margin, IntPredicate match) {
        return count(frame, null, outline, margin, match);
    }

    /**
     * Of the pixels inside {@code outline} shrunk by {@code margin} for which {@code match} holds on {@code absent}, a frame
     * of the same pose with no view, how many it still holds for on {@code frame}. What the camera's world puts in the
     * aperture besides the wall, such as the frame's reveal at an angle, is not sampled.
     */
    static Count count(FramebufferProbe frame, FramebufferProbe absent, int[][] outline, int margin, IntPredicate match) {
        return count(frame, absent, outline, margin, match, ANY_COLOUR);
    }

    /**
     * As {@link #count(FramebufferProbe, FramebufferProbe, int[][], int, IntPredicate)}, but a pixel matches only while
     * every channel stays within {@code tolerance} of {@code absent}: the camera's world unchanged, as when no view has
     * drawn yet under the same light. A portal block's own purple texture, which the wall's hue admits, is not that.
     */
    static Count unchanged(FramebufferProbe frame, FramebufferProbe absent, int[][] outline, int margin, IntPredicate match, int tolerance) {
        return count(frame, absent, outline, margin, match, tolerance);
    }

    private static Count count(FramebufferProbe frame, FramebufferProbe absent, int[][] outline, int margin, IntPredicate match, int tolerance) {
        if (outline == null) {
            return new Count(0, 0, 0, 0, 0, 0);
        }
        int samples = 0;
        int matched = 0;
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < frame.height(); y++) {
            for (int x = 0; x < frame.width(); x++) {
                if (!inside(outline, x, y, margin) || absent != null && !match.test(absent.read(x, y))) {
                    continue;
                }
                samples++;
                int colour = frame.read(x, y);
                if (match.test(colour) && (absent == null || close(colour, absent.read(x, y), tolerance))) {
                    matched++;
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        return new Count(samples, matched, minX, minY, maxX, maxY);
    }

    private static boolean close(int first, int second, int tolerance) {
        return Math.abs((first >> 16 & 0xFF) - (second >> 16 & 0xFF)) <= tolerance && Math.abs((first >> 8 & 0xFF) - (second >> 8 & 0xFF)) <= tolerance
            && Math.abs((first & 0xFF) - (second & 0xFF)) <= tolerance;
    }

    /** Whether a pixel lies in a convex screen outline shrunk by {@code margin} pixels. */
    static boolean inside(int[][] outline, int x, int y, int margin) {
        double area = 0.0D;
        for (int index = 0; index < outline.length; index++) {
            int[] a = outline[index];
            int[] b = outline[(index + 1) % outline.length];
            area += (double) a[0] * b[1] - (double) b[0] * a[1];
        }
        double sign = Math.signum(area);
        for (int index = 0; index < outline.length; index++) {
            int[] a = outline[index];
            int[] b = outline[(index + 1) % outline.length];
            double cross = (double) (b[0] - a[0]) * (y - a[1]) - (double) (b[1] - a[1]) * (x - a[0]);
            if (cross * sign / Math.max(Math.hypot(b[0] - a[0], b[1] - a[1]), 1.0D) < margin) {
                return false;
            }
        }
        return true;
    }

    /**
     * Magenta concrete under any light, exposure or tone mapping: red and blue close to each other, green below two fifths
     * of either, and not as dark as obsidian. Sky (blue far above red), a blue-violet End sky, red Nether fog and obsidian's
     * purple texels (green half of red, or darkened to near black by a pack) are not.
     */
    static boolean wall(int argb) {
        int red = argb >> 16 & 0xFF;
        int green = argb >> 8 & 0xFF;
        int blue = argb & 0xFF;
        int high = Math.max(red, blue);
        return high >= WALL_FLOOR && green * 5 < Math.min(red, blue) * 2 && red * 10 > green * 13 + 80 && blue * 10 > green * 13 + 80
            && Math.abs(red - blue) * 20 < high * 9;
    }

    /**
     * Magenta concrete in the Nether, where some renderers shade it crimson through the fog: {@link #wall} or bright red
     * with blue at least a fifth of red and twice green, or the bright pink Photon lights it to (blue under red, over one and
     * a half green). Netherrack and lava carry less blue than green, and the fog alone is dark.
     */
    static boolean netherWall(int argb) {
        int red = argb >> 16 & 0xFF;
        int green = argb >> 8 & 0xFF;
        int blue = argb & 0xFF;
        return wall(argb) || red > 100 && red > blue && blue * 5 > red && blue > green * 2 + 20
            || red > 160 && red > blue && blue * 10 > green * 15;
    }
}
