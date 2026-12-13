package art.arcane.wormholes.clientgametest;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftEntityTypes;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.transit.OrientationPolicy;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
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
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BellAttachType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * Whatever moves at a destination moves inside a view onto it. A wall of moving things beyond a same-dimension view
 * (particle sources, animated block textures, animated block entities, entities, a lamp switched by the server, rain and
 * the sky above the wall) is captured several times a few ticks apart through the view, then again directly from the
 * mapped camera with the portals gone. Each cell's share of changed pixels between consecutive captures through the
 * view must reach a fixed part of the same share drawn directly; the lamp must light in the view within a few ticks of
 * the direct render; a dry destination column must show no rain while rain falls beside it; the sky above the wall must
 * change colour with the time of day as it does directly. Behind the source aperture stands a still magenta wall instead
 * of the camera's own sky, so a view that is not drawn shows neither rain nor a changing sky there. Run by name:
 * gametest.py ViewMotion.
 */
public final class ViewMotionClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "WORMHOLES_VIEW_MOTION";
    private static final String OVERWORLD = "minecraft:overworld";
    private static final int TIMEOUT_TICKS = 1200;
    private static final int SETTLE_TICKS = 80;
    /** The ticks a placed end gateway shows its spawn beam; the view phase starts after the server gateway outgrew it. */
    private static final int GATEWAY_SPAWN_TICKS = 200;
    private static final double EYE_HEIGHT = 1.62D;
    private static final int WIDTH = 9;
    private static final int HEIGHT = 7;
    private static final BlockPos SOURCE = new BlockPos(100, 100, 40);
    private static final BlockPos DESTINATION = new BlockPos(4100, 100, 4040);
    private static final Pose VIEWER = new Pose(new Vec3(SOURCE.getX() + WIDTH / 2.0D, SOURCE.getY() + HEIGHT / 2.0D, SOURCE.getZ() + 7.0D), 180.0F, 0.0F);
    private static final int WALL = -9;
    private static final int FRONT = -8;
    private static final int TORCH_ROWS = 4;
    /** Near cells stand this far in front of the aperture plane, between the viewer and the view, as twins on both sides. */
    private static final int NEAR = 3;
    private static final int SAMPLES = 8;
    private static final int SAMPLE_TICKS = 5;
    /** A pixel moved when one channel changes by more than this between two captures. */
    private static final int CHANGED = 8;
    /** A cell moves directly when at least this share of its pixels changes between captures on average. */
    private static final double REFERENCE_MOTION = 0.004D;
    /** The share of the direct motion a view must show. */
    private static final double VIEW_SHARE = 0.3D;
    private static final int LAMP_TICKS = 40;
    private static final int LAMP_SLACK_TICKS = 3;
    private static final double LAMP_LUMA_STEP = 30.0D;
    private static final double SKY_SHARE = 0.5D;
    private static final double DRY_RAIN_SHARE = 0.25D;
    /** The block count one fillbiome command may change; weather reads each column's surface biome, so fills cover the full height in slabs. */
    private static final int BIOME_FILL_LIMIT = 32768;
    private static final double PIG_SPEED = 0.06D;
    private static volatile Driver driver;
    private static boolean listening;

    private static final List<Cell> CELLS = List.of(
        new Cell("water", 'b', 6, 9, 0.0D, 1.0D),
        new Cell("lava", 'b', 8, 9, 0.0D, 1.0D),
        new Cell("fire", 'b', 10, 9, 0.0D, 1.0D),
        new Cell("nether_portal", 'b', 12, 9, 0.0D, 1.0D),
        new Cell("sea_lantern", 'b', -4, 5, 0.0D, 1.0D),
        new Cell("prismarine", 'b', -2, 5, 0.0D, 1.0D),
        new Cell("magma", 'b', 0, 5, 0.0D, 1.0D),
        new Cell("kelp", 'b', 2, 5, 0.0D, 1.0D),
        new Cell("flowing_water", 'g', 4, 5, 0.0D, 1.0D),
        new Cell("end_gateway", 'c', 6, 5, 0.0D, 1.0D),
        new Cell("chest", 'c', -2, 1, 0.0D, 1.0D),
        new Cell("bell", 'c', 0, 1, 0.0D, 1.0D),
        new Cell("enchanting_book", 'c', 2, 1, 0.75D, 1.6D),
        new Cell("pig", 'd', 4, 1, 0.0D, 1.0D, 3),
        new Cell("lamp", 'h', 8, 1, 0.0D, 1.0D),
        new Cell("item", 'd', 12, 1, 0.0D, 1.0D),
        new Cell("campfire", 'b', -4, -3, 0.45D, 1.0D),
        new Cell("campfire_smoke", 'a', -4, -3, 1.0D, 2.9D),
        new Cell("torch_flame", 'a', 0, -3, 0.45D, 1.6D, 3),
        new Cell("redstone_dust", 'a', 4, -3, 0.0D, 0.8D),
        new Cell("drip", 'a', 8, -3, -1.0D, 0.0D),
        new Cell("end_portal", 'c', 12, -3, 0.5D, 0.8D));
    /** Cells in front of the aperture, present only while {@link #nearMotion} measures them, so they hide no far cell. */
    private static final List<Cell> NEAR_CELLS = List.of(
        new Cell("near_campfire_smoke", 'a', 3, 2, 0.45D, 2.5D, 1, NEAR),
        new Cell("near_lava", 'b', 5, 3, 0.0D, 1.0D, 1, NEAR));
    private static final Cell WET = new Cell("wet_panel", 'e', 10, 1, 0.0D, 2.0D, 2);
    private static final Cell DRY = new Cell("dry_panel", 'e', -4, 1, 0.0D, 2.0D, 1);
    private static final Cell SKY = new Cell("sky", 'f', -4, 9, 0.0D, 2.0D, 7);
    /** Bare wall: what changes here between captures is noise, the floor every other cell is measured above. */
    private static final Cell STILL = new Cell("still", 'x', 10, 5, 0.0D, 1.0D, 2);
    /** The air above the end gateway, where its beam stands only while the gateway is young or cooling down. */
    private static final Cell BEAM = new Cell("gateway_beam", 'c', 6, 6, 0.1D, 1.9D);
    private static final int BEAM_SAMPLES = 4;

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enable();
        List<String> failures = new ArrayList<>();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            FabricConnection connection = FabricConnection.of(world);
            connection.waitForChunksDownload();
            options(context);
            ServerPlayer player = world.getServer().computeOnServer(server -> connection.getServerPlayer());
            world.getServer().runOnServer(server -> build(server, player));
            listen();
            Path output = context.computeOnClient(client -> client.gameDirectory.toPath().resolve("screenshots").resolve("view-motion"));
            String environment = context.computeOnClient(client -> PortalBackends.decision().describe());
            LOGGER.info("{} environment path={}", LINE, environment);

            List<UUID> pair = world.getServer().computeOnServer(server -> pair(server, player));
            place(context, world, VIEWER);
            context.waitFor(client -> drawn(client), TIMEOUT_TICKS);
            connection.waitForChunksRender();
            context.waitTicks(Math.max(SETTLE_TICKS, GATEWAY_SPAWN_TICKS));
            ViewGeometry.Mapping mapping = context.computeOnClient(client -> ViewGeometry.Mapping.of(ViewGeometry.view(client, OVERWORLD, aperture())));
            Phase view = measure(context, world, VIEWER, output, "view", mapping);

            world.getServer().runOnServer(server -> {
                WormholesModRuntime wormholes = runtime(server);
                for (UUID id : pair) {
                    wormholes.portals().remove(player, id);
                }
            });
            Pose direct = through(mapping, VIEWER);
            place(context, world, direct);
            connection.waitForChunksRender();
            context.waitTicks(SETTLE_TICKS);
            Phase reference = measure(context, world, direct, output, "direct", null);
            driver = null;
            compare(view, reference, failures);
        } finally {
            driver = null;
        }
        if (!failures.isEmpty()) {
            throw new AssertionError("views lose destination motion: " + String.join("; ", failures));
        }
        System.out.println("WORMHOLES_VIEW_MOTION_PASS");
    }

    /** Every measurement at one pose: through the view when {@code mapping} is set, directly otherwise. */
    private static Phase measure(ClientGameTestContext context, TestSingleplayerContext world, Pose pose, Path output, String name,
                                 ViewGeometry.Mapping mapping) {
        Phase phase = new Phase();
        Map<String, int[]> rects = context.computeOnClient(client -> rects(client, mapping, pose));
        for (Map.Entry<String, int[]> entry : rects.entrySet()) {
            LOGGER.info("{} rect phase={} cell={} rect={}", LINE, name, entry.getKey(),
                entry.getValue() == null ? "outside" : entry.getValue()[0] + "," + entry.getValue()[1] + "-" + entry.getValue()[2] + "," + entry.getValue()[3]);
        }
        phase.rects = rects;
        List<FramebufferProbe> frames = new ArrayList<>();
        long compilesBefore = context.computeOnClient(client -> {
            PipelineCompiles.record();
            return PipelineCompiles.count();
        });
        for (int sample = 0; sample < SAMPLES; sample++) {
            frames.add(capture(context, pose, output.resolve(name + "-motion-" + sample + ".png")));
            context.waitTicks(SAMPLE_TICKS);
        }
        phase.compiles = context.computeOnClient(client -> PipelineCompiles.count()) - compilesBefore;
        phase.compileCallers = context.computeOnClient(client -> PipelineCompiles.recorded());
        for (Cell cell : CELLS) {
            phase.motion.put(cell.name, motion(frames, rects.get(cell.name)));
        }
        phase.noise = motion(frames, rects.get(STILL.name));

        phase.lampTicks = lamp(context, world, pose, output, name, rects.get("lamp"));

        // The lamp shares the gateway's section, so its change has just replaced the section the view holds.
        List<FramebufferProbe> beam = new ArrayList<>();
        for (int sample = 0; sample < BEAM_SAMPLES; sample++) {
            beam.add(capture(context, pose, output.resolve(name + "-beam-" + sample + ".png")));
            context.waitTicks(SAMPLE_TICKS);
        }
        phase.beam = motion(beam, rects.get(BEAM.name));
        nearMotion(context, world, pose, output, name, phase);

        FramebufferProbe noon = capture(context, pose, output.resolve(name + "-noon.png"));
        command(world, "time set 12900");
        context.waitTicks(40);
        FramebufferProbe dusk = capture(context, pose, output.resolve(name + "-dusk.png"));
        command(world, "time set noon");
        phase.skyNoon = mean(noon, rects.get(SKY.name));
        phase.skyDusk = mean(dusk, rects.get(SKY.name));

        command(world, "weather rain");
        context.waitTicks(80);
        List<FramebufferProbe> rain = new ArrayList<>();
        for (int sample = 0; sample < SAMPLES; sample++) {
            rain.add(capture(context, pose, output.resolve(name + "-rain-" + sample + ".png")));
            context.waitTicks(1);
        }
        command(world, "weather clear");
        phase.wet = motion(rain, rects.get(WET.name));
        phase.dry = motion(rain, rects.get(DRY.name));
        context.waitTicks(80);
        return phase;
    }

    private static void compare(Phase view, Phase direct, List<String> failures) {
        Map<Character, List<String>> verdicts = new LinkedHashMap<>();
        double floor = REFERENCE_MOTION + 2.0D * Math.max(view.noise, direct.noise);
        LOGGER.info(String.format(Locale.ROOT, "%s noise view=%.4f direct=%.4f floor=%.4f", LINE, view.noise, direct.noise, floor));
        List<Cell> measured = new ArrayList<>(CELLS);
        measured.addAll(NEAR_CELLS);
        for (Cell cell : measured) {
            double seen = view.motion.get(cell.name);
            double expected = direct.motion.get(cell.name);
            String verdict;
            if (expected < floor) {
                verdict = "still";
            } else if (seen >= expected * VIEW_SHARE) {
                verdict = "moves";
            } else if (seen < expected * 0.1D) {
                verdict = "frozen";
            } else {
                verdict = "reduced";
            }
            LOGGER.info(String.format(Locale.ROOT, "%s cell=%s category=%c view=%.4f direct=%.4f verdict=%s", LINE, cell.name, cell.category,
                seen, expected, verdict));
            verdicts.computeIfAbsent(cell.category, key -> new ArrayList<>()).add(cell.name + "=" + verdict);
            if (verdict.equals("frozen") || verdict.equals("reduced")) {
                failures.add(String.format(Locale.ROOT, "(%c) %s %s in the view (%.4f of its pixels change, %.4f directly)", cell.category, cell.name,
                    verdict, seen, expected));
            }
        }
        LOGGER.info("{} compiles view={} direct={} viewCallers={}", LINE, view.compiles, direct.compiles, view.compileCallers);
        if (view.compiles > 0L) {
            failures.add("steady view frames compiled " + view.compiles + " pipelines: " + view.compileCallers);
        }
        LOGGER.info(String.format(Locale.ROOT, "%s beam view=%.4f direct=%.4f", LINE, view.beam, direct.beam));
        verdicts.computeIfAbsent('c', key -> new ArrayList<>()).add(String.format(Locale.ROOT, "gateway_beam=%.4f/%.4f", view.beam, direct.beam));
        if (direct.beam < floor && view.beam >= floor) {
            failures.add(String.format(Locale.ROOT, "(c) the end gateway beam stands in the view (%.4f) and not directly (%.4f)", view.beam, direct.beam));
        }
        LOGGER.info("{} lamp viewTicks={} directTicks={}", LINE, view.lampTicks, direct.lampTicks);
        verdicts.computeIfAbsent('h', key -> new ArrayList<>()).add("lamp_latency=" + view.lampTicks + "/" + direct.lampTicks);
        if (view.lampTicks < 0 || direct.lampTicks >= 0 && view.lampTicks > direct.lampTicks + LAMP_SLACK_TICKS) {
            failures.add("(h) the lamp lit in the view after " + view.lampTicks + " ticks, directly after " + direct.lampTicks);
        }
        double skyView = distance(view.skyNoon, view.skyDusk);
        double skyDirect = distance(direct.skyNoon, direct.skyDusk);
        LOGGER.info(String.format(Locale.ROOT, "%s sky viewChange=%.1f directChange=%.1f viewDusk=%06x directDusk=%06x", LINE, skyView, skyDirect,
            view.skyDusk & 0xFFFFFF, direct.skyDusk & 0xFFFFFF));
        verdicts.computeIfAbsent('f', key -> new ArrayList<>()).add(String.format(Locale.ROOT, "sky_change=%.1f/%.1f", skyView, skyDirect));
        if (skyView < skyDirect * SKY_SHARE) {
            failures.add(String.format(Locale.ROOT, "(f) the sky in the view changed by %.1f from noon to dusk, directly by %.1f", skyView, skyDirect));
        }
        LOGGER.info(String.format(Locale.ROOT, "%s rain viewWet=%.4f directWet=%.4f viewDry=%.4f directDry=%.4f", LINE, view.wet, direct.wet,
            view.dry, direct.dry));
        verdicts.computeIfAbsent('e', key -> new ArrayList<>()).add(String.format(Locale.ROOT, "wet=%.4f/%.4f dry=%.4f/%.4f", view.wet, direct.wet,
            view.dry, direct.dry));
        if (direct.wet >= REFERENCE_MOTION && view.wet < direct.wet * VIEW_SHARE) {
            failures.add(String.format(Locale.ROOT, "(e) rain at the destination is missing from the view (%.4f against %.4f)", view.wet, direct.wet));
        }
        if (view.dry > Math.max(direct.dry, REFERENCE_MOTION) + view.wet * DRY_RAIN_SHARE) {
            failures.add(String.format(Locale.ROOT, "(e) rain falls in the view over a dry destination column (%.4f, directly %.4f)", view.dry, direct.dry));
        }
        for (Map.Entry<Character, List<String>> entry : verdicts.entrySet()) {
            LOGGER.info("{} summary category={} {}", LINE, entry.getKey(), String.join(" ", entry.getValue()));
        }
    }

    /** Ticks from the server lighting the lamp to the first capture that shows it lit, or -1 when it never shows. */
    private static int lamp(ClientGameTestContext context, TestSingleplayerContext world, Pose pose, Path output, String name, int[] rect) {
        double dark = luma(mean(capture(context, pose, output.resolve(name + "-lamp-off.png")), rect));
        world.getServer().runOnServer(server -> setLamp(server, true));
        int found = -1;
        for (int tick = 1; tick <= LAMP_TICKS; tick++) {
            context.waitTicks(1);
            double lit = luma(mean(capture(context, pose, output.resolve(name + "-lamp.png")), rect));
            if (lit - dark > LAMP_LUMA_STEP) {
                found = tick;
                break;
            }
        }
        world.getServer().runOnServer(server -> setLamp(server, false));
        context.waitTicks(10);
        return found;
    }

    /** The mean share of a rectangle's pixels that change between consecutive frames. */
    private static double motion(List<FramebufferProbe> frames, int[] rect) {
        if (rect == null) {
            return -1.0D;
        }
        double total = 0.0D;
        for (int index = 1; index < frames.size(); index++) {
            FramebufferProbe first = frames.get(index - 1);
            FramebufferProbe second = frames.get(index);
            int changed = 0;
            int count = 0;
            for (int y = rect[1]; y <= rect[3]; y++) {
                for (int x = rect[0]; x <= rect[2]; x++) {
                    count++;
                    changed += differs(first.read(x, y), second.read(x, y)) ? 1 : 0;
                }
            }
            total += count == 0 ? 0.0D : changed / (double) count;
        }
        return total / (frames.size() - 1);
    }

    private static int mean(FramebufferProbe frame, int[] rect) {
        if (rect == null) {
            return 0;
        }
        long red = 0L;
        long green = 0L;
        long blue = 0L;
        int count = 0;
        for (int y = rect[1]; y <= rect[3]; y++) {
            for (int x = rect[0]; x <= rect[2]; x++) {
                int colour = frame.read(x, y);
                red += colour >> 16 & 255;
                green += colour >> 8 & 255;
                blue += colour & 255;
                count++;
            }
        }
        return count == 0 ? 0 : (int) (red / count) << 16 | (int) (green / count) << 8 | (int) (blue / count);
    }

    private static double distance(int first, int second) {
        double red = (first >> 16 & 255) - (second >> 16 & 255);
        double green = (first >> 8 & 255) - (second >> 8 & 255);
        double blue = (first & 255) - (second & 255);
        return Math.sqrt(red * red + green * green + blue * blue);
    }

    private static double luma(int colour) {
        return 0.2126D * (colour >> 16 & 255) + 0.7152D * (colour >> 8 & 255) + 0.0722D * (colour & 255);
    }

    private static boolean differs(int first, int second) {
        return Math.abs((first >> 16 & 255) - (second >> 16 & 255)) > CHANGED || Math.abs((first >> 8 & 255) - (second >> 8 & 255)) > CHANGED
            || Math.abs((first & 255) - (second & 255)) > CHANGED;
    }

    /** Each cell's screen rectangle, shrunk by a pixel: through the view's aperture when {@code mapping} is set, else direct. */
    private static Map<String, int[]> rects(Minecraft client, ViewGeometry.Mapping mapping, Pose pose) {
        apply(client, pose);
        Map<String, int[]> rects = new LinkedHashMap<>();
        List<Cell> all = new ArrayList<>(CELLS);
        all.addAll(NEAR_CELLS);
        all.add(WET);
        all.add(DRY);
        all.add(SKY);
        all.add(STILL);
        all.add(BEAM);
        Vec3 eye = ViewGeometry.eye(client);
        for (Cell cell : all) {
            int minX = Integer.MAX_VALUE;
            int minY = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxY = Integer.MIN_VALUE;
            boolean visible = true;
            for (int corner = 0; corner < 4 && visible; corner++) {
                Vec3 point = new Vec3(DESTINATION.getX() + cell.x + ((corner & 1) == 0 ? 0.0D : cell.width),
                    DESTINATION.getY() + cell.y + ((corner & 2) == 0 ? cell.bottom : cell.top), DESTINATION.getZ() + cell.depth + 0.5D);
                Vec3 shown = point;
                if (mapping != null && cell.depth > 0) {
                    shown = mapping.source(point);
                } else if (mapping != null) {
                    shown = ViewGeometry.through(mapping, eye, point);
                    if (shown == null) {
                        visible = false;
                        continue;
                    }
                }
                int[] pixel = ViewGeometry.screen(client, shown);
                if (pixel == null) {
                    visible = false;
                    continue;
                }
                minX = Math.min(minX, pixel[0]);
                minY = Math.min(minY, pixel[1]);
                maxX = Math.max(maxX, pixel[0]);
                maxY = Math.max(maxY, pixel[1]);
            }
            rects.put(cell.name, visible && maxX - minX > 4 && maxY - minY > 4 ? new int[] {minX + 1, minY + 1, maxX - 1, maxY - 1} : null);
        }
        return rects;
    }

    private static boolean drawn(Minecraft client) {
        PortalView view = ViewGeometry.view(client, OVERWORLD, aperture());
        return view != null && NativeClientViewAssertions.drawn(view);
    }

    private static Vec3 aperture() {
        return new Vec3(SOURCE.getX() + WIDTH / 2.0D, SOURCE.getY() + HEIGHT / 2.0D, SOURCE.getZ() + 0.5D);
    }

    private static void options(ClientGameTestContext context) {
        context.runOnClient(client -> {
            client.options.setCameraType(CameraType.FIRST_PERSON);
            client.options.fov().set(70);
            client.options.bobView().set(false);
            client.options.fovEffectScale().set(0.0D);
            client.options.particles().set(ParticleStatus.ALL);
            client.options.cloudStatus().set(CloudStatus.OFF);
            if (!ClientGui.hudHidden(client)) {
                ClientGui.toggleHud(client);
            }
            ClientGui.clearToasts(client);
        });
    }

    private static void command(TestSingleplayerContext world, String command) {
        world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command));
    }

    private static void build(MinecraftServer server, ServerPlayer player) {
        ServerLevel level = server.overworld();
        level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
        level.getGameRules().set(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0, server);
        level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().mayfly = true;
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
        BlockState black = MinecraftDyedItems.concreteBlock(DyeColor.BLACK).defaultBlockState();
        fill(level, SOURCE.offset(-12, -8, -1), SOURCE.offset(WIDTH + 12, HEIGHT + 8, 12), Blocks.AIR.defaultBlockState());
        fill(level, SOURCE.offset(-12, -8, 0), SOURCE.offset(WIDTH + 12, HEIGHT + 8, 0), black);
        fill(level, SOURCE, SOURCE.offset(WIDTH - 1, HEIGHT - 1, 0), Blocks.AIR.defaultBlockState());
        fill(level, SOURCE.offset(-12, -8, -2), SOURCE.offset(WIDTH + 12, HEIGHT + 8, -2),
            MinecraftDyedItems.concreteBlock(DyeColor.MAGENTA).defaultBlockState());
        forceload(server, DESTINATION.offset(-16, 0, -16), DESTINATION.offset(24, 0, 12));
        BlockPos origin = DESTINATION;
        fill(level, origin.offset(-14, -8, WALL), origin.offset(22, 20, 10), Blocks.AIR.defaultBlockState());
        fill(level, origin.offset(-14, -8, WALL), origin.offset(22, 7, WALL), black);
        fill(level, origin.offset(4, 8, WALL), origin.offset(22, 11, WALL), black);
        fill(level, origin.offset(-14, -8, WALL + 1), origin.offset(22, -5, 10), black);
        // A dry west half and a wet east half, so a line of sight to the dry panel crosses no raining column.
        biome(server, origin.offset(-14, 0, -12), origin.offset(5, 0, 10), "minecraft:desert");
        biome(server, origin.offset(6, 0, -12), origin.offset(22, 0, 10), "minecraft:plains");
        biome(server, SOURCE.offset(-14, 0, -4), SOURCE.offset(24, 0, 14), "minecraft:desert");

        liquid(level, cell(9, 6), Blocks.WATER.defaultBlockState(), black);
        liquid(level, cell(9, 8), Blocks.LAVA.defaultBlockState(), black);
        level.setBlock(cell(8, 10), Blocks.NETHERRACK.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(cell(9, 10), Blocks.FIRE.defaultBlockState(), Block.UPDATE_CLIENTS);
        ring(level, cell(9, 12), Blocks.OBSIDIAN.defaultBlockState());
        level.setBlock(cell(9, 12), Blocks.NETHER_PORTAL.defaultBlockState().setValue(NetherPortalBlock.AXIS, Direction.Axis.X), Block.UPDATE_CLIENTS);

        level.setBlock(cell(5, -4), Blocks.SEA_LANTERN.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(cell(5, -2), Blocks.PRISMARINE.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(cell(5, 0), Blocks.MAGMA_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        liquid(level, cell(5, 2), Blocks.WATER.defaultBlockState(), black);
        level.setBlock(cell(5, 2), Blocks.KELP.defaultBlockState(), Block.UPDATE_CLIENTS);
        ring(level, cell(5, 4), black);
        ring(level, cell(6, 4), black);
        level.setBlock(cell(5, 4), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(cell(5, 4).south(), Blocks.GLASS.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(cell(6, 4).south(), Blocks.GLASS.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(cell(6, 4), Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(cell(4, 6), black, Block.UPDATE_CLIENTS);
        level.setBlock(cell(5, 6), Blocks.END_GATEWAY.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(cell(4, 8), black, Block.UPDATE_CLIENTS);

        level.setBlock(cell(0, -2), black, Block.UPDATE_CLIENTS);
        level.setBlock(cell(1, -2), Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH), Block.UPDATE_CLIENTS);
        level.setBlock(cell(0, 0), black, Block.UPDATE_CLIENTS);
        level.setBlock(cell(1, 0), Blocks.BELL.defaultBlockState().setValue(BellBlock.FACING, Direction.SOUTH)
            .setValue(BellBlock.ATTACHMENT, BellAttachType.FLOOR), Block.UPDATE_CLIENTS);
        level.setBlock(cell(0, 2), black, Block.UPDATE_CLIENTS);
        level.setBlock(cell(1, 2), Blocks.ENCHANTING_TABLE.defaultBlockState(), Block.UPDATE_CLIENTS);
        fill(level, cell(0, 3), cell(0, 7), black);
        fill(level, cell(1, 3).south(), cell(2, 7).south(), Blocks.GLASS.defaultBlockState());
        fill(level, cell(1, 3), cell(2, 3), black);
        fill(level, cell(1, 7), cell(2, 7), black);
        level.setBlock(cell(1, 8), Blocks.REDSTONE_LAMP.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(cell(0, 12), black, Block.UPDATE_CLIENTS);

        level.setBlock(cell(-4, -4), black, Block.UPDATE_CLIENTS);
        level.setBlock(cell(-3, -4), Blocks.CAMPFIRE.defaultBlockState(), Block.UPDATE_CLIENTS);
        fill(level, cell(0, -5), cell(0, -3), black);
        // Torches emit only when a random display tick picks them, so rows of them keep enough flames alive to measure.
        fill(level, cell(-4, 0), cell(-4, 2).south(TORCH_ROWS - 1), black);
        fill(level, cell(-3, 0), cell(-3, 2).south(TORCH_ROWS - 1), Blocks.TORCH.defaultBlockState());
        level.setBlock(cell(-4, 4), black, Block.UPDATE_CLIENTS);
        level.setBlock(cell(-4, 5), black, Block.UPDATE_CLIENTS);
        level.setBlock(cell(-3, 5), Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(cell(-3, 4), Blocks.REDSTONE_WIRE.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(cell(-3, 8), black, Block.UPDATE_CLIENTS);
        liquid(level, cell(-2, 8), Blocks.WATER.defaultBlockState(), black);
        level.setBlock(cell(-5, 8), black, Block.UPDATE_CLIENTS);
        level.setBlock(cell(-4, 12), black, Block.UPDATE_CLIENTS);
        level.setBlock(cell(-3, 12), Blocks.END_PORTAL.defaultBlockState(), Block.UPDATE_CLIENTS);

        ItemEntity item = new ItemEntity(level, DESTINATION.getX() + 12.5D, DESTINATION.getY() + 1.1D, DESTINATION.getZ() + FRONT + 0.5D,
            new ItemStack(Items.DIAMOND), 0.0D, 0.0D, 0.0D);
        item.setNeverPickUp();
        item.setUnlimitedLifetime();
        level.setBlock(cell(0, 12), black, Block.UPDATE_CLIENTS);
        level.addFreshEntity(item);
        Pig pig = MinecraftEntityTypes.PIG.create(level, EntitySpawnReason.COMMAND);
        pig.setNoAi(true);
        pig.setPersistenceRequired();
        pig.snapTo(DESTINATION.getX() + 4.6D, DESTINATION.getY() + 1.0D, DESTINATION.getZ() + FRONT + 0.5D, 90.0F, 0.0F);
        level.addFreshEntity(pig);
        driver = new Driver(level, pig);
    }

    /** Fills {@code biome} over the full height of the columns from {@code from} to {@code to}. */
    static void biome(MinecraftServer server, BlockPos from, BlockPos to, String biome) {
        ServerLevel level = server.overworld();
        int slab = BIOME_FILL_LIMIT / ((to.getX() - from.getX() + 1) * (to.getZ() - from.getZ() + 1)) / 4 * 4;
        for (int bottom = level.getMinY(); bottom <= level.getMaxY(); bottom += slab) {
            int top = Math.min(bottom + slab - 1, level.getMaxY());
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "fillbiome " + from.getX() + " " + bottom + " "
                + from.getZ() + " " + to.getX() + " " + top + " " + to.getZ() + " " + biome);
        }
    }

    /** A destination block at height {@code y} and column {@code x} of the cell layer. */
    private static BlockPos cell(int y, int x) {
        return DESTINATION.offset(x, y, FRONT);
    }

    /** A liquid behind glass, walled on its sides, below and above. */
    private static void liquid(ServerLevel level, BlockPos position, BlockState liquid, BlockState wall) {
        ring(level, position, wall);
        level.setBlock(position.south(), Blocks.GLASS.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(position, liquid, Block.UPDATE_CLIENTS);
    }

    private static void ring(ServerLevel level, BlockPos center, BlockState state) {
        for (Direction direction : new Direction[] {Direction.UP, Direction.DOWN, Direction.EAST, Direction.WEST}) {
            level.setBlock(center.relative(direction), state, Block.UPDATE_CLIENTS);
        }
    }

    /**
     * Places or clears the near cells: a campfire and walled lava between the viewer and the view, at the source and at
     * the same place relative to the destination plane, so the direct capture shows them where the view capture does.
     */
    private static void setNear(MinecraftServer server, boolean present) {
        ServerLevel level = server.overworld();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState black = present ? MinecraftDyedItems.concreteBlock(DyeColor.BLACK).defaultBlockState() : air;
        for (BlockPos plane : new BlockPos[] {SOURCE, DESTINATION}) {
            level.setBlock(plane.offset(3, 2, NEAR), present ? Blocks.CAMPFIRE.defaultBlockState() : air, Block.UPDATE_CLIENTS);
            BlockPos lava = plane.offset(5, 3, NEAR);
            level.setBlock(lava.north(), black, Block.UPDATE_CLIENTS);
            ring(level, lava, black);
            level.setBlock(lava.south(), present ? Blocks.GLASS.defaultBlockState() : air, Block.UPDATE_CLIENTS);
            level.setBlock(lava, present ? Blocks.LAVA.defaultBlockState() : air, Block.UPDATE_CLIENTS);
        }
    }

    /** Motion of the near cells over captures taken while they stand in front of the aperture. */
    private static void nearMotion(ClientGameTestContext context, TestSingleplayerContext world, Pose pose, Path output, String name,
                                   Phase phase) {
        world.getServer().runOnServer(server -> setNear(server, true));
        context.waitTicks(SETTLE_TICKS);
        List<FramebufferProbe> frames = new ArrayList<>();
        for (int sample = 0; sample < SAMPLES; sample++) {
            frames.add(capture(context, pose, output.resolve(name + "-near-" + sample + ".png")));
            context.waitTicks(SAMPLE_TICKS);
        }
        for (Cell cell : NEAR_CELLS) {
            phase.motion.put(cell.name, motion(frames, phase.rects.get(cell.name)));
        }
        world.getServer().runOnServer(server -> setNear(server, false));
        context.waitTicks(SAMPLE_TICKS);
    }

    private static void setLamp(MinecraftServer server, boolean lit) {
        server.overworld().setBlock(cell(1, 8), Blocks.REDSTONE_LAMP.defaultBlockState().setValue(RedstoneLampBlock.LIT, lit), Block.UPDATE_CLIENTS);
    }

    private static synchronized void listen() {
        if (listening) {
            return;
        }
        listening = true;
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            Driver current = driver;
            if (current != null) {
                current.tick();
            }
        });
    }

    /** Opens and closes the chest, rings the bell and walks the pig to and fro, from the server tick. */
    private static final class Driver {
        private final ServerLevel level;
        private final Pig pig;
        private int ticks;
        private double direction = 1.0D;

        private Driver(ServerLevel level, Pig pig) {
            this.level = level;
            this.pig = pig;
        }

        private void tick() {
            ticks++;
            if (ticks % 20 == 0) {
                level.blockEvent(cell(1, -2), Blocks.CHEST, 1, (ticks / 20) % 2);
            }
            if (ticks % 30 == 0) {
                ((BellBlock) Blocks.BELL).attemptToRing(level, cell(1, 0), Direction.SOUTH);
            }
            double x = pig.getX() + PIG_SPEED * direction;
            if (x > DESTINATION.getX() + 6.4D || x < DESTINATION.getX() + 4.6D) {
                direction = -direction;
            }
            pig.snapTo(x, pig.getY(), pig.getZ(), direction > 0.0D ? -90.0F : 90.0F, 0.0F);
            pig.setYHeadRot(direction > 0.0D ? -90.0F : 90.0F);
        }
    }

    private static List<UUID> pair(MinecraftServer server, ServerPlayer player) {
        WormholesModRuntime wormholes = runtime(server);
        ServerLevel overworld = server.overworld();
        MinecraftPortal source = portal(wormholes, player, overworld, SOURCE);
        MinecraftPortal exit = portal(wormholes, player, overworld, DESTINATION);
        if (!wormholes.portals().link(player, source.getId(), exit.getId())) {
            throw new AssertionError("portal link rejected");
        }
        return List.of(source.getId(), exit.getId());
    }

    private static MinecraftPortal portal(WormholesModRuntime wormholes, ServerPlayer player, ServerLevel level, BlockPos min) {
        List<BlockPos> cells = new ArrayList<>(WIDTH * HEIGHT);
        for (int x = 0; x < WIDTH; x++) {
            for (int y = 0; y < HEIGHT; y++) {
                cells.add(min.offset(x, y, 0));
            }
        }
        MinecraftPortal portal = wormholes.portals().create(player.getUUID(), level, cells, PortalType.PORTAL, new Vec3(0.0D, 0.0D, -1.0D));
        if (portal == null) {
            throw new AssertionError("portal creation rejected at " + min);
        }
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        portal.setOrientation(OrientationPolicy.FRAME);
        wormholes.portals().save(portal);
        return portal;
    }

    /** The camera pose the view draws from: the eye and its looking direction carried through the view's transform. */
    private static Pose through(ViewGeometry.Mapping mapping, Pose pose) {
        Vec3 look = Vec3.directionFromRotation(pose.pitch(), pose.yaw());
        Vec3d mapped = mapping.toDestination().direction(new Vec3d(look.x, look.y, look.z));
        float yaw = (float) Math.toDegrees(Math.atan2(-mapped.x(), mapped.z()));
        float pitch = (float) Math.toDegrees(-Math.asin(Math.max(-1.0D, Math.min(1.0D, mapped.y()))));
        return new Pose(mapping.destination(pose.eye()), yaw, pitch);
    }

    private static void place(ClientGameTestContext context, TestSingleplayerContext world, Pose pose) {
        world.getServer().runOnServer(server -> FabricConnection.of(world).getServerPlayer().teleportTo(server.overworld(), pose.eye().x,
            pose.eye().y - EYE_HEIGHT, pose.eye().z, Set.of(), pose.yaw(), pose.pitch(), false));
        context.waitFor(client -> client.player != null
            && client.player.position().distanceTo(pose.eye().subtract(0.0D, EYE_HEIGHT, 0.0D)) < 0.05D, TIMEOUT_TICKS);
        context.runOnClient(client -> apply(client, pose));
        context.getInput().lookAt(pose.yaw(), pose.pitch());
    }

    private static void apply(Minecraft client, Pose pose) {
        LocalPlayer player = client.player;
        player.snapTo(pose.eye().x, pose.eye().y - EYE_HEIGHT, pose.eye().z, pose.yaw(), pose.pitch());
        player.setOldPosAndRot();
        player.setYHeadRot(pose.yaw());
        player.yHeadRotO = pose.yaw();
        player.setDeltaMovement(Vec3.ZERO);
        player.getAbilities().flying = true;
    }

    private static FramebufferProbe capture(ClientGameTestContext context, Pose pose, Path file) {
        context.runOnClient(client -> apply(client, pose));
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        context.runOnClient(client -> FramebufferProbe.capture(client, file, captured::set));
        context.waitFor(client -> captured.get() != null, TIMEOUT_TICKS);
        return captured.get();
    }

    private static void forceload(MinecraftServer server, BlockPos from, BlockPos to) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "forceload add " + from.getX() + " " + from.getZ() + " "
            + to.getX() + " " + to.getZ());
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

    /** A rectangle on the cell layer: columns {@code x} to {@code x + width}, heights {@code y + bottom} to {@code y + top}. */
    /** A measured area; {@code depth} is its distance in front of the destination plane, positive for a near cell. */
    private record Cell(String name, char category, int x, int y, double bottom, double top, int width, int depth) {
        private Cell(String name, char category, int x, int y, double bottom, double top, int width) {
            this(name, category, x, y, bottom, top, width, FRONT);
        }

        private Cell(String name, char category, int x, int y, double bottom, double top) {
            this(name, category, x, y, bottom, top, 1, FRONT);
        }
    }

    private static final class Phase {
        private final Map<String, Double> motion = new LinkedHashMap<>();
        private Map<String, int[]> rects;
        private double noise;
        private int lampTicks;
        private double beam;
        private int skyNoon;
        private int skyDusk;
        private double wet;
        private double dry;
        private long compiles;
        private List<String> compileCallers = List.of();
    }

    private record Pose(Vec3 eye, float yaw, float pitch) {
    }
}
