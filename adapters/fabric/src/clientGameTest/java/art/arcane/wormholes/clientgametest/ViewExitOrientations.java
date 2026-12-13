package art.arcane.wormholes.clientgametest;

import art.arcane.optics.frame.Frame;
import art.arcane.optics.frame.QuarterTurn;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Axis;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalDefinition;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.transit.OrientationPolicy;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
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
import java.util.UUID;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * One source wall seen from 5 and 12 blocks, linked in turn to exits facing each axis, a floor exit and a rolled exit,
 * each centred on a section corner. Behind every exit a lime wall fills the view; in front of it, between the exit and
 * the mapped camera, a red wall must be clipped away. A clip plane in the wrong space cuts a section's lime away or keeps
 * its red, so every sampled pixel inside the source aperture must read lime.
 */
final class ViewExitOrientations {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "WORMHOLES_VIEW_EXIT_ORIENTATION";
    private static final PortalDefinition SOURCE = PortalDefinition.builder().facing(Face.S).center(new Vec3d(96.5D, 144.5D, 16.5D))
        .size(3, 3).build();
    private static final double[] DISTANCES = {5.0D, 12.0D};
    /** Layers from the exit plane: the lime wall on the content side, the red wall on the mapped camera's side. */
    private static final int CONTENT_LAYER = 2;
    private static final int FRONT_LAYER = 3;
    private static final int CLEAR_DEPTH = 14;
    private static final int SPAN = 6;
    private static final int SAMPLES = 7;
    /** How far from the aperture's centre the samples reach, 0.4 blocks inside its edge. */
    private static final double SAMPLE_REACH = 1.1D;
    private static final double DOMINANCE = 1.25D;

    private ViewExitOrientations() {
    }

    private record Exit(String label, PortalDefinition definition) {
    }

    static List<String> check(ClientGameTestContext context, TestSingleplayerContext world, ServerPlayer player, Path output) {
        List<String> failures = new ArrayList<>();
        world.getServer().runOnServer(server -> clear(server.overworld(), SOURCE));
        for (Exit exit : exits()) {
            Similarity mapping = SOURCE.toward(exit.definition(), true);
            int side = cameraSide(mapping, exit.definition());
            world.getServer().runOnServer(server -> build(server, exit.definition(), side));
            List<UUID> pair = world.getServer().computeOnServer(server -> pair(server, player, exit.definition()));
            try {
                ViewIntegrityClientGameTest.place(context, world, pose(DISTANCES[0]));
                FabricConnection.of(world).waitForChunksRender();
                String mismatch = "no armed view";
                for (int tick = 0; tick < ViewIntegrityClientGameTest.TIMEOUT_TICKS && mismatch != null; tick++) {
                    context.waitTicks(1);
                    mismatch = context.computeOnClient(client -> mappingMismatch(client, mapping));
                }
                if (mismatch != null) {
                    failures.add(exit.label() + ": " + mismatch);
                    continue;
                }
                for (double distance : DISTANCES) {
                    ViewIntegrityClientGameTest.Pose pose = pose(distance);
                    ViewIntegrityClientGameTest.place(context, world, pose);
                    context.waitTicks(ViewIntegrityClientGameTest.SETTLE_TICKS);
                    String label = String.format(Locale.ROOT, "%s-%.0f", exit.label(), distance);
                    FramebufferProbe frame = ViewIntegrityClientGameTest.steady(context, pose, output.resolve("exit-" + label + ".png"));
                    String failure = context.computeOnClient(client -> samples(client, frame, label));
                    if (failure != null) {
                        failures.add(failure);
                    }
                }
            } finally {
                world.getServer().runOnServer(server -> {
                    WormholesModRuntime runtime = runtime(server);
                    for (UUID id : pair) {
                        runtime.portals().remove(player, id);
                    }
                });
            }
        }
        return failures;
    }

