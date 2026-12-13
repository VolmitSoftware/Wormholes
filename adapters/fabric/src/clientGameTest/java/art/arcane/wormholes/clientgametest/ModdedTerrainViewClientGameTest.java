package art.arcane.wormholes.clientgametest;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.render.RenderPathDecision;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.PortalCutStats;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.transit.OrientationPolicy;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;
import static art.arcane.wormholes.clientgametest.SeamlessScenario.assertTrue;

/**
 * Terrain seen through a portal view against the same terrain drawn directly, with whatever block model mods the run
 * installs (BetterGrassify full grass, Continuity connected textures, MoreCulling leaves culling). One linked pair shows
 * grass, glass, bookshelves, sandstone, a 3x3 glass wall, a 3x3x3 leaf cube, grass on both sides of a biome border and
 * two concrete controls in front of a magenta backdrop: every frame of a static, a moving and a crossing camera is read
 * back, the grass faces must never show the backdrop and their colour must not step from one frame to the next, and
 * fixed poses captured through the view must match the same poses captured directly once the portals are gone. While
 * that pair is the only one in sight, its plane cuts no block, so no cap may be built or queued. Two more pairs, one
 * straight and one turned a quarter turn, have stone, a slab, grass, stairs, glass, sandstone and contained water inside
 * their destination aperture, cut by the destination plane, in a magenta box: from straight on and from both sides, no
 * backdrop or sky may show through a cut face on any view path, and the cut face must take the colour of the block face
 * it stands for, as drawn directly. Run by name: gametest.py ModdedTerrainView, with the mods under test passed as
 * {@code --mod}.
 */
