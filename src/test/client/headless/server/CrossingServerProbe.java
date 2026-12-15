package art.arcane.wormholes.modded.seamless;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.door.DoorForm;
import art.arcane.wormholes.door.DoorItemIdentity;
import art.arcane.wormholes.door.PocketBinding;
import art.arcane.wormholes.door.PocketLayout;
import art.arcane.wormholes.modded.MinecraftAccessService;
import art.arcane.wormholes.modded.MinecraftDoorItems;
import art.arcane.wormholes.modded.MinecraftGameTestPlayer;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.MotionServerProbe;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.portal.ApertureKind;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.portal.PortalShape;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Exercises the modded client's predicted crossing packets on a disposable Fabric server. */
public final class CrossingServerProbe {
    private static final Path ENABLE = Path.of("crossing-probe.enabled");
    private enum Opening {
        NEAR, LINKED, NETHER, PERSONAL, PUBLIC, LOCAL;

        boolean pocket() {
            return this == PERSONAL || this == PUBLIC;
        }
    }

    private final Map<UUID, TravelMessage.TravelBegin> arms = new HashMap<>();
    private final Map<Integer, LongOpenHashSet> remote = new HashMap<>();
    private LongOpenHashSet primary = new LongOpenHashSet();
    private WormholesModRuntime runtime;
    private SeamlessGameFixture fixture;
    private Opening opening;
    private int tick, next, pause, warmup, armedAt, accepted, submitted, resets;
    private BlockPos origin;
    private CompletableFuture<Boolean> replacement;
    private TravelMessage.TravelBegin pending;
    private Vec3d predicted;
    private PocketBinding binding;
    private boolean done;

    public static boolean register() {
        if (!Files.isRegularFile(ENABLE)) return false;
        ServerTickEvents.END_SERVER_TICK.register(new CrossingServerProbe()::run);
        return true;
    }

    private void run(MinecraftServer server) {
        if (done || ++tick < 10) return;
        try {
            if (tick == 10) {
                setup(server);
                return;
            }
            fixture.pump(this::receive);
            ServerPlayer player = fixture.player();
            if (tick > next + 400 + (submitted == 0 ? warmup : 0)) throw new AssertionError("No crossing at " + player.position() + " in "
                + player.level().dimension() + ", arms=" + arms.size() + " pending=" + pending);
            if (replacement != null && replacement.isDone()) {
                check(replacement.join(), "managed Nether replacement failed");
                replacement = null;
            }
            if (submitted != 0) {
                check(resets == fixture.resets(), "view stream reset");
                check(!fixture.vanillaContains(ClientboundRespawnPacket.class), "vanilla respawn");
                check(!fixture.vanillaContains(ClientboundPlayerPositionPacket.class), "position correction");
            } else {
                fixture.acknowledge();
            }
            for (TravelMessage message : fixture.travel()) {
                if (message instanceof TravelMessage.TravelBegin begin) arms.put(begin.sourcePortal(), begin);
                if (message instanceof TravelMessage.TravelCancel cancel) {
                    arms.values().removeIf(arm -> arm.token().equals(cancel.token()) && arm.generation() == cancel.generation());
                    check(pending == null || !pending.token().equals(cancel.token()) || pending.generation() != cancel.generation(),
                        "crossing rejected");
                }
                if (message instanceof TravelMessage.TravelAccept accept) landed(accept);
            }
            fixture.forget();
            if (accepted == 12 && tick > next && completeView(player)) {
                finish("PASS restart");
                return;
            }
            if (accepted == 12 || pending != null || tick < next || replacement != null) return;
            if (opening.pocket() && !openDoor(player)) return;
            TravelMessage.TravelBegin arm = nearest(player);
            if (arm == null) return;
            RemoteRoute route = runtime.remoteRoutes().route(player.getUUID(), arm.sourcePortal());
            if (route == null || route.handle() != arm.levelHandle()) return;
            if (armedAt == 0) armedAt = tick;
            if (submitted == 0 && tick < armedAt + warmup) return;
            long anchor = ChunkPos.pack(route.anchor().blockX() >> 4, route.anchor().blockZ() >> 4);
            if (route.resident() ? !route.stream().canHandOver(anchor) : !primary.contains(anchor)) return;
            if (opening == Opening.LOCAL) check(!route.resident(), "local crossing unnecessarily opened a remote level");
            cross(player, arm, route);
        } catch (Throwable failure) {
            failure.printStackTrace();
            finish("FAIL tick=" + tick + " " + failure);
        }
    }