    private static List<Exit> exits() {
        return List.of(new Exit("north", exit(Face.N, 0)), new Exit("east", exit(Face.E, 1)), new Exit("south", exit(Face.S, 2)),
            new Exit("floor", exit(Face.U, 3)), new Exit("east-rolled", exit(Face.E, 4).rotatedAbout(Axis.X, QuarterTurn.DEGREES_90)));
    }

    /** A 3x3 exit whose middle cell sits on a section corner, so its view and both walls span several sections. */
    private static PortalDefinition exit(Face facing, int slot) {
        return PortalDefinition.builder().facing(facing).center(new Vec3d(4096.5D + slot * 64.0D, 144.5D, 4096.5D)).size(3, 3).build();
    }

    private static ViewIntegrityClientGameTest.Pose pose(double distance) {
        Vec3d offset = vector(SOURCE.frame().getNormal()).multiply(distance);
        Vec3d eye = SOURCE.origin().add(offset);
        Angles.Look look = Angles.look(-offset.x(), -offset.y(), -offset.z());
        return new ViewIntegrityClientGameTest.Pose(new Vec3(eye.x(), eye.y(), eye.z()), look.yaw(), look.pitch());
    }

    /** The side of the exit plane the mapped camera stands on, the same for every sampled distance. */
    private static int cameraSide(Similarity mapping, PortalDefinition exit) {
        double distance = vector(exit.frame().getNormal()).dot(mapping.point(eye()).subtract(exit.origin()));
        return distance >= 0.0D ? 1 : -1;
    }

    private static Vec3d eye() {
        Vec3 eye = pose(DISTANCES[0]).eye();
        return new Vec3d(eye.x, eye.y, eye.z);
    }

    private static String mappingMismatch(Minecraft client, Similarity expected) {
        PortalView view = ViewGeometry.view(client, ViewIntegrityClientGameTest.OVERWORLD, origin());
        if (view == null || !NativeClientViewAssertions.drawn(view)) {
            return "no drawn view";
        }
        Vec3d eye = eye();
        double drift = view.toDestination().point(eye).distance(expected.point(eye));
        return drift < 0.01D ? null : String.format(Locale.ROOT, "the armed view maps the camera %.3f blocks from the fixture's mapping", drift);
    }

    private static String samples(Minecraft client, FramebufferProbe frame, String label) {
        Frame source = SOURCE.frame();
        Vec3d right = vector(source.getRight());
        Vec3d up = vector(source.getUp());
        int lime = 0;
        int red = 0;
        int other = 0;
        String first = null;
        for (int row = 0; row < SAMPLES; row++) {
            for (int column = 0; column < SAMPLES; column++) {
                double across = -SAMPLE_REACH + 2.0D * SAMPLE_REACH * column / (SAMPLES - 1);
                double along = -SAMPLE_REACH + 2.0D * SAMPLE_REACH * row / (SAMPLES - 1);
                Vec3d point = SOURCE.origin().add(right.multiply(across)).add(up.multiply(along));
                int[] pixel = ViewGeometry.screen(client, new Vec3(point.x(), point.y(), point.z()));
                if (pixel == null) {
                    return label + ": an aperture sample is outside the framebuffer";
                }
                int colour = frame.average(pixel[0], pixel[1], 1);
                int r = colour >> 16 & 255;
                int g = colour >> 8 & 255;
                int b = colour & 255;
                if (g > 35 && g > r * DOMINANCE && g > b * DOMINANCE) {
                    lime++;
                    continue;
                }
                if (r > 35 && r > g * DOMINANCE && r > b * DOMINANCE) {
                    red++;
                } else {
                    other++;
                }
                if (first == null) {
                    first = String.format(Locale.ROOT, "#%06x at %d,%d (%.1f, %.1f)", colour & 0xFFFFFF, pixel[0], pixel[1], across, along);
                }
            }
        }
        LOGGER.info("{} {} lime={} red={} other={} first={}", LINE, label, lime, red, other, first);
        if (red + other == 0) {
            return null;
        }
        return String.format(Locale.ROOT, "%s: %d of %d aperture samples are not the content behind the exit (%d red from in front of it, "
            + "%d missing), first %s", label, red + other, SAMPLES * SAMPLES, red, other, first);
    }

