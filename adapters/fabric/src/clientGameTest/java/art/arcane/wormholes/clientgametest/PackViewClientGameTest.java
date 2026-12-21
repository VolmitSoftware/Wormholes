package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.transit.OrientationPolicy;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.FRONT;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.NETHER;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.OTHER;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.OVERWORLD;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.SAME;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.SETTLE_TICKS;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.TILE;
import static art.arcane.wormholes.clientgametest.ViewIntegrityClientGameTest.TIMEOUT_TICKS;

/**
 * Pack-shaded views under a shader pack on Vulkan: each view is a frame of its destination dimension's own pack pipeline
 * with that dimension's shadow pass. The same-dimension view of the {@link ViewIntegrityClientGameTest} scene, read back,
 * must match the destination drawn directly from the mapped camera tile by tile with no tone correction: the pack lit and
 * shadowed it as it lights the place itself. Run by name with a shader pack: gametest.py PackView.
 */
public final class PackViewClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "WORMHOLES_PACK_VIEW";
    /** Mean per-channel difference a tile of the view may show against the direct render. */
    private static final double TILE_TOLERANCE = 16.0D;
    private static final String END = "minecraft:the_end";
    /** A second pair beside the first: a same-dimension view whose exit faces east, and a view into the End. */
    private static final BlockPos ROTATED = new BlockPos(110, 100, 40);
    private static final BlockPos ENDWARD = new BlockPos(114, 100, 40);
    private static final BlockPos ROTATED_DESTINATION = new BlockPos(4300, 100, 4040);
    private static final BlockPos END_DESTINATION = new BlockPos(300, 90, 300);
    private static final ViewIntegrityClientGameTest.Pose SECOND = new ViewIntegrityClientGameTest.Pose(new Vec3(113.5D, 101.62D, 47.0D), 180.0F, 0.0F);
    /**
     * A third view whose destination looks north, with a roof one to four blocks behind the exit plane and above the
     * aperture, inside the stretch a one-sided view streams behind its exit. The pack's sun throws shadows north, so
     * these uncut blocks cast onto the floor the view shows.
     */
    private static final BlockPos SHADOW = new BlockPos(122, 100, 40);
    private static final BlockPos SHADOW_DESTINATION = new BlockPos(4500, 100, 4040);
    private static final ViewIntegrityClientGameTest.Pose THIRD = new ViewIntegrityClientGameTest.Pose(new Vec3(123.5D, 101.62D, 47.0D), 180.0F, 0.0F);
    /** Mean brightness the roof's shadow must take from the floor in the direct render for the scene to judge anything. */
    private static final double SHADOW_FLOOR = 4.0D;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!PackViewTap.supported()) {
            System.out.println("WORMHOLES_PACK_VIEW_SKIPPED pack-shaded views exist on Minecraft 26.4.1 only");
            return;
        }
        ClientViewTestConfig.enable();
        context.runOnClient(client -> PackViewTap.enable(true));
        List<String> failures = new ArrayList<>();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            FabricConnection.of(world).waitForChunksDownload();
            context.waitFor(client -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            ViewIntegrityClientGameTest.options(context);
            ServerPlayer player = world.getServer().computeOnServer(server -> FabricConnection.of(world).getServerPlayer());
            world.getServer().runOnServer(server -> {
                ViewIntegrityClientGameTest.build(server, player);
                buildSecond(server);
            });
            Path output = context.computeOnClient(client -> client.gameDirectory.toPath().resolve("screenshots").resolve("pack-view"));
            LOGGER.info("{} environment path={}", LINE, context.computeOnClient(client -> PortalBackends.decision().describe()));

            ViewIntegrityClientGameTest.place(context, world, FRONT);
            FabricConnection.of(world).waitForChunksRender();
            context.waitTicks(SETTLE_TICKS);
            List<UUID> pairs = new ArrayList<>(world.getServer().computeOnServer(server -> ViewIntegrityClientGameTest.pairs(server, player)));
            context.waitFor(client -> ViewIntegrityClientGameTest.drawn(client, OVERWORLD, SAME)
                && ViewIntegrityClientGameTest.drawn(client, NETHER, OTHER), TIMEOUT_TICKS);
            context.waitTicks(SETTLE_TICKS);
            ViewGeometry.Mapping mapping = context.computeOnClient(client -> ViewGeometry.Mapping.of(
                ViewGeometry.view(client, OVERWORLD, ViewIntegrityClientGameTest.center(SAME))));
            ViewGeometry.Mapping netherMapping = context.computeOnClient(client -> ViewGeometry.Mapping.of(
                ViewGeometry.view(client, NETHER, ViewIntegrityClientGameTest.center(OTHER))));
            FramebufferProbe view = ViewIntegrityClientGameTest.steady(context, FRONT, output.resolve("front-view.png"));
            int[][] aperture = context.computeOnClient(client -> ViewIntegrityClientGameTest.outline(client, SAME));
            int[][] netherAperture = context.computeOnClient(client -> ViewIntegrityClientGameTest.outline(client, OTHER));
            int[][] pillar = context.computeOnClient(ViewIntegrityClientGameTest::pillarOutline);

            pairs.addAll(world.getServer().computeOnServer(server -> secondPairs(server, player)));
            ViewIntegrityClientGameTest.place(context, world, SECOND);
            context.waitFor(client -> ViewIntegrityClientGameTest.drawn(client, OVERWORLD, ROTATED)
                && ViewIntegrityClientGameTest.drawn(client, END, ENDWARD), TIMEOUT_TICKS);
            context.waitTicks(SETTLE_TICKS);
            ViewGeometry.Mapping rotatedMapping = context.computeOnClient(client -> ViewGeometry.Mapping.of(
                ViewGeometry.view(client, OVERWORLD, ViewIntegrityClientGameTest.center(ROTATED))));
            ViewGeometry.Mapping endMapping = context.computeOnClient(client -> ViewGeometry.Mapping.of(
                ViewGeometry.view(client, END, ViewIntegrityClientGameTest.center(ENDWARD))));
            FramebufferProbe second = ViewIntegrityClientGameTest.steady(context, SECOND, output.resolve("second-view.png"));
            int[][] rotatedAperture = context.computeOnClient(client -> ViewIntegrityClientGameTest.outline(client, ROTATED));
            int[][] endAperture = context.computeOnClient(client -> ViewIntegrityClientGameTest.outline(client, ENDWARD));
            String pipelines = context.computeOnClient(client -> PackViewTap.diagnostics());
            LOGGER.info("{} pipelines {}", LINE, pipelines);
            if (pipelines.startsWith("pipelines=0 ")) {
                failures.add("no destination dimension pipeline drew the views: " + pipelines);
            }

            world.getServer().runOnServer(server -> {
                WormholesModRuntime runtime = runtime(server);
                for (UUID id : pairs) {
                    runtime.portals().remove(player, id);
                }
            });
            ViewIntegrityClientGameTest.Pose direct = ViewIntegrityClientGameTest.through(mapping, FRONT);
            ViewIntegrityClientGameTest.place(context, world, direct);
            FabricConnection.of(world).waitForChunksRender();
            context.waitTicks(SETTLE_TICKS * 2);
            FramebufferProbe directFrame = ViewIntegrityClientGameTest.capture(context, direct, output.resolve("front-direct.png"));
            failures.addAll(compare("same", view, directFrame, aperture, pillar));

            ViewIntegrityClientGameTest.Pose netherDirect = ViewIntegrityClientGameTest.through(netherMapping, FRONT);
            placeIn(context, world, Level.NETHER, netherDirect);
            FabricConnection.of(world).waitForChunksRender();
            context.waitTicks(SETTLE_TICKS * 2);
            FramebufferProbe netherFrame = ViewIntegrityClientGameTest.capture(context, netherDirect, output.resolve("front-nether-direct.png"));
            failures.addAll(compare("nether", view, netherFrame, netherAperture, null));

            ViewIntegrityClientGameTest.Pose rotatedDirect = ViewIntegrityClientGameTest.through(rotatedMapping, SECOND);
            placeIn(context, world, Level.OVERWORLD, rotatedDirect);
            FabricConnection.of(world).waitForChunksRender();
            context.waitTicks(SETTLE_TICKS * 2);
            FramebufferProbe rotatedFrame = ViewIntegrityClientGameTest.capture(context, rotatedDirect, output.resolve("second-rotated-direct.png"));
            failures.addAll(compare("rotated", second, rotatedFrame, rotatedAperture, null));

            ViewIntegrityClientGameTest.Pose endDirect = ViewIntegrityClientGameTest.through(endMapping, SECOND);
            placeIn(context, world, Level.END, endDirect);
            FabricConnection.of(world).waitForChunksRender();
            context.waitTicks(SETTLE_TICKS * 2);
            FramebufferProbe endFrame = ViewIntegrityClientGameTest.capture(context, endDirect, output.resolve("second-end-direct.png"));
            failures.addAll(compare("end", second, endFrame, endAperture, null));
            failures.addAll(shadow(context, world, player, output));
        } finally {
            context.runOnClient(client -> PackViewTap.enable(false));
        }
        if (!failures.isEmpty()) {
            throw new AssertionError("pack-shaded views differ from their destinations: " + String.join("; ", failures));
        }
        System.out.println("WORMHOLES_PACK_VIEW_PASS");
    }

    /**
     * The roof's shadow on the floor the third view shows, against the direct render from the mapped camera: both take the
     * same brightness from the floor when the roof comes, so blocks behind the exit plane that the cut leaves whole cast
     * into the view as they cast in the destination.
     */
    private static List<String> shadow(ClientGameTestContext context, TestSingleplayerContext world, ServerPlayer player, Path output) {
        world.getServer().runOnServer(PackViewClientGameTest::buildShadow);
        List<UUID> pair = world.getServer().computeOnServer(server -> shadowPair(server, player));
        ViewIntegrityClientGameTest.place(context, world, THIRD);
        context.waitFor(client -> ViewIntegrityClientGameTest.drawn(client, OVERWORLD, SHADOW), TIMEOUT_TICKS);
        context.waitTicks(SETTLE_TICKS);
        ViewGeometry.Mapping mapping = context.computeOnClient(client -> ViewGeometry.Mapping.of(
            ViewGeometry.view(client, OVERWORLD, ViewIntegrityClientGameTest.center(SHADOW))));
        FramebufferProbe roofView = ViewIntegrityClientGameTest.steady(context, THIRD, output.resolve("shadow-view.png"));
        int[][] aperture = context.computeOnClient(client -> ViewIntegrityClientGameTest.outline(client, SHADOW));
        world.getServer().runOnServer(server -> roof(server, Blocks.AIR.defaultBlockState()));
        context.waitTicks(SETTLE_TICKS);
        FramebufferProbe openView = ViewIntegrityClientGameTest.steady(context, THIRD, output.resolve("shadow-view-open.png"));
        world.getServer().runOnServer(server -> {
            WormholesModRuntime runtime = runtime(server);
            for (UUID id : pair) {
                runtime.portals().remove(player, id);
            }
        });
        ViewIntegrityClientGameTest.Pose direct = ViewIntegrityClientGameTest.through(mapping, THIRD);
        placeIn(context, world, Level.OVERWORLD, direct);
        FabricConnection.of(world).waitForChunksRender();
        context.waitTicks(SETTLE_TICKS * 2);
        FramebufferProbe openDirect = ViewIntegrityClientGameTest.capture(context, direct, output.resolve("shadow-direct-open.png"));
        world.getServer().runOnServer(server -> roof(server, Blocks.STONE.defaultBlockState()));
        context.waitTicks(SETTLE_TICKS * 2);
        FramebufferProbe roofDirect = ViewIntegrityClientGameTest.capture(context, direct, output.resolve("shadow-direct.png"));
        List<String> failures = new ArrayList<>(compare("shadow", roofView, roofDirect, aperture, null));
        double viewDrop = brightness(openView, aperture) - brightness(roofView, aperture);
        double directDrop = brightness(openDirect, aperture) - brightness(roofDirect, aperture);
        LOGGER.info(String.format(Locale.ROOT, "%s shadow behind the exit plane: roof takes %.1f from the view and %.1f from the direct render",
            LINE, viewDrop, directDrop));
        if (directDrop < SHADOW_FLOOR) {
            failures.add(String.format(Locale.ROOT, "the roof casts no shadow into the direct render (%.1f), so the shadow scene judges nothing", directDrop));
        } else if (Math.abs(viewDrop - directDrop) > Math.max(3.0D, directDrop * 0.25D)) {
            failures.add(String.format(Locale.ROOT, "blocks behind the exit plane darken the view by %.1f where they darken the destination by %.1f",
                viewDrop, directDrop));
        }
        return failures;
    }

    private static double brightness(FramebufferProbe frame, int[][] aperture) {
        double total = 0.0D;
        long count = 0L;
        for (int y = 0; y < frame.height(); y += 2) {
            for (int x = 0; x < frame.width(); x += 2) {
                if (!ViewIntegrityClientGameTest.compared(aperture, null, x, y)) {
                    continue;
                }
                int colour = frame.read(x, y);
                total += ViewIntegrityClientGameTest.channel(colour, 0) + ViewIntegrityClientGameTest.channel(colour, 1)
                    + ViewIntegrityClientGameTest.channel(colour, 2);
                count++;
            }
        }
        return count == 0L ? 0.0D : total / (count * 3.0D);
    }

    /** The shadow view's source wall and its destination: a stone floor out to a concrete wall, under the roof behind the exit. */
    private static void buildShadow(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        ViewIntegrityClientGameTest.fill(overworld, SHADOW.offset(-1, -1, 0), SHADOW.offset(3, 3, 0), Blocks.OBSIDIAN.defaultBlockState());
        ViewIntegrityClientGameTest.fill(overworld, SHADOW, SHADOW.offset(2, 2, 0), Blocks.AIR.defaultBlockState());
        ViewIntegrityClientGameTest.forceload(server, OVERWORLD, SHADOW_DESTINATION.offset(-12, 0, -16), SHADOW_DESTINATION.offset(12, 0, 14));
        ViewIntegrityClientGameTest.fill(overworld, SHADOW_DESTINATION.offset(-8, -2, -14), SHADOW_DESTINATION.offset(10, 12, 12),
            Blocks.AIR.defaultBlockState());
        ViewIntegrityClientGameTest.fill(overworld, SHADOW_DESTINATION.offset(-8, -1, -14), SHADOW_DESTINATION.offset(10, -1, 12),
            Blocks.STONE.defaultBlockState());
        DyeColor[] colours = {DyeColor.ORANGE, DyeColor.CYAN, DyeColor.WHITE, DyeColor.GREEN};
        for (int x = -8; x <= 10; x++) {
            for (int y = 0; y <= 9; y++) {
                overworld.setBlock(SHADOW_DESTINATION.offset(x, y, -10),
                    MinecraftDyedItems.concreteBlock(colours[Math.floorMod(x + 2 * y, colours.length)]).defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        roof(server, Blocks.STONE.defaultBlockState());
    }

    private static void roof(MinecraftServer server, BlockState state) {
        ViewIntegrityClientGameTest.fill(server.overworld(), SHADOW_DESTINATION.offset(-8, 4, 1), SHADOW_DESTINATION.offset(10, 4, 4), state);
    }

    private static List<UUID> shadowPair(MinecraftServer server, ServerPlayer player) {
        WormholesModRuntime runtime = runtime(server);
        ServerLevel overworld = server.overworld();
        MinecraftPortal source = portal(runtime, player, overworld, NativeClientViewAssertions.cells(SHADOW), new Vec3(0.0D, 0.0D, -1.0D));
        MinecraftPortal exit = portal(runtime, player, overworld, NativeClientViewAssertions.cells(SHADOW_DESTINATION), new Vec3(0.0D, 0.0D, -1.0D));
        if (!runtime.portals().link(player, source.getId(), exit.getId())) {
            throw new AssertionError("portal link rejected");
        }
        return List.of(source.getId(), exit.getId());
    }

    /** A second obsidian wall east of the first with the rotated and End sources, and their destinations. */
    private static void buildSecond(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        ServerLevel end = server.getLevel(Level.END);
        ViewIntegrityClientGameTest.fill(overworld, ROTATED.offset(-1, -1, 0), ROTATED.offset(7, 3, 0), Blocks.OBSIDIAN.defaultBlockState());
        ViewIntegrityClientGameTest.fill(overworld, ROTATED, ROTATED.offset(2, 2, 0), Blocks.AIR.defaultBlockState());
        ViewIntegrityClientGameTest.fill(overworld, ENDWARD, ENDWARD.offset(2, 2, 0), Blocks.AIR.defaultBlockState());
        ViewIntegrityClientGameTest.forceload(server, OVERWORLD, ROTATED_DESTINATION.offset(-12, 0, -12), ROTATED_DESTINATION.offset(12, 0, 18));
        ViewIntegrityClientGameTest.fill(overworld, ROTATED_DESTINATION.offset(-4, -5, -10), ROTATED_DESTINATION.offset(8, 9, 16),
            Blocks.AIR.defaultBlockState());
        DyeColor[] colours = {DyeColor.LIME, DyeColor.PURPLE, DyeColor.LIGHT_BLUE, DyeColor.BROWN};
        for (int z = -10; z <= 16; z++) {
            for (int y = -5; y <= 9; y++) {
                overworld.setBlock(ROTATED_DESTINATION.offset(4, y, z),
                    MinecraftDyedItems.concreteBlock(colours[Math.floorMod(z + 2 * y, colours.length)]).defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        ViewIntegrityClientGameTest.fill(overworld, ROTATED_DESTINATION.offset(-4, -5, -10), ROTATED_DESTINATION.offset(3, -5, 16),
            Blocks.STONE.defaultBlockState());
        ViewIntegrityClientGameTest.forceload(server, END, END_DESTINATION.offset(-12, 0, -12), END_DESTINATION.offset(18, 0, 12));
        ViewIntegrityClientGameTest.fill(end, END_DESTINATION.offset(-10, -6, -8), END_DESTINATION.offset(16, 10, 8), Blocks.AIR.defaultBlockState());
        ViewIntegrityClientGameTest.destination(end, END_DESTINATION, new DyeColor[] {DyeColor.MAGENTA, DyeColor.YELLOW, DyeColor.GRAY, DyeColor.PINK});
    }

    private static List<UUID> secondPairs(MinecraftServer server, ServerPlayer player) {
        WormholesModRuntime runtime = runtime(server);
        ServerLevel overworld = server.overworld();
        List<BlockPos> eastCells = new ArrayList<>(9);
        for (int z = 0; z < 3; z++) {
            for (int y = 0; y < 3; y++) {
                eastCells.add(ROTATED_DESTINATION.offset(0, y, z));
            }
        }
        MinecraftPortal rotated = portal(runtime, player, overworld, NativeClientViewAssertions.cells(ROTATED), new Vec3(0.0D, 0.0D, -1.0D));
        MinecraftPortal rotatedExit = portal(runtime, player, overworld, eastCells, new Vec3(1.0D, 0.0D, 0.0D));
        MinecraftPortal endward = portal(runtime, player, overworld, NativeClientViewAssertions.cells(ENDWARD), new Vec3(0.0D, 0.0D, -1.0D));
        MinecraftPortal endExit = portal(runtime, player, server.getLevel(Level.END), NativeClientViewAssertions.cells(END_DESTINATION),
            new Vec3(0.0D, 0.0D, -1.0D));
        if (!runtime.portals().link(player, rotated.getId(), rotatedExit.getId()) || !runtime.portals().link(player, endward.getId(), endExit.getId())) {
            throw new AssertionError("portal link rejected");
        }
        return List.of(rotated.getId(), rotatedExit.getId(), endward.getId(), endExit.getId());
    }

    private static MinecraftPortal portal(WormholesModRuntime runtime, ServerPlayer player, ServerLevel level, List<BlockPos> cells, Vec3 facing) {
        MinecraftPortal portal = runtime.portals().create(player.getUUID(), level, cells, PortalType.PORTAL, facing);
        if (portal == null) {
            throw new AssertionError("portal creation rejected at " + cells.getFirst());
        }
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        portal.setOrientation(OrientationPolicy.FRAME);
        runtime.portals().save(portal);
        return portal;
    }

    private static void placeIn(ClientGameTestContext context, TestSingleplayerContext world, ResourceKey<Level> dimension,
                                ViewIntegrityClientGameTest.Pose pose) {
        world.getServer().runOnServer(server -> FabricConnection.of(world).getServerPlayer().teleportTo(server.getLevel(dimension), pose.eye().x,
            pose.eye().y - ViewIntegrityClientGameTest.EYE_HEIGHT, pose.eye().z, Set.of(), pose.yaw(), pose.pitch(), false));
        context.waitFor(client -> client.level != null && client.level.dimension() == dimension && client.player != null
            && client.player.position().distanceTo(pose.eye().subtract(0.0D, ViewIntegrityClientGameTest.EYE_HEIGHT, 0.0D)) < 0.05D,
            TIMEOUT_TICKS);
        context.runOnClient(client -> ViewIntegrityClientGameTest.apply(client, pose));
        context.getInput().lookAt(pose.yaw(), pose.pitch());
    }

    /** Tile by tile mean per-channel difference between the view and the direct render, with no tone correction. */
    private static List<String> compare(String name, FramebufferProbe view, FramebufferProbe direct, int[][] aperture, int[][] pillar) {
        double worst = 0.0D;
        int worstX = -1;
        int worstY = -1;
        int tiles = 0;
        double total = 0.0D;
        int[] signed = new int[3];
        long samples = 0L;
        for (int tileY = 0; tileY + TILE <= view.height(); tileY += TILE) {
            for (int tileX = 0; tileX + TILE <= view.width(); tileX += TILE) {
                double difference = 0.0D;
                int count = 0;
                for (int y = tileY; y < tileY + TILE; y += 2) {
                    for (int x = tileX; x < tileX + TILE; x += 2) {
                        if (!ViewIntegrityClientGameTest.compared(aperture, pillar, x, y)) {
                            continue;
                        }
                        int seen = view.read(x, y);
                        int expected = direct.read(x, y);
                        for (int channel = 0; channel < 3; channel++) {
                            int delta = ViewIntegrityClientGameTest.channel(seen, channel) - ViewIntegrityClientGameTest.channel(expected, channel);
                            difference += Math.abs(delta);
                            signed[channel] += delta;
                        }
                        count++;
                    }
                }
                if (count * 4 < (TILE / 2) * (TILE / 2) * 3) {
                    continue;
                }
                tiles++;
                samples += count;
                total += difference;
                double mean = difference / (count * 3.0D);
                if (mean > worst) {
                    worst = mean;
                    worstX = tileX;
                    worstY = tileY;
                }
            }
        }
        double[][] tone = ViewIntegrityClientGameTest.tone(view, direct, aperture, pillar);
        double divisor = Math.max(1L, samples);
        LOGGER.info(String.format(Locale.ROOT, "%s compare view=%s tiles=%d worstTile=%.1f at %d,%d mean=%.2f bias r=%+.1f g=%+.1f b=%+.1f"
                + " fit r=%.2fx%+.1f g=%.2fx%+.1f b=%.2fx%+.1f", LINE, name, tiles, worst, worstX, worstY, total / (divisor * 3.0D),
            signed[0] / divisor, signed[1] / divisor, signed[2] / divisor, tone[0][0], tone[0][1], tone[1][0], tone[1][1], tone[2][0], tone[2][1]));
        List<String> failures = new ArrayList<>();
        if (tiles == 0) {
            failures.add("the " + name + " aperture covers no whole tile on screen");
        } else if (worst > TILE_TOLERANCE) {
            failures.add(String.format(Locale.ROOT, "the %s view differs from the direct render by %.1f per channel in the tile at %d,%d (tolerance %.1f)",
                name, worst, worstX, worstY, TILE_TOLERANCE));
        }
        return failures;
    }
}