public final class ModdedTerrainViewClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "WORMHOLES_MODDED_VIEW";
    private static final String OVERWORLD = "minecraft:overworld";
    /** Draws the views through destination dimension pack pipelines instead of the default shaded path. */
    private static final boolean PACK_VIEWS = Boolean.getBoolean("wormholes.test.packViews");
    private static final List<String> CONTINUITY_PACKS = List.of("continuity:default", "continuity:glass_pane_culling_fix");
    private static final int TIMEOUT_TICKS = 1200;
    private static final int SETTLE_TICKS = 60;
    private static final int STATIC_FRAMES = 40;
    private static final int MOVE_FRAMES = 120;
    private static final int AFTER_CROSS_FRAMES = 40;
    private static final int POSES = 8;
    private static final int POSE_ATTEMPTS = 3;
    private static final double EYE_HEIGHT = 1.62D;
    private static final double SWAY_BLOCKS = 1.0D;
    private static final double SWAY_YAW = 8.0D;
    private static final int GRID = 16;
    private static final double INSET = 0.0D;
    private static final double BLINK = 0.25D;
    private static final double CONTROL_FLOOR = 2.0D;
    /**
     * Yaw of the walk through the view pair, turned toward the grass faces so they stay on screen past the exit plane, where
     * straight ahead would leave them at the screen edge.
     */
    private static final float CROSSING_YAW = 165.0F;
    /** Largest share of one grass face's samples that may change class from one frame to the next. */
    private static final double HANDBACK_STEP = 0.10D;
    /** Per channel slack around the directly drawn face's range that a cut face's mean colour may sit in. */
    private static final double CAP_COLOUR_SLACK = 6.0D;
    /** Ticks between two direct frames of one pose, to measure how much the direct render changes on its own. */
    private static final int DRIFT_TICKS = 40;
    /**
     * Direct frames of one pose taken {@link #DRIFT_TICKS} apart to measure that drift: an animated material (a pack's waving
     * leaves) differs between two of them by anything from a third to all of its full swing, so one pair understates it.
     */
    private static final int DRIFT_CAPTURES = 3;
    private static final int DRIFT_POSE = -1;
    private static final double HOLLOW_LIMIT = 0.05D;
    private static final int IMAGE_LIMIT = 24;
    private static final BlockPos VIEW_SOURCE = new BlockPos(0, 100, 40);
    private static final BlockPos VIEW_DESTINATION = new BlockPos(4096, 100, 4096);
    private static final int VIEW_WIDTH = 13;
    private static final int VIEW_HEIGHT = 4;
    private static final Vec3 VIEW_EYE = new Vec3(6.5D, 101.62D, 48.0D);
    /** Offset of the biome border from the view destination, a multiple of four so it lies on a biome cell edge. */
    private static final int BIOME_BORDER = 12;
    private static final int CUT_WIDTH = 7;
    private static final int CUT_HEIGHT = 4;
    private static final List<String> CUT_POSES = List.of("center", "left", "right");
    private static final CutPair STRAIGHT = new CutPair("cut", new BlockPos(200, 100, 40), new BlockPos(4696, 100, 4096), Direction.NORTH,
        new Pose(new Vec3(4699.5D, 101.62D, 4100.0D), 180.0F, 12.0F));
    private static final CutPair TURNED = new CutPair("turned", new BlockPos(300, 100, 40), new BlockPos(4896, 100, 4096), Direction.EAST,
        new Pose(new Vec3(4892.0D, 101.62D, 4099.5D), -90.0F, 12.0F));
    private static final int BACKDROP = 0;
    private static final int SKY = 1;
    private static final int GREEN = 2;
    private static final int BROWN = 3;
    private static final int OTHER = 4;
    private static final int CLASSES = 5;

    /** A block face under test: {@code front} is the face that looks at the viewer. */
    private record Face(String name, String material, BlockPos block, boolean control, boolean opaque, double top, Direction front) {
        /** Water reads as sky to the classifier, so only the backdrop counts as seeing through it. */
        private boolean blue() {
            return material.equals("water");
        }

        private Face(String name, String material, BlockPos block, boolean control, boolean opaque, double top) {
            this(name, material, block, control, opaque, top, Direction.SOUTH);
        }

        /** Where the front face lies along its axis, a hair in front of it. */
        private double frontDepth() {
            return front == Direction.SOUTH ? block.getZ() + 1.0D + 0.002D : block.getX() - 0.002D;
        }
    }

    /**
     * A linked pair whose destination plane cuts blocks: the exit faces {@code exit}, so its content lies on that side of
     * the plane, and {@code reference} looks at the cut blocks' fronts once the pair is gone.
     */
    private record CutPair(String label, BlockPos source, BlockPos destination, Direction exit, Pose reference) {
        private List<Vec3> eyes() {
            return List.of(new Vec3(source.getX() + 3.5D, 101.62D, source.getZ() + 4.0D), new Vec3(source.getX() - 1.0D, 101.62D, source.getZ() + 3.5D),
                new Vec3(source.getX() + 8.0D, 101.62D, source.getZ() + 3.5D));
        }

        /** The cell {@code along} cells along the aperture's width and {@code up} cells up from the exit's first cell. */
        private BlockPos cell(int along, int up) {
            return exit.getAxis() == Direction.Axis.Z ? destination.offset(along, up, 0) : destination.offset(0, up, along);
        }

        /** The cell {@code depth} cells into the content side of {@code cell}. */
        private BlockPos into(BlockPos cell, int depth) {
            return cell.relative(exit, depth);
        }

        /** Blocks wholly on the near side of the exit plane, in front of two cut faces; no view may draw them. */
        private List<BlockPos> nearMarkers() {
            return List.of(into(cell(0, 0), -1), into(cell(3, 1), -1));
        }

        private List<Face> faces() {
            Direction front = exit.getOpposite();
            return List.of(
                new Face(label + "-stone", "stone", cell(0, 0), false, true, 1.0D, front),
                new Face(label + "-slab", "stone_slab", cell(2, 0), false, true, 0.5D, front),
                new Face(label + "-grass", "grass", cell(4, 0), false, true, 1.0D, front),
                new Face(label + "-stairs", "stone_stairs", cell(6, 0), false, true, 0.5D, front),
                new Face(label + "-glass", "glass", cell(1, 1), false, false, 1.0D, front),
                new Face(label + "-sandstone", "sandstone", cell(3, 1), false, true, 1.0D, front),
                new Face(label + "-water", "water", cell(5, 1), false, true, 0.85D, front));
        }
    }

    private record Pose(Vec3 eye, float yaw, float pitch) {
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        boolean hidden = context.computeOnClient(minecraft -> ClientGui.hudHidden(minecraft));
        String packs = enableContinuityPacks(context);
        ClientViewTestConfig.enableSeamless(true);
        boolean packViews = PACK_VIEWS && PackViewTap.supported();
        if (packViews) {
            context.runOnClient(minecraft -> PackViewTap.enable(true));
        }
        List<String> failures = new ArrayList<>();
        MetalAdaptation adaptation = MetalAdaptation.off();
        try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
            FabricConnection connection = FabricConnection.of(world);
            FabricSeamlessClient client = new FabricSeamlessClient(context, connection);
            SeamlessScenario.join(client);
            SeamlessScenario.assertSeamlessNegotiated(client);
            options(context);
            ServerPlayer player = world.getServer().computeOnServer(server -> connection.getServerPlayer());
            List<UUID> viewPair = world.getServer().computeOnServer(server -> buildViewScene(server, player));
            Path output = context.computeOnClient(minecraft -> minecraft.gameDirectory.toPath().resolve("screenshots").resolve("modded-terrain-view"));
            String environment = context.computeOnClient(minecraft -> {
                RenderPathDecision decision = PortalBackends.decision();
                return "backend=" + ClientRenderAccess.backendName() + " sodium=" + FabricLoader.getInstance().isModLoaded("sodium") + " bettergrass="
                    + FabricLoader.getInstance().isModLoaded("bettergrass") + " continuity=" + FabricLoader.getInstance().isModLoaded("continuity")
                    + " moreculling=" + FabricLoader.getInstance().isModLoaded("moreculling") + " packs=" + packs + " path=" + decision.describe() + " packViews=" + packViews;
            });
            LOGGER.info("{} environment {}", LINE, environment);
            List<Face> faces = viewFaces();
            place(client, world, pose(VIEW_EYE, 180.0F, 0.0F));
            client.waitForChunksRender();
            awaitView(client, VIEW_SOURCE);
            client.waitTicks(SETTLE_TICKS);
            ViewGeometry.Mapping mapping = context.computeOnClient(minecraft -> ViewGeometry.Mapping.of(ViewGeometry.view(minecraft, OVERWORLD, center(VIEW_SOURCE))));
            List<Pose> poses = new ArrayList<>(POSES);
            for (int step = 0; step < POSES; step++) {
                poses.add(swayed(step * (MOVE_FRAMES / POSES)));
            }
            List<FramebufferProbe> viewFrames = new ArrayList<>(POSES);
            List<int[][]> viewPixels = new ArrayList<>(POSES);
            long[] capsBefore = context.computeOnClient(minecraft -> new long[] {PortalCutStats.builds(), PortalCutStats.queued()});
            for (int index = 0; index < poses.size(); index++) {
                Pose pose = poses.get(index);
                FramebufferProbe frame = capture(context, client, pose, output.resolve("view-pose" + index + ".png"));
                viewFrames.add(frame);
                viewPixels.add(context.computeOnClient(minecraft -> facePixels(minecraft, faces, mapping)));
            }
            long[] capsAfter = context.computeOnClient(minecraft -> new long[] {PortalCutStats.builds(), PortalCutStats.queued()});
            LOGGER.info("{} caps with nothing cut builds={} queued={}", LINE, capsAfter[0] - capsBefore[0], capsAfter[1] - capsBefore[1]);
            if (capsAfter[0] != capsBefore[0] || capsAfter[1] != capsBefore[1]) {
                failures.add("a view whose plane cuts no block built " + (capsAfter[0] - capsBefore[0]) + " caps and queued "
                    + (capsAfter[1] - capsBefore[1]) + " cap sections");
            }
            failures.addAll(blinks(context, client, world, faces, mapping, output));
            for (CutPair pair : List.of(STRAIGHT, TURNED)) {
                world.getServer().runOnServer(server -> buildCutScene(server, pair));
                List<double[]> reference = cutReference(context, client, world, output, pair);
                List<UUID> cutPair = world.getServer().computeOnServer(server -> armCutScene(server, player, pair));
                failures.addAll(cuts(context, client, world, output, pair, player, cutPair, reference));
            }
            world.getServer().runOnServer(server -> {
                WormholesModRuntime runtime = runtime(server);
                for (UUID id : viewPair) {
                    runtime.portals().remove(player, id);
                }
            });
            client.waitFor(minecraft -> viewAt(minecraft, VIEW_SOURCE) == null, TIMEOUT_TICKS);
            Pose direct = pose(mapping.destination(poses.getFirst().eye()), poses.getFirst().yaw(), poses.getFirst().pitch());
            place(client, world, direct);
            client.waitForChunksRender();
            client.waitTicks(SETTLE_TICKS);
            List<double[]> totals = new ArrayList<>();
            FramebufferProbe firstDirect = null;
            int[][] firstDirectPixels = null;
            for (int index = 0; index < poses.size(); index++) {
                Pose pose = poses.get(index);
                Pose equivalent = pose(mapping.destination(pose.eye()), pose.yaw(), pose.pitch());
                FramebufferProbe frame = capture(context, client, equivalent, output.resolve("direct-pose" + index + ".png"));
                int[][] pixels = context.computeOnClient(minecraft -> facePixels(minecraft, faces, null));
                totals.add(compare(faces, viewFrames.get(index), viewPixels.get(index), frame, pixels, index));
                if (index == 0) {
                    firstDirect = frame;
                    firstDirectPixels = pixels;
                }
            }
            Pose first = poses.getFirst();
            double[] drift = new double[faces.size()];
            for (int capture = 0; capture < DRIFT_CAPTURES; capture++) {
                client.waitTicks(DRIFT_TICKS);
                FramebufferProbe later = capture(context, client, pose(mapping.destination(first.eye()), first.yaw(), first.pitch()),
                    output.resolve("direct-pose0-later" + capture + ".png"));
                int[][] laterPixels = context.computeOnClient(minecraft -> facePixels(minecraft, faces, null));
                double[] differences = compare(faces, firstDirect, firstDirectPixels, later, laterPixels, DRIFT_POSE);
                for (int index = 0; index < faces.size(); index++) {
                    drift[index] = Math.max(drift[index], differences[index]);
                }
            }
            failures.addAll(judge(faces, totals, drift));
            world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "forceload remove all"));
        } finally {
            adaptation.restore();
            if (packViews) {
                context.runOnClient(minecraft -> PackViewTap.enable(false));
            }
            context.runOnClient(minecraft -> {
                if (ClientGui.hudHidden(minecraft) != hidden) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            context.restoreDefaultGameOptions();
        }
        assertTrue(failures.isEmpty(), "portal views drew terrain differently from the direct render: " + String.join("; ", failures));
    }

    private static String enableContinuityPacks(ClientGameTestContext context) {
        AtomicReference<CompletableFuture<Void>> reload = new AtomicReference<>();
        String selected = context.computeOnClient(minecraft -> {
            PackRepository repository = minecraft.getResourcePackRepository();
            Collection<String> ids = new ArrayList<>(repository.getSelectedIds());
            boolean changed = false;
            for (String pack : CONTINUITY_PACKS) {
                if (repository.isAvailable(pack) && !ids.contains(pack)) {
                    ids.add(pack);
                    changed = true;
                }
            }
            if (changed) {
                repository.setSelected(ids);
                minecraft.options.resourcePacks.clear();
                minecraft.options.resourcePacks.addAll(repository.getSelectedIds());
                reload.set(minecraft.reloadResourcePacks());
            }
            return String.join(",", repository.getSelectedIds());
        });
        if (reload.get() != null) {
            context.waitFor(minecraft -> reload.get().isDone(), TIMEOUT_TICKS);
        }
        return selected;
    }

    private static void options(ClientGameTestContext context) {
        context.runOnClient(minecraft -> {
            minecraft.options.setCameraType(CameraType.FIRST_PERSON);
            minecraft.options.fov().set(70);
            minecraft.options.bobView().set(false);
            minecraft.options.fovEffectScale().set(0.0D);
            minecraft.options.particles().set(ParticleStatus.MINIMAL);
            minecraft.options.cloudStatus().set(CloudStatus.OFF);
            if (!ClientGui.hudHidden(minecraft)) {
                ClientGui.toggleHud(minecraft);
            }
            ClientGui.clearToasts(minecraft);
        });
    }

    private static List<UUID> buildViewScene(MinecraftServer server, ServerPlayer player) {
        ServerLevel level = server.overworld();
        level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().mayfly = true;
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
        fill(level, VIEW_SOURCE.offset(-6, -1, 0), VIEW_SOURCE.offset(18, -1, 16), Blocks.STONE.defaultBlockState());
        BlockPos d = VIEW_DESTINATION;
        forceload(server, d.offset(-8, 0, -12), d.offset(20, 0, 4));
        fillBiome(server, d.offset(-8, -4, -12), d.offset(BIOME_BORDER - 1, 11, 4), "minecraft:plains");
        fillBiome(server, d.offset(BIOME_BORDER, -4, -12), d.offset(20, 11, 4), "minecraft:swamp");
        fill(level, d.offset(-6, -1, -10), d.offset(18, 8, 2), Blocks.AIR.defaultBlockState());
        fill(level, d.offset(-6, -1, -9), d.offset(18, -1, -1), Blocks.STONE.defaultBlockState());
        fill(level, d.offset(-6, -1, -9), d.offset(18, 7, -9), backdrop());
        fill(level, d.offset(5, 0, -4), d.offset(7, 2, -4), material("glass"));
        fill(level, d.offset(8, 0, -6), d.offset(10, 2, -4), material("leaves"));
        for (Face face : viewFaces()) {
            level.setBlock(face.block(), material(face.material()), Block.UPDATE_CLIENTS);
        }
        return pair(runtime(server), player, level, VIEW_SOURCE, d, Direction.NORTH, VIEW_WIDTH, VIEW_HEIGHT);
    }

    private static void buildCutScene(MinecraftServer server, CutPair pair) {
        ServerLevel level = server.overworld();
        BlockPos source = pair.source();
        fill(level, source.offset(-6, -1, 0), source.offset(12, -1, 14), Blocks.STONE.defaultBlockState());
        forceload(server, pair.into(pair.cell(-8, 0), -8), pair.into(pair.cell(14, 0), 8));
        fill(level, pair.into(pair.cell(-4, -3), -2), pair.into(pair.cell(10, 6), 4), Blocks.AIR.defaultBlockState());
        fill(level, pair.into(pair.cell(-3, -2), 2), pair.into(pair.cell(9, 5), 2), backdrop());
        fill(level, pair.into(pair.cell(-3, -2), -1), pair.into(pair.cell(9, -2), 2), backdrop());
        fill(level, pair.into(pair.cell(-3, -2), -1), pair.into(pair.cell(-3, 5), 2), backdrop());
        fill(level, pair.into(pair.cell(9, -2), -1), pair.into(pair.cell(9, 5), 2), backdrop());
        BlockPos water = pair.cell(5, 1);
        for (BlockPos wall : List.of(pair.cell(4, 1), pair.cell(6, 1), pair.cell(5, 0), pair.into(water, 1))) {
            level.setBlock(wall, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        level.setBlock(pair.into(water, -1), Blocks.BARRIER.defaultBlockState(), Block.UPDATE_CLIENTS);
        for (Face face : pair.faces()) {
            level.setBlock(face.block(), material(face.material()), Block.UPDATE_CLIENTS);
        }
    }

    /** The pair and the near markers go in after the reference capture: lifting a marker later leaves stale client light where it stood. */
    private static List<UUID> armCutScene(MinecraftServer server, ServerPlayer player, CutPair pair) {
        ServerLevel level = server.overworld();
        for (BlockPos marker : pair.nearMarkers()) {
            level.setBlock(marker, MinecraftDyedItems.concreteBlock(DyeColor.RED).defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        return pair(runtime(server), player, level, pair.source(), pair.destination(), pair.exit(), CUT_WIDTH, CUT_HEIGHT);
    }

    private static List<UUID> pair(WormholesModRuntime runtime, ServerPlayer player, ServerLevel level, BlockPos source, BlockPos destination,
                                   Direction exit, int width, int height) {
        MinecraftPortal entry = portal(runtime, player, level, source, Direction.NORTH, width, height);
        MinecraftPortal exitPortal = portal(runtime, player, level, destination, exit, width, height);
        assertTrue(runtime.portals().link(player, entry.getId(), exitPortal.getId()), "link rejected at " + source);
        return List.of(entry.getId(), exitPortal.getId());
    }

    private static MinecraftPortal portal(WormholesModRuntime runtime, ServerPlayer player, ServerLevel level, BlockPos min, Direction normal,
                                          int width, int height) {
        List<BlockPos> cells = new ArrayList<>(width * height);
        for (int along = 0; along < width; along++) {
            for (int y = 0; y < height; y++) {
                cells.add(normal.getAxis() == Direction.Axis.Z ? min.offset(along, y, 0) : min.offset(0, y, along));
            }
        }
        MinecraftPortal portal = runtime.portals().create(player.getUUID(), level, cells, PortalType.PORTAL,
            new Vec3(normal.getStepX(), normal.getStepY(), normal.getStepZ()));
        assertTrue(portal != null, "portal creation rejected at " + min);
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        portal.setOrientation(OrientationPolicy.FRAME);
        runtime.portals().save(portal);
        return portal;
    }

    private static List<Face> viewFaces() {
        BlockPos row = VIEW_DESTINATION.offset(0, 0, -4);
        return List.of(
            new Face("grass-0-0", "grass", row.offset(0, 0, 0), false, true, 1.0D),
            new Face("grass-1-0", "grass", row.offset(1, 0, 0), false, true, 1.0D),
            new Face("control-gray", "light_gray_concrete", row.offset(2, 0, 0), true, true, 1.0D),
            new Face("bookshelf-3-0", "bookshelf", row.offset(3, 0, 0), false, true, 1.0D),
            new Face("bookshelf-4-0", "bookshelf", row.offset(4, 0, 0), false, true, 1.0D),
            new Face("glass-0-1", "glass", row.offset(0, 1, 0), false, false, 1.0D),
            new Face("glass-1-1", "glass", row.offset(1, 1, 0), false, false, 1.0D),
            new Face("control-white", "white_concrete", row.offset(2, 1, 0), true, true, 1.0D),
            new Face("sandstone-3-1", "sandstone", row.offset(3, 1, 0), false, true, 1.0D),
            new Face("sandstone-4-1", "sandstone", row.offset(4, 1, 0), false, true, 1.0D),
            new Face("glass-0-2", "glass", row.offset(0, 2, 0), false, false, 1.0D),
            new Face("glass-1-2", "glass", row.offset(1, 2, 0), false, false, 1.0D),
            new Face("grass-2-2", "grass", row.offset(2, 2, 0), false, true, 1.0D),
            new Face("sandstone-3-2", "sandstone", row.offset(3, 2, 0), false, true, 1.0D),
            new Face("sandstone-4-2", "sandstone", row.offset(4, 2, 0), false, true, 1.0D),
            new Face("glasswall-corner", "glass", row.offset(5, 0, 0), false, false, 1.0D),
            new Face("glasswall-centre", "glass", row.offset(6, 1, 0), false, false, 1.0D),
            new Face("leaves-centre", "leaves", row.offset(9, 1, 0), false, false, 1.0D),
            new Face("border-grass-west", "grass", row.offset(BIOME_BORDER - 1, 0, 0), false, true, 1.0D),
            new Face("border-grass-east", "grass", row.offset(BIOME_BORDER, 0, 0), false, true, 1.0D));
    }

    private static BlockState material(String name) {
        return switch (name) {
            case "grass" -> Blocks.GRASS_BLOCK.defaultBlockState();
            case "light_gray_concrete" -> MinecraftDyedItems.concreteBlock(DyeColor.LIGHT_GRAY).defaultBlockState();
            case "white_concrete" -> MinecraftDyedItems.concreteBlock(DyeColor.WHITE).defaultBlockState();
            case "bookshelf" -> Blocks.BOOKSHELF.defaultBlockState();
            case "glass" -> Blocks.GLASS.defaultBlockState();
            case "sandstone" -> Blocks.SANDSTONE.defaultBlockState();
            case "stone" -> Blocks.STONE.defaultBlockState();
            case "stone_slab" -> Blocks.STONE_SLAB.defaultBlockState();
            case "stone_stairs" -> Blocks.STONE_STAIRS.defaultBlockState();
            case "leaves" -> Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
            case "water" -> Blocks.WATER.defaultBlockState();
            default -> throw new IllegalArgumentException(name);
        };
    }

    private static BlockState backdrop() {
        return MinecraftDyedItems.concreteBlock(DyeColor.MAGENTA).defaultBlockState();
    }

    /** The red concrete placed on the near side of a cut pair's exit plane. */
    private static boolean nearMarker(int argb) {
        int red = argb >> 16 & 0xFF;
        return red > (argb >> 8 & 0xFF) + 60 && red > (argb & 0xFF) + 60;
    }

    private static int classify(int argb) {
        int red = argb >> 16 & 0xFF;
        int green = argb >> 8 & 0xFF;
        int blue = argb & 0xFF;
        if (red > green + 40 && blue > green + 25) {
            return BACKDROP;
        }
        if (blue > red + 30 && blue > green + 5) {
            return SKY;
        }
        if (green > red + 8 && green > blue + 8) {
            return GREEN;
        }
        if (red > blue + 12 && red + 6 >= green) {
            return BROWN;
        }
        return OTHER;
    }

    /** Texel centres of the face's front, at {@code depth} along the face's axis. */
    private static List<Vec3> samples(Face face, double depth) {
        List<Vec3> points = new ArrayList<>(GRID * GRID);
        for (int column = 0; column < GRID; column++) {
            for (int row = 0; row < GRID; row++) {
                double u = INSET + (1.0D - 2.0D * INSET) * (column + 0.5D) / GRID;
                double v = INSET + (face.top() - 2.0D * INSET) * (row + 0.5D) / GRID;
                points.add(face.front().getAxis() == Direction.Axis.Z ? new Vec3(face.block().getX() + u, face.block().getY() + v, depth)
                    : new Vec3(depth, face.block().getY() + v, face.block().getZ() + u));
            }
        }
        return points;
    }

    /** Front-face sample pixels of every face, through {@code mapping} or directly when it is null; unseen samples are -1. */
    private static int[][] facePixels(Minecraft minecraft, List<Face> faces, ViewGeometry.Mapping mapping) {
        Vec3 eye = ViewGeometry.eye(minecraft);
        int[][] pixels = new int[faces.size()][];
        for (int index = 0; index < faces.size(); index++) {
            Face face = faces.get(index);
            List<Vec3> points = samples(face, face.frontDepth());
            pixels[index] = new int[points.size() * 2];
            for (int point = 0; point < points.size(); point++) {
                Vec3 target = mapping == null ? points.get(point) : ViewGeometry.through(mapping, eye, points.get(point));
                int[] pixel = target == null ? null : ViewGeometry.screen(minecraft, target);
                pixels[index][point * 2] = pixel == null ? -1 : pixel[0];
                pixels[index][point * 2 + 1] = pixel == null ? -1 : pixel[1];
            }
        }
        return pixels;
    }

    private static List<String> blinks(ClientGameTestContext context, FabricSeamlessClient client, TestSingleplayerContext world, List<Face> faces,
                                       ViewGeometry.Mapping mapping, Path output) {
        place(client, world, pose(VIEW_EYE, 180.0F, 0.0F));
        client.waitTicks(4);
        FaceProbe probe = new FaceProbe(faces, mapping);
        FrameReadbackTap.start(probe, ModdedTerrainViewClientGameTest::classify, CLASSES, output.resolve("frames"), new HandbackFrames(faces), IMAGE_LIMIT);
        try {
            context.runOnClient(minecraft -> FrameReadbackTap.phase("static"));
            client.waitTicks(STATIC_FRAMES);
            context.runOnClient(minecraft -> FrameReadbackTap.phase("moving"));
            for (int step = 0; step < MOVE_FRAMES; step++) {
                Pose pose = swayed(step);
                context.runOnClient(minecraft -> apply(minecraft, pose));
                client.waitTicks(1);
            }
            place(client, null, pose(VIEW_EYE, CROSSING_YAW, 0.0F));
            client.waitTicks(4);
            context.runOnClient(minecraft -> FrameReadbackTap.phase("crossing"));
            int ticks = 0;
            context.getInput().holdKey(options -> options.keyUp);
            try {
                while (client.computeOnClient(minecraft -> minecraft.player.getX() < VIEW_DESTINATION.getX() / 2.0D)) {
                    assertTrue(ticks++ < TIMEOUT_TICKS, "the player never crossed the view pair");
                    client.waitTicks(1);
                }
            } finally {
                context.getInput().releaseKey(options -> options.keyUp);
            }
            context.runOnClient(minecraft -> {
                minecraft.player.setDeltaMovement(Vec3.ZERO);
                FrameReadbackTap.phase("after-crossing");
            });
            client.waitTicks(AFTER_CROSS_FRAMES);
        } finally {
            FrameReadbackTap.stop();
            client.waitFor(minecraft -> FrameReadbackTap.drained(), TIMEOUT_TICKS);
        }
        List<FrameReadbackTap.Result> results = FrameReadbackTap.results();
        List<String> failures = new ArrayList<>();
        String phase = "";
        int checked = 0;
        int blinked = 0;
        StringBuilder sequence = new StringBuilder();
        FrameReadbackTap.Result previous = null;
        double worstStep = 0.0D;
        String worstAt = "";
        String worstImage = "";
        String handback = null;
        for (int index = 0; index <= results.size(); index++) {
            FrameReadbackTap.Result result = index < results.size() ? results.get(index) : null;
            if (result == null || !result.phase().equals(phase)) {
                if (!phase.isEmpty()) {
                    LOGGER.info("{} blink phase={} checked={} blinked={} grassGreen={}", LINE, phase, checked, blinked, sequence);
                    if (blinked > 0) {
                        failures.add("grass faces showed the backdrop in " + blinked + " of " + checked + " " + phase + " frames");
                    }
                }
                if (result == null) {
                    break;
                }
                phase = result.phase();
                checked = 0;
                blinked = 0;
                sequence.setLength(0);
            }
            double share = grassShare(faces, result);
            if (share >= 0.0D) {
                checked++;
                sequence.append(result.mode().charAt(0)).append(String.format(Locale.ROOT, "%.2f", share)).append(':');
            }
            double step = previous == null ? -1.0D : grassStep(faces, previous, result);
            if (step >= 0.0D) {
                String at = describe(faces, previous) + " -> " + describe(faces, result);
                if (!previous.mode().equals(result.mode())) {
                    handback = String.format(Locale.ROOT, "%.2f at %s", step, at);
                }
                if (step > worstStep) {
                    worstStep = step;
                    worstAt = at;
                    worstImage = String.valueOf(result.image());
                }
            }
            if (grassSeen(faces, result)) {
                previous = result;
            }
            String blink = blinked(faces, result);
            if (blink != null) {
                blinked++;
                LOGGER.warn("{} blink frame={} phase={} mode={} {} image={} {}", LINE, result.frame(), result.phase(), result.mode(), blink, result.image(),
                    result.detail());
            }
        }
        LOGGER.info("{} blink skipped readbacks {}", LINE, FrameReadbackTap.skipped());
        LOGGER.info("{} handback step={} worstGreenStep={} at {} image={}", LINE, handback, String.format(Locale.ROOT, "%.2f", worstStep), worstAt,
            worstImage);
        if (handback == null) {
            failures.add("no grass face stayed in sight from the last view frame to the first direct frame, so the handback was not measured");
        }
        if (worstStep > HANDBACK_STEP) {
            failures.add(String.format(Locale.ROOT, "grass faces changed by %.2f of their samples from one frame to the next (%s)", worstStep, worstAt));
        }
        return failures;
    }

    /** A grass face counts for the handback only while at least half its samples are on screen. */
    private static boolean grassCounted(List<Face> faces, FrameReadbackTap.Result result, int face) {
        return faces.get(face).name().startsWith("grass-") && result.total(face) >= GRID * GRID / 2;
    }

    private static boolean grassSeen(List<Face> faces, FrameReadbackTap.Result result) {
        for (int face = 0; face < faces.size(); face++) {
            if (grassCounted(faces, result, face)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The largest change in green share of one grass face counted in both frames, or -1 when no face is. Shares are taken per
     * face, because a face leaving the screen changes a share pooled over every face without any change in how it is drawn.
     */
    private static double grassStep(List<Face> faces, FrameReadbackTap.Result before, FrameReadbackTap.Result after) {
        double step = -1.0D;
        for (int face = 0; face < faces.size(); face++) {
            if (grassCounted(faces, before, face) && grassCounted(faces, after, face)) {
                step = Math.max(step, Math.abs(before.fraction(face, GREEN) - after.fraction(face, GREEN)));
            }
        }
        return step;
    }

    /** The frame with the green and seen samples of every grass face, for the log. */
    private static String describe(List<Face> faces, FrameReadbackTap.Result result) {
        StringBuilder text = new StringBuilder(result.phase() + "/" + result.frame() + "/" + result.mode());
        for (int face = 0; face < faces.size(); face++) {
            if (faces.get(face).name().startsWith("grass-")) {
                text.append(' ').append(faces.get(face).name()).append('=').append(result.count(face, GREEN)).append('/').append(result.total(face));
            }
        }
        return text.append(' ').append(result.detail()).toString();
    }

    /** Share of the grass faces' samples that read green, or -1 when no grass face is in sight. */
    private static double grassShare(List<Face> faces, FrameReadbackTap.Result result) {
        int grassTotal = 0;
        int green = 0;
        for (int face = 0; face < faces.size(); face++) {
            if (faces.get(face).name().startsWith("grass-")) {
                grassTotal += result.total(face);
                green += result.count(face, GREEN);
            }
        }
        return grassTotal == 0 ? -1.0D : green / (double) grassTotal;
    }

    /**
     * Keeps the frames that show a blink, the direct frames of the crossing, the first after-crossing frames, and every
     * frame in which a grass face's share stepped past {@link #HANDBACK_STEP} together with the two frames after it.
     */
    private static final class HandbackFrames implements FrameReadbackTap.Saver {
        private static final int FIRST_AFTER = 3;
        private static final int TRAILING = 2;
        private final List<Face> faces;
        private FrameReadbackTap.Result previous;
        private int after;
        private int trailing;

        private HandbackFrames(List<Face> faces) {
            this.faces = faces;
        }

        @Override
        public boolean save(FrameReadbackTap.Result result) {
            boolean stepped = previous != null && grassStep(faces, previous, result) > HANDBACK_STEP;
            if (grassSeen(faces, result)) {
                previous = result;
            }
            boolean first = result.phase().equals("after-crossing") && after++ < FIRST_AFTER;
            boolean crossingDirect = result.phase().equals("crossing") && result.mode().equals("direct");
            if (stepped) {
                trailing = TRAILING;
                return true;
            }
            if (trailing > 0) {
                trailing--;
                return true;
            }
            return first || crossingDirect || blinked(faces, result) != null;
        }
    }

    private static String blinked(List<Face> faces, FrameReadbackTap.Result result) {
        for (int face = 0; face < faces.size(); face++) {
            if (!faces.get(face).opaque() || result.total(face) < GRID * GRID / 2) {
                continue;
            }
            double shown = (result.count(face, BACKDROP) + result.count(face, SKY)) / (double) result.total(face);
            if (shown > BLINK) {
                return String.format(Locale.ROOT, "%s showed backdrop or sky on %.2f of %d samples", faces.get(face).name(), shown, result.total(face));
            }
        }
        return null;
    }

    private static List<String> cuts(ClientGameTestContext context, FabricSeamlessClient client, TestSingleplayerContext world, Path output, CutPair pair,
                                     ServerPlayer player, List<UUID> portals, List<double[]> reference) {
        List<Face> faces = pair.faces();
        List<String> failures = new ArrayList<>();
        List<Vec3> eyes = pair.eyes();
        long compilesBefore = context.computeOnClient(minecraft -> {
            PipelineCompiles.record();
            return PipelineCompiles.count();
        });
        place(client, world, pose(eyes.getFirst(), 180.0F, 0.0F));
        client.waitForChunksRender();
        awaitView(client, pair.source());
        client.waitTicks(SETTLE_TICKS);
        long[] capsBefore = context.computeOnClient(minecraft -> new long[] {PortalCutStats.builds(), PortalCutStats.queued()});
        boolean everyPath = context.computeOnClient(minecraft -> !PortalBackends.decision().stencilViews() && StreamedBenchTap.supported()
            && !StreamedBenchTap.singlePath());
        List<String> paths = everyPath ? StreamedPathComparison.PATHS : List.of("default");
        List<double[]> capMeans = new ArrayList<>();
        List<String> capNames = new ArrayList<>();
        for (String path : paths) {
            if (everyPath) {
                StreamedPathComparison.select(context, path);
            }
            for (int index = 0; index < eyes.size(); index++) {
                Vec3 eye = eyes.get(index);
                Vec3 target = new Vec3(pair.source().getX() + CUT_WIDTH / 2.0D, pair.source().getY() + 0.5D, pair.source().getZ() + 0.5D);
                float yaw = (float) Math.toDegrees(Math.atan2(-(target.x - eye.x), target.z - eye.z));
                float pitch = (float) -Math.toDegrees(Math.atan2(target.y - eye.y, Math.hypot(target.x - eye.x, target.z - eye.z)));
                Pose pose = pose(eye, yaw, pitch);
                String name = pair.label() + "-" + path + "-" + CUT_POSES.get(index);
                FramebufferProbe frame = capture(context, client, pose, output.resolve(name + ".png"));
                if (path.equals(paths.getFirst()) && index == 0) {
                    long compiles = context.computeOnClient(minecraft -> PipelineCompiles.count()) - compilesBefore;
                    LOGGER.info("{} caps {} first frames compiled {} pipelines ({} since launch)", LINE, pair.label(), compiles, compilesBefore + compiles);
                    for (String caller : context.computeOnClient(minecraft -> PipelineCompiles.recorded())) {
                        LOGGER.info("{} caps {} compiled from {}", LINE, pair.label(), caller);
                    }
                    if (compiles != 0L) {
                        failures.add(pair.label() + " compiled " + compiles + " pipelines while its cut caps first drew");
                    }
                    if (compilesBefore + compiles == 0L) {
                        failures.add("the pipeline compile counter never moved, so the compile check above measured nothing");
                    }
                }
                List<String> lines = context.computeOnClient(minecraft -> {
                    PortalView view = ViewGeometry.view(minecraft, OVERWORLD, center(pair.source()));
                    if (view == null) {
                        return List.of("no view");
                    }
                    ViewGeometry.Mapping mapping = ViewGeometry.Mapping.of(view);
                    Vec3d plane = view.surface().planePoint();
                    Vec3 mapped = mapping.destination(new Vec3(plane.x(), plane.y(), plane.z()));
                    double cut = pair.exit().getAxis() == Direction.Axis.Z ? mapped.z : mapped.x;
                    double behind = cut + 0.03D * (pair.exit().getAxis() == Direction.Axis.Z ? pair.exit().getStepZ() : pair.exit().getStepX());
                    Vec3 viewEye = ViewGeometry.eye(minecraft);
                    List<String> verdicts = new ArrayList<>(faces.size());
                    for (Face face : faces) {
                        int[] counts = new int[CLASSES];
                        long red = 0L;
                        long green = 0L;
                        long blue = 0L;
                        int seen = 0;
                        int near = 0;
                        for (Vec3 point : samples(face, behind)) {
                            Vec3 source = ViewGeometry.through(mapping, viewEye, point);
                            int[] pixel = source == null ? null : ViewGeometry.screen(minecraft, source);
                            if (pixel == null) {
                                continue;
                            }
                            int argb = frame.read(pixel[0], pixel[1]);
                            counts[classify(argb)]++;
                            if (nearMarker(argb)) {
                                near++;
                            }
                            red += argb >> 16 & 0xFF;
                            green += argb >> 8 & 0xFF;
                            blue += argb & 0xFF;
                            seen++;
                        }
                        double hollow = seen == 0 ? 0.0D : (counts[BACKDROP] + (face.blue() ? 0 : counts[SKY])) / (double) seen;
                        verdicts.add(String.format(Locale.ROOT, "%s seen=%d hollow=%.2f near=%d backdrop=%d sky=%d green=%d brown=%d other=%d mean=%d,%d,%d cut=%.3f",
                            face.name(), seen, hollow, near, counts[BACKDROP], counts[SKY], counts[GREEN], counts[BROWN], counts[OTHER],
                            seen == 0 ? 0 : red / seen, seen == 0 ? 0 : green / seen, seen == 0 ? 0 : blue / seen, cut));
                    }
                    return verdicts;
                });
                for (int line = 0; line < lines.size(); line++) {
                    String verdict = lines.get(line);
                    LOGGER.info("{} cut path={} pose={} {}", LINE, path, CUT_POSES.get(index), verdict);
                    if (verdict.equals("no view")) {
                        failures.add(name + " drew no view into the cut scene");
                        continue;
                    }
                    Face face = faces.get(line);
                    int seen = Integer.parseInt(verdict.replaceAll(".* seen=(\\d+).*", "$1"));
                    double hollow = Double.parseDouble(verdict.replaceAll(".* hollow=([0-9.]+).*", "$1"));
                    int near = Integer.parseInt(verdict.replaceAll(".* near=(\\d+).*", "$1"));
                    if (seen > 0 && near / (double) seen > HOLLOW_LIMIT) {
                        failures.add(String.format(Locale.ROOT, "%s %s shows geometry from the near side of the plane on %d of %d samples (%s)", name,
                            face.name(), near, seen, output.resolve(name + ".png")));
                    }
                    if (face.opaque() && seen > 0 && hollow > HOLLOW_LIMIT) {
                        failures.add(String.format(Locale.ROOT, "%s %s cut face is hollow on %.2f of %d samples (%s)", name, face.name(), hollow, seen,
                            output.resolve(name + ".png")));
                    }
                    if (seen > 0 && !face.material().equals("glass")) {
                        String[] mean = verdict.replaceAll(".* mean=([0-9,]+) .*", "$1").split(",");
                        capMeans.add(new double[] {line, Double.parseDouble(mean[0]), Double.parseDouble(mean[1]), Double.parseDouble(mean[2])});
                        capNames.add(name);
                    }
                }
            }
        }
        long[] capsAfter = context.computeOnClient(minecraft -> new long[] {PortalCutStats.builds(), PortalCutStats.queued()});
        LOGGER.info("{} caps {} builds={} queued={}", LINE, pair.label(), capsAfter[0] - capsBefore[0], capsAfter[1] - capsBefore[1]);
        if (capsAfter[1] == capsBefore[1]) {
            failures.add(pair.label() + " cut blocks but queued no cap");
        }
        world.getServer().runOnServer(server -> {
            WormholesModRuntime runtime = runtime(server);
            for (UUID id : portals) {
                runtime.portals().remove(player, id);
            }
        });
        client.waitFor(minecraft -> viewAt(minecraft, pair.source()) == null, TIMEOUT_TICKS);
        world.getServer().runOnServer(server -> {
            for (BlockPos marker : pair.nearMarkers()) {
                server.overworld().setBlock(marker, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        });
        for (int cap = 0; cap < capMeans.size(); cap++) {
            double[] mean = capMeans.get(cap);
            int index = (int) mean[0];
            double[] range = reference.get(index);
            if (range == null) {
                continue;
            }
            for (int channel = 0; channel < 3; channel++) {
                if (mean[channel + 1] < range[channel] - CAP_COLOUR_SLACK || mean[channel + 1] > range[channel + 3] + CAP_COLOUR_SLACK) {
                    failures.add(String.format(Locale.ROOT, "%s %s cut face colour %d,%d,%d lies outside the face's own %d-%d,%d-%d,%d-%d",
                        capNames.get(cap), faces.get(index).name(), (int) mean[1], (int) mean[2], (int) mean[3], (int) range[0], (int) range[3],
                        (int) range[1], (int) range[4], (int) range[2], (int) range[5]));
                    break;
                }
            }
        }
        return failures;
    }

    /** The colour range of each cut face seen whole from the near side, with no pair and no marker in the scene; null where none shows. */
    private static List<double[]> cutReference(ClientGameTestContext context, FabricSeamlessClient client, TestSingleplayerContext world, Path output,
                                               CutPair pair) {
        List<Face> faces = pair.faces();
        place(client, world, pair.reference());
        client.waitForChunksRender();
        client.waitTicks(SETTLE_TICKS);
        FramebufferProbe frame = capture(context, client, pair.reference(), output.resolve(pair.label() + "-direct.png"));
        int[][] pixels = context.computeOnClient(minecraft -> facePixels(minecraft, faces, null));
        List<double[]> ranges = new ArrayList<>(faces.size());
        for (int index = 0; index < faces.size(); index++) {
            double[] range = {255.0D, 255.0D, 255.0D, 0.0D, 0.0D, 0.0D};
            int seen = 0;
            for (int point = 0; point < pixels[index].length / 2; point++) {
                if (pixels[index][point * 2] < 0) {
                    continue;
                }
                int argb = frame.read(pixels[index][point * 2], pixels[index][point * 2 + 1]);
                int kind = classify(argb);
                if (kind == BACKDROP || kind == SKY && !faces.get(index).blue()) {
                    continue;
                }
                for (int channel = 0; channel < 3; channel++) {
                    int value = argb >> 16 - channel * 8 & 0xFF;
                    range[channel] = Math.min(range[channel], value);
                    range[channel + 3] = Math.max(range[channel + 3], value);
                }
                seen++;
            }
            LOGGER.info("{} cut reference {} seen={} low={},{},{} high={},{},{}", LINE, faces.get(index).name(), seen, (int) range[0], (int) range[1],
                (int) range[2], (int) range[3], (int) range[4], (int) range[5]);
            ranges.add(seen == 0 ? null : range);
        }
        return ranges;
    }

    private static double[] compare(List<Face> faces, FramebufferProbe view, int[][] viewPixels, FramebufferProbe direct, int[][] directPixels, int pose) {
        double[] differences = new double[faces.size()];
        for (int index = 0; index < faces.size(); index++) {
            long total = 0L;
            int samples = 0;
            long[] viewSum = new long[3];
            long[] directSum = new long[3];
            int[] viewClasses = new int[CLASSES];
            int[] directClasses = new int[CLASSES];
            for (int point = 0; point < viewPixels[index].length / 2; point++) {
                int vx = viewPixels[index][point * 2];
                int vy = viewPixels[index][point * 2 + 1];
                int dx = directPixels[index][point * 2];
                int dy = directPixels[index][point * 2 + 1];
                if (vx < 0 || dx < 0) {
                    continue;
                }
                int a = view.read(vx, vy);
                int b = direct.read(dx, dy);
                viewClasses[classify(a)]++;
                directClasses[classify(b)]++;
                for (int channel = 0; channel < 3; channel++) {
                    int shift = 16 - channel * 8;
                    total += Math.abs((a >> shift & 0xFF) - (b >> shift & 0xFF));
                    viewSum[channel] += a >> shift & 0xFF;
                    directSum[channel] += b >> shift & 0xFF;
                }
                samples++;
            }
            differences[index] = samples == 0 ? -1.0D : total / (3.0D * samples);
            Face face = faces.get(index);
            LOGGER.info("{} compare pose={} face={} samples={} meanAbsDiff={} viewMean={} directMean={} viewClasses={} directClasses={}", LINE, pose,
                face.name(), samples, String.format(Locale.ROOT, "%.1f", differences[index]), mean(viewSum, samples), mean(directSum, samples),
                classes(viewClasses), classes(directClasses));
        }
        return differences;
    }

    /**
     * Judges the view against the direct render. A face may differ by twice what the controls differ by, or by twice what the
     * direct render of that face changes by on its own over {@link #DRIFT_TICKS}, whichever is larger: a shader pack can animate
     * a material (waving leaves) or the light (sun movement, temporal filtering), so the view and the direct frame, drawn at
     * different times, can only match as well as two direct frames of one pose do.
     */
    private static List<String> judge(List<Face> faces, List<double[]> totals, double[] drift) {
        double control = 0.0D;
        for (double[] pose : totals) {
            for (int index = 0; index < faces.size(); index++) {
                if (faces.get(index).control() && pose[index] >= 0.0D) {
                    control = Math.max(control, pose[index]);
                }
            }
        }
        double tolerance = Math.max(CONTROL_FLOOR, 2.0D * control);
        LOGGER.info("{} compare controlMaxMeanAbsDiff={} tolerance={}", LINE, String.format(Locale.ROOT, "%.1f", control),
            String.format(Locale.ROOT, "%.1f", tolerance));
        List<String> failures = new ArrayList<>();
        for (int index = 0; index < faces.size(); index++) {
            if (faces.get(index).control()) {
                continue;
            }
            double worst = -1.0D;
            int seen = 0;
            for (double[] pose : totals) {
                worst = Math.max(worst, pose[index]);
                seen += pose[index] >= 0.0D ? 1 : 0;
            }
            double allowed = Math.max(tolerance, 2.0D * drift[index]);
            if (seen == 0) {
                failures.add(faces.get(index).name() + " was never visible in both the view and the direct render");
            } else if (worst > allowed) {
                failures.add(String.format(Locale.ROOT, "%s differs from the direct render by %.1f per channel (controls %.1f, own drift %.1f, tolerance %.1f)",
                    faces.get(index).name(), worst, control, drift[index], allowed));
            }
        }
        return failures;
    }

    private static String mean(long[] sum, int samples) {
        return samples == 0 ? "-" : (sum[0] / samples) + "," + (sum[1] / samples) + "," + (sum[2] / samples);
    }

    private static String classes(int[] counts) {
        return "backdrop=" + counts[BACKDROP] + "/sky=" + counts[SKY] + "/green=" + counts[GREEN] + "/brown=" + counts[BROWN] + "/other=" + counts[OTHER];
    }

    private static Pose swayed(int step) {
        double phase = 2.0D * Math.PI * step / MOVE_FRAMES;
        return pose(VIEW_EYE.add(SWAY_BLOCKS * Math.sin(phase), 0.0D, 0.0D), (float) (180.0D + SWAY_YAW * Math.sin(2.0D * phase)), 0.0F);
    }

    private static Pose pose(Vec3 eye, float yaw, float pitch) {
        return new Pose(eye, yaw, pitch);
    }

    private static void apply(Minecraft minecraft, Pose pose) {
        LocalPlayer player = minecraft.player;
        player.snapTo(pose.eye().x, pose.eye().y - EYE_HEIGHT, pose.eye().z, pose.yaw(), pose.pitch());
        player.setOldPosAndRot();
        player.setYHeadRot(pose.yaw());
        player.yHeadRotO = pose.yaw();
        player.setDeltaMovement(Vec3.ZERO);
    }

    private static void place(FabricSeamlessClient client, TestSingleplayerContext world, Pose pose) {
        if (world != null) {
            world.getServer().runOnServer(server -> FabricConnection.of(world).getServerPlayer().teleportTo(server.overworld(), pose.eye().x,
                pose.eye().y - EYE_HEIGHT, pose.eye().z, Set.of(), pose.yaw(), pose.pitch(), false));
            client.waitFor(minecraft -> minecraft.player != null && minecraft.player.position().distanceTo(pose.eye().subtract(0.0D, EYE_HEIGHT, 0.0D)) < 0.05D,
                TIMEOUT_TICKS);
        }
        client.runOnClient(minecraft -> apply(minecraft, pose));
        client.lookAt(pose.yaw(), pose.pitch());
    }

    private static FramebufferProbe capture(ClientGameTestContext context, FabricSeamlessClient client, Pose pose, Path file) {
        for (int attempt = 0; attempt < POSE_ATTEMPTS; attempt++) {
            context.runOnClient(minecraft -> apply(minecraft, pose));
            client.waitTicks(2);
            AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
            context.runOnClient(minecraft -> FramebufferProbe.capture(minecraft, file, captured::set));
            context.waitFor(minecraft -> captured.get() != null, TIMEOUT_TICKS);
            boolean held = context.computeOnClient(minecraft -> ViewGeometry.eye(minecraft).distanceTo(pose.eye()) < 0.01D
                && Math.abs(minecraft.player.getYRot() - pose.yaw()) < 0.01F);
            if (held) {
                return captured.get();
            }
        }
        throw new AssertionError("the camera did not hold pose " + pose + " for a capture");
    }

    private static void awaitView(FabricSeamlessClient client, BlockPos source) {
        client.waitFor(minecraft -> viewAt(minecraft, source) != null, TIMEOUT_TICKS);
    }

    private static PortalView viewAt(Minecraft minecraft, BlockPos source) {
        Vec3 near = center(source);
        PortalView view = ViewGeometry.view(minecraft, OVERWORLD, near);
        if (view == null) {
            return null;
        }
        Vec3d plane = view.surface().planePoint();
        return new Vec3(plane.x(), plane.y(), plane.z()).distanceToSqr(near) <= 64.0D ? view : null;
    }

    private static Vec3 center(BlockPos source) {
        return new Vec3(source.getX() + 1.5D, source.getY() + 1.5D, source.getZ() + 0.5D);
    }

    private static void fillBiome(MinecraftServer server, BlockPos from, BlockPos to, String biome) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "fillbiome " + from.getX() + " " + from.getY() + " " + from.getZ()
            + " " + to.getX() + " " + to.getY() + " " + to.getZ() + " " + biome);
    }

    private static void forceload(MinecraftServer server, BlockPos from, BlockPos to) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
            "forceload add " + from.getX() + " " + from.getZ() + " " + to.getX() + " " + to.getZ());
    }

    private static void fill(ServerLevel level, BlockPos from, BlockPos to, BlockState state) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = Math.min(from.getX(), to.getX()); x <= Math.max(from.getX(), to.getX()); x++) {
            for (int y = Math.min(from.getY(), to.getY()); y <= Math.max(from.getY(), to.getY()); y++) {
                for (int z = Math.min(from.getZ(), to.getZ()); z <= Math.max(from.getZ(), to.getZ()); z++) {
                    level.setBlock(cursor.set(x, y, z), state, Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    private static final class FaceProbe implements FrameReadbackTap.Probe {
        private final List<Face> faces;
        private final ViewGeometry.Mapping mapping;

        private FaceProbe(List<Face> faces, ViewGeometry.Mapping mapping) {
            this.faces = faces;
            this.mapping = mapping;
        }

        @Override
        public FrameReadbackTap.Plan plan(Minecraft minecraft) {
            if (minecraft.player == null) {
                return null;
            }
            boolean viewed = minecraft.player.getX() < VIEW_DESTINATION.getX() / 2.0D;
            int[][] pixels = facePixels(minecraft, faces, viewed ? mapping : null);
            int count = 0;
            for (int[] face : pixels) {
                for (int point = 0; point < face.length / 2; point++) {
                    count += face[point * 2] >= 0 ? 1 : 0;
                }
            }
            int[] xs = new int[count];
            int[] ys = new int[count];
            int[] groups = new int[count];
            int next = 0;
            for (int face = 0; face < pixels.length; face++) {
                for (int point = 0; point < pixels[face].length / 2; point++) {
                    if (pixels[face][point * 2] >= 0) {
                        xs[next] = pixels[face][point * 2];
                        ys[next] = pixels[face][point * 2 + 1];
                        groups[next] = face;
                        next++;
                    }
                }
            }
            Vec3 eye = ViewGeometry.eye(minecraft);
            return new FrameReadbackTap.Plan(viewed ? "view" : "direct", xs, ys, groups, faces.size(),
                String.format(Locale.ROOT, "eye=%.2f,%.2f,%.2f yaw=%.1f", eye.x, eye.y, eye.z, minecraft.player.getYRot()));
        }
    }
}