    private static List<UUID> pair(MinecraftServer server, ServerPlayer player, PortalDefinition exit) {
        WormholesModRuntime runtime = runtime(server);
        MinecraftPortal source = portal(runtime, server.overworld(), player, SOURCE);
        MinecraftPortal destination = portal(runtime, server.overworld(), player, exit);
        if (!runtime.portals().link(player, source.getId(), destination.getId())) {
            throw new AssertionError("exit orientation link rejected");
        }
        return List.of(source.getId(), destination.getId());
    }

    private static MinecraftPortal portal(WormholesModRuntime runtime, ServerLevel level, ServerPlayer player, PortalDefinition definition) {
        List<BlockPos> cells = new ArrayList<>();
        for (Vec3d cell : definition.aperture().getBlockPositions()) {
            cells.add(new BlockPos(cell.blockX(), cell.blockY(), cell.blockZ()));
        }
        Face normal = definition.frame().getNormal();
        MinecraftPortal portal = runtime.portals().create(player.getUUID(), level, cells, PortalType.PORTAL,
            new Vec3(normal.x(), normal.y(), normal.z()));
        if (portal == null) {
            throw new AssertionError("exit orientation portal rejected at " + definition.origin());
        }
        portal.setFrame(definition.frame());
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        portal.setOrientation(OrientationPolicy.FRAME);
        runtime.portals().save(portal);
        return portal;
    }

    /** Clears around the exit, then puts the lime wall behind it and the red wall between it and the mapped camera. */
    private static void build(MinecraftServer server, PortalDefinition exit, int side) {
        BlockPos center = block(exit.origin());
        ViewIntegrityClientGameTest.forceload(server, ViewIntegrityClientGameTest.OVERWORLD, center.offset(-CLEAR_DEPTH, 0, -CLEAR_DEPTH),
            center.offset(CLEAR_DEPTH, 0, CLEAR_DEPTH));
        ServerLevel level = server.overworld();
        clear(level, exit);
        layer(level, exit, -side * CONTENT_LAYER, MinecraftDyedItems.concreteBlock(DyeColor.LIME).defaultBlockState());
        layer(level, exit, side * FRONT_LAYER, MinecraftDyedItems.concreteBlock(DyeColor.RED).defaultBlockState());
    }

    /** Air {@link #CLEAR_DEPTH} layers to both sides of the definition's plane, {@link #SPAN} blocks across. */
    private static void clear(ServerLevel level, PortalDefinition definition) {
        for (int depth = -CLEAR_DEPTH; depth <= CLEAR_DEPTH; depth++) {
            layer(level, definition, depth, Blocks.AIR.defaultBlockState());
        }
    }

    private static void layer(ServerLevel level, PortalDefinition definition, int depth, BlockState state) {
        Frame frame = definition.frame();
        Vec3d normal = vector(frame.getNormal());
        Vec3d right = vector(frame.getRight());
        Vec3d up = vector(frame.getUp());
        for (int across = -SPAN; across <= SPAN; across++) {
            for (int along = -SPAN; along <= SPAN; along++) {
                Vec3d point = definition.origin().add(normal.multiply(depth)).add(right.multiply(across)).add(up.multiply(along));
                level.setBlock(block(point), state, Block.UPDATE_CLIENTS);
            }
        }
    }

    private static BlockPos block(Vec3d point) {
        return BlockPos.containing(point.x(), point.y(), point.z());
    }

    private static Vec3 origin() {
        return new Vec3(SOURCE.origin().x(), SOURCE.origin().y(), SOURCE.origin().z());
    }

    private static Vec3d vector(Face face) {
        return new Vec3d(face.x(), face.y(), face.z());
    }
}
