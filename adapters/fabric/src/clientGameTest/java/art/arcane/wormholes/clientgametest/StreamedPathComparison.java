package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.WormholesClientConfig;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Draws the same scene with each streamed view path and compares the frames pixel by pixel. Texture animation and
 * clouds are held still while the frames are captured, so two frames of one path match each other exactly.
 */
final class StreamedPathComparison {
    static final String PER_PROJECTION = WormholesClientConfig.StreamedViewPath.PER_PROJECTION.key();
    static final String PROJECTION_TABLE = WormholesClientConfig.StreamedViewPath.PROJECTION_TABLE.key();
    static final String MERGED = WormholesClientConfig.StreamedViewPath.MERGED.key();
    static final List<String> PATHS = List.of(PER_PROJECTION, PROJECTION_TABLE, MERGED);
    /**
     * What a merged frame may differ by from the per-projection frame. A merged row reads its lightmap from one atlas
     * slot instead of its own 16x16 lightmap, so a filtered light value can land on the other side of an 8-bit rounding
     * step; under stacked translucent layers that shows as one channel off by one in a handful of pixels. The table path
     * and the per-projection repeat keep no tolerance.
     */
    static final int MERGED_MAX_CHANNEL = 1;
    static final long MERGED_MAX_PIXELS = 4L;
    private static final int TIMEOUT_TICKS = 1200;
    private static final int SWITCH_TICKS = 10;
    /** Ticks a pose is held before its frame is captured, so the frame shows the pose and not a step toward it. */
    private static final int POSE_TICKS = 2;
    /** Captures of one pose before the sweep gives up, when a position correction moves the camera between pose and capture. */
    private static final int POSE_ATTEMPTS = 3;

    private StreamedPathComparison() {
    }

    /** Selects {@code path} in the client config and waits until frames draw with it. */
    static void select(ClientGameTestContext context, String path) {
        context.runOnClient(minecraft -> WormholesClient.instance().config().streamedViewPath = path);
        context.waitFor(minecraft -> path.equals(StreamedBenchTap.path()), TIMEOUT_TICKS);
        context.waitTicks(SWITCH_TICKS);
    }

    /**
     * Captures the scene with the per-projection path, the table path, the merged path and the per-projection path again,
     * writes the four frames as {@code <name>-<path>.png} with a mask of the pixels each other path draws differently, and
     * returns the differences: table and merged against per-projection, and the per-projection repeat against the first
     * frame, the determinism baseline. Leaves the configured path selected.
     */
    static JsonObject compare(ClientGameTestContext context, Path output, String name) {
        String configured = context.computeOnClient(minecraft -> WormholesClient.instance().config().streamedViewPath);
        CloudStatus clouds = context.computeOnClient(minecraft -> minecraft.options.cloudStatus().get());
        context.runOnClient(minecraft -> {
            StreamedBenchTap.freeze(true);
            minecraft.options.cloudStatus().set(CloudStatus.OFF);
        });
        try {
            select(context, PER_PROJECTION);
            FramebufferProbe first = capture(context, output.resolve(name + "-" + PER_PROJECTION + ".png"));
            select(context, PROJECTION_TABLE);
            FramebufferProbe table = capture(context, output.resolve(name + "-" + PROJECTION_TABLE + ".png"));
            select(context, MERGED);
            FramebufferProbe merged = capture(context, output.resolve(name + "-" + MERGED + ".png"));
            select(context, PER_PROJECTION);
            FramebufferProbe repeat = capture(context, output.resolve(name + "-" + PER_PROJECTION + "-repeat.png"));
            JsonObject comparison = new JsonObject();
            comparison.add("tableVsPerProjection", difference(first, table));
            comparison.add("mergedVsPerProjection", difference(first, merged));
            comparison.add("perProjectionRepeat", difference(first, repeat));
            mask(first, table, output.resolve(name + "-difference.png"));
            mask(first, merged, output.resolve(name + "-" + MERGED + "-difference.png"));
            comparison.addProperty("toleranceDifferingPixels", 0);
            comparison.add("mergedTolerance", mergedTolerance());
            return comparison;
        } finally {
            context.runOnClient(minecraft -> {
                StreamedBenchTap.freeze(false);
                minecraft.options.cloudStatus().set(clouds);
            });
            select(context, configured);
        }
    }

