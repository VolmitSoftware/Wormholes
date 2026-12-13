package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * A portal view must be shaded as its destination is when you stand in it. A rig, a white wall with a sunlit face and the
 * shadow of an overhang, a pool of water in front of it and the sky above, stands at the destination of each portal, whose
 * aperture fills the whole view from a bare stand. Each view is captured through its portal, then the portal pair is
 * removed and the same rig is captured directly from where the view looked from (the view's camera in the destination),
 * with the same framing; the two frames are compared region by region and by the wall's mean luminance and hue. Within a
 * dimension and into the Nether the lit and shadowed wall, the sky and the wall's tone must match. The camera's shadow map
 * does not cover another dimension, so a view into a lit one is unshadowed and the overhang's shadow is only reported:
 * for the overworld seen from elsewhere the sunlit wall, the sky and the tone of the wall's lit band must match, for the
 * End seen from the overworld the wall its key light reaches and the sky. The pool's surface must match wherever the view
 * mirrors the wall as the camera there sees it: within a dimension and into the Nether and the End. The overworld seen from
 * elsewhere mirrors the wall unshadowed, so its pool is only reported. The cloud layer's wind is held still so the
 * direct capture, taken after the portal one, sees the same cloud shadow. Run alone with gametest.py --metal to check
 * Metal Shaders, or on any renderer for the same contract.
 */
public final class MetalShadedViewClientGameTest implements FabricClientGameTest {
    public static final String SHADING_LINE = "WORMHOLES_STREAMED_SHADING";
    public static final String REGION_LINE = "WORMHOLES_SHADED_REGION";
    public static final String TONE_LINE = "WORMHOLES_SHADED_TONE";
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final BlockPos SOURCE = new BlockPos(-300, 110, 300);
    private static final BlockPos DESTINATION = new BlockPos(-320, 110, 300);
    private static final BlockPos ROTATED_SOURCE = new BlockPos(-300, 110, 700);
    private static final BlockPos ROTATED_DESTINATION = new BlockPos(-340, 110, 700);
    private static final float NORTH_YAW = 180.0F;
    private static final BlockPos END_SOURCE = new BlockPos(-300, 110, 500);
    private static final BlockPos END_DESTINATION = new BlockPos(100, 80, 0);
    private static final BlockPos END_SAME_SOURCE = new BlockPos(100, 80, 200);
    private static final BlockPos END_SAME_DESTINATION = new BlockPos(60, 80, 200);
    private static final BlockPos NETHER_SOURCE = new BlockPos(-300, 110, 900);
    private static final BlockPos NETHER_DESTINATION = new BlockPos(100, 90, 0);
    private static final BlockPos NETHER_RETURN_SOURCE = new BlockPos(100, 90, 200);
    /** Between the same-dimension and End rigs, under the same open sky: a view of the overworld from elsewhere has no cloud shadow either. */
    private static final BlockPos OVERWORLD_FROM_NETHER = new BlockPos(-300, 110, 400);
    private static final double TONE_LUMA = 12.0D;
    private static final double TONE_HUE = 12.0D;
    private static final double TONE_SATURATION = 0.1D;
    private static final double TONE_WALL_HALF_WIDTH = 5.5D;
    private static final double TONE_WALL_BOTTOM = 0.5D;
    private static final double TONE_WALL_TOP = 5.0D;
    private static final double TONE_LIT_BOTTOM = 0.2D;
    private static final double TONE_LIT_TOP = 1.4D;
    private static final String CLOUD_WIND = "mcopt.shade.clouds.wind";
    private static final int APERTURE_WIDTH = 9;
    private static final int APERTURE_HEIGHT = 7;
    private static final int WALL_DEPTH = 12;
    private static final int OVERHANG_DEPTH = 6;
    private static final double EYE_HEIGHT = 1.62D;
    private static final double EYE_ABOVE_SILL = 2.62D;
    private static final double STAND_DISTANCE = 3.0D;
    private static final int TIMEOUT_TICKS = 600;
    private static final int SETTLE_TICKS = 80;
    private static final int PROBE_RADIUS = 6;
    private static final int WALL_TOLERANCE = 14;
    private static final int SKY_TOLERANCE = 14;
    private static final int SHADOW_CONTRAST = 12;
    private static final int CLOUD_BLOCK = 32;
    private static final int CLOUD_BAND_ROWS = 400;
    private static final int CLOUD_BAND_TOP = 96;
    private static final double CLOUD_EDGE_DEVIATION = 15.0D;
    private static final double CLOUD_DETAIL_SHARE = 0.5D;
    private static final float SKY_PITCH = -20.0F;
    private static final int SKY_SETTLE_TICKS = 40;
    private static final int CLOUD_MARGIN = 220;
    private static final Region LIT = new Region("lit", -WALL_DEPTH + 1, 1.0D, 0.5D, WALL_TOLERANCE);
    private static final Region SHADOW = new Region("shadow", -WALL_DEPTH + 1, 4.8D, 0.5D, WALL_TOLERANCE);
    private static final Region SKY = new Region("sky", -WALL_DEPTH + 1, 10.0D, 0.5D, SKY_TOLERANCE);
    /** The wall's south end near the floor, which the End's fixed key light (from the south-east, 55 degrees up) reaches past the overhang. */
    private static final Region KEY_LIT = new Region("key-lit", -WALL_DEPTH + 1, 0.7D, 7.25D, WALL_TOLERANCE);
    private static final Region[] REGIONS = {LIT, SHADOW, SKY, KEY_LIT};
    /** The pool's surface (source water, 14/16 of a block above the floor's top) inside a half-block margin: x west of the sill, z from the aperture's centre line. */
    private static final double POOL_SURFACE = -0.125D;
    private static final double POOL_WEST = -4.5D;
    private static final double POOL_EAST = -1.5D;
    private static final double POOL_NORTH = -1.5D;
    private static final double POOL_SOUTH = 2.5D;
    private static final int POOL_SAMPLES = 5;
    private static final int POOL_RADIUS = 2;
    private static final int WATER_TOLERANCE = 14;
    /** The regions a view must match where the renderer has everything it has for its own camera. */
    private static final Set<Region> WHOLE = Set.of(LIT, SHADOW, SKY);
    /** The regions a view of the overworld from another dimension must match: it has no shadow map there. */
    private static final Set<Region> UNSHADOWED = Set.of(LIT, SKY);
    /** The regions a view of the End from the overworld must match: no shadow map there either, so the wall its key light reaches and the sky. */
    private static final Set<Region> END_UNSHADOWED = Set.of(KEY_LIT, SKY);

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enable();
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            FabricConnection connection = FabricConnection.of(singleplayer);
            FabricSeamlessClient client = new FabricSeamlessClient(context, connection);
            FabricSeamlessServer server = new FabricSeamlessServer(singleplayer.getServer(), connection);
            SeamlessScenario.join(client);
            SeamlessScenario.assertSeamlessNegotiated(client);
            Pairs pairs = server.computeOnServer(minecraftServer -> build(minecraftServer, connection.getServerPlayer()));
            client.runOnClient(minecraft -> {
                minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                minecraft.options.cloudStatus().set(CloudStatus.FANCY);
                if (!ClientGui.hudHidden(minecraft)) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            String wind = System.getProperty(CLOUD_WIND);
            System.setProperty(CLOUD_WIND, "0");
            try {
                List<String> failures = new ArrayList<>();
                stand(client, server, connection, Level.OVERWORLD, SOURCE, true);
                shadingLine(client);
                Capture portal = captureRig(client, "portal", SOURCE);
                FramebufferProbe portalSky = skyward(client, "portal-sky");
                stand(client, server, connection, Level.OVERWORLD, ROTATED_SOURCE, true);
                FramebufferProbe rotated = skyward(client, "rotated-portal");
                server.removePortals(pairs.same());
                server.removePortals(pairs.rotated());
                stand(client, server, connection, Level.OVERWORLD, DESTINATION, false);
                Capture direct = captureRig(client, "direct", DESTINATION);
                FramebufferProbe directSky = skyward(client, "direct-sky");
                standAt(client, server, connection, Level.OVERWORLD, rotatedEye(), NORTH_YAW, SKY_PITCH, false);
                FramebufferProbe directRotated = capture(client, output(client, "direct-rotated"));
                compare("", direct, portal, WHOLE, Tone.WALL, true, failures);
                clouds("clouds", directSky, portalSky, failures);
                clouds("clouds-rotated", directRotated, rotated, failures);

                stand(client, server, connection, Level.OVERWORLD, END_SOURCE, true);
                Capture endPortal = captureRig(client, "end-portal", END_SOURCE);
                stand(client, server, connection, Level.END, END_DESTINATION, true);
                Capture fromEnd = captureRig(client, "overworld-from-end-portal", END_DESTINATION);
                stand(client, server, connection, Level.END, END_SAME_SOURCE, true);
                Capture endSame = captureRig(client, "end-same-portal", END_SAME_SOURCE);
                server.removePortals(pairs.end());
                server.removePortals(pairs.endSame());
                stand(client, server, connection, Level.END, END_DESTINATION, false);
                Capture endDirect = captureRig(client, "end-direct", END_DESTINATION);
                stand(client, server, connection, Level.END, END_SAME_DESTINATION, false);
                Capture endSameDirect = captureRig(client, "end-same-direct", END_SAME_DESTINATION);
                stand(client, server, connection, Level.OVERWORLD, END_SOURCE, false);
                Capture fromEndDirect = captureRig(client, "overworld-from-end-direct", END_SOURCE);
                compare("end", endDirect, endPortal, END_UNSHADOWED, Tone.NONE, true, failures);
                compare("end-same", endSameDirect, endSame, WHOLE, Tone.WALL, true, failures);
                compare("from-end", fromEndDirect, fromEnd, UNSHADOWED, Tone.LIT_BAND, false, failures);

                stand(client, server, connection, Level.OVERWORLD, NETHER_SOURCE, true);
                Capture netherPortal = captureRig(client, "nether-portal", NETHER_SOURCE);
                stand(client, server, connection, Level.NETHER, NETHER_RETURN_SOURCE, true);
                Capture fromNether = captureRig(client, "overworld-from-nether-portal", NETHER_RETURN_SOURCE);
                server.removePortals(pairs.nether());
                stand(client, server, connection, Level.NETHER, NETHER_DESTINATION, false);
                Capture netherDirect = captureRig(client, "nether-direct", NETHER_DESTINATION);
                stand(client, server, connection, Level.OVERWORLD, OVERWORLD_FROM_NETHER, false);
                Capture fromNetherDirect = captureRig(client, "overworld-from-nether-direct", OVERWORLD_FROM_NETHER);
                compare("nether", netherDirect, netherPortal, WHOLE, Tone.WALL, true, failures);
                compare("from-nether", fromNetherDirect, fromNether, UNSHADOWED, Tone.LIT_BAND, false, failures);
                SeamlessScenario.assertTrue(failures.isEmpty(), String.join("; ", failures));
            } finally {
                if (wind == null) {
                    System.clearProperty(CLOUD_WIND);
                } else {
                    System.setProperty(CLOUD_WIND, wind);
                }
            }
        }
    }

    /** The rig's regions and the tone of its whole wall and of the wall's lit band below the overhang's shadow, as one stand saw them. */
    private record Capture(int[][] means, double[] wall, double[] litBand, int[] water) {
    }

    /** Each portal pair's ids, removed before the rigs they show are captured directly. */
    private record Pairs(List<UUID> same, List<UUID> rotated, List<UUID> end, List<UUID> endSame, List<UUID> nether) {
    }

    private static Capture captureRig(FabricSeamlessClient client, String name, BlockPos site) {
        FramebufferProbe frame = capture(client, output(client, name));
        return new Capture(means(client, frame, site), wallTone(client, frame, site, TONE_WALL_BOTTOM, TONE_WALL_TOP),
            wallTone(client, frame, site, TONE_LIT_BOTTOM, TONE_LIT_TOP), pool(client, frame, site));
    }

    /** The mean colour of the pool's surface: a grid of points over it, each averaged over a few pixels around where it projects. */
    private static int[] pool(FabricSeamlessClient client, FramebufferProbe frame, BlockPos site) {
        long red = 0L;
        long green = 0L;
        long blue = 0L;
        int count = 0;
        for (int i = 0; i < POOL_SAMPLES; i++) {
            for (int j = 0; j < POOL_SAMPLES; j++) {
                double dx = POOL_WEST + (POOL_EAST - POOL_WEST) * i / (POOL_SAMPLES - 1);
                double dz = POOL_NORTH + (POOL_SOUTH - POOL_NORTH) * j / (POOL_SAMPLES - 1);
                Vec3 point = new Vec3(site.getX() + dx, site.getY() + POOL_SURFACE, site.getZ() + APERTURE_WIDTH / 2 + dz);
                int[] pixel = client.computeOnClient(minecraft -> FramebufferProbe.screen(minecraft, point));
                SeamlessScenario.assertTrue(pixel != null, "the pool projects off screen from " + site);
                int color = frame.average(pixel[0], pixel[1], POOL_RADIUS);
                red += (color >> 16) & 0xFF;
                green += (color >> 8) & 0xFF;
                blue += color & 0xFF;
                count++;
            }
        }
        return new int[] {(int) (red / count), (int) (green / count), (int) (blue / count)};
    }

    private static Pairs build(MinecraftServer server, ServerPlayer actor) {
        WormholesModRuntime runtime = runtime(server);
        ServerLevel level = server.overworld();
        CommandSourceStack source = server.createCommandSourceStack();
        server.getCommands().performPrefixedCommand(source, "time set 2000");
        server.getCommands().performPrefixedCommand(source, "gamerule doDaylightCycle false");
        server.getCommands().performPrefixedCommand(source, "gamerule doWeatherCycle false");
        server.getCommands().performPrefixedCommand(source, "weather clear");
        ServerLevel end = server.getLevel(Level.END);
        ServerLevel nether = server.getLevel(Level.NETHER);
        ground(level, SOURCE);
        backdrop(level, SOURCE);
        ground(level, ROTATED_SOURCE);
        backdrop(level, ROTATED_SOURCE);
        ground(level, ROTATED_DESTINATION);
        rig(level, DESTINATION);
        rig(level, END_SOURCE);
        rig(end, END_DESTINATION);
        ground(end, END_SAME_SOURCE);
        rig(end, END_SAME_DESTINATION);
        ground(level, NETHER_SOURCE);
        rig(nether, NETHER_DESTINATION);
        ground(nether, NETHER_RETURN_SOURCE);
        rig(level, OVERWORLD_FROM_NETHER);
        MinecraftPortal sourcePortal = runtime.portals().create(actor.getUUID(), level, cells(SOURCE), PortalType.WORMHOLE, new Vec3(-1, 0, 0));
        MinecraftPortal destinationPortal = runtime.portals().create(actor.getUUID(), level, cells(DESTINATION), PortalType.WORMHOLE, new Vec3(-1, 0, 0));
        MinecraftPortal rotatedSource = runtime.portals().create(actor.getUUID(), level, cells(ROTATED_SOURCE), PortalType.WORMHOLE, new Vec3(-1, 0, 0));
        MinecraftPortal rotatedDestination = runtime.portals().create(actor.getUUID(), level, northCells(ROTATED_DESTINATION), PortalType.WORMHOLE, new Vec3(0, 0, -1));
        SeamlessScenario.assertTrue(rotatedSource != null && rotatedDestination != null, "rotated shaded view portal creation rejected");
        rotatedSource.setAmbientStyle(AmbientParticleStyle.OFF);
        rotatedDestination.setAmbientStyle(AmbientParticleStyle.OFF);
        SeamlessScenario.assertTrue(runtime.portals().link(actor, rotatedSource.getId(), rotatedDestination.getId()), "rotated shaded view link rejected");
        MinecraftPortal endSource = runtime.portals().create(actor.getUUID(), level, cells(END_SOURCE), PortalType.WORMHOLE, new Vec3(-1, 0, 0));
        MinecraftPortal endDestination = runtime.portals().create(actor.getUUID(), end, cells(END_DESTINATION), PortalType.WORMHOLE, new Vec3(-1, 0, 0));
        MinecraftPortal endSameSource = runtime.portals().create(actor.getUUID(), end, cells(END_SAME_SOURCE), PortalType.WORMHOLE, new Vec3(-1, 0, 0));
        MinecraftPortal endSameDestination = runtime.portals().create(actor.getUUID(), end, cells(END_SAME_DESTINATION), PortalType.WORMHOLE, new Vec3(-1, 0, 0));
        SeamlessScenario.assertTrue(sourcePortal != null && destinationPortal != null && endSource != null && endDestination != null
            && endSameSource != null && endSameDestination != null, "shaded view portal creation rejected");
        for (MinecraftPortal portal : List.of(sourcePortal, destinationPortal, endSource, endDestination, endSameSource, endSameDestination)) {
            portal.setAmbientStyle(AmbientParticleStyle.OFF);
        }
        SeamlessScenario.assertTrue(runtime.portals().link(actor, endSameSource.getId(), endSameDestination.getId()), "shaded view End-to-End link rejected");
        MinecraftPortal netherSource = runtime.portals().create(actor.getUUID(), level, cells(NETHER_SOURCE), PortalType.WORMHOLE, new Vec3(-1, 0, 0));
        MinecraftPortal netherDestination = runtime.portals().create(actor.getUUID(), nether, cells(NETHER_DESTINATION), PortalType.WORMHOLE, new Vec3(-1, 0, 0));
        MinecraftPortal netherReturn = runtime.portals().create(actor.getUUID(), nether, cells(NETHER_RETURN_SOURCE), PortalType.WORMHOLE, new Vec3(-1, 0, 0));
        MinecraftPortal overworldFromNether = runtime.portals().create(actor.getUUID(), level, cells(OVERWORLD_FROM_NETHER), PortalType.WORMHOLE, new Vec3(-1, 0, 0));
        SeamlessScenario.assertTrue(netherSource != null && netherDestination != null && netherReturn != null && overworldFromNether != null,
            "shaded view Nether portal creation rejected");
        for (MinecraftPortal portal : List.of(netherSource, netherDestination, netherReturn, overworldFromNether)) {
            portal.setAmbientStyle(AmbientParticleStyle.OFF);
        }
        SeamlessScenario.assertTrue(runtime.portals().link(actor, netherSource.getId(), netherDestination.getId()), "shaded view Nether link rejected");
        SeamlessScenario.assertTrue(runtime.portals().link(actor, netherReturn.getId(), overworldFromNether.getId()), "shaded view Nether return link rejected");
        SeamlessScenario.assertTrue(runtime.portals().link(actor, sourcePortal.getId(), destinationPortal.getId()), "shaded view source link rejected");
        SeamlessScenario.assertTrue(runtime.portals().link(actor, destinationPortal.getId(), sourcePortal.getId()), "shaded view return link rejected");
        SeamlessScenario.assertTrue(runtime.portals().link(actor, endSource.getId(), endDestination.getId()), "shaded view End link rejected");
        SeamlessScenario.assertTrue(runtime.portals().link(actor, endDestination.getId(), endSource.getId()), "shaded view End return link rejected");
        actor.setGameMode(GameType.CREATIVE);
        actor.getAbilities().mayfly = true;
        actor.getAbilities().flying = true;
        actor.onUpdateAbilities();
        return new Pairs(List.of(sourcePortal.getId(), destinationPortal.getId()), List.of(rotatedSource.getId(), rotatedDestination.getId()),
            List.of(endSource.getId(), endDestination.getId()), List.of(endSameSource.getId(), endSameDestination.getId()),
            List.of(netherSource.getId(), netherDestination.getId(), netherReturn.getId(), overworldFromNether.getId()));
    }

    /** The rig west of a site's sill: open ground, a white wall whose east face the morning sun lights under a six-block overhang, and a pool. */
    private static void rig(ServerLevel level, BlockPos site) {
        int centerZ = site.getZ() + APERTURE_WIDTH / 2;
        ground(level, site);
        fill(level, site.getX() - WALL_DEPTH, site.getY() - 1, centerZ - 8, site.getX() - WALL_DEPTH, site.getY() + 7, centerZ + 8, MinecraftDyedItems.concreteBlock(DyeColor.WHITE).defaultBlockState());
        fill(level, site.getX() - WALL_DEPTH + 1, site.getY() + 6, centerZ - 8, site.getX() - WALL_DEPTH + OVERHANG_DEPTH, site.getY() + 6, centerZ + 8, MinecraftDyedItems.concreteBlock(DyeColor.WHITE).defaultBlockState());
        fill(level, site.getX() - 5, site.getY() - 1, centerZ - 2, site.getX() - 2, site.getY() - 1, centerZ + 2, Blocks.WATER.defaultBlockState());
    }

    /**
     * A still magenta wall just behind a source aperture, where the camera's own sky would be, so a view that is not drawn
     * shows no clouds through the aperture.
     */
    private static void backdrop(ServerLevel level, BlockPos site) {
        int centerZ = site.getZ() + APERTURE_WIDTH / 2;
        fill(level, site.getX() - 2, site.getY() - 2, centerZ - 10, site.getX() - 2, site.getY() + 14, centerZ + 10,
            MinecraftDyedItems.concreteBlock(DyeColor.MAGENTA).defaultBlockState());
    }

    /** Open air over a stone floor around a site's sill, so a stand sees nothing but the rig, or the view through the portal. */
    private static void ground(ServerLevel level, BlockPos site) {
        int centerZ = site.getZ() + APERTURE_WIDTH / 2;
        fill(level, site.getX() - 16, site.getY() - 2, centerZ - 10, site.getX() + 6, site.getY() + 14, centerZ + 10, Blocks.AIR.defaultBlockState());
        fill(level, site.getX() - 16, site.getY() - 2, centerZ - 10, site.getX() + 6, site.getY() - 1, centerZ + 10, Blocks.STONE.defaultBlockState());
    }

    /** Writes through the level so the chunks load; the sites are far from the spawn chunks. */
    private static void fill(ServerLevel level, int x1, int y1, int z1, int x2, int y2, int z2, BlockState state) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = x1; x <= x2; x++) {
            for (int z = z1; z <= z2; z++) {
                for (int y = y1; y <= y2; y++) {
                    level.setBlock(cursor.set(x, y, z), state, 3);
                }
            }
        }
    }

    private static void stand(FabricSeamlessClient client, FabricSeamlessServer server, FabricConnection connection, ResourceKey<Level> dimension, BlockPos site,
                              boolean portal) {
        standAt(client, server, connection, dimension, eye(site), 90.0F, 0.0F, portal);
    }

    private static void standAt(FabricSeamlessClient client, FabricSeamlessServer server, FabricConnection connection, ResourceKey<Level> dimension, Vec3 eye,
                                float yaw, float pitch, boolean portal) {
        server.computeOnServer(minecraftServer -> {
            ServerLevel level = minecraftServer.getLevel(dimension);
            ServerPlayer player = connection.getServerPlayer();
            level.setBlockAndUpdate(BlockPos.containing(eye.x, eye.y - EYE_HEIGHT - 0.5D, eye.z), Blocks.BARRIER.defaultBlockState());
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
            return player.teleportTo(level, eye.x, eye.y - EYE_HEIGHT, eye.z, Set.of(), yaw, pitch, false);
        });
        client.waitFor(minecraft -> minecraft.player != null && minecraft.level != null && minecraft.level.dimension() == dimension
            && minecraft.player.position().distanceTo(new Vec3(eye.x, eye.y - EYE_HEIGHT, eye.z)) < 0.05D, TIMEOUT_TICKS);
        client.lookAt(yaw, pitch);
        client.waitForChunksRender();
        if (portal) {
            client.waitFor(minecraft -> PortalStencilRenderer.instance().drawnViews() + ClientPortalRenderer.instance().drawnViews() > 0, TIMEOUT_TICKS);
        }
        client.waitTicks(SETTLE_TICKS);
    }

    /** The same stand tilted up, so most of the frame is sky above the rig; the aperture still covers it from the source stand. */
    private static FramebufferProbe skyward(FabricSeamlessClient client, String name) {
        client.lookAt(90.0F, SKY_PITCH);
        client.waitTicks(SKY_SETTLE_TICKS);
        return capture(client, output(client, name));
    }

    private static Vec3 eye(BlockPos site) {
        return new Vec3(site.getX() + STAND_DISTANCE, site.getY() + EYE_ABOVE_SILL, site.getZ() + APERTURE_WIDTH / 2 + 0.5D);
    }

    /** Where the view through the rotated portal looks from: the source stand turned a quarter turn about the north-facing destination. */
    private static Vec3 rotatedEye() {
        return new Vec3(ROTATED_DESTINATION.getX() + APERTURE_WIDTH / 2 + 0.5D, ROTATED_DESTINATION.getY() + EYE_ABOVE_SILL, ROTATED_DESTINATION.getZ() + STAND_DISTANCE);
    }

    private static void shadingLine(FabricSeamlessClient client) {
        String backend = client.computeOnClient(minecraft -> ClientPortalRenderer.instance().streamedShading().name());
        boolean active = client.computeOnClient(minecraft -> ClientPortalRenderer.instance().streamedShadingActive());
        String backends = client.computeOnClient(minecraft -> PortalBackends.describe());
        int stencil = client.computeOnClient(minecraft -> PortalStencilRenderer.instance().drawnViews());
        int mesh = client.computeOnClient(minecraft -> ClientPortalRenderer.instance().drawnViews());
        LOGGER.info("{} backend={} active={} backends={} stencilViews={} meshViews={}", SHADING_LINE, backend, active, backends, stencil, mesh);
    }

    /** The mean colour of each region, sampled where the rig's point projects from this site's stand. */
    private static int[][] means(FabricSeamlessClient client, FramebufferProbe frame, BlockPos site) {
        int[][] means = new int[REGIONS.length][];
        for (int index = 0; index < REGIONS.length; index++) {
            Region region = REGIONS[index];
            Vec3 point = new Vec3(site.getX() + region.dx(), site.getY() + region.dy(), site.getZ() + APERTURE_WIDTH / 2 + region.dz());
            int[] pixel = client.computeOnClient(minecraft -> FramebufferProbe.screen(minecraft, point));
            SeamlessScenario.assertTrue(pixel != null, "region " + region.name() + " projects off screen from " + site);
            int color = frame.average(pixel[0], pixel[1], PROBE_RADIUS);
            means[index] = new int[] {(color >> 16) & 0xFF, (color >> 8) & 0xFF, color & 0xFF};
        }
        return means;
    }

    /**
     * A view against the direct capture of the same rig from the view's camera: each region's colour, the contrast between
     * the lit and shadowed wall, and the wall's tone. The gated regions must match within their tolerance; the others are
     * reported. The judged tone is the whole wall's for a view with the destination's shadow map, the sunlit band's for the
     * overworld without it, and none for the End without it, whose key light leaves that band in the overhang's shadow.
     * The pool is judged where the view mirrors the wall as the direct capture does.
     */
    private static void compare(String name, Capture direct, Capture portal, Set<Region> gated, Tone tone, boolean waterGated, List<String> failures) {
        int waterDelta = 0;
        for (int channel = 0; channel < 3; channel++) {
            waterDelta = Math.max(waterDelta, Math.abs(direct.water()[channel] - portal.water()[channel]));
        }
        LOGGER.info("{} region={} direct={} portal={} delta={} gated={}", REGION_LINE, label(name, "water"), hex(direct.water()), hex(portal.water()), waterDelta,
            waterGated);
        if (waterGated && waterDelta > WATER_TOLERANCE) {
            failures.add(label(name, "water") + " reads " + hex(portal.water()) + " through the portal against " + hex(direct.water()) + " directly");
        }
        for (int index = 0; index < REGIONS.length; index++) {
            Region region = REGIONS[index];
            int delta = 0;
            for (int channel = 0; channel < 3; channel++) {
                delta = Math.max(delta, Math.abs(direct.means()[index][channel] - portal.means()[index][channel]));
            }
            boolean judged = gated.contains(region);
            LOGGER.info("{} region={} direct={} portal={} delta={} gated={}", REGION_LINE, label(name, region.name()), hex(direct.means()[index]),
                hex(portal.means()[index]), delta, judged);
            if (judged && delta > region.tolerance()) {
                failures.add(label(name, region.name()) + " reads " + hex(portal.means()[index]) + " through the portal against " + hex(direct.means()[index]) + " directly");
            }
        }
        int directContrast = luma(direct.means()[0]) - luma(direct.means()[1]);
        int portalContrast = luma(portal.means()[0]) - luma(portal.means()[1]);
        LOGGER.info("{} region={} direct={} portal={}", REGION_LINE, label(name, "contrast"), directContrast, portalContrast);
        if (name.isEmpty() && directContrast < SHADOW_CONTRAST) {
            failures.add("the overhang casts no shadow on the directly seen wall: lit " + hex(direct.means()[0]) + " shadow " + hex(direct.means()[1]));
        }
        compareTone(label(name, "wall"), direct.wall(), portal.wall(), tone == Tone.WALL, failures);
        compareTone(label(name, "lit-band"), direct.litBand(), portal.litBand(), tone == Tone.LIT_BAND, failures);
    }

    /**
     * Cloud detail over the sky band of the tilted captures, inside the aperture from the source stand: the clouds drift
     * between the two captures, so blocks are not compared one to one; instead each frame's mean luma over the band and
     * the largest and 90th-percentile luma deviation of its blocks say whether the view carries clouds with edges, as the
     * direct view does, or a smooth stand-in. When the direct sky has cloud edges the view must keep at least half of them.
     */
    private static void clouds(String name, FramebufferProbe direct, FramebufferProbe portal, List<String> failures) {
        double[] directBand = band(direct);
        double[] portalBand = band(portal);
        LOGGER.info("{} region={} directLuma={} portalLuma={} directDeviationMax={} portalDeviationMax={} directDeviationP90={} portalDeviationP90={}",
            REGION_LINE, name, Math.round(directBand[0]), Math.round(portalBand[0]), String.format("%.1f", directBand[1]), String.format("%.1f", portalBand[1]),
            String.format("%.1f", directBand[2]), String.format("%.1f", portalBand[2]));
        if (directBand[1] >= CLOUD_EDGE_DEVIATION && portalBand[1] < directBand[1] * CLOUD_DETAIL_SHARE) {
            failures.add(name + " through the portal keep a largest block deviation of " + String.format("%.1f", portalBand[1])
                + " against " + String.format("%.1f", directBand[1]) + " directly");
        }
    }

    /** Mean luma, the largest and the 90th-percentile block luma deviation over the sky band. */
    private static double[] band(FramebufferProbe frame) {
        List<Double> deviations = new ArrayList<>();
        double luma = 0.0D;
        for (int y = CLOUD_BAND_TOP; y + CLOUD_BLOCK <= Math.min(CLOUD_BAND_ROWS, frame.height()); y += CLOUD_BLOCK / 2) {
            for (int x = CLOUD_MARGIN; x + CLOUD_BLOCK <= frame.width() - CLOUD_MARGIN; x += CLOUD_BLOCK / 2) {
                double[] block = statistics(frame, x, y);
                luma += block[3];
                deviations.add(block[4]);
            }
        }
        deviations.sort(null);
        int count = deviations.size();
        return new double[] {luma / count, deviations.get(count - 1), deviations.get((int) Math.floor((count - 1) * 0.9D))};
    }

    /** Mean red, green, blue, mean luma and the luma's standard deviation over a cloud block whose top-left corner is given. */
    private static double[] statistics(FramebufferProbe frame, int x0, int y0) {
        double red = 0.0D;
        double green = 0.0D;
        double blue = 0.0D;
        double luma = 0.0D;
        double squares = 0.0D;
        int count = CLOUD_BLOCK * CLOUD_BLOCK;
        for (int y = y0; y < y0 + CLOUD_BLOCK; y++) {
            for (int x = x0; x < x0 + CLOUD_BLOCK; x++) {
                int argb = frame.read(x, y);
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;
                double l = (r * 299 + g * 587 + b * 114) / 1000.0D;
                red += r;
                green += g;
                blue += b;
                luma += l;
                squares += l * l;
            }
        }
        double mean = luma / count;
        return new double[] {red / count, green / count, blue / count, mean, Math.sqrt(Math.max(0.0D, squares / count - mean * mean))};
    }

    private static String hex(double[] statistics) {
        return hex(new int[] {(int) Math.round(statistics[0]), (int) Math.round(statistics[1]), (int) Math.round(statistics[2])});
    }

    /**
     * Mean luminance (0-255), hue (degrees) and saturation of a band of the rig's wall face as this stand sees it: the
     * rectangle between the projections of the band's lower and upper corners, bottom and top blocks above the sill.
     */
    private static double[] wallTone(FabricSeamlessClient client, FramebufferProbe frame, BlockPos site, double bottom, double top) {
        double faceX = site.getX() - WALL_DEPTH + 1;
        double centerZ = site.getZ() + APERTURE_WIDTH / 2 + 0.5D;
        Vec3 low = new Vec3(faceX, site.getY() + bottom, centerZ - TONE_WALL_HALF_WIDTH);
        Vec3 high = new Vec3(faceX, site.getY() + top, centerZ + TONE_WALL_HALF_WIDTH);
        int[] a = client.computeOnClient(minecraft -> FramebufferProbe.screen(minecraft, low));
        int[] b = client.computeOnClient(minecraft -> FramebufferProbe.screen(minecraft, high));
        SeamlessScenario.assertTrue(a != null && b != null, "the wall projects off screen from " + site);
        int x0 = Math.max(0, Math.min(a[0], b[0]));
        int x1 = Math.min(frame.width() - 1, Math.max(a[0], b[0]));
        int y0 = Math.max(0, Math.min(a[1], b[1]));
        int y1 = Math.min(frame.height() - 1, Math.max(a[1], b[1]));
        double red = 0.0D;
        double green = 0.0D;
        double blue = 0.0D;
        long count = 0L;
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                int argb = frame.read(x, y);
                red += (argb >> 16) & 0xFF;
                green += (argb >> 8) & 0xFF;
                blue += argb & 0xFF;
                count++;
            }
        }
        SeamlessScenario.assertTrue(count > 0L, "the wall covers no pixels from " + site);
        red /= count;
        green /= count;
        blue /= count;
        double max = Math.max(red, Math.max(green, blue));
        double min = Math.min(red, Math.min(green, blue));
        double chroma = max - min;
        double hue;
        if (chroma <= 0.0D) {
            hue = 0.0D;
        } else if (max == red) {
            hue = 60.0D * (((green - blue) / chroma) % 6.0D);
        } else if (max == green) {
            hue = 60.0D * ((blue - red) / chroma + 2.0D);
        } else {
            hue = 60.0D * ((red - green) / chroma + 4.0D);
        }
        return new double[] {(red * 299.0D + green * 587.0D + blue * 114.0D) / 1000.0D, hue < 0.0D ? hue + 360.0D : hue, max <= 0.0D ? 0.0D : chroma / max};
    }

    /** A wall band through a portal against the same band seen directly: the same mean luminance, and the same hue where both have colour. */
    private static void compareTone(String name, double[] direct, double[] portal, boolean judged, List<String> failures) {
        double luma = Math.abs(direct[0] - portal[0]);
        double hue = Math.abs(direct[1] - portal[1]);
        hue = Math.min(hue, 360.0D - hue);
        boolean coloured = direct[2] >= TONE_SATURATION && portal[2] >= TONE_SATURATION;
        LOGGER.info("{} name={} directLuma={} portalLuma={} directHue={} portalHue={} directSaturation={} portalSaturation={} gated={}", TONE_LINE, name,
            String.format("%.1f", direct[0]), String.format("%.1f", portal[0]), String.format("%.0f", direct[1]), String.format("%.0f", portal[1]),
            String.format("%.2f", direct[2]), String.format("%.2f", portal[2]), judged);
        if (!judged) {
            return;
        }
        if (luma > TONE_LUMA) {
            failures.add(name + " wall luminance " + String.format("%.1f", portal[0]) + " through the portal against " + String.format("%.1f", direct[0]) + " directly");
        }
        if (coloured && hue > TONE_HUE) {
            failures.add(name + " wall hue " + String.format("%.0f", portal[1]) + " through the portal against " + String.format("%.0f", direct[1]) + " directly");
        } else if (!coloured && Math.abs(direct[2] - portal[2]) > TONE_SATURATION) {
            failures.add(name + " wall saturation " + String.format("%.2f", portal[2]) + " through the portal against " + String.format("%.2f", direct[2]) + " directly");
        }
    }

    private static String label(String name, String region) {
        return name.isEmpty() ? region : name + "-" + region;
    }

    private static int luma(int[] color) {
        return (color[0] * 299 + color[1] * 587 + color[2] * 114) / 1000;
    }

    private static String hex(int[] color) {
        return String.format("#%02x%02x%02x", color[0], color[1], color[2]);
    }

    /** A vertical aperture of the same size facing north, so the view through it from the west-facing source turns a quarter turn. */
    private static List<BlockPos> northCells(BlockPos min) {
        List<BlockPos> cells = new ArrayList<>(APERTURE_WIDTH * APERTURE_HEIGHT);
        for (int x = 0; x < APERTURE_WIDTH; x++) {
            for (int y = 0; y < APERTURE_HEIGHT; y++) {
                cells.add(min.offset(x, y, 0));
            }
        }
        return cells;
    }

    private static List<BlockPos> cells(BlockPos min) {
        List<BlockPos> cells = new ArrayList<>(APERTURE_WIDTH * APERTURE_HEIGHT);
        for (int z = 0; z < APERTURE_WIDTH; z++) {
            for (int y = 0; y < APERTURE_HEIGHT; y++) {
                cells.add(min.offset(0, y, z));
            }
        }
        return cells;
    }

    private static Path output(FabricSeamlessClient client, String name) {
        return client.computeOnClient((Minecraft minecraft) -> minecraft.gameDirectory.toPath().resolve("screenshots/metal-shaded/" + name + ".png"));
    }

    private static FramebufferProbe capture(FabricSeamlessClient client, Path output) {
        client.runOnClient(minecraft -> MetalEnvironmentProbe.log(output.getFileName().toString()));
        AtomicReference<FramebufferProbe> captured = new AtomicReference<>();
        client.runOnClient(minecraft -> FramebufferProbe.capture(minecraft, output, captured::set));
        client.waitFor(minecraft -> captured.get() != null, TIMEOUT_TICKS);
        return captured.get();
    }

    /** A probe on the rig, offset from the site's sill corner: x west of it, y above it, z from the aperture's centre line; its tolerance where gated. */
    private record Region(String name, double dx, double dy, double dz, int tolerance) {
    }

    /** Which of the wall's tones a comparison judges. */
    private enum Tone {
        WALL,
        LIT_BAND,
        NONE
    }
}