    // A queued chunk is not a received chunk. Observe the packets independently of
    // the server's tracking state and swap the two caches on each accepted handover.
    private void receive(Object packet) {
        if (packet instanceof TravelMessage.TravelAccept accept && accept.levelHandle() != 0) {
            LongOpenHashSet arrived = remote.put(accept.levelHandle(), primary);
            check(arrived != null, "arrival without a remote cache");
            primary = arrived;
            int centerX = (int) Math.floor(accept.pose().x()) >> 4;
            int centerZ = (int) Math.floor(accept.pose().z()) >> 4;
            int neighbors = 0;
            for (int x = centerX - 1; x <= centerX + 1; x++) {
                for (int z = centerZ - 1; z <= centerZ + 1; z++) {
                    if (primary.contains(ChunkPos.pack(x, z))) neighbors++;
                }
            }
            System.out.println("CROSS_ACCEPT " + tick + " " + opening + " " + submitted + " landing=" + neighbors + "/9");
        } else if (packet instanceof TravelMessage.RemoteLevelOpen open) {
            remote.computeIfAbsent(open.levelHandle(), ignored -> new LongOpenHashSet());
        } else if (packet instanceof TravelMessage.RemoteLevelClose close) {
            remote.remove(close.levelHandle());
        } else if (packet instanceof SeamlessGameFixture.Routed routed) {
            LongOpenHashSet columns = remote.get(routed.handle());
            check(columns != null, "unopened level " + routed.handle());
            receive(columns, routed.packet());
        } else {
            receive(primary, packet);
        }
    }

    private static void receive(LongOpenHashSet columns, Object packet) {
        if (packet instanceof ClientboundLevelChunkWithLightPacket full) {
            columns.add(ChunkPos.pack(full.x(), full.z()));
        } else if (packet instanceof ClientboundForgetLevelChunkPacket forget) {
            columns.remove(forget.pos().pack());
        }
    }

    private boolean completeView(ServerPlayer player) {
        LongOpenHashSet view = new LongOpenHashSet();
        player.getChunkTrackingView().forEach(pos -> view.add(pos.pack()));
        check(view.contains(player.chunkPosition().pack()), "empty arrival view");
        int total = view.size();
        view.removeAll(primary);
        if (tick == next + 1 || view.isEmpty() || tick == next + 400) {
            System.out.println("CROSS_TERRAIN " + opening + " ticks=" + (tick - next + pause) + " columns=" + total + " missing=" + view.size());
        }
        return view.isEmpty();
    }