    /**
     * Moves the camera through {@code poses} evenly spaced steps of the bench motion cycle around where the player stands,
     * one step per captured frame, once with each path, and compares every frame with the per-projection frame of the
     * same pose; the per-projection path runs the sweep twice, the second time as the determinism baseline. Returns per
     * path how many poses differ, the differing pixels summed over all poses, the largest channel difference and the pose
     * with the most differing pixels. Leaves the player where it stood and the configured path selected.
     */
    static JsonObject motion(ClientGameTestContext context, Path output, String name, int poses) {
        String configured = context.computeOnClient(minecraft -> WormholesClient.instance().config().streamedViewPath);
        CloudStatus clouds = context.computeOnClient(minecraft -> minecraft.options.cloudStatus().get());
        double[] anchor = context.computeOnClient(minecraft -> new double[] {minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ(),
            minecraft.player.getYRot(), minecraft.player.getXRot()});
        context.runOnClient(minecraft -> {
            StreamedBenchTap.freeze(true);
            minecraft.options.cloudStatus().set(CloudStatus.OFF);
        });
        try {
            Sweep reference = sweep(context, output, name, PER_PROJECTION, poses, anchor, null);
            JsonObject result = new JsonObject();
            result.addProperty("poses", poses);
            for (String path : List.of(PROJECTION_TABLE, MERGED, PER_PROJECTION)) {
                List<FramebufferProbe> frames = sweep(context, output, name, path + (PER_PROJECTION.equals(path) ? "-repeat" : ""), poses, anchor,
                    reference).frames();
                boolean merged = path.equals(MERGED);
                long differing = 0L;
                int differingPoses = 0;
                int beyondTolerance = 0;
                long maxChannel = 0L;
                int worstPose = -1;
                long worst = 0L;
                for (int pose = 0; pose < poses; pose++) {
                    JsonObject difference = difference(reference.frames().get(pose), frames.get(pose));
                    long pixels = difference.get("differingPixels").getAsLong();
                    if (merged ? beyondMergedTolerance(difference) : pixels > 0L) {
                        beyondTolerance++;
                    }
                    if (pixels > 0L) {
                        differingPoses++;
                        differing += pixels;
                        maxChannel = Math.max(maxChannel, difference.get("maxChannelDifference").getAsLong());
                        mask(reference.frames().get(pose), frames.get(pose), output.resolve(name + "-" + path + "-pose" + pose + "-difference.png"));
                        if (pixels > worst) {
                            worst = pixels;
                            worstPose = pose;
                        }
                    }
                }
                JsonObject summary = new JsonObject();
                summary.addProperty("differingPoses", differingPoses);
                summary.addProperty("differingPixels", differing);
                summary.addProperty("maxChannelDifference", maxChannel);
                summary.addProperty("worstPose", worstPose);
                summary.addProperty("posesBeyondTolerance", beyondTolerance);
                if (merged) {
                    summary.add("tolerancePerPose", mergedTolerance());
                }
                result.add(PER_PROJECTION.equals(path) ? "perProjectionRepeat" : path + "VsPerProjection", summary);
            }
            return result;
        } finally {
            context.runOnClient(minecraft -> {
                minecraft.player.snapTo(anchor[0], anchor[1], anchor[2], (float) anchor[3], (float) anchor[4]);
                StreamedBenchTap.freeze(false);
                minecraft.options.cloudStatus().set(clouds);
            });
            select(context, configured);
        }
    }

    /**
     * One capture per pose. A capture counts when the camera held still across it and, after the reference sweep, stands
     * where the reference capture of that pose stood: the server can move the player back to a position it last accepted,
     * and that happens on a different tick from one sweep to the next.
     */
    private static Sweep sweep(ClientGameTestContext context, Path output, String name, String label, int poses, double[] anchor, Sweep reference) {
        String path = label.endsWith("-repeat") ? label.substring(0, label.length() - "-repeat".length()) : label;
        context.runOnClient(minecraft -> StreamedBenchTap.pose(anchor[0], anchor[1], anchor[2], (float) anchor[3], (float) anchor[4], 0));
        select(context, path);
        List<FramebufferProbe> frames = new ArrayList<>(poses);
        List<double[]> stood = new ArrayList<>(poses);
        for (int pose = 0; pose < poses; pose++) {
            int step = pose * StreamedBenchTap.MOVE_FRAMES / poses;
            Path file = output.resolve("motion").resolve(name + "-" + label + "-pose" + pose + ".png");
            double[] expected = reference == null ? null : reference.stood().get(pose);
            FramebufferProbe frame = null;
            double[] held = null;
            StringBuilder slips = new StringBuilder();
            for (int attempt = 0; attempt < POSE_ATTEMPTS && frame == null; attempt++) {
                context.runOnClient(minecraft -> StreamedBenchTap.pose(anchor[0], anchor[1], anchor[2], (float) anchor[3], (float) anchor[4], step));
                context.waitTicks(POSE_TICKS);
                double[] before = context.computeOnClient(StreamedPathComparison::held);
                FramebufferProbe captured = capture(context, file);
                double[] after = context.computeOnClient(StreamedPathComparison::held);
                if (Arrays.equals(before, after) && (expected == null || Arrays.equals(expected, after))) {
                    frame = captured;
                    held = after;
                } else {
                    slips.append(" before ").append(Arrays.toString(before)).append(" after ").append(Arrays.toString(after));
                }
            }
            if (frame == null) {
                throw new AssertionError(label + " pose " + pose + " did not hold for " + POSE_ATTEMPTS + " captures; reference "
                    + Arrays.toString(expected) + ":" + slips);
            }
            frames.add(frame);
            stood.add(held);
        }
        return new Sweep(frames, stood);
    }

