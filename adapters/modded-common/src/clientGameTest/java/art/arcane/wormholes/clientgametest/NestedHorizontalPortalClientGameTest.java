package art.arcane.wormholes.clientgametest;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.ClientMeshSections;
import art.arcane.wormholes.modded.client.ClientPortal;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.portal.ProjectionMode;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import com.google.gson.GsonBuilder;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;
import static art.arcane.wormholes.clientgametest.SeamlessScenario.assertTrue;

public final class NestedHorizontalPortalClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final BlockPos SOURCE = new BlockPos(200, 100, 20);
    private static final BlockPos DESTINATION = new BlockPos(300, 100, 20);
    private static final BlockPos MIRROR = new BlockPos(300, 100, 36);
    private static final BlockPos FLOOR = new BlockPos(300, 100, 22);
    private static final BlockPos CEILING = new BlockPos(300, 108, 22);
    private static final Vec3 ORDINARY_POSITION = new Vec3(204.5D, 102.0D, 12.0D);
    private static final Vec3 MIRROR_POSITION = new Vec3(304.5D, 102.0D, 28.0D);
    private static final int TIMEOUT_TICKS = 600;
    private static final int LANDMARK_RETRY_TICKS = 10;
    private static final int SETTLE_TICKS = 40;
    private static final int CROP_RADIUS = 12;
    private static final int MIN_LANDMARK_PIXELS = 100;
    private static final int OUTSIDE_RADIUS = 4;
    private static final int MAX_OUTSIDE_PIXELS = 4;
    /** Feet of a camera inside the source room, near the surfaces the mirror shows through the destination wall portal. */
    private static final Vec3 DIRECT_POSITION = new Vec3(205.5D, 102.0D, 16.0D);
    private static final Surface CEILING_UNDERSIDE = new Surface("ceiling-underside", new Vec3(206.5D, 108.0D, 14.5D), 3);
    private static final Surface FLOOR_TOP = new Surface("floor-top", new Vec3(206.5D, 101.0D, 19.0D), 1);
    private static final int MAX_SURFACE_CHANNEL_DIFFERENCE = 20;
    /** Destination floor next to the lantern {@link #place} removes, two chunks of light reach across a chunk border. */
    private static final Surface LANTERN_FLOOR = new Surface("lantern-floor", new Vec3(302.5D, 101.0D, 35.5D), 2);

    private NestedHorizontalPortalClientGameTest() {
    }

    static Scene build(MinecraftServer server, ServerPlayer player) {
        ServerLevel level = server.overworld();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        room(level, 200);
        room(level, 300);
        WormholesModRuntime runtime = runtime(server);
        List<UUID> portals = new ArrayList<>(5);
        MinecraftPortal source = portal(runtime, level, player, wall(level, SOURCE), new Vec3(0, 0, -1), portals);
        MinecraftPortal destination = portal(runtime, level, player, wall(level, DESTINATION), new Vec3(0, 0, -1), portals);
        MinecraftPortal mirror = portal(runtime, level, player, wall(level, MIRROR), new Vec3(0, 0, -1), portals);
        mirror.setMirrorMode(true);
        runtime.portals().save(mirror);
        MinecraftPortal floor = portal(runtime, level, player, horizontal(level, FLOOR), new Vec3(0, -1, 0), portals);
        MinecraftPortal ceiling = portal(runtime, level, player, horizontal(level, CEILING), new Vec3(0, 1, 0), portals);
        assertTrue(floor.getFrame().equals(ceiling.getFrame()), "Nested floor and ceiling frames must preserve the physical shaft orientation");
        assertTrue(runtime.portals().link(player, source.getId(), destination.getId())
            && runtime.portals().link(player, destination.getId(), source.getId()), "Nested fixture ordinary wall parent link rejected");
        assertTrue(runtime.portals().link(player, floor.getId(), ceiling.getId())
            && runtime.portals().link(player, ceiling.getId(), floor.getId()), "Nested fixture horizontal child link rejected");
        for (int z : List.of(22, 34)) {
            for (int x = 294; x <= 314; x++) {
                level.setBlockAndUpdate(new BlockPos(x, 105, z), MinecraftDyedItems.concreteBlock(DyeColor.MAGENTA).defaultBlockState());
                level.setBlockAndUpdate(new BlockPos(x, 103, z), MinecraftDyedItems.concreteBlock(DyeColor.CYAN).defaultBlockState());
            }
            int lightZ = z == 22 ? 21 : 35;
            level.setBlockAndUpdate(new BlockPos(304, 105, lightZ), Blocks.SEA_LANTERN.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(304, 103, lightZ), Blocks.SEA_LANTERN.defaultBlockState());
        }
        return new Scene(List.copyOf(portals), source.getId(), floor.getId(), ceiling.getId());
    }

    static void place(MinecraftServer server, ServerPlayer player, Viewpoint viewpoint) {
        if (viewpoint.parent().equals(MIRROR)) {
            ServerLevel level = server.overworld();
            for (int x = 294; x <= 314; x++) {
                level.setBlockAndUpdate(new BlockPos(x, 103, 34), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(new BlockPos(x, 105, 34), Blocks.AIR.defaultBlockState());
            }
            level.setBlockAndUpdate(new BlockPos(304, 103, 35), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(304, 105, 35), Blocks.AIR.defaultBlockState());
        }
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
        player.teleportTo(server.overworld(), viewpoint.position().x, viewpoint.position().y, viewpoint.position().z,
            Set.of(), 0.0F, 0.0F, false);
        player.setDeltaMovement(Vec3.ZERO);
    }

    static void remove(MinecraftServer server, ServerPlayer player, Scene scene) {
        for (UUID id : scene.portals()) {
            runtime(server).portals().remove(player, id);
        }
    }

    static void run(SeamlessClient client, Scene scene, Consumer<Viewpoint> place) {
        SeamlessScenario.join(client);
        SeamlessScenario.assertSeamlessNegotiated(client);
        boolean recursion = client.computeOnClient(minecraft -> WormholesClient.instance().config().clientRecursion);
        try {
            client.runOnClient(minecraft -> {
                hidden(minecraft);
                minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                minecraft.options.fov().set(70);
                minecraft.options.bobView().set(false);
                minecraft.options.fovEffectScale().set(0.0D);
                WormholesClient.instance().config().clientRecursion = true;
                assertTrue(WormholesClient.instance().session().nativeSelected()
                    && WormholesClient.instance().session().has(ViewStreamCapability.MESH_RENDER)
                    && WormholesClient.instance().session().has(ViewStreamCapability.CLIENT_RECURSION),
                    "Nested acceptance requires negotiated native mesh and recursion capabilities");
            });
            List<SurfaceSample> nested = new ArrayList<>();
            for (boolean mirror : List.of(false, true)) {
                for (boolean ceiling : List.of(false, true)) {
                    Viewpoint viewpoint = viewpoint(mirror, ceiling);
                    int setupPositions = client.computeOnClient(minecraft -> TravelTap.positions());
                    place.accept(viewpoint);
                    client.waitFor(minecraft -> minecraft.player != null && minecraft.player.getAbilities().flying
                        && minecraft.player.position().distanceTo(viewpoint.position()) < 0.05D
                        && TravelTap.positions() > setupPositions, TIMEOUT_TICKS);
                    Vec3 eye = client.computeOnClient(minecraft -> minecraft.player.getEyePosition());
                    Vec3 direction = viewpoint.landmark().subtract(eye);
                    float yaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
                    float pitch = (float) Math.toDegrees(Math.atan2(-direction.y, Math.hypot(direction.x, direction.z)));
                    client.lookAt(yaw, pitch);
                    client.waitForChunksDownload();
                    client.waitForChunksRender();
                    client.waitFor(minecraft -> (mirror ? WormholesClient.instance().seamlessTravel().armed(scene.floor())
                        && WormholesClient.instance().seamlessTravel().armed(scene.ceiling()) : WormholesClient.instance().seamlessTravel().armed(scene.source()))
                        && parent(minecraft, viewpoint.parent()) != null, TIMEOUT_TICKS);
                    client.runOnClient(minecraft -> {
                        TravelTap.reset();
                        PortalEntityRenderTap.start();
                    });
                    client.waitTicks(20);
                    Capture diagnostic = capture(client, viewpoint);
                    client.runOnClient(minecraft -> persist(minecraft, viewpoint, diagnostic));
                    client.waitFor(minecraft -> PortalEntityRenderTap.failure() != null || horizontalChildDrawn(minecraft, viewpoint), TIMEOUT_TICKS);
                    client.waitFor(minecraft -> PortalEntityRenderTap.failure() != null || parentDrawn(minecraft, viewpoint), TIMEOUT_TICKS);
                    client.runOnClient(minecraft -> {
                        assertTrue(PortalEntityRenderTap.failure() == null, "Nested parent render scopes failed: " + PortalEntityRenderTap.failure());
                        assertTrue(parentDrawn(minecraft, viewpoint), viewpoint.name() + ": no scoped native parent draw");
                        assertTrue(horizontalChildAnnounced(minecraft, viewpoint), viewpoint.name() + ": no announced horizontal child of the native parent");
                        assertTrue(horizontalChildDrawn(minecraft, viewpoint), viewpoint.name() + ": no scoped native draw of the intended horizontal child");
                        assertTrue(WormholesClient.instance().config().clientRecursion, "Nested acceptance requires enabled recursion");
                        hidden(minecraft);
                    });
                    // streamed views receive their sections nearest first after the views are drawn, so sample once the views stop changing
                    Capture sampled = capture(client, viewpoint);
                    long content = client.computeOnClient(minecraft -> shownContent(minecraft, viewpoint));
                    int waited = 0;
                    int quiet = 0;
                    while ((sampled.pixels() < MIN_LANDMARK_PIXELS || quiet < SETTLE_TICKS) && waited < TIMEOUT_TICKS) {
                        client.waitTicks(LANDMARK_RETRY_TICKS);
                        waited += LANDMARK_RETRY_TICKS;
                        long next = client.computeOnClient(minecraft -> shownContent(minecraft, viewpoint));
                        boolean idle = client.computeOnClient(minecraft -> NativeClientViewAssertions.idle());
                        quiet = next == content && idle ? quiet + LANDMARK_RETRY_TICKS : 0;
                        content = next;
                        sampled = capture(client, viewpoint);
                    }
                    Capture capture = sampled;
                    LOGGER.info("[{}] landmark sampled after {} ticks of streaming, quiet for {}", viewpoint.name(), waited, quiet);
                    client.runOnClient(minecraft -> {
                        persist(minecraft, viewpoint, capture);
                        assertTrue(capture.pixels() >= MIN_LANDMARK_PIXELS, viewpoint.name() + ": missing visible nested destination landmark: "
                            + capture.pixels() + " matching pixels, require " + MIN_LANDMARK_PIXELS + ", layers " + PortalEntityRenderTap.samples());
                        assertTrue(capture.outsidePixels() <= MAX_OUTSIDE_PIXELS, viewpoint.name() + ": destination landmark leaked outside the horizontal child aperture: "
                            + capture.outsidePixels() + " matching pixels, allow at most " + MAX_OUTSIDE_PIXELS);
                        assertTrue(TravelTap.frames().size() > 1, viewpoint.name() + ": hidden native frames did not advance");
                        assertTrue(minecraft.player.position().distanceTo(viewpoint.position()) < 0.05D
                            && TravelTap.respawns() == 0 && TravelTap.positions() == 0 && TravelTap.accepts() == 0,
                            viewpoint.name() + ": static composed image unexpectedly moved or crossed the player: position "
                                + minecraft.player.position() + ", " + TravelTap.events() + ", accepts " + TravelTap.accepts());
                    });
                    LOGGER.info("[{}] nested {} landmark: {} pixels in frame {}", viewpoint.name(), ceiling ? "ceiling" : "floor",
                        capture.pixels(), capture.frame());
                    if (mirror && !ceiling) {
                        assertMirrorMatchesDirect(client, viewpoint, LANTERN_FLOOR);
                    }
                    if (mirror) {
                        nested.addAll(nestedSurfaces(client, viewpoint, ceiling ? List.of(CEILING_UNDERSIDE) : List.of(CEILING_UNDERSIDE, FLOOR_TOP)));
                    }
                    client.runOnClient(minecraft -> PortalEntityRenderTap.stop());
                }
            }
            assertMatchesDirect(client, place, nested);
            LOGGER.info("WORMHOLES_NESTED_HORIZONTAL_PORTAL_PASS ordinary and mirror parents each showed both horizontal child destinations");
        } finally {
            client.runOnClient(minecraft -> {
                PortalEntityRenderTap.stop();
                WormholesClient.instance().config().clientRecursion = recursion;
            });
            client.restoreDefaultGameOptions();
        }
    }

    /**
     * Samples source-room surfaces that the mirror shows at depth two, through the destination wall portal: each one's
     * image is where the mirror and that portal map it back into the player's world.
     */
    private static List<SurfaceSample> nestedSurfaces(SeamlessClient client, Viewpoint viewpoint, List<Surface> surfaces) {
        AtomicReference<List<SurfaceSample>> result = new AtomicReference<>();
        client.runOnClient(minecraft -> {
            PortalView mirror = Objects.requireNonNull(parent(minecraft, MIRROR), viewpoint.name() + ": no mirror view");
            PortalView wall = Objects.requireNonNull(parent(minecraft, DESTINATION), viewpoint.name() + ": no destination wall view");
            List<int[]> pixels = new ArrayList<>(surfaces.size());
            for (Surface surface : surfaces) {
                Vec3d real = new Vec3d(surface.point().x, surface.point().y, surface.point().z);
                Vec3d image = mirror.toDestination().inverse().point(wall.toDestination().inverse().point(real));
                int[] pixel = FramebufferProbe.screen(minecraft, new Vec3(image.x(), image.y(), image.z()));
                assertTrue(pixel != null, viewpoint.name() + ": the mirrored image of the " + surface.name() + " is off screen");
                pixels.add(pixel);
            }
            FramebufferProbe.capture(minecraft, probe -> {
                List<SurfaceSample> samples = new ArrayList<>(surfaces.size());
                for (int index = 0; index < surfaces.size(); index++) {
                    int[] pixel = pixels.get(index);
                    samples.add(new SurfaceSample(surfaces.get(index), viewpoint.name(), pixel[0], pixel[1],
                        probe.average(pixel[0], pixel[1], surfaces.get(index).radius())));
                }
                result.set(List.copyOf(samples));
            });
        });
        client.waitFor(minecraft -> result.get() != null, TIMEOUT_TICKS);
        return Objects.requireNonNull(result.get(), "nested surface samples");
    }

    /** Holds the mirror image of a surface the player also sees directly to that direct image in the same frame. */
    private static void assertMirrorMatchesDirect(SeamlessClient client, Viewpoint viewpoint, Surface surface) {
        AtomicReference<int[]> result = new AtomicReference<>();
        client.runOnClient(minecraft -> {
            PortalView mirror = Objects.requireNonNull(parent(minecraft, MIRROR), viewpoint.name() + ": no mirror view");
            Vec3d image = mirror.toDestination().inverse().point(new Vec3d(surface.point().x, surface.point().y, surface.point().z));
            int[] direct = FramebufferProbe.screen(minecraft, surface.point());
            int[] mirrored = FramebufferProbe.screen(minecraft, new Vec3(image.x(), image.y(), image.z()));
            assertTrue(direct != null && mirrored != null, viewpoint.name() + ": the " + surface.name() + " or its mirror image is off screen");
            FramebufferProbe.capture(minecraft, probe -> result.set(new int[] {direct[0], direct[1], probe.average(direct[0], direct[1], surface.radius()),
                mirrored[0], mirrored[1], probe.average(mirrored[0], mirrored[1], surface.radius())}));
        });
        client.waitFor(minecraft -> result.get() != null, TIMEOUT_TICKS);
        int[] sample = Objects.requireNonNull(result.get(), "mirror surface sample");
        int difference = channelDifference(sample[2], sample[5]);
        LOGGER.info("[{}] {} drawn directly at {},{} reads {}, its mirror image at {},{} reads {}: largest channel difference {}", viewpoint.name(),
            surface.name(), sample[0], sample[1], rgb(sample[2]), sample[3], sample[4], rgb(sample[5]), difference);
        assertTrue(difference <= MAX_SURFACE_CHANNEL_DIFFERENCE, viewpoint.name() + ": the " + surface.name() + " reads " + rgb(sample[2])
            + " directly but " + rgb(sample[5]) + " in the mirror, a channel difference of " + difference + ", allow at most " + MAX_SURFACE_CHANNEL_DIFFERENCE);
    }

    /** Holds every depth-two image to the same surface drawn directly by the world from inside the source room. */
    private static void assertMatchesDirect(SeamlessClient client, Consumer<Viewpoint> place, List<SurfaceSample> nested) {
        Viewpoint direct = new Viewpoint("direct", DIRECT_POSITION, SOURCE, DIRECT_POSITION, false);
        int setupPositions = client.computeOnClient(minecraft -> TravelTap.positions());
        place.accept(direct);
        client.waitFor(minecraft -> minecraft.player != null && minecraft.player.position().distanceTo(direct.position()) < 0.05D
            && TravelTap.positions() > setupPositions, TIMEOUT_TICKS);
        // the crosshair sits on the sampled point
        boolean hudHidden = client.computeOnClient(ClientGui::hudHidden);
        client.runOnClient(minecraft -> hud(minecraft, true));
        try {
            matchDirect(client, direct, nested);
        } finally {
            client.runOnClient(minecraft -> hud(minecraft, hudHidden));
        }
    }

    private static void hud(Minecraft minecraft, boolean hidden) {
        if (ClientGui.hudHidden(minecraft) != hidden) {
            ClientGui.toggleHud(minecraft);
        }
    }

    private static void matchDirect(SeamlessClient client, Viewpoint direct, List<SurfaceSample> nested) {
        for (Surface surface : List.of(CEILING_UNDERSIDE, FLOOR_TOP)) {
            Vec3 eye = client.computeOnClient(minecraft -> minecraft.player.getEyePosition());
            Vec3 direction = surface.point().subtract(eye);
            client.lookAt((float) Math.toDegrees(Math.atan2(-direction.x, direction.z)),
                (float) Math.toDegrees(Math.atan2(-direction.y, Math.hypot(direction.x, direction.z))));
            client.waitForChunksRender();
            client.waitTicks(SETTLE_TICKS);
            AtomicReference<SurfaceSample> result = new AtomicReference<>();
            client.runOnClient(minecraft -> {
                int[] pixel = FramebufferProbe.screen(minecraft, surface.point());
                assertTrue(pixel != null, "direct: the " + surface.name() + " is off screen");
                Screenshot.grab(minecraft.gameDirectory, "nested-horizontal-direct-" + surface.name() + ".png", ClientRenderAccess.mainTarget(minecraft), 1,
                    message -> LOGGER.info("Nested horizontal frame sample: {}", message.getString()));
                FramebufferProbe.capture(minecraft, probe -> result.set(new SurfaceSample(surface, direct.name(), pixel[0], pixel[1],
                    probe.average(pixel[0], pixel[1], surface.radius()))));
            });
            client.waitFor(minecraft -> result.get() != null, TIMEOUT_TICKS);
            SurfaceSample reference = Objects.requireNonNull(result.get(), "direct surface sample");
            for (SurfaceSample sample : nested) {
                if (sample.surface() != surface) {
                    continue;
                }
                int difference = channelDifference(sample.argb(), reference.argb());
                LOGGER.info("[{}] depth-two {} at {},{} reads {}, direct at {},{} reads {}: largest channel difference {}", sample.viewpoint(),
                    surface.name(), sample.x(), sample.y(), rgb(sample.argb()), reference.x(), reference.y(), rgb(reference.argb()), difference);
                assertTrue(difference <= MAX_SURFACE_CHANNEL_DIFFERENCE, sample.viewpoint() + ": the " + surface.name() + " seen through the mirror and the wall portal reads "
                    + rgb(sample.argb()) + " but " + rgb(reference.argb()) + " drawn directly, a channel difference of " + difference
                    + ", allow at most " + MAX_SURFACE_CHANNEL_DIFFERENCE);
            }
        }
    }

    private static int channelDifference(int first, int second) {
        int difference = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            difference = Math.max(difference, Math.abs((first >> shift & 255) - (second >> shift & 255)));
        }
        return difference;
    }

    private static String rgb(int argb) {
        return (argb >> 16 & 255) + "/" + (argb >> 8 & 255) + "/" + (argb & 255);
    }

    private static Viewpoint viewpoint(boolean mirror, boolean ceiling) {
        String name = (mirror ? "mirror" : "ordinary") + (ceiling ? "-ceiling" : "-floor");
        return new Viewpoint(name, mirror ? MIRROR_POSITION : ORDINARY_POSITION, mirror ? MIRROR : SOURCE,
            new Vec3(mirror ? 304.5D : 204.5D, ceiling ? 111.5D : 97.5D, mirror ? 50.5D : 34.5D), ceiling);
    }

    private static PortalView parent(Minecraft minecraft, BlockPos minimum) {
        for (PortalView view : WormholesClient.instance().portalViews().current()) {
            ApertureDescriptor geometry = view.surface().geometry();
            if (view.source() == minecraft.level && geometry.originX() == minimum.getX() && geometry.originY() == minimum.getY()
                && geometry.originZ() == minimum.getZ()) {
                return view;
            }
        }
        return null;
    }

    private static boolean parentDrawn(Minecraft minecraft, Viewpoint viewpoint) {
        PortalView parent = parent(minecraft, viewpoint.parent());
        if (parent == null || parent.recursion() < 2 || parent.surface().geometry().mirror() != viewpoint.name().startsWith("mirror")) {
            return false;
        }
        for (PortalEntityRenderTap.Sample sample : PortalEntityRenderTap.samples()) {
            if (!sample.path().isEmpty() && sample.path().getFirst().equals(parent.key())) {
                return true;
            }
        }
        return false;
    }

    private static Capture capture(SeamlessClient client, Viewpoint viewpoint) {
        AtomicReference<Capture> result = new AtomicReference<>();
        client.runOnClient(minecraft -> {
            int[] pixel = FramebufferProbe.screen(minecraft, viewpoint.landmark());
            int[] outside = FramebufferProbe.screen(minecraft, viewpoint.landmark().add(-10.0D, 0.0D, 0.0D));
            assertTrue(pixel != null && outside != null, viewpoint.name() + ": nested landmark/clipping projection is outside the framebuffer");
            int frame = TravelTap.frameIndex();
            Screenshot.grab(minecraft.gameDirectory, "nested-horizontal-" + viewpoint.name() + ".png", ClientRenderAccess.mainTarget(minecraft), 1,
                message -> LOGGER.info("Nested horizontal frame sample: {}", message.getString()));
            FramebufferProbe.capture(minecraft, probe -> result.set(sample(probe, viewpoint, pixel, outside, frame)));
        });
        client.waitFor(minecraft -> result.get() != null, TIMEOUT_TICKS);
        return Objects.requireNonNull(result.get(), "nested horizontal framebuffer sample");
    }

    private static boolean horizontalChildAnnounced(Minecraft minecraft, Viewpoint viewpoint) {
        return horizontalChild(minecraft, viewpoint) != null;
    }

    private static PortalView horizontalChild(Minecraft minecraft, Viewpoint viewpoint) {
        PortalView parent = parent(minecraft, viewpoint.parent());
        if (parent == null) {
            return null;
        }
        int parentKey = WormholesClient.instance().portalViews().streamKey(parent);
        if (parentKey == 0) {
            return null;
        }
        BlockPos expected = viewpoint.ceiling() ? CEILING : FLOOR;
        for (PortalView child : WormholesClient.instance().portalViews().children(parent)) {
            ApertureDescriptor geometry = child.surface().geometry();
            int key = WormholesClient.instance().portalViews().streamKey(child);
            if (geometry.parentPortalKey() == parentKey && geometry.facingDirection().getAxis() == Face.U.getAxis()
                && geometry.originX() == expected.getX() && geometry.originY() == expected.getY() && geometry.originZ() == expected.getZ()
                && key != 0 && WormholesClient.instance().session().environment(key) != null) {
                return child;
            }
        }
        return null;
    }

    /** Changes whenever the parent view or its intended horizontal child gains, loses or replaces a section. */
    private static long shownContent(Minecraft minecraft, Viewpoint viewpoint) {
        long content = 0L;
        for (PortalView view : new PortalView[] {parent(minecraft, viewpoint.parent()), horizontalChild(minecraft, viewpoint)}) {
            ClientMeshSections.View mesh = view == null ? null
                : WormholesClient.instance().session().meshes().view(WormholesClient.instance().portalViews().streamKey(view));
            content = content * 31L + (mesh == null ? 0L : (long) mesh.generation() << 40 ^ mesh.contentRevision());
        }
        return content;
    }

    private static boolean horizontalChildDrawn(Minecraft minecraft, Viewpoint viewpoint) {
        PortalView parent = parent(minecraft, viewpoint.parent());
        PortalView child = horizontalChild(minecraft, viewpoint);
        if (parent == null || child == null) {
            return false;
        }
        for (PortalEntityRenderTap.Sample sample : PortalEntityRenderTap.samples()) {
            if (sample.path().size() > 1 && sample.path().getFirst().equals(parent.key()) && sample.path().get(1).equals(child.key())) {
                return true;
            }
        }
        return false;
    }

    private static Capture sample(FramebufferProbe probe, Viewpoint viewpoint, int[] pixel, int[] outside, int frame) {
        assertTrue(probe.width() == 1920 && probe.height() == 1080, "Nested acceptance requires the actual hidden 1920x1080 framebuffer");
        return new Capture(frame, pixel[0], pixel[1], colors(probe, viewpoint, pixel, CROP_RADIUS), outside[0], outside[1],
            colors(probe, viewpoint, outside, OUTSIDE_RADIUS), probe.average(pixel[0], pixel[1], CROP_RADIUS));
    }

    private static int colors(FramebufferProbe probe, Viewpoint viewpoint, int[] pixel, int radius) {
        int count = 0;
        for (int y = Math.max(0, pixel[1] - radius); y <= Math.min(probe.height() - 1, pixel[1] + radius); y++) {
            for (int x = Math.max(0, pixel[0] - radius); x <= Math.min(probe.width() - 1, pixel[0] + radius); x++) {
                int color = probe.read(x, y);
                int red = color >> 16 & 255;
                int green = color >> 8 & 255;
                int blue = color & 255;
                boolean match = viewpoint.ceiling() ? green > 50 && blue > 50 && green > red * 1.5D && blue > red * 1.5D
                    : red > 50 && blue > 50 && red > green * 1.5D && blue > green * 1.5D;
                if (match) {
                    count++;
                }
            }
        }
        return count;
    }

    private static void persist(Minecraft minecraft, Viewpoint viewpoint, Capture capture) {
        List<Layer> layers = new ArrayList<>();
        for (PortalEntityRenderTap.Sample sample : PortalEntityRenderTap.samples()) {
            layers.add(new Layer(sample.frame(), sample.depth(), sample.path().toString(), sample.eye()));
        }
        List<Stream> streams = new ArrayList<>();
        for (ClientPortal portal : WormholesClient.instance().session().portals().values()) {
            ApertureDescriptor geometry = portal.geometry();
            streams.add(new Stream(portal.portalKey(), geometry.parentPortalKey(), geometry.originX(), geometry.originY(), geometry.originZ(),
                geometry.facing(), geometry.mirror(), portal.ready()));
        }
        PortalView parent = parent(minecraft, viewpoint.parent());
        PortalView child = horizontalChild(minecraft, viewpoint);
        Evidence evidence = new Evidence(viewpoint, MIN_LANDMARK_PIXELS, CROP_RADIUS, MAX_OUTSIDE_PIXELS, OUTSIDE_RADIUS,
            WormholesClient.instance().session().caps(), WormholesClient.instance().session().nativeSelected(),
            parent == null ? 0 : WormholesClient.instance().portalViews().streamKey(parent),
            child == null ? 0 : WormholesClient.instance().portalViews().streamKey(child), capture,
            List.copyOf(layers), List.copyOf(streams), TravelTap.frames());
        Path path = minecraft.gameDirectory.toPath().resolve("screenshots/nested-horizontal/" + viewpoint.name() + ".json");
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, new GsonBuilder().setPrettyPrinting().create().toJson(evidence));
        } catch (IOException failure) {
            throw new AssertionError("Could not save nested horizontal acceptance evidence", failure);
        }
    }

    private static MinecraftPortal portal(WormholesModRuntime runtime, ServerLevel level, ServerPlayer player, List<BlockPos> cells,
                                          Vec3 look, List<UUID> portals) {
        MinecraftPortal portal = Objects.requireNonNull(runtime.portals().create(player.getUUID(), level, cells, PortalType.PORTAL, look),
            "nested fixture portal");
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        portal.setProjectionMode(ProjectionMode.ON);
        portal.setNetworkViewDepth(64);
        portal.setBlackoutBackground(false);
        runtime.portals().save(portal);
        portals.add(portal.getId());
        return portal;
    }

    private static List<BlockPos> wall(ServerLevel level, BlockPos minimum) {
        List<BlockPos> cells = new ArrayList<>(72);
        for (int x = -1; x <= 9; x++) {
            for (int y = -1; y <= 8; y++) {
                BlockPos cell = minimum.offset(x, y, 0);
                boolean border = x == -1 || x == 9 || y == -1 || y == 8;
                level.setBlockAndUpdate(cell, border ? Blocks.POLISHED_DEEPSLATE.defaultBlockState() : Blocks.AIR.defaultBlockState());
                if (!border) {
                    cells.add(cell);
                }
            }
        }
        return cells;
    }

    private static List<BlockPos> horizontal(ServerLevel level, BlockPos minimum) {
        List<BlockPos> cells = new ArrayList<>(117);
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 13; z++) {
                BlockPos cell = minimum.offset(x, 0, z);
                level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
                cells.add(cell);
            }
        }
        return cells;
    }

    private static void room(ServerLevel level, int offset) {
        for (int x = -4; x <= 12; x++) {
            for (int y = 99; y <= 109; y++) {
                for (int z = 8; z <= 44; z++) {
                    boolean floor = y == 99 || y == 100 || y == 108 || y == 109;
                    boolean light = (x == -4 || x == 12) && y == 104;
                    level.setBlockAndUpdate(new BlockPos(offset + x, y, z), light ? Blocks.SEA_LANTERN.defaultBlockState()
                        : floor ? MinecraftDyedItems.concreteBlock(DyeColor.WHITE).defaultBlockState() : Blocks.AIR.defaultBlockState());
                }
            }
        }
    }

    private static void hidden(Minecraft minecraft) {
        assertTrue(Boolean.parseBoolean(System.getProperty("automator.hidden", "true"))
            && NativeTestWindow.hiddenAndUnfocused(minecraft) && NativeTestWindow.mouseReleased(minecraft),
            "Nested horizontal acceptance requires a hidden, unfocused native renderer with the mouse released");
    }

    record Scene(List<UUID> portals, UUID source, UUID floor, UUID ceiling) {
    }

    record Viewpoint(String name, Vec3 position, BlockPos parent, Vec3 landmark, boolean ceiling) {
    }

    private record Surface(String name, Vec3 point, int radius) {
    }

    private record SurfaceSample(Surface surface, String viewpoint, int x, int y, int argb) {
    }

    private record Capture(int frame, int x, int y, int pixels, int outsideX, int outsideY, int outsidePixels, int averageArgb) {
    }

    private record Layer(long frame, int depth, String path, Vec3 eye) {
    }

    private record Stream(int key, int parent, int x, int y, int z, int facing, boolean mirror, boolean ready) {
    }

    private record Evidence(Viewpoint viewpoint, int minimumLandmarkPixels, int cropRadius, int maximumOutsidePixels, int outsideRadius,
                            long capabilities, boolean nativeSelected, int parentStreamKey, int childStreamKey,
                            Capture capture, List<Layer> nativeLayers, List<Stream> announcedStreams, List<TravelTap.Frame> renderedFrames) {
    }
}
