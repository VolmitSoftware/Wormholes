package art.arcane.wormholes.clientgametest;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.transit.OrientationPolicy;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * Two adjacent views in one obsidian frame, one into the same dimension and one into the Nether, read back from the
 * framebuffer with whatever renderer and shader pack the run uses. The camera's own world must look the same with the
 * views on screen as with no portal at all (within the frame-to-frame noise of the same pose), its near textures as
 * sharp; a view must stay inside its aperture and behind the real blocks in front of it; and a view must be one image,
 * matching the destination drawn directly from the mapped camera tile by tile, with no displaced strips at section
 * seams. Views through exits facing other axes must show what lies behind the exit and clip what lies in front of it
 * ({@link ViewExitOrientations}). Run by name: gametest.py ViewIntegrity.
 */
public final class ViewIntegrityClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "WORMHOLES_VIEW_INTEGRITY";
    private static final boolean PACK_VIEWS = Boolean.getBoolean("wormholes.test.packViews");
    static final String OVERWORLD = "minecraft:overworld";
    static final String NETHER = "minecraft:the_nether";
    static final int TIMEOUT_TICKS = 1200;
    static final int SETTLE_TICKS = 60;
    static final int NOISE_TICKS = 20;
    private static final int STEADY_ATTEMPTS = 15;
    /** Share of pixels that may differ between two steady captures: a pack's TAA jitter and clouds never repeat a frame exactly. */
    private static final double STEADY_CHANGE = 0.001D;
    static final double EYE_HEIGHT = 1.62D;
    static final BlockPos SAME = new BlockPos(100, 100, 40);
    static final BlockPos OTHER = new BlockPos(104, 100, 40);
    private static final BlockPos SAME_DESTINATION = new BlockPos(4100, 100, 4040);
    static final BlockPos NETHER_DESTINATION = new BlockPos(300, 90, 300);
    /** Facing the pair from the front, both apertures whole on screen. */
    static final Pose FRONT = new Pose(new Vec3(103.5D, 101.62D, 47.0D), 180.0F, 0.0F);
    /** Close and oblique, with the pillar between the camera and the same-dimension aperture. */
    private static final Pose OBLIQUE = new Pose(new Vec3(98.0D, 101.62D, 45.5D), 212.0F, 6.0F);
    private static final BlockPos PILLAR = new BlockPos(100, 100, 42);
    /** Pixels around an aperture's projected outline that neither the outside nor the inside comparison reads. */
    static final int EDGE_PIXELS = 6;
    static final int TILE = 24;
    /** A pixel differs when one channel moves by more than this. */
    private static final int CHANGED = 24;
    private static final double SHARPNESS_FLOOR = 0.85D;
    private static final double TILE_TOLERANCE = 28.0D;
    /** The bottom of the frame from this percent of its height down is stone ground close to the camera in both poses. */
    private static final int NEAR_GROUND_PERCENT = 84;
    private static final double TEXEL_EDGE_SHARE = 0.30D;
    /**
     * Share of the Nether aperture's pixels that must differ from the camera's own world there: the Nether's checker wall
     * fills the view, so a lost view, which shows the camera's world through the frame, changes almost none.
     */
    private static final double CONTENT_SHARE = 0.5D;

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enable();
        boolean packViews = PACK_VIEWS && PackViewTap.supported();
        if (packViews) {
            context.runOnClient(minecraft -> PackViewTap.enable(true));
        }
        List<String> failures = new ArrayList<>();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            FabricConnection.of(world).waitForChunksDownload();
            context.waitFor(client -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            options(context);
            ServerPlayer player = world.getServer().computeOnServer(server -> FabricConnection.of(world).getServerPlayer());
            world.getServer().runOnServer(server -> build(server, player));
            Path output = context.computeOnClient(client -> client.gameDirectory.toPath().resolve("screenshots").resolve("view-integrity"));
            String environment = context.computeOnClient(client -> PortalBackends.decision().describe());
            LOGGER.info("{} environment path={} packViews={}", LINE, environment, packViews);

            place(context, world, OBLIQUE);
            FabricConnection.of(world).waitForChunksRender();
            context.waitTicks(SETTLE_TICKS);
            FramebufferProbe obliqueAbsent = steady(context, OBLIQUE, output.resolve("oblique-absent.png"));
            context.waitTicks(NOISE_TICKS);
            FramebufferProbe obliqueAbsentLater = capture(context, OBLIQUE, output.resolve("oblique-absent-later.png"));
            place(context, world, FRONT);
            context.waitTicks(SETTLE_TICKS);
            FramebufferProbe frontAbsent = capture(context, FRONT, output.resolve("front-absent.png"));
            context.waitTicks(NOISE_TICKS);
            FramebufferProbe frontAbsentLater = capture(context, FRONT, output.resolve("front-absent-later.png"));

            List<UUID> pairs = world.getServer().computeOnServer(server -> pairs(server, player));
            context.waitFor(client -> drawn(client, OVERWORLD, SAME) && drawn(client, NETHER, OTHER), TIMEOUT_TICKS);
            context.waitTicks(SETTLE_TICKS);
            ViewGeometry.Mapping mapping = context.computeOnClient(client -> ViewGeometry.Mapping.of(ViewGeometry.view(client, OVERWORLD, center(SAME))));
            FramebufferProbe frontView = capture(context, FRONT, output.resolve("front-view.png"));
            if (packViews) {
                LOGGER.info("{} pack views {}", LINE, context.computeOnClient(client -> PackViewTap.diagnostics()));
            }
            List<int[][]> frontApertures = context.computeOnClient(client -> List.of(outline(client, SAME), outline(client, OTHER)));
            int[][] frontPillar = context.computeOnClient(client -> pillarOutline(client));
            place(context, world, OBLIQUE);
            context.waitTicks(SETTLE_TICKS);
            FramebufferProbe obliqueView = capture(context, OBLIQUE, output.resolve("oblique-view.png"));
            List<int[][]> obliqueApertures = context.computeOnClient(client -> List.of(outline(client, SAME), outline(client, OTHER)));
            int[][] pillar = context.computeOnClient(client -> pillarOutline(client));

            failures.addAll(world("front", frontAbsent, frontAbsentLater, frontView, frontApertures));
            failures.addAll(world("oblique", obliqueAbsent, obliqueAbsentLater, obliqueView, obliqueApertures));
            failures.addAll(occlusion(obliqueAbsent, obliqueAbsentLater, obliqueView, pillar, obliqueApertures.getFirst()));
            failures.addAll(content(frontAbsent, frontAbsentLater, frontView, frontApertures.get(1)));

            world.getServer().runOnServer(server -> {
                WormholesModRuntime runtime = runtime(server);
                for (UUID id : pairs) {
                    runtime.portals().remove(player, id);
                }
            });
            Pose direct = through(mapping, FRONT);
            place(context, world, direct);
            FabricConnection.of(world).waitForChunksRender();
            context.waitTicks(SETTLE_TICKS);
            FramebufferProbe frontDirect = capture(context, direct, output.resolve("front-direct.png"));
            failures.addAll(coherence(frontView, frontDirect, frontApertures.getFirst(), frontPillar, noise(frontAbsent, frontAbsentLater)));
            failures.addAll(ViewExitOrientations.check(context, world, player, output));
        } finally {
            if (packViews) {
                context.runOnClient(minecraft -> PackViewTap.enable(false));
            }
        }
        if (!failures.isEmpty()) {
            throw new AssertionError("portal views disturbed the frame: " + String.join("; ", failures));
        }
        System.out.println("WORMHOLES_VIEW_INTEGRITY_PASS");
    }

    /** The camera's world outside the apertures matches the frames with no portal, and its textures stay as sharp. */
    private static List<String> world(String pose, FramebufferProbe absent, FramebufferProbe absentLater, FramebufferProbe view,
                                      List<int[][]> apertures) {
        List<String> failures = new ArrayList<>();
        double noise = changedOutside(absent, absentLater, apertures);
        double changed = changedOutside(absent, view, apertures);
        double absentSharpness = sharpness(absent, apertures);
        double viewSharpness = sharpness(view, apertures);
        double laterSharpness = sharpness(absentLater, apertures);
        LOGGER.info(String.format(Locale.ROOT, "%s world pose=%s changedOutside=%.4f noise=%.4f sharpness absent=%.2f later=%.2f view=%.2f",
            LINE, pose, changed, noise, absentSharpness, laterSharpness, viewSharpness));
        if (changed > noise * 2.0D + 0.003D) {
            failures.add(String.format(Locale.ROOT, "%s: %.4f of the world outside the apertures changed with views on screen (no-portal noise %.4f)",
                pose, changed, noise));
        }
        if (viewSharpness < Math.min(absentSharpness, laterSharpness) * SHARPNESS_FLOOR) {
            failures.add(String.format(Locale.ROOT, "%s: the world's textures lost sharpness with views on screen (%.2f against %.2f and %.2f)",
                pose, viewSharpness, absentSharpness, laterSharpness));
        }
        double absentTexels = texelEdges(absent, apertures);
        double viewTexels = texelEdges(view, apertures);
        LOGGER.info(String.format(Locale.ROOT, "%s texels pose=%s absent=%.3f view=%.3f", LINE, pose, absentTexels, viewTexels));
        if (Math.min(absentTexels, viewTexels) < TEXEL_EDGE_SHARE) {
            failures.add(String.format(Locale.ROOT, "%s: the near ground's texels are smeared (edge share %.3f without views, %.3f with, at least %.2f)",
                pose, absentTexels, viewTexels, TEXEL_EDGE_SHARE));
        }
        return failures;
    }

    /**
     * The share of all luminance steps in the near ground band that the largest twentieth carries. A block texture magnified
     * with nearest filtering is flat inside each texel and steps at its edges, so a few steps carry most of the change; a
     * linear filter spreads every edge over the texel and the share falls (0.22 smeared under a pack, 0.35 and more crisp).
     */
    private static double texelEdges(FramebufferProbe frame, List<int[][]> apertures) {
        List<Integer> steps = new ArrayList<>();
        for (int y = frame.height() * NEAR_GROUND_PERCENT / 100; y < frame.height() - 1; y++) {
            for (int x = 0; x < frame.width() - 1; x++) {
                if (insideAny(apertures, x, y, EDGE_PIXELS)) {
                    continue;
                }
                int here = luminance(frame.read(x, y));
                steps.add(Math.abs(here - luminance(frame.read(x + 1, y))));
                steps.add(Math.abs(here - luminance(frame.read(x, y + 1))));
            }
        }
        steps.sort(null);
        long total = 0L;
        long top = 0L;
        int topStart = steps.size() - steps.size() / 20;
        for (int index = 0; index < steps.size(); index++) {
            int step = steps.get(index);
            total += step;
            top += index >= topStart ? step : 0;
        }
        return total == 0L ? 0.0D : top / (double) total;
    }

    /** The pillar in front of the same-dimension aperture is drawn over the view, as in the frames with no portal. */
    private static List<String> occlusion(FramebufferProbe absent, FramebufferProbe absentLater, FramebufferProbe view, int[][] pillar,
                                          int[][] aperture) {
        List<String> failures = new ArrayList<>();
        int samples = 0;
        int changed = 0;
        int noise = 0;
        int overlap = 0;
        for (int y = 0; y < view.height(); y += 2) {
            for (int x = 0; x < view.width(); x += 2) {
                if (!inside(pillar, x, y, -EDGE_PIXELS)) {
                    continue;
                }
                samples++;
                overlap += inside(aperture, x, y, 0) ? 1 : 0;
                changed += differs(absent.read(x, y), view.read(x, y)) ? 1 : 0;
                noise += differs(absent.read(x, y), absentLater.read(x, y)) ? 1 : 0;
            }
        }
        LOGGER.info("{} occlusion pillarSamples={} overAperture={} changed={} noise={}", LINE, samples, overlap, changed, noise);
        if (samples == 0 || overlap * 4 < samples) {
            failures.add("the oblique pose does not put the pillar in front of the aperture (" + overlap + " of " + samples + ")");
        } else if (changed > noise * 2 + samples / 100) {
            failures.add("the view drew over the pillar in front of it on " + changed + " of " + samples + " pillar pixels (noise " + noise + ")");
        }
        return failures;
    }

    /**
     * The view matches the destination drawn directly from the mapped camera, in every tile of its aperture that the
     * pillar in front does not cover. A view a renderer shades differently from its own world (a shader pack that lights
     * the camera's world but not a streamed view) differs from the direct render by one tone curve over the whole view, so
     * each channel of the view is first mapped onto the direct render by the line that fits all its samples; a displaced
     * or missing piece still leaves its tile a whole colour off.
     */
    private static List<String> coherence(FramebufferProbe view, FramebufferProbe direct, int[][] aperture, int[][] pillar, double noise) {
        List<String> failures = new ArrayList<>();
        double[][] tone = tone(view, direct, aperture, pillar);
        double worst = 0.0D;
        int worstX = -1;
        int worstY = -1;
        int tiles = 0;
        for (int tileY = 0; tileY + TILE <= view.height(); tileY += TILE) {
            for (int tileX = 0; tileX + TILE <= view.width(); tileX += TILE) {
                double difference = 0.0D;
                int count = 0;
                for (int y = tileY; y < tileY + TILE; y += 2) {
                    for (int x = tileX; x < tileX + TILE; x += 2) {
                        if (!compared(aperture, pillar, x, y)) {
                            continue;
                        }
                        int seen = view.read(x, y);
                        int expected = direct.read(x, y);
                        for (int channel = 0; channel < 3; channel++) {
                            difference += Math.abs(tone[channel][0] * channel(seen, channel) + tone[channel][1] - channel(expected, channel));
                        }
                        count++;
                    }
                }
                if (count * 4 < (TILE / 2) * (TILE / 2) * 3) {
                    continue;
                }
                tiles++;
                double mean = difference / (count * 3.0D);
                if (mean > worst) {
                    worst = mean;
                    worstX = tileX;
                    worstY = tileY;
                }
            }
        }
        LOGGER.info(String.format(Locale.ROOT, "%s coherence tiles=%d worstTile=%.1f at %d,%d tone r=%.2fx%+.1f g=%.2fx%+.1f b=%.2fx%+.1f noise=%.4f",
            LINE, tiles, worst, worstX, worstY, tone[0][0], tone[0][1], tone[1][0], tone[1][1], tone[2][0], tone[2][1], noise));
        if (tiles == 0) {
            failures.add("the same-dimension aperture covers no whole tile on screen");
        } else if (worst > TILE_TOLERANCE) {
            failures.add(String.format(Locale.ROOT, "the view differs from the direct render by %.1f per channel in the tile at %d,%d (tolerance %.1f)",
                worst, worstX, worstY, TILE_TOLERANCE));
        }
        return failures;
    }

    /** Per channel, the gain and offset of the least-squares line from the view's colour to the direct render's. */
    static double[][] tone(FramebufferProbe view, FramebufferProbe direct, int[][] aperture, int[][] pillar) {
        double[][] sums = new double[3][4];
        int count = 0;
        for (int y = 0; y < view.height(); y += 2) {
            for (int x = 0; x < view.width(); x += 2) {
                if (!compared(aperture, pillar, x, y)) {
                    continue;
                }
                int seen = view.read(x, y);
                int expected = direct.read(x, y);
                for (int channel = 0; channel < 3; channel++) {
                    double from = channel(seen, channel);
                    double to = channel(expected, channel);
                    sums[channel][0] += from;
                    sums[channel][1] += to;
                    sums[channel][2] += from * from;
                    sums[channel][3] += from * to;
                }
                count++;
            }
        }
        double[][] tone = new double[3][];
        for (int channel = 0; channel < 3; channel++) {
            double variance = count * sums[channel][2] - sums[channel][0] * sums[channel][0];
            double gain = count == 0 || variance <= 0.0D ? 1.0D : (count * sums[channel][3] - sums[channel][0] * sums[channel][1]) / variance;
            double offset = count == 0 ? 0.0D : (sums[channel][1] - gain * sums[channel][0]) / count;
            tone[channel] = new double[] {gain, offset};
        }
        return tone;
    }

    static boolean compared(int[][] aperture, int[][] pillar, int x, int y) {
        return inside(aperture, x, y, -EDGE_PIXELS) && (pillar == null || !inside(pillar, x, y, EDGE_PIXELS));
    }

    static int channel(int colour, int channel) {
        return colour >> (16 - channel * 8) & 255;
    }

    static double noise(FramebufferProbe first, FramebufferProbe second) {
        return changedOutside(first, second, List.of());
    }

    /** The share of sampled pixels outside every aperture whose colour moved between the two frames. */
    /** The Nether aperture on the presented frame shows the Nether, not the camera's world behind the frame. */
    private static List<String> content(FramebufferProbe absent, FramebufferProbe absentLater, FramebufferProbe view, int[][] aperture) {
        double noise = changedInside(absent, absentLater, aperture);
        double changed = changedInside(absent, view, aperture);
        LOGGER.info(String.format(Locale.ROOT, "%s content view=nether changed=%.4f noise=%.4f", LINE, changed, noise));
        if (changed < CONTENT_SHARE) {
            return List.of(String.format(Locale.ROOT, "the Nether aperture shows the camera's own world on %.4f of its pixels (no-portal noise %.4f)",
                1.0D - changed, noise));
        }
        return List.of();
    }

    private static double changedInside(FramebufferProbe first, FramebufferProbe second, int[][] aperture) {
        int samples = 0;
        int changed = 0;
        for (int y = 0; y < first.height(); y += 2) {
            for (int x = 0; x < first.width(); x += 2) {
                if (!inside(aperture, x, y, -EDGE_PIXELS)) {
                    continue;
                }
                samples++;
                changed += differs(first.read(x, y), second.read(x, y)) ? 1 : 0;
            }
        }
        return samples == 0 ? 0.0D : changed / (double) samples;
    }

    static double changedOutside(FramebufferProbe first, FramebufferProbe second, List<int[][]> apertures) {
        int samples = 0;
        int changed = 0;
        for (int y = 0; y < first.height(); y += 2) {
            for (int x = 0; x < first.width(); x += 2) {
                if (insideAny(apertures, x, y, EDGE_PIXELS)) {
                    continue;
                }
                samples++;
                changed += differs(first.read(x, y), second.read(x, y)) ? 1 : 0;
            }
        }
        return samples == 0 ? 0.0D : changed / (double) samples;
    }

    /** Mean absolute luminance step between horizontal and vertical neighbours in the lower half, outside every aperture. */
    private static double sharpness(FramebufferProbe frame, List<int[][]> apertures) {
        long total = 0L;
        int count = 0;
        for (int y = frame.height() / 2; y < frame.height() - 1; y++) {
            for (int x = 0; x < frame.width() - 1; x++) {
                if (insideAny(apertures, x, y, EDGE_PIXELS)) {
                    continue;
                }
                int here = luminance(frame.read(x, y));
                total += Math.abs(here - luminance(frame.read(x + 1, y))) + Math.abs(here - luminance(frame.read(x, y + 1)));
                count++;
            }
        }
        return count == 0 ? 0.0D : total / (double) count;
    }

    private static int luminance(int colour) {
        return ((colour >> 16 & 255) * 54 + (colour >> 8 & 255) * 183 + (colour & 255) * 19) >> 8;
    }

    private static boolean differs(int first, int second) {
        return Math.abs((first >> 16 & 255) - (second >> 16 & 255)) > CHANGED || Math.abs((first >> 8 & 255) - (second >> 8 & 255)) > CHANGED
            || Math.abs((first & 255) - (second & 255)) > CHANGED;
    }

    private static boolean insideAny(List<int[][]> outlines, int x, int y, int margin) {
        for (int[][] outline : outlines) {
            if (inside(outline, x, y, margin)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a pixel lies in a convex screen outline grown by {@code margin} pixels (shrunk when negative). An outline
     * with a corner behind the camera covers the whole screen.
     */
    static boolean inside(int[][] outline, int x, int y, int margin) {
        if (outline == null) {
            return margin > 0;
        }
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
            double length = Math.hypot(b[0] - a[0], b[1] - a[1]);
            if (cross * sign / Math.max(length, 1.0D) < -margin) {
                return false;
            }
        }
        return true;
    }

    /** The projected corners of a 3x3 aperture whose lowest cell is {@code min}, on its plane at the cells' south face. */
    static int[][] outline(Minecraft client, BlockPos min) {
        double z = min.getZ() + 0.5D;
        return project(client, new Vec3[] {new Vec3(min.getX(), min.getY(), z), new Vec3(min.getX() + 3.0D, min.getY(), z),
            new Vec3(min.getX() + 3.0D, min.getY() + 3.0D, z), new Vec3(min.getX(), min.getY() + 3.0D, z)});
    }

    /** The convex screen silhouette of the pillar, every corner of its block column projected. */
    static int[][] pillarOutline(Minecraft client) {
        List<int[]> points = new ArrayList<>();
        for (int corner = 0; corner < 8; corner++) {
            int[] point = ViewGeometry.screen(client, new Vec3(PILLAR.getX() + (corner & 1), PILLAR.getY() + 3.0D * (corner >> 1 & 1),
                PILLAR.getZ() + (corner >> 2 & 1)));
            if (point == null) {
                return null;
            }
            points.add(point);
        }
        return hull(points);
    }

    /** Andrew's monotone chain: the convex hull of screen points, counter-clockwise. */
    private static int[][] hull(List<int[]> points) {
        List<int[]> sorted = new ArrayList<>(points);
        sorted.sort((a, b) -> a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]));
        int[][] chain = new int[sorted.size() * 2][];
        int size = 0;
        for (int pass = 0; pass < 2; pass++) {
            int start = size;
            for (int index = 0; index < sorted.size(); index++) {
                int[] point = sorted.get(pass == 0 ? index : sorted.size() - 1 - index);
                while (size >= start + 2 && turn(chain[size - 2], chain[size - 1], point) <= 0L) {
                    size--;
                }
                chain[size++] = point;
            }
            size--;
        }
        int[][] outline = new int[size][];
        System.arraycopy(chain, 0, outline, 0, size);
        return outline;
    }

    private static long turn(int[] a, int[] b, int[] c) {
        return (long) (b[0] - a[0]) * (c[1] - a[1]) - (long) (b[1] - a[1]) * (c[0] - a[0]);
    }

    private static int[][] project(Minecraft client, Vec3[] corners) {
        int[][] outline = new int[corners.length][];
        for (int index = 0; index < corners.length; index++) {
            outline[index] = ViewGeometry.screen(client, corners[index]);
            if (outline[index] == null) {
                return null;
            }
        }
        return outline;
    }

    static boolean drawn(Minecraft client, String destination, BlockPos source) {
        PortalView view = ViewGeometry.view(client, destination, center(source));
        return view != null && NativeClientViewAssertions.drawn(view);
    }

    static Vec3 center(BlockPos source) {
        return new Vec3(source.getX() + 1.5D, source.getY() + 1.5D, source.getZ() + 0.5D);
    }

    static void options(ClientGameTestContext context) {
        context.runOnClient(client -> {
            client.options.setCameraType(CameraType.FIRST_PERSON);
            client.options.fov().set(70);
            client.options.bobView().set(false);
            client.options.fovEffectScale().set(0.0D);
            client.options.particles().set(ParticleStatus.MINIMAL);
            client.options.cloudStatus().set(CloudStatus.OFF);
            if (!ClientGui.hudHidden(client)) {
                ClientGui.toggleHud(client);
            }
            ClientGui.clearToasts(client);
        });
    }

    static void build(MinecraftServer server, ServerPlayer player) {
        ServerLevel overworld = server.overworld();
        ServerLevel nether = server.getLevel(Level.NETHER);
        overworld.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
        overworld.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().mayfly = true;
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
        fill(overworld, SAME.offset(-12, -1, -2), SAME.offset(18, -1, 12), Blocks.STONE.defaultBlockState());
        fill(overworld, SAME.offset(-1, -1, 0), SAME.offset(7, 3, 0), Blocks.OBSIDIAN.defaultBlockState());
        fill(overworld, SAME, SAME.offset(2, 2, 0), Blocks.AIR.defaultBlockState());
        fill(overworld, OTHER, OTHER.offset(2, 2, 0), Blocks.AIR.defaultBlockState());
        fill(overworld, PILLAR, PILLAR.offset(0, 2, 0), MinecraftDyedItems.concreteBlock(DyeColor.WHITE).defaultBlockState());
        fill(overworld, SAME.offset(-10, 0, 8), SAME.offset(-4, 0, 10), Blocks.BOOKSHELF.defaultBlockState());
        forceload(server, "minecraft:overworld", SAME_DESTINATION.offset(-12, 0, -12), SAME_DESTINATION.offset(18, 0, 12));
        destination(overworld, SAME_DESTINATION, new DyeColor[] {DyeColor.WHITE, DyeColor.BLACK, DyeColor.RED, DyeColor.BLUE});
        forceload(server, "minecraft:the_nether", NETHER_DESTINATION.offset(-12, 0, -12), NETHER_DESTINATION.offset(18, 0, 12));
        fill(nether, NETHER_DESTINATION.offset(-10, -6, -8), NETHER_DESTINATION.offset(16, 10, 8), Blocks.AIR.defaultBlockState());
        destination(nether, NETHER_DESTINATION, new DyeColor[] {DyeColor.YELLOW, DyeColor.GREEN, DyeColor.ORANGE, DyeColor.CYAN});
    }

    /** A checker wall four blocks behind the exit plane that fills the whole view, so a displaced piece shows as a wrong colour. */
    static void destination(ServerLevel level, BlockPos exit, DyeColor[] colours) {
        fill(level, exit.offset(-10, -5, -8), exit.offset(16, 9, 4), Blocks.AIR.defaultBlockState());
        for (int x = -10; x <= 16; x++) {
            for (int y = -5; y <= 9; y++) {
                DyeColor colour = colours[Math.floorMod(x + 2 * y, colours.length)];
                level.setBlock(exit.offset(x, y, -4), MinecraftDyedItems.concreteBlock(colour).defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        fill(level, exit.offset(-10, -5, -3), exit.offset(16, -5, 4), Blocks.STONE.defaultBlockState());
    }

    static List<UUID> pairs(MinecraftServer server, ServerPlayer player) {
        WormholesModRuntime runtime = runtime(server);
        ServerLevel overworld = server.overworld();
        ServerLevel nether = server.getLevel(Level.NETHER);
        MinecraftPortal same = portal(runtime, player, overworld, SAME);
        MinecraftPortal sameExit = portal(runtime, player, overworld, SAME_DESTINATION);
        MinecraftPortal other = portal(runtime, player, overworld, OTHER);
        MinecraftPortal otherExit = portal(runtime, player, nether, NETHER_DESTINATION);
        if (!runtime.portals().link(player, same.getId(), sameExit.getId()) || !runtime.portals().link(player, other.getId(), otherExit.getId())) {
            throw new AssertionError("portal link rejected");
        }
        return List.of(same.getId(), sameExit.getId(), other.getId(), otherExit.getId());
    }

    private static MinecraftPortal portal(WormholesModRuntime runtime, ServerPlayer player, ServerLevel level, BlockPos min) {
        MinecraftPortal portal = runtime.portals().create(player.getUUID(), level, NativeClientViewAssertions.cells(min), PortalType.PORTAL,
            new Vec3(0.0D, 0.0D, -1.0D));
        if (portal == null) {
            throw new AssertionError("portal creation rejected at " + min);
        }
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        portal.setOrientation(OrientationPolicy.FRAME);
        runtime.portals().save(portal);
        return portal;
    }

    /** The camera pose the view draws from: the eye and its looking direction carried through the view's transform. */
    static Pose through(ViewGeometry.Mapping mapping, Pose pose) {
        Vec3 look = Vec3.directionFromRotation(pose.pitch(), pose.yaw());
        Vec3d mapped = mapping.toDestination().direction(new Vec3d(look.x, look.y, look.z));
        float yaw = (float) Math.toDegrees(Math.atan2(-mapped.x(), mapped.z()));
        float pitch = (float) Math.toDegrees(-Math.asin(Math.max(-1.0D, Math.min(1.0D, mapped.y()))));
        return new Pose(mapping.destination(pose.eye()), yaw, pitch);
    }

    static void place(ClientGameTestContext context, TestSingleplayerContext world, Pose pose) {
        world.getServer().runOnServer(server -> FabricConnection.of(world).getServerPlayer().teleportTo(server.overworld(), pose.eye().x,
            pose.eye().y - EYE_HEIGHT, pose.eye().z, Set.of(), pose.yaw(), pose.pitch(), false));
        context.waitFor(client -> client.player != null
            && client.player.position().distanceTo(pose.eye().subtract(0.0D, EYE_HEIGHT, 0.0D)) < 0.05D, TIMEOUT_TICKS);
        context.runOnClient(client -> apply(client, pose));
        context.getInput().lookAt(pose.yaw(), pose.pitch());
    }

    static void apply(Minecraft client, Pose pose) {
        LocalPlayer player = client.player;
        player.snapTo(pose.eye().x, pose.eye().y - EYE_HEIGHT, pose.eye().z, pose.yaw(), pose.pitch());
        player.setOldPosAndRot();
        player.setYHeadRot(pose.yaw());
        player.yHeadRotO = pose.yaw();
        player.setDeltaMovement(Vec3.ZERO);
    }

    /**
     * A capture at {@code pose} once two in a row {@link #NOISE_TICKS} apart differ on at most {@link #STEADY_CHANGE} of the frame. Right after the world loads a shader
     * renderer's lighting can still be settling (Metal Shaders darkened the pillar's shaded face by ~38 per channel between the
     * first two captures), which would read as frame-to-frame noise.
     */
    static FramebufferProbe steady(ClientGameTestContext context, Pose pose, Path file) {
        FramebufferProbe previous = capture(context, pose, file);
        for (int attempt = 0; attempt < STEADY_ATTEMPTS; attempt++) {
            context.waitTicks(NOISE_TICKS);
            FramebufferProbe current = capture(context, pose, file);
            if (changedOutside(previous, current, List.of()) <= STEADY_CHANGE) {
                return current;
            }
            previous = current;
        }
        throw new AssertionError("the frame at pose " + pose + " never held still for " + NOISE_TICKS + " ticks in " + STEADY_ATTEMPTS + " tries");
    }

    static FramebufferProbe capture(ClientGameTestContext context, Pose pose, Path file) {
        context.runOnClient(client -> apply(client, pose));
        context.waitTicks(2);
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        context.runOnClient(client -> FramebufferProbe.capture(client, file, captured::set));
        context.waitFor(client -> captured.get() != null, TIMEOUT_TICKS);
        boolean held = context.computeOnClient(client -> ViewGeometry.eye(client).distanceTo(pose.eye()) < 0.01D
            && Math.abs(client.player.getYRot() - pose.yaw()) < 0.01F);
        if (!held) {
            throw new AssertionError("the camera did not hold pose " + pose + " for a capture");
        }
        return captured.get();
    }

    static void forceload(MinecraftServer server, String dimension, BlockPos from, BlockPos to) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "execute in " + dimension + " run forceload add "
            + from.getX() + " " + from.getZ() + " " + to.getX() + " " + to.getZ());
    }

    static void fill(ServerLevel level, BlockPos from, BlockPos to, BlockState state) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = Math.min(from.getX(), to.getX()); x <= Math.max(from.getX(), to.getX()); x++) {
            for (int y = Math.min(from.getY(), to.getY()); y <= Math.max(from.getY(), to.getY()); y++) {
                for (int z = Math.min(from.getZ(), to.getZ()); z <= Math.max(from.getZ(), to.getZ()); z++) {
                    level.setBlock(cursor.set(x, y, z), state, Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    record Pose(Vec3 eye, float yaw, float pitch) {
    }
}