    private record Sweep(List<FramebufferProbe> frames, List<double[]> stood) {
    }

    /** Where the camera stands and looks, current and previous tick. */
    private static double[] held(Minecraft minecraft) {
        LocalPlayer player = minecraft.player;
        return new double[] {player.getX(), player.getY(), player.getZ(), player.xo, player.yo, player.zo, player.getYRot(), player.getXRot(),
            player.yRotO, player.xRotO};
    }

    static JsonObject mergedTolerance() {
        JsonObject tolerance = new JsonObject();
        tolerance.addProperty("maxChannelDifference", MERGED_MAX_CHANNEL);
        tolerance.addProperty("differingPixels", MERGED_MAX_PIXELS);
        return tolerance;
    }

    /** Whether a merged frame's difference from the per-projection frame exceeds {@link #mergedTolerance}. */
    static boolean beyondMergedTolerance(JsonObject difference) {
        return difference.get("differingPixels").getAsLong() > MERGED_MAX_PIXELS
            || difference.get("maxChannelDifference").getAsLong() > MERGED_MAX_CHANNEL;
    }

    /** Whether the comparison's {@code key} entry, a merged path against per-projection, exceeds the merged tolerance. */
    static boolean beyondMergedTolerance(JsonObject comparison, String key) {
        return beyondMergedTolerance(comparison.getAsJsonObject(key));
    }

    static long differingPixels(JsonObject comparison, String key) {
        return comparison.getAsJsonObject(key).get("differingPixels").getAsLong();
    }

    /** Per-channel (red, green, blue) absolute differences of two frames of the same size. */
    static JsonObject difference(FramebufferProbe first, FramebufferProbe second) {
        if (first.width() != second.width() || first.height() != second.height()) {
            throw new AssertionError("frames differ in size: " + first.width() + "x" + first.height() + " and "
                + second.width() + "x" + second.height());
        }
        long differing = 0L;
        long total = 0L;
        int max = 0;
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < first.height(); y++) {
            for (int x = 0; x < first.width(); x++) {
                int a = first.read(x, y);
                int b = second.read(x, y);
                int pixelMax = 0;
                for (int shift = 0; shift <= 16; shift += 8) {
                    int channel = Math.abs((a >> shift & 0xFF) - (b >> shift & 0xFF));
                    total += channel;
                    pixelMax = Math.max(pixelMax, channel);
                }
                if (pixelMax > 0) {
                    differing++;
                    max = Math.max(max, pixelMax);
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        JsonObject result = new JsonObject();
        result.addProperty("width", first.width());
        result.addProperty("height", first.height());
        result.addProperty("differingPixels", differing);
        result.addProperty("maxChannelDifference", max);
        result.addProperty("meanChannelDifference", total / (3.0D * first.width() * first.height()));
        if (differing > 0L) {
            JsonObject bounds = new JsonObject();
            bounds.addProperty("minX", minX);
            bounds.addProperty("minY", minY);
            bounds.addProperty("maxX", maxX);
            bounds.addProperty("maxY", maxY);
            result.add("differenceBounds", bounds);
        }
        return result;
    }

    /** Writes the pixels two frames draw differently in white on black. */
    static void mask(FramebufferProbe first, FramebufferProbe second, Path file) {
        BufferedImage image = new BufferedImage(first.width(), first.height(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < first.height(); y++) {
            for (int x = 0; x < first.width(); x++) {
                image.setRGB(x, y, (first.read(x, y) & 0xFFFFFF) == (second.read(x, y) & 0xFFFFFF) ? 0 : 0xFFFFFF);
            }
        }
        try {
            Files.createDirectories(file.getParent());
            ImageIO.write(image, "png", file.toFile());
        } catch (IOException failure) {
            throw new UncheckedIOException("difference mask could not be written to " + file, failure);
        }
    }

    private static FramebufferProbe capture(ClientGameTestContext context, Path file) {
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        context.runOnClient(minecraft -> FramebufferProbe.capture(minecraft, file, captured::set));
        context.waitFor(minecraft -> captured.get() != null, TIMEOUT_TICKS);
        return captured.get();
    }
}