    private void setup(MinecraftServer server) throws Exception {
        String[] parameters = Files.readString(ENABLE).strip().split("\\s+");
        opening = Opening.valueOf(parameters[0]);
        pause = parameters.length > 1 ? Integer.parseInt(parameters[1]) : 0;
        int radius = parameters.length > 2 ? Integer.parseInt(parameters[2]) : 2;
        warmup = parameters.length > 3 ? Integer.parseInt(parameters[3]) : 0;
        check(parameters.length <= 4 && pause >= 0 && radius >= 2 && radius <= 32 && warmup >= 0,
            "expected route [delay [view distance [warmup]]]");
        int serverRadius = server.getPlayerList().getViewDistance();
        check(serverRadius >= radius, "server view distance " + serverRadius + " is below requested " + radius);
        System.out.println("CROSS_SETUP " + opening + " radius=" + radius + " serverRadius=" + serverRadius
            + " pause=" + pause + " warmup=" + warmup);
        runtime = WormholesModRuntime.forServer(server);
        ServerLevel level = server.overworld();
        fixture = SeamlessGameFixture.connect(runtime, level, "Check" + opening);
        MotionServerProbe.serializeOutbound(fixture.connection(), server);
        ServerPlayer player = fixture.player();
        ClientInformation info = player.clientInformation();
        player.updateOptions(new ClientInformation(info.language(), radius, info.chatVisibility(), info.chatColors(),
            info.modelCustomisation(), info.mainHand(), info.textFilteringEnabled(), info.allowsListing(), info.particleStatus()));
        runtime.access().register((actor, node) -> actor == player ? MinecraftAccessService.Decision.ALLOW : MinecraftAccessService.Decision.UNSET);
        player.setGameMode(GameType.CREATIVE);
        origin = new BlockPos(64 + 160 * opening.ordinal(), 90, 128);
        if (opening.pocket()) {
            for (BlockPos cell : BlockPos.betweenClosed(origin.offset(-3, -1, -4), origin.offset(4, -1, 4))) {
                level.setBlockAndUpdate(cell.immutable(), Blocks.STONE.defaultBlockState());
            }
        }
        player.snapTo(origin.getX() + 0.5, origin.getY(), origin.getZ() - 1.5, 0, 0);
        player.connection.resetPosition();
        player.connection.teleport(player.getX(), player.getY(), player.getZ(), 0, 0);
        check(fixture.connection().acknowledgePosition(), "acknowledge initial position");
        level.getChunkSource().move(player);
        switch (opening) {
            case LINKED, NEAR, LOCAL -> {
                var source = fixture.portal(level, origin);
                int distance = opening == Opening.LINKED ? 400 : opening == Opening.NEAR ? 32 : 8;
                var exit = fixture.portal(level, origin.offset(distance, 0, 0));
                check(fixture.link(source, exit) && fixture.link(exit, source), "link portals");
                fixture.stand(source, -0.3);
            }
            case NETHER -> {
                MinecraftPortal portal = runtime.portals().at(level, origin);
                if (portal == null) {
                    for (int x = -1; x <= 2; x++) {
                        for (int y = -1; y <= 3; y++) {
                            Block block = x == -1 || x == 2 || y == -1 || y == 3 ? Blocks.OBSIDIAN : Blocks.AIR;
                            level.setBlock(origin.offset(x, y, 0), block.defaultBlockState(), Block.UPDATE_CLIENTS);
                        }
                    }
                    PortalShape.findEmptyPortalShape(level, origin, Direction.Axis.X).orElseThrow().createPortalBlocks(level);
                    check(level.getBlockState(origin).is(Blocks.NETHER_PORTAL), "vanilla frame ignited");
                    replacement = runtime.construction().vanilla().replace(player, level, origin);
                } else {
                    check(portal.isManaged(), "managed portal after restart");
                }
            }
            case PERSONAL, PUBLIC -> {
                if (!(level.getBlockState(origin).getBlock() instanceof DoorBlock)) {
                    BlockPos support = origin.below();
                    var door = opening == Opening.PUBLIC
                        ? DoorItemIdentity.newPublic(DoorForm.DOOR) : DoorItemIdentity.newPersonal(DoorForm.DOOR);
                    player.setItemInHand(InteractionHand.MAIN_HAND, MinecraftDoorItems.door(door));
                    check(runtime.useBlock(player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(support).add(0, 0.5, 0), Direction.UP, support, false)), "place pocket door");
                }
            }
        }
        fixture.negotiate();
        next = tick + 3;
    }

    private boolean openDoor(ServerPlayer player) {
        BlockPos position = origin;
        if (accepted % 2 != 0) {
            var pocket = runtime.doors().state().findPocket(binding).orElseThrow();
            var block = new PocketLayout(pocket).returnDoorLower();
            position = new BlockPos(block.x(), block.y(), block.z());
        }
        if (!player.level().hasChunkAt(position) || !player.level().hasChunkAt(player.blockPosition())) return false;
        var state = player.level().getBlockState(position);
        if (!(state.getBlock() instanceof DoorBlock door)) return false;
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        if (!state.getValue(DoorBlock.OPEN)) door.setOpen(player, player.level(), state, position, true);
        return true;
    }

    private TravelMessage.TravelBegin nearest(ServerPlayer player) {
        String dimension = player.level().dimension().identifier().toString();
        TravelMessage.TravelBegin best = null;
        double distance = 5.0;
        for (var arm : arms.values()) {
            if (!dimension.equals(arm.sourceWorld())) continue;
            Vec3d center = arm.sourceGeometry().planeCenter();
            double d = center.distance(new Vec3d(player.getX(), player.getEyeY(), player.getZ()));
            if (d < distance || d == distance && best != null && arm.generation() > best.generation()) {
                distance = d;
                best = arm;
            }
        }
        return best;
    }

    private void cross(ServerPlayer player, TravelMessage.TravelBegin arm, RemoteRoute route) throws Exception {
        var geometry = arm.sourceGeometry();
        check((geometry.kind() == ApertureKind.DOOR) == (opening.pocket()), "aperture kind");
        Vec3d center = geometry.planeCenter();
        Vec3d normal = geometry.facingDirection().toVector().multiply(geometry.frontSide() ? 1 : -1);
        Vec3d eye = new Vec3d(center.x(), geometry.originY() + (double) player.getEyeHeight(), center.z());
        Vec3d before = eye.add(normal.multiply(0.3));
        Vec3d after = eye.subtract(normal.multiply(0.2));
        var pose = new TravelMessage.TravelPose(after.x(), after.y() - player.getEyeHeight(), after.z(), player.getYRot(), player.getXRot());
        check(Double.isFinite(geometry.crossingFraction(before, after)), "valid eye segment");
        if (route.resident()) {
            LongOpenHashSet columns = remote.get(route.handle());
            check(columns != null, "no cache for prepared handle " + route.handle());
            long matches = columns.longStream().filter(route.stream()::present).count();
            check(matches == route.stream().deliveredCount(), opening + " crossing " + (submitted + 1)
                + " counted " + (route.stream().deliveredCount() - matches) + " unsent columns as present");
        }
        if (submitted++ == 0) resets = fixture.resets();
        pending = arm;
        if (opening.pocket() && accepted % 2 == 0) {
            binding = opening == Opening.PUBLIC ? PocketBinding.publicDoor(arm.sourcePortal()) : PocketBinding.personal(player.getUUID());
        }
        predicted = arm.sourceToDestination().point(new Vec3d(pose.x(), pose.y(), pose.z()));
        int centerX = predicted.blockX() >> 4;
        int centerZ = predicted.blockZ() >> 4;
        LongOpenHashSet arrival = route.resident() ? remote.get(route.handle()) : primary;
        check(arrival.contains(ChunkPos.pack(centerX, centerZ)), "crossing into an unsent landing");
        int neighbors = 0;
        int loaded = 0;
        int sendable = 0;
        var source = route.level().getChunkSource();
        for (int x = centerX - 1; x <= centerX + 1; x++) {
            for (int z = centerZ - 1; z <= centerZ + 1; z++) {
                long key = ChunkPos.pack(x, z);
                if (arrival.contains(key)) neighbors++;
                if (source.getChunkNow(x, z) != null) loaded++;
                if (source.chunkMap.getChunkToSend(key) != null) sendable++;
            }
        }
        // The first displayed frame can precede TravelAccept. Count only reverse views
        // already usable at submission, before the server can re-arm the other side.
        Vec3d arrivalEye = arm.sourceToDestination().point(after);
        boolean reverseReady = arms.values().stream().anyMatch(other -> {
            if (!other.sourceWorld().equals(arm.world().dimension()) || other.sourcePortal().equals(arm.sourcePortal())) return false;
            var g = other.sourceGeometry();
            double side = g.signedDistance(arrivalEye.x(), arrivalEye.y(), arrivalEye.z());
            return (g.frontSide() ? side > 0 : side < 0)
                && g.planeCenter().distance(arm.sourceToDestination().point(center)) < 1e-5
                && other.sourceToDestination().point(arrivalEye).distance(after) < 1e-5;
        });
        System.out.println("CROSS_SUBMIT " + tick + " " + opening + " " + submitted + " from=" + player.position()
            + " to=" + arm.world().dimension() + " resident=" + route.resident() + " sent=" + route.stream().deliveredCount()
            + " armedTicks=" + (tick - armedAt) + " landing=" + neighbors + "/9"
            + " loaded=" + loaded + " ready=" + sendable + " centerOffset=" + (centerX - route.window().centerX())
            + "," + (centerZ - route.window().centerZ()) + " returnAllowed=" + arm.returnTraversable()
            + " reverseReady=" + reverseReady);
        armedAt = 0;
        fixture.send(new TravelMessage.TravelCross(arm.token(), arm.generation(), 1, pose, before, after));
    }

    private void landed(TravelMessage.TravelAccept accept) {
        var player = fixture.player();
        check(pending != null && pending.token().equals(accept.token()) && pending.generation() == accept.generation()
            && pending.levelHandle() == accept.levelHandle(), "matching prepared arrival");
        check(accept.dimensionChanged() == (opening == Opening.NETHER || opening.pocket()), "dimension change");
        check(pending.world().dimension().equals(player.level().dimension().identifier().toString()), "arrival world");
        check(player.position().distanceTo(new Vec3(accept.pose().x(), accept.pose().y(), accept.pose().z())) < 0.01, "arrival pose");
        check(predicted.distance(new Vec3d(accept.pose().x(), accept.pose().y(), accept.pose().z())) < 1e-5,
            opening + " corrected the predicted arrival " + predicted + " to " + accept.pose());
        if (++accepted % 2 == 0) check(player.position().distanceTo(Vec3.atCenterOf(origin)) < 4, "return to source");
        System.out.println("MOTION_CHECK " + tick + " " + opening + " accepted=" + accepted + " arrival=" + player.position()
            + " predicted=" + predicted);
        pending = null;
        next = tick + pause;
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private void finish(String status) {
        done = true;
        try {
            if (fixture != null) fixture.close();
        } finally {
            MinecraftGameTestPlayer.closeConnected();
            System.out.println("MOTION_RESULT " + status);
        }
    }
}
