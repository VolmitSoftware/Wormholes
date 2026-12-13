package art.arcane.wormholes.clientgametest;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static art.arcane.wormholes.clientgametest.SeamlessScenario.assertTrue;

/**
 * Crosses a vanilla Nether portal backwards, returns forwards, then crosses forwards and turns around, stays for 200
 * ticks and walks 20 blocks back from the arrival portal, reading back every frame. The magenta wall ten chunks behind
 * the Overworld frame is loaded on the client before the first crossing. On every frame that looks at it, directly in
 * the Overworld or back through the Nether frame, every sampled point of the wall that the camera sees through the
 * aperture must be drawn magenta. A cyan wall twelve blocks south of the linked Nether frame, built and loaded on the
 * client before the first crossing, is judged the same way on every Nether frame that sees it directly around the frame.
 * Run by name: gametest.py CrossingRetention.
 */
public final class CrossingRetentionClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final int TIMEOUT_TICKS = 1200;
    private static final int BEFORE_TICKS = 20;
    private static final int AFTER_TICKS = 60;
    private static final int HELD_TICKS = 200;
    private static final double WALK_BLOCKS = 20.0D;
    private static final int CORRIDOR_BLOCKS = 26;
    private static final int MIN_POINTS = 12;
    private static final double MIN_WALL = 1.0D;
    private static final int IMAGE_LIMIT = 40;
    /** Frames before the renderer has built the loaded scene; recorded but not judged. */
    private static final String LOADING = "loading";
    private static final int MAGENTA = 0;
    private static final int CYAN = 1;
    private static final int OTHER = 2;
    private static final int OVERWORLD_WALL = 0;
    private static final int NETHER_WALL = 1;

    @Override
    public void runTest(ClientGameTestContext context) {
        boolean hidden = context.computeOnClient(minecraft -> ClientGui.hudHidden(minecraft));
        ClientViewTestConfig.enableSeamless(true);
        List<FrameReadbackTap.Result> results;
        MetalAdaptation adaptation = MetalAdaptation.off();
        try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
            FabricSeamlessClient client = new FabricSeamlessClient(context, FabricConnection.of(world));
            SeamlessScenario.join(client);
            SeamlessScenario.assertSeamlessNegotiated(client);
            NetherCrossingScene.options(context);
            NetherCrossingScene.build(client, world);
            NetherWall netherWall = world.getServer().computeOnServer(server -> NetherWall.build(server));
            client.waitFor(netherWall::received, TIMEOUT_TICKS);
            Path images = context.computeOnClient(minecraft -> minecraft.gameDirectory.toPath().resolve("screenshots").resolve("crossing-retention"));
            WallProbe probe = new WallProbe(netherWall);
            client.lookAt(0.0F, 0.0F);
            FabricConnection.of(world).waitForChunksRender(false, TIMEOUT_TICKS);
            client.waitFor(minecraft -> NativeClientViewAssertions.idle(), TIMEOUT_TICKS);
            FrameReadbackTap.start(probe, color -> NetherCrossingScene.magenta(color) ? MAGENTA : cyan(color) ? CYAN : OTHER, 3, images,
                new EvidenceFrames(), IMAGE_LIMIT);
            FrameReadbackTap.phase(LOADING);
            try {
                client.waitFor(minecraft -> wallDrawn(FrameReadbackTap.results()), TIMEOUT_TICKS);
                phase(client, "before");
                client.waitTicks(BEFORE_TICKS);
                phase(client, "backward-cross");
                NetherCrossingScene.cross(context, client, options -> options.keyDown, Level.NETHER);
                phase(client, "after-backward");
                client.waitTicks(AFTER_TICKS);
                phase(client, "return-cross");
                NetherCrossingScene.cross(context, client, options -> options.keyUp, Level.OVERWORLD);
                phase(client, "after-return");
                client.waitTicks(AFTER_TICKS);
                client.lookAt(180.0F, 0.0F);
                phase(client, "forward-cross");
                NetherCrossingScene.cross(context, client, options -> options.keyUp, Level.NETHER);
                float reverse = client.computeOnClient(minecraft -> minecraft.player.getYRot() + 180.0F);
                client.lookAt(reverse, 0.0F);
                phase(client, "after-forward");
                client.waitTicks(AFTER_TICKS);
                phase(client, "held");
                client.waitTicks(HELD_TICKS);
                Vec3 arrival = client.computeOnClient(minecraft -> minecraft.player.position());
                world.getServer().runOnServer(server -> corridor(server.getLevel(Level.NETHER), arrival, reverse));
                phase(client, "walk-away");
                walkBack(context, client, arrival);
                phase(client, "walked");
                client.waitTicks(AFTER_TICKS);
            } finally {
                FrameReadbackTap.stop();
                client.waitFor(minecraft -> FrameReadbackTap.drained(), TIMEOUT_TICKS);
            }
            results = FrameReadbackTap.results();
            LOGGER.info("[crossing-retention] skipped readbacks {}", FrameReadbackTap.skipped());
        } finally {
            adaptation.restore();
            context.runOnClient(minecraft -> {
                if (ClientGui.hudHidden(minecraft) != hidden) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            context.restoreDefaultGameOptions();
        }
        List<String> failures = summarize(results);
        assertTrue(failures.isEmpty(), "previously loaded Overworld terrain was missing from frames that look at it: " + String.join("; ", failures));
    }

    /** Holds the back key, still facing the arrival portal, until the player is {@link #WALK_BLOCKS} from where it arrived. */
    private static void walkBack(ClientGameTestContext context, FabricSeamlessClient client, Vec3 arrival) {
        context.getInput().holdKey(options -> options.keyDown);
        int ticks = 0;
        try {
            while (client.computeOnClient(minecraft -> horizontal(minecraft.player.position(), arrival)) < WALK_BLOCKS) {
                assertTrue(ticks++ < TIMEOUT_TICKS, "the player never walked " + WALK_BLOCKS + " blocks back from the arrival portal");
                client.waitTicks(1);
            }
        } finally {
            context.getInput().releaseKey(options -> options.keyDown);
        }
        client.runOnClient(minecraft -> minecraft.player.setDeltaMovement(Vec3.ZERO));
    }

    private static double horizontal(Vec3 first, Vec3 second) {
        double x = first.x - second.x;
        double z = first.z - second.z;
        return Math.sqrt(x * x + z * z);
    }

    /**
     * Clears a three-wide, four-high walkway with an obsidian floor behind {@code arrival}, opposite the direction the
     * player faces, so walking back keeps the arrival portal in sight through whatever Nether terrain is there.
     */
    private static void corridor(ServerLevel nether, Vec3 arrival, float facing) {
        double radians = Math.toRadians(facing);
        double awayX = Math.sin(radians);
        double awayZ = -Math.cos(radians);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int feet = (int) Math.floor(arrival.y + 0.01D);
        for (int step = 1; step <= CORRIDOR_BLOCKS; step++) {
            for (int side = -1; side <= 1; side++) {
                int x = (int) Math.floor(arrival.x + awayX * step - awayZ * side);
                int z = (int) Math.floor(arrival.z + awayZ * step + awayX * side);
                for (int y = feet - 1; y <= feet + 3; y++) {
                    cursor.set(x, y, z);
                    BlockState present = nether.getBlockState(cursor);
                    if (present.is(Blocks.NETHER_PORTAL) || present.is(Blocks.OBSIDIAN)) {
                        continue;
                    }
                    nether.setBlock(cursor, y == feet - 1 ? Blocks.OBSIDIAN.defaultBlockState() : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    private static void phase(FabricSeamlessClient client, String name) {
        client.runOnClient(minecraft -> FrameReadbackTap.phase(name));
    }

    /** Whether the newest frame drew the wall directly: the renderer has built what the scene loaded. */
    private static boolean wallDrawn(List<FrameReadbackTap.Result> results) {
        if (results.isEmpty()) {
            return false;
        }
        FrameReadbackTap.Result last = results.getLast();
        return last.phase().equals(LOADING) && checked(last) && passes(last);
    }

    private static boolean checked(FrameReadbackTap.Result result) {
        return result.total(OVERWORLD_WALL) >= MIN_POINTS;
    }

    private static boolean passes(FrameReadbackTap.Result result) {
        return !checked(result) || result.fraction(OVERWORLD_WALL, MAGENTA) >= MIN_WALL;
    }

    private static boolean checkedNether(FrameReadbackTap.Result result) {
        return result.total(NETHER_WALL) >= MIN_POINTS;
    }

    private static boolean passesNether(FrameReadbackTap.Result result) {
        return !checkedNether(result) || result.fraction(NETHER_WALL, CYAN) >= MIN_WALL;
    }

    /**
     * The cyan wall under any shading: 13,26,25 on the vanilla renderer, 65,50,43 under Metal Shaders, and 51,27,31 under
     * Photon, whose red Nether light takes the wall's corners next to the netherrack ceiling down to 53,26,30. Green and blue
     * both stay above a third of red there, while the Nether's fog (80,15,14 under Photon) and lit netherrack stay below it,
     * and obsidian is black.
     */
    private static boolean cyan(int argb) {
        int red = argb >> 16 & 0xFF;
        int green = argb >> 8 & 0xFF;
        int blue = argb & 0xFF;
        return green >= 12 && Math.min(green, blue) * 3 >= red;
    }

    /**
     * Keeps the first judged frame of each phase, and every failing frame together with the two frames before and the two after
     * it.
     */
    private static final class EvidenceFrames implements FrameReadbackTap.Saver {
        private static final int TRAILING = 2;
        private final Set<String> phases = new HashSet<>();
        private int trailing;

        @Override
        public boolean save(FrameReadbackTap.Result result) {
            if (failing(result)) {
                trailing = TRAILING;
                return true;
            }
            if (trailing > 0) {
                trailing--;
                return true;
            }
            return judged(result) && phases.add(result.phase());
        }

        @Override
        public boolean withPreceding(FrameReadbackTap.Result result) {
            return failing(result);
        }

        private static boolean judged(FrameReadbackTap.Result result) {
            return !result.phase().equals(LOADING) && (checked(result) || checkedNether(result));
        }

        private static boolean failing(FrameReadbackTap.Result result) {
            return judged(result) && (!passes(result) || !passesNether(result));
        }
    }

    private static List<String> summarize(List<FrameReadbackTap.Result> results) {
        Map<String, List<FrameReadbackTap.Result>> phases = new LinkedHashMap<>();
        for (FrameReadbackTap.Result result : results) {
            if (result.phase().equals(LOADING)) {
                continue;
            }
            phases.computeIfAbsent(result.phase(), ignored -> new ArrayList<>()).add(result);
        }
        List<String> failures = new ArrayList<>();
        for (Map.Entry<String, List<FrameReadbackTap.Result>> entry : phases.entrySet()) {
            int checked = 0;
            int failing = 0;
            double lowest = 1.0D;
            StringBuilder sequence = new StringBuilder();
            StringBuilder failed = new StringBuilder();
            for (FrameReadbackTap.Result result : entry.getValue()) {
                if (!checked(result)) {
                    sequence.append(result.mode().charAt(0)).append("-:");
                    continue;
                }
                checked++;
                double wall = result.fraction(0, MAGENTA);
                lowest = Math.min(lowest, wall);
                sequence.append(result.mode().charAt(0)).append(String.format(Locale.ROOT, "%.2f", wall)).append(':');
                if (wall < MIN_WALL) {
                    failing++;
                    if (failed.length() < 600) {
                        failed.append(String.format(Locale.ROOT, " frame %d %s %.2f of %d%s %s;", result.frame(), result.mode(), wall, result.total(0),
                            result.image() == null ? "" : " image " + result.image(), result.detail()));
                    }
                } else if (result.image() != null) {
                    LOGGER.info("[crossing-retention] phase {} reference frame {} image {}", entry.getKey(), result.frame(), result.image());
                }
            }
            LOGGER.info("WORMHOLES_CROSSING_RETENTION phase={} frames={} checked={} failing={} lowestWall={} sequence={}", entry.getKey(),
                entry.getValue().size(), checked, failing, String.format(Locale.ROOT, "%.2f", lowest), sequence);
            if (failing > 0) {
                LOGGER.warn("WORMHOLES_CROSSING_RETENTION_FAIL phase={}{}", entry.getKey(), failed);
            }
            failures.addAll(summarizeNether(entry.getKey(), entry.getValue()));
            boolean crossing = entry.getKey().endsWith("-cross");
            if (entry.getKey().equals("before") && (checked < BEFORE_TICKS / 2 || failing > 0)) {
                failures.add("the wall was not drawn directly before any crossing (" + checked + " checked, " + failing + " failing), so the probe is wrong");
            } else if (!crossing && !entry.getKey().equals("before") && checked == 0) {
                failures.add(entry.getKey() + ": no frame showed where the wall belongs");
            } else if (failing > 0) {
                failures.add(entry.getKey() + ": " + failing + " of " + checked + " frames lacked the wall, lowest " + String.format(Locale.ROOT, "%.2f", lowest)
                    + failed);
            }
        }
        return failures;
    }

    /** The Nether wall's frames in one phase: every checked frame must draw every sampled point cyan. */
    private static List<String> summarizeNether(String phase, List<FrameReadbackTap.Result> results) {
        int checked = 0;
        int failing = 0;
        double lowest = 1.0D;
        StringBuilder sequence = new StringBuilder();
        StringBuilder failed = new StringBuilder();
        for (FrameReadbackTap.Result result : results) {
            if (!checkedNether(result)) {
                continue;
            }
            checked++;
            double wall = result.fraction(NETHER_WALL, CYAN);
            lowest = Math.min(lowest, wall);
            sequence.append(String.format(Locale.ROOT, "%.2f", wall)).append(':');
            if (wall < MIN_WALL) {
                failing++;
                if (failed.length() < 600) {
                    failed.append(String.format(Locale.ROOT, " frame %d %.2f of %d%s %s;", result.frame(), wall, result.total(NETHER_WALL),
                        result.image() == null ? "" : " image " + result.image(), result.detail()));
                }
            }
        }
        List<String> failures = new ArrayList<>();
        if (checked == 0 && !phase.equals("walk-away")) {
            return failures;
        }
        LOGGER.info("WORMHOLES_CROSSING_RETENTION_NETHER phase={} checked={} failing={} lowestWall={} sequence={}", phase, checked, failing,
            String.format(Locale.ROOT, "%.2f", lowest), sequence);
        if (checked == 0) {
            failures.add(phase + ": no Nether frame saw the Nether wall directly, so the Nether probe is wrong");
        } else if (failing > 0) {
            LOGGER.warn("WORMHOLES_CROSSING_RETENTION_NETHER_FAIL phase={}{}", phase, failed);
            failures.add(phase + ": " + failing + " of " + checked + " Nether frames lacked the Nether wall, lowest " + String.format(Locale.ROOT, "%.2f", lowest)
                + failed);
        }
        return failures;
    }

    /**
     * A cyan concrete wall twelve blocks south of the Nether frame the Overworld frame links to, with the space between them
     * cleared over an obsidian floor. Walking away from the Nether frame after the forward crossing, the camera faces the frame
     * and sees the wall on both sides of it.
     */
    private static final class NetherWall {
        private static final int DISTANCE = 12;
        private static final int HALF_WIDTH = 16;
        private static final int HEIGHT = 14;
        private static final double EDGE = 0.35D;
        /** How far around the Nether frame's opening a line of sight still counts as passing through it, in blocks. */
        private static final double APERTURE_MARGIN = 0.5D;
        /** Pixels at the screen's border that sampled points must keep clear of. */
        private static final int SCREEN_MARGIN = 8;
        private final int minX;
        private final int maxX;
        private final int minY;
        private final int maxY;
        private final int z;
        private final int apertureMinX;
        private final int apertureMaxX;
        private final int apertureMinY;
        private final int apertureMaxY;
        private final int apertureZ;
        /**
         * Sampled points of the wall, from the third block up: under Metal Shaders the lava below the clearing glows the wall's
         * lowest blocks as red as netherrack.
         */
        private final List<Vec3> points = new ArrayList<>();

        private NetherWall(int minX, int maxX, int minY, int maxY, int z, int apertureMinX, int apertureMaxX, int apertureMinY, int apertureMaxY,
                           int apertureZ) {
            this.minX = minX;
            this.maxX = maxX;
            this.minY = minY;
            this.maxY = maxY;
            this.z = z;
            this.apertureMinX = apertureMinX;
            this.apertureMaxX = apertureMaxX;
            this.apertureMinY = apertureMinY;
            this.apertureMaxY = apertureMaxY;
            this.apertureZ = apertureZ;
            for (int x = minX + 1; x <= maxX - 1; x += 2) {
                for (int y = minY + 3; y <= maxY - 1; y += 2) {
                    points.add(new Vec3(x + 0.5D, y + 0.5D, z - 0.02D));
                }
            }
        }

        static NetherWall build(MinecraftServer server) {
            WormholesModRuntime runtime = NativeClientViewAssertions.runtime(server);
            MinecraftPortal source = runtime.portals().at(server.overworld(), NetherCrossingScene.FRAME);
            assertTrue(source != null && source.getDestinationId() != null, "the Overworld frame has no linked portal");
            MinecraftPortal destination = runtime.portals().get(source.getDestinationId());
            ServerLevel nether = server.getLevel(Level.NETHER);
            assertTrue(destination != null && runtime.portals().at(nether, BlockPos.containing(destination.getOrigin().x(),
                destination.getOrigin().y(), destination.getOrigin().z())) == destination, "the Overworld frame does not link to a Nether portal");
            int portalMinX = Integer.MAX_VALUE;
            int portalMaxX = Integer.MIN_VALUE;
            int portalMinY = Integer.MAX_VALUE;
            int portalMaxY = Integer.MIN_VALUE;
            int portalZ = Integer.MIN_VALUE;
            BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
            for (Vec3d cell : destination.getGeometry().getBlockPositions()) {
                int z = (int) Math.floor(cell.z());
                assertTrue(portalZ == Integer.MIN_VALUE || portalZ == z, "the linked Nether portal does not span x like the Overworld frame");
                portalZ = z;
                portalMinX = Math.min(portalMinX, (int) Math.floor(cell.x()));
                portalMaxX = Math.max(portalMaxX, (int) Math.floor(cell.x()));
                portalMinY = Math.min(portalMinY, (int) Math.floor(cell.y()));
                portalMaxY = Math.max(portalMaxY, (int) Math.floor(cell.y()));
            }
            assertTrue(portalZ != Integer.MIN_VALUE, "the linked Nether portal has no cells");
            int center = (portalMinX + portalMaxX) / 2;
            NetherWall wall = new NetherWall(center - HALF_WIDTH, center + HALF_WIDTH, portalMinY - 1, portalMinY - 1 + HEIGHT, portalZ + DISTANCE,
                portalMinX, portalMaxX, portalMinY, portalMaxY, portalZ);
            BlockState cyan = MinecraftDyedItems.concreteBlock(DyeColor.CYAN).defaultBlockState();
            for (int x = wall.minX; x <= wall.maxX; x++) {
                for (int y = wall.minY; y <= wall.maxY; y++) {
                    for (int z = portalZ + 1; z < wall.z; z++) {
                        BlockState present = nether.getBlockState(cursor.set(x, y, z));
                        if (present.is(Blocks.NETHER_PORTAL) || present.is(Blocks.OBSIDIAN)) {
                            continue;
                        }
                        nether.setBlock(cursor, y == wall.minY ? Blocks.OBSIDIAN.defaultBlockState() : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                    nether.setBlock(cursor.set(x, y, wall.z), cyan, Block.UPDATE_CLIENTS);
                }
            }
            return wall;
        }

        /** Whether the client's Nether level, seen through the Overworld frame, holds the whole wall. */
        boolean received(Minecraft minecraft) {
            PortalView view = ViewGeometry.view(minecraft, NetherCrossingScene.NETHER, null);
            if (view == null) {
                return false;
            }
            BlockState cyan = MinecraftDyedItems.concreteBlock(DyeColor.CYAN).defaultBlockState();
            for (int x = minX; x <= maxX; x += 4) {
                if (view.destination().getBlockState(new BlockPos(x, minY, z)) != cyan || view.destination().getBlockState(new BlockPos(x, maxY, z)) != cyan) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Sampled points of the wall the camera sees directly: the line of sight and four shifted ones reach the wall block, none
         * passes through the Nether frame's opening, where the view of the Overworld is drawn instead of what lies behind the frame,
         * and the point lands clear of the screen's border, whose outer rows Photon draws at half brightness.
         */
        void visible(Minecraft minecraft, Vec3 eye, List<int[]> pixels) {
            RenderTarget target = ClientRenderAccess.mainTarget(minecraft);
            for (Vec3 point : points) {
                if (reaches(minecraft, eye, point)) {
                    int[] pixel = ViewGeometry.screen(minecraft, point);
                    if (pixel != null && pixel[0] >= SCREEN_MARGIN && pixel[1] >= SCREEN_MARGIN && pixel[0] < target.width - SCREEN_MARGIN
                        && pixel[1] < target.height - SCREEN_MARGIN) {
                        pixels.add(pixel);
                    }
                }
            }
        }

        private boolean reaches(Minecraft minecraft, Vec3 eye, Vec3 point) {
            for (int side = 0; side < 5; side++) {
                double dx = side == 1 ? EDGE : side == 2 ? -EDGE : 0.0D;
                double dy = side == 3 ? EDGE : side == 4 ? -EDGE : 0.0D;
                Vec3 target = new Vec3(point.x + dx, point.y + dy, z + 0.5D);
                BlockHitResult hit = minecraft.level.clip(new ClipContext(eye, target, ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY,
                    CollisionContext.empty()));
                if (hit.getType() != HitResult.Type.BLOCK || hit.getBlockPos().getZ() != z || throughAperture(eye, target)) {
                    return false;
                }
            }
            return true;
        }

        private boolean throughAperture(Vec3 from, Vec3 to) {
            for (double plane = apertureZ; plane <= apertureZ + 1.0D; plane += 0.5D) {
                if ((from.z - plane) * (to.z - plane) > 0.0D || from.z == to.z) {
                    continue;
                }
                double t = (plane - from.z) / (to.z - from.z);
                double x = from.x + (to.x - from.x) * t;
                double y = from.y + (to.y - from.y) * t;
                if (x >= apertureMinX - APERTURE_MARGIN && x <= apertureMaxX + 1.0D + APERTURE_MARGIN && y >= apertureMinY - APERTURE_MARGIN
                    && y <= apertureMaxY + 1.0D + APERTURE_MARGIN) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final class WallProbe implements FrameReadbackTap.Probe {
        private static final Vec3 FRAME_CENTER = new Vec3(NetherCrossingScene.FRAME.getX() + 1.0D, NetherCrossingScene.FRAME.getY() + 1.5D,
            NetherCrossingScene.FRAME.getZ() + 0.5D);
        private final List<Vec3> wall = new ArrayList<>();
        private final NetherWall netherWall;
        private ViewGeometry.Mapping outbound;
        private ViewGeometry.Mapping inbound;

        private WallProbe(NetherWall netherWall) {
            this.netherWall = netherWall;
            for (int x = NetherCrossingScene.WALL_MIN_X + 5; x <= NetherCrossingScene.WALL_MAX_X - 5; x += 2) {
                for (int y = NetherCrossingScene.WALL_MIN_Y + 2; y <= NetherCrossingScene.WALL_MAX_Y - 2; y += 2) {
                    wall.add(new Vec3(x + 0.5D, y + 0.5D, NetherCrossingScene.WALL_Z - 0.02D));
                }
            }
        }

        @Override
        public FrameReadbackTap.Plan plan(Minecraft minecraft) {
            if (minecraft.level == null || minecraft.player == null) {
                return null;
            }
            String dimension = minecraft.level.dimension().identifier().toString();
            Vec3 eye = ViewGeometry.eye(minecraft);
            List<int[]> pixels = new ArrayList<>(wall.size());
            String mode;
            if (dimension.equals(NetherCrossingScene.OVERWORLD)) {
                PortalView view = ViewGeometry.view(minecraft, NetherCrossingScene.NETHER, FRAME_CENTER);
                if (view != null) {
                    outbound = ViewGeometry.Mapping.of(view);
                }
                mode = "direct";
                for (Vec3 point : wall) {
                    int[] pixel = ViewGeometry.screen(minecraft, point);
                    if (pixel != null) {
                        pixels.add(pixel);
                    }
                }
            } else {
                PortalView view = ViewGeometry.view(minecraft, NetherCrossingScene.OVERWORLD, eye);
                if (view != null) {
                    inbound = ViewGeometry.Mapping.of(view);
                }
                ViewGeometry.Mapping mapping = view != null ? inbound : inbound != null ? inbound : outbound == null ? null : outbound.reverse();
                mode = view != null ? "view" : mapping != null ? "missing-view" : "unknown";
                if (mapping != null) {
                    for (Vec3 point : wall) {
                        Vec3 source = ViewGeometry.through(mapping, eye, point);
                        boolean seen = source != null && ViewGeometry.unobstructed(minecraft, mapping, eye, source);
                        int[] pixel = seen ? ViewGeometry.screen(minecraft, source) : null;
                        if (pixel != null) {
                            pixels.add(pixel);
                        }
                    }
                }
            }
            int overworldPoints = pixels.size();
            if (dimension.equals(NetherCrossingScene.NETHER)) {
                netherWall.visible(minecraft, eye, pixels);
            }
            int[] xs = new int[pixels.size()];
            int[] ys = new int[pixels.size()];
            int[] groups = new int[pixels.size()];
            int minX = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int minY = Integer.MAX_VALUE;
            int maxY = Integer.MIN_VALUE;
            for (int index = 0; index < pixels.size(); index++) {
                xs[index] = pixels.get(index)[0];
                ys[index] = pixels.get(index)[1];
                groups[index] = index < overworldPoints ? OVERWORLD_WALL : NETHER_WALL;
                minX = Math.min(minX, xs[index]);
                maxX = Math.max(maxX, xs[index]);
                minY = Math.min(minY, ys[index]);
                maxY = Math.max(maxY, ys[index]);
            }
            StringBuilder views = new StringBuilder();
            WormholesClient wormholes = WormholesClient.instance();
            if (wormholes != null) {
                for (PortalView current : wormholes.portalViews().current()) {
                    views.append(current.kind()).append(':').append(current.source().dimension().identifier().getPath()).append('>')
                        .append(current.destination().dimension().identifier().getPath()).append(',');
                }
            }
            String detail = String.format(Locale.ROOT, "dim=%s eye=%.2f,%.2f,%.2f yaw=%.1f chunks=%d pixels=%d..%d,%d..%d views=%s %s", dimension, eye.x, eye.y,
                eye.z, minecraft.player.getYRot(), minecraft.level.getChunkSource().getLoadedChunksCount(), minX, maxX, minY, maxY, views,
                PortalStencilRenderer.instance().debugLine());
            return new FrameReadbackTap.Plan(mode, xs, ys, groups, 2, detail);
        }
    }
}
