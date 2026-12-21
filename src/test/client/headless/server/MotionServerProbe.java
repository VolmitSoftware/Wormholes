package art.arcane.wormholes.modded;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamHandshake;
import art.arcane.optics.stream.ViewStreamInbound;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.wormholes.modded.clientview.ClientViewPayload;
import art.arcane.wormholes.modded.clientview.PortalPick;
import art.arcane.wormholes.modded.mixin.SeamlessChunkMapAccess;
import art.arcane.wormholes.modded.seamless.CrossingServerProbe;
import art.arcane.wormholes.network.client.ClientViewExtensions;
import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import art.arcane.wormholes.network.client.PortalGrabExtension;
import art.arcane.wormholes.network.client.RootSource;
import art.arcane.wormholes.network.client.TravelExtension;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.nexus.FrameIo;
import art.arcane.wormholes.portal.PortalType;
import art.arcane.wormholes.render.client.session.SeamlessCrossCheck;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import static art.arcane.wormholes.modded.clientview.MinecraftClientViewExtensions.CODEC;

/** Test-only Fabric 26.4.1 mod. Install only on an isolated disposable server. */
public final class MotionServerProbe implements ModInitializer {
    private static final Path ENABLE = Path.of("motion-probe.enabled");
    private static final Path PLACEMENT = Path.of("motion-probe.saved");
    private static final long CAPS = ViewStreamCapability.of(ViewStreamCapability.PLATES, ViewStreamCapability.MESH_RENDER,
        ViewStreamCapability.AFFINE_PORTALS, ViewStreamCapability.LOCAL_MESH, ViewStreamCapability.MESH_EMPTY, ViewStreamCapability.MESH_REUSE,
        ViewStreamCapability.BRICK_CACHE, ViewStreamCapability.DEST_LIGHT) | ClientViewExtensions.PORTAL_GRAB | ClientViewExtensions.PORTAL_GRAB_SNAP
        | ClientViewExtensions.PORTAL_GRAB_CONTROLS | ClientViewExtensions.REMOTE_VIEW
        | ClientViewExtensions.SEAMLESS_TRAVEL | ClientViewExtensions.ROOT_SOURCE | ClientViewExtensions.PORTAL_USE
        | ClientViewExtensions.PORTAL_ACTION;
    private static final BlockPos TARGET = new BlockPos(12, 111, -2);
    private static final int CYCLES = 60;
    private static final int CYCLE_TICKS = 8;
    private static final int CROSSINGS = 12;
    private static final int CROSSING_TICK = CYCLES * CYCLE_TICKS + 70;
    private boolean restarted;
    private boolean crossDimension;
    private int resets;
    private int corrections;
    private int accepts;
    private Vec3d crossingEye;
    private UUID crossingPortal;
    private int tick;
    private boolean done;
    private WormholesModRuntime runtime;
    private MinecraftPortal source;
    private Peer editor;
    private Peer observer;
    private PortalPose released;
    private int stationaryOutlines;
    private final FrameIo io = FrameIo.none().withOffset(5, 0, 0).withAction(FrameIo.RedstoneAction.CLOSE);
    private BlockPos oldInput;
    private BlockPos newInput;

    @Override
    public void onInitialize() {
        if (Files.isRegularFile(ENABLE) && !CrossingServerProbe.register()) {
            ServerTickEvents.END_SERVER_TICK.register(this::run);
        }
    }

    private ServerLevel destination() {
        return crossDimension ? runtime.server().getLevel(Level.NETHER) : runtime.server().overworld();
    }

    private void permissions() {
        runtime.access().register((actor, node) -> actor != null && (editor != null && actor == editor.player()
            || observer != null && actor == observer.player()) ? MinecraftAccessService.Decision.ALLOW : MinecraftAccessService.Decision.UNSET);
    }

    private void run(MinecraftServer server) {
        if (done || ++tick < 10) return;
        try {
            if (tick == 10) {
                runtime = WormholesModRuntime.forServer(server);
                crossDimension = Files.isRegularFile(Path.of("motion-probe.nether"));
                if (crossDimension) {
                    require(destination() != null && destination() != server.overworld(), "separate Nether level ready");
                    for (BlockPos cell : BlockPos.betweenClosed(9, 107, -5, 15, 115, 5)) {
                        destination().removeBlock(cell.immutable(), false);
                    }
                }
                if (Files.exists(PLACEMENT)) {
                    List<String> saved = Files.readAllLines(PLACEMENT);
                    source = runtime.portals().get(UUID.fromString(saved.getFirst()));
                    require(source != null && source.hasPose(), "placement exists after restart");
                    require(source.pose().toString().equals(saved.get(1)), "exact released pose survived restart");
                    restarted = true;
                    permissions();
                    editor = new Peer("GripEditor");
                    editor.player().setGameMode(GameType.CREATIVE);
                    editor.player().setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    editor.player().setShiftKeyDown(false);
                    destination().setBlockAndUpdate(TARGET, Blocks.STONE.defaultBlockState());
                    destination().removeBlock(TARGET.south(), false);
                    aim(1.8);
                    editor.drain();
                    return;
                }
                require(runtime.portals().snapshot().isEmpty(), "empty disposable registry");
                permissions();
                editor = new Peer("GripEditor");
                observer = new Peer("GripObserver");
                source = wall(server.overworld(), 0);
                runtime.nexus().wire(editor.player(), source, io);
                oldInput = MinecraftNexus.control(source, io).north();
                var other = wall(destination(), 12);
                require(runtime.portals().link(editor.player(), source.getId(), other.getId()), "link");
                require(runtime.portals().link(editor.player(), other.getId(), source.getId()), "back link");
            }
            editor.drain();
            if (restarted) {
                interact();
                return;
            }
            observer.drain();
            switch (tick) {
                case 18 -> {
                    require(editor.accepted && observer.accepted, "both sessions negotiated movement");
                    editor.send(Action.GRAB, 0);
                }
                case 21 -> {
                    require(runtime.tools().holding(editor.player()) && editor.held, "server and client agree on grab");
                    observer.send(Action.GRAB, 0);
                    editor.player().setShiftKeyDown(false);
                    editor.player().setYRot(143);
                    editor.player().setXRot(-20);
                }
                case 24 -> {
                    Vec3 look = editor.player().getLookAngle();
                    require(source.pose().normal().dot(new Vec3d(look.x, look.y, look.z)) < -0.999999, "free grab faces editor");
                    editor.player().setShiftKeyDown(true);
                }
                case 27 -> {
                    var pose = source.pose();
                    require(pose.normal().distance(Vec3d.UNIT_Z) < 1e-8, "sneak snaps yaw and pitch");
                    require(pose.center().x() % 1 != 0 && pose.center().y() % 1 != 0
                        && pose.center().x() * 2 % 1 == 0 && pose.center().y() * 2 % 1 == 0
                        && pose.center().z() * 2 % 1 == 0, "odd aperture snaps to block centres and nearest half-depth");
                    editor.player().setShiftKeyDown(false);
                    editor.player().setYRot(180);
                    editor.player().setXRot(0);
                    editor.send(Action.DISTANCE, 3);
                    editor.send(Action.SIZE, 4);
                    editor.send(Action.YAW, 3);
                    editor.send(Action.PITCH, -2);
                    editor.send(Action.ROLL, 5);
                }
                case 31 -> {
                    require(!runtime.tools().holding(observer.player()) && !observer.held, "exclusive holder");
                    require(source.hasPose(), "live preview");
                    require(Math.abs(source.pose().width() - 3 * Math.sqrt(2)) < 1e-6, "proportional resize");
                    require(!source.pose().rotation().equals(source.basePose().rotation()), "rotation");
                    require(source.pose().center().distance(source.basePose().center()) > 1, "distance");
                }
                case 38 -> {
                    require(editor.seen(source.pose()) && observer.seen(source.pose()), "both peers saw preview");
                    editor.send(Action.CANCEL, 0);
                    editor.player().setShiftKeyDown(true);
                }
                case 45 -> {
                    require(!source.hasPose() && !editor.held, "cancel restores template");
                    require(editor.samples.isEmpty() && observer.samples.isEmpty(), "cancel clears both client previews");
                    require(editor.outlines == 0 && observer.outlines == 0, "legacy grab never sends outlines");
                    require((editor.negotiated & ClientViewExtensions.PORTAL_GRAB_CONTROLS) != 0, "tap controls negotiated");
                    editor.send(Action.GRAB_FREE, 0);
                }
                case 49 -> {
                    require(editor.held && source.pose().equals(editor.outline), "grabber received exact initial bounds");
                    editor.player().setShiftKeyDown(false);
                    editor.send(Action.YAW, 8);
                    editor.send(Action.YAW, 3);
                }
                case 54 -> {
                    require(source.pose().normal().x() > .8 && source.pose().normal().z() > .5, "wheel yaw applied");
                    editor.send(Action.SNAP, 0);
                }
                case 59 -> {
                    require(source.pose().normal().distance(Vec3d.UNIT_X) < 1e-6, "tap uses the rotated face");
                    require(source.pose().equals(editor.outline), "outline snapped to actual placement");
                    stationaryOutlines = editor.outlines;
                    editor.send(Action.LOCK_SNAP, 0);
                }
                case 64 -> {
                    require(editor.outlines == stationaryOutlines, "unchanged pose needs no repeat packet");
                    editor.send(Action.ROLL, 1);
                    editor.send(Action.PITCH, 1);
                }
                case 70 -> {
                    require(source.pose().normal().distance(Vec3d.UNIT_Z) < 1e-6, "rolled then tilted on the locked grid");
                    require(source.pose().equals(editor.outline), "editor sees final rolled and tilted outline");
                    editor.send(Action.UNLOCK_SNAP, 0);
                    editor.send(Action.SNAP, 0);
                    editor.send(Action.ROLL, -1);
                }
                case 76 -> {
                    require(Math.abs(source.pose().up().y()) > .01, "a tap and fine roll in one tick keep the roll");
                    require(observer.outlines == 0 && observer.seen(source.pose()), "observer only receives the public surface");
                    editor.send(Action.CANCEL, 0);
                    editor.player().setShiftKeyDown(true);
                }
                case 85 -> {
                    require(!editor.held && editor.outline == null && !source.hasPose(), "cancel clears editor outline");
                    editor.send(Action.GRAB_FREE, 0);
                }
                case 89 -> {
                    require(editor.held, "regrab");
                    editor.player().setShiftKeyDown(false);
                    editor.send(Action.DISTANCE, -2);
                    editor.send(Action.YAW, 7);
                }
                case 95 -> {
                    released = source.pose();
                    require(source.hasPose(), "second preview");
                    editor.send(Action.RELEASE_FREE, 0);
                    editor.player().setShiftKeyDown(true);
                }
                case 105 -> {
                    require(!editor.held && released.equals(source.pose()), "release persists");
                    require(observer.seen(released), "observer sees released pose");
                    editor.send(Action.GRAB, 0);
                }
                case 110 -> {
                    require(editor.held, "regrab moved portal");
                    editor.send(Action.SIZE, -2);
                }
                case 115 -> {
                    require(!released.equals(source.pose()), "second resize");
                    editor.player().setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                }
                case 122 -> {
                    require(!editor.held && released.equals(source.pose()), "losing the wand restores last release");
                    newInput = MinecraftNexus.control(source, io).south();
                    require(newInput.getZ() > oldInput.getZ() + 2, "redstone input moved with portal");
                    server.overworld().setBlockAndUpdate(oldInput, Blocks.REDSTONE_BLOCK.defaultBlockState());
                }
                case 127 -> {
                    require(source.isOutgoingTraversalsEnabled() && source.isIncomingTraversalsEnabled(), "old redstone input ignored");
                    server.overworld().setBlockAndUpdate(newInput, Blocks.REDSTONE_BLOCK.defaultBlockState());
                }
                case 132 -> {
                    require(!source.isOutgoingTraversalsEnabled() && !source.isIncomingTraversalsEnabled(), "first real redstone pulse closes moved portal");
                    server.overworld().removeBlock(newInput, false);
                    runtime.nexus().wire(editor.player(), source, io.withAction(FrameIo.RedstoneAction.OPEN));
                }
                case 136 -> server.overworld().setBlockAndUpdate(newInput, Blocks.REDSTONE_BLOCK.defaultBlockState());
                case 142 -> {
                    require(source.isOutgoingTraversalsEnabled() && source.isIncomingTraversalsEnabled(), "second real pulse reopens moved portal");
                    server.overworld().removeBlock(oldInput, false);
                    server.overworld().removeBlock(newInput, false);
                    runtime.portals().flushWrites().join();
                    Files.write(PLACEMENT, List.of(source.getId().toString(), released.toString()));
                    pass("live");
                }
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            finish("FAIL tick=" + tick + " " + failure);
        }
    }

    private void aim(double distance) {
        var pose = source.pose();
        var normal = pose.normal();
        var eye = pose.center().add(normal.multiply(distance));
        var player = editor.player();
        float yaw = (float) Math.toDegrees(Math.atan2(normal.x(), -normal.z()));
        player.connection.teleport(eye.x(), eye.y() - player.getEyeHeight(), eye.z(), yaw, 0);
        editor.connection.acknowledgePosition();
    }

    private void interact() throws Exception {
        ServerPlayer player = editor.player();
        var level = destination();
        var front = TARGET.south();
        int cycleTicks = CYCLES * CYCLE_TICKS;
        if (tick >= CROSSING_TICK) {
            reverse(player);
            return;
        }
        if (tick < 36) return;
        if (tick < 36 + cycleTicks) {
            int round = (tick - 36) / CYCLE_TICKS;
            switch ((tick - 36) % CYCLE_TICKS) {
                case 0 -> {
                    require(editor.arm != null && level.getBlockState(front).isAir() && level.getBlockState(TARGET).is(Blocks.STONE),
                        "clean aim before cycle " + round);
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.OAK_PLANKS));
                    editor.request(editor.target(TARGET));
                }
                case 4 -> {
                    require(level.getBlockState(front).is(Blocks.OAK_PLANKS), "placed cycle " + round);
                    player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    editor.request(new TravelMessage.PortalAction(editor.target(front), 1 + round, 0, TravelMessage.Input.START));
                }
            }
            return;
        }
        switch (tick - cycleTicks) {
            case 36 -> {
                require(editor.accepted && editor.arm != null, "reloaded link is armed");
                require(level.getBlockState(front).isAir() && level.getBlockState(TARGET).is(Blocks.STONE),
                    "all stationary mining cycles completed");
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.OAK_PLANKS));
                editor.request(editor.target(TARGET.above()));
            }
            case 39 -> {
                require(level.getBlockState(front).isAir(), "mismatched target did not place");
                var exit = runtime.portals().get(source.getDestinationId());
                var sample = new ViewStreamMessage.PortalAffine(1, 1, source.pose().affine(),
                    MinecraftPortalRegistry.affineToward(source, exit), source.getApertureShape());
                var pick = PortalPick.aim(player, List.of(editor.arm), arm -> level, List.of(), ClipContext.Fluid.NONE, arm -> sample);
                require(pick.target() != null && pick.target().hit() instanceof BlockHitResult
                    && pick.target().request().equals(editor.target(TARGET)), "current ray agrees with intended target");
                editor.request(editor.target(TARGET));
            }
            case 43 -> {
                require(level.getBlockState(front).is(Blocks.OAK_PLANKS), "remote block placed");
                player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                editor.request(new TravelMessage.PortalAction(editor.target(front), 1 + CYCLES, 0, TravelMessage.Input.START));
            }
            case 49 -> {
                require(level.getBlockState(front).isAir() && level.getBlockState(TARGET).is(Blocks.STONE),
                    "stationary aim mined only the placed block");
                level.setBlockAndUpdate(TARGET, Blocks.CHEST.defaultBlockState());
                var chest = (ChestBlockEntity) level.getBlockEntity(TARGET);
                chest.setItem(0, new ItemStack(Items.EMERALD, 3));
                editor.request(editor.target(TARGET));
            }
            case 56 -> {
                require(player.containerMenu != player.inventoryMenu, "chest remains open");
                player.containerMenu.clicked(0, 0, ContainerInput.PICKUP, player);
            }
            case 60 -> {
                require(player.containerMenu != player.inventoryMenu && player.containerMenu.getCarried().is(Items.EMERALD)
                    && player.containerMenu.getCarried().getCount() == 3, "chest stayed open after taking items");
                player.containerMenu.clicked(1, 0, ContainerInput.PICKUP, player);
            }
            case 65 -> {
                var chest = (ChestBlockEntity) level.getBlockEntity(TARGET);
                require(player.containerMenu != player.inventoryMenu && player.containerMenu.getCarried().isEmpty()
                    && chest.getItem(0).isEmpty() && chest.getItem(1).getCount() == 3 && chest.getItem(1).is(Items.EMERALD),
                    "three items moved without duplication or closing the chest");
                player.closeContainer();
                level.removeBlock(TARGET, false);
                aim(0.35);
            }
        }
    }

    private void reverse(ServerPlayer player) throws ReflectiveOperationException {
        int pass = tick - CROSSING_TICK;
        boolean forward = pass % 2 == 0;
        var exit = runtime.portals().get(source.getDestinationId());
        var entry = forward ? source : exit;
        require(player.level() == (forward ? runtime.server().overworld() : destination())
            && Math.abs(player.getX() - entry.pose().center().x()) < 1, "at the expected opening after " + pass + " crossings");
        require(accepts == pass && resets == 0 && corrections == 0,
            "prepared crossings=" + pass + " accepted=" + accepts + " resets=" + resets + " corrections=" + corrections);
        if (pass == CROSSINGS) {
            pass("restart");
            return;
        }
        if (crossDimension && pass == 3) {
            // A chunk can become sendable before the main-thread readiness callback runs.
            // Deliver that callback after the route's delivered column changed hands.
            ChunkMap map = player.level().getChunkSource().chunkMap;
            long column = ChunkPos.pack(player.getBlockX() >> 4, player.getBlockZ() >> 4);
            ChunkHolder holder = ((SeamlessChunkMapAccess) map).wormholesVisibleChunk(column);
            LevelChunk ready = map.getChunkToSend(column);
            require(holder != null && ready != null && !player.connection.chunkSender.isPending(column),
                "arrival column is already on the client");
            var notify = ChunkMap.class.getDeclaredMethod("onChunkReadyToSend", ChunkHolder.class, LevelChunk.class);
            notify.setAccessible(true);
            notify.invoke(map, holder, ready);
            require(!player.connection.chunkSender.isPending(column), "late chunk readiness preserves the handed-over column");
        }
        // Back through the opening without changing the view direction or acknowledging a vanilla teleport.
        crossingPortal = entry.getId();
        crossingEye = entry.pose().center().add(entry.pose().normal().multiply(forward ? -0.35 : 0.35));
        player.setPos(crossingEye.x(), crossingEye.y() - player.getEyeHeight(), crossingEye.z());
    }

    private MinecraftPortal wall(ServerLevel level, int center) {
        List<BlockPos> cells = new ArrayList<>();
        for (int x = center - 1; x <= center + 1; x++) {
            for (int y = 110; y < 113; y++) cells.add(new BlockPos(x, y, 0));
        }
        return runtime.portals().create(editor.player().getUUID(), level, cells, PortalType.PORTAL, new Vec3(0, 0, 1));
    }

    private void require(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        System.out.println("MOTION_CHECK " + tick + " " + label);
    }

    private void pass(String stage) {
        require(editor.meshBegins > 0 && editor.cacheCycles == editor.meshBegins, "cache claims and revocations for each generation");
        require(editor.localCycles == (crossDimension ? 0 : editor.meshBegins), "local claims for same-world generations");
        require(editor.stale == 0 && (!restarted || editor.acknowledged > 0), "mesh acknowledgements");
        finish("PASS " + stage);
    }

    private void finish(String status) {
        done = true;
        if (editor != null) {
            System.out.println("MOTION_MESH begins=" + editor.meshBegins + " cached=" + editor.cacheCycles
                + " local=" + editor.localCycles + " ack=" + editor.acknowledged + " stale=" + editor.stale
                + " negotiated=" + editor.negotiated);
        }
        MinecraftGameTestPlayer.closeConnected();
        System.out.println("MOTION_RESULT " + status);
    }

    public static void serializeOutbound(MinecraftGameTestPlayer connection, MinecraftServer server) {
        // EmbeddedChannel treats every thread as its event loop. Minecraft can defer a nested
        // server.execute but run a later write inline, so drain one FIFO for all writes and flushes.
        connection.channel().pipeline().addLast(new ChannelOutboundHandlerAdapter() {
            private final ConcurrentLinkedQueue<Runnable> pending = new ConcurrentLinkedQueue<>();
            private boolean draining;

            @Override
            public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
                submit(() -> context.write(message, promise));
            }

            @Override
            public void flush(ChannelHandlerContext context) {
                submit(context::flush);
            }

            private void submit(Runnable task) {
                pending.add(task);
                if (server.isSameThread()) {
                    drain();
                } else {
                    server.execute(this::drain);
                }
            }

            private void drain() {
                if (draining) return;
                draining = true;
                try {
                    for (Runnable task; (task = pending.poll()) != null; ) task.run();
                } finally {
                    draining = false;
                }
            }
        });
    }

    private final class Peer {
        final MinecraftGameTestPlayer connection;
        final Map<Integer, ViewStreamMessage.PortalAffine> samples = new HashMap<>();
        final Map<Integer, ViewStreamMessage.Portal> surfaces = new HashMap<>();
        final Map<Integer, RootSource> roots = new HashMap<>();
        final Map<UUID, TravelMessage.TravelBegin> routes = new HashMap<>();
        TravelMessage.TravelBegin arm;
        int meshBegins;
        int acknowledged;
        int cacheCycles;
        int localCycles;
        int stale;
        int sequence;
        long negotiated;
        boolean accepted;
        boolean held;
        PortalPose outline;
        int outlines;

        Peer(String name) {
            connection = MinecraftGameTestPlayer.connect(runtime, runtime.server().overworld(), name);
            serializeOutbound(connection, runtime.server());
            player().snapTo(0.5, 110, 4.5, 180, 0);
            player().connection.resetPosition();
            player().connection.teleport(0.5, 110, 4.5, 180, 0);
            connection.acknowledgePosition();
            player().setShiftKeyDown(true);
            player().setItemInHand(InteractionHand.MAIN_HAND, MinecraftPortalItems.of(runtime).wand());
            runtime.clientViews().channelRegistered(player());
        }

        ServerPlayer player() { return connection.player(); }

        TravelMessage.PortalUse target(BlockPos pos) {
            return new TravelMessage.PortalUse(arm.token(), arm.generation(), false, pos.asLong());
        }

        void request(TravelMessage message) throws Exception {
            var result = runtime.clientViews().receivePlay(player(), CODEC.encodeC2S(TravelExtension.INSTANCE.wrap(message)));
            require(result == ViewStreamInbound.HANDLED, "received " + message.getClass().getSimpleName());
        }

        void send(Action action, int steps) throws Exception {
            var message = PortalGrabExtension.INSTANCE.wrap(new PortalGrabExtension.Gesture(action, steps));
            var result = runtime.clientViews().receivePlay(player(), CODEC.encodeC2S(message));
            require(result == ViewStreamInbound.HANDLED, action + " accepted " + result);
        }

        void drain() throws Exception {
            if (connection.acknowledgePosition() && restarted && tick > CROSSING_TICK) corrections++;
            for (Object message : connection.drainPackets()) {
                if (!(message instanceof ClientboundCustomPayloadPacket packet) || !(packet.payload() instanceof ClientViewPayload payload)) continue;
                var frame = CODEC.decodeS2C(payload.data(), CAPS);
                switch (frame.message()) {
                    case ViewStreamMessage.Offer offer -> {
                        var hello = ViewStreamHandshake.clientHello(offer, SharedConstants.getCurrentVersion().dataVersion().version(),
                            CAPS, 512 * 1024, 0, "fabric");
                        require(runtime.clientViews().receivePlay(player(), CODEC.encodeC2S(hello)) == ViewStreamInbound.HELLO_ACCEPTED, "hello");
                    }
                    case ViewStreamMessage.Accept accept -> {
                        negotiated = accept.caps();
                        accepted = (negotiated & ClientViewExtensions.PORTAL_GRAB) != 0;
                    }
                    case ViewStreamMessage.MeshBegin begin -> claims(begin);
                    case ViewStreamMessage.MeshSection section -> {
                        var ack = new ViewStreamMessage.MeshAck(section.portalKey(), section.generation(),
                            section.sectionX(), section.sectionY(), section.sectionZ(), section.revision());
                        if (sendMesh(ack)) acknowledged++;
                        else stale++;
                    }
                    case ViewStreamMessage.Extension extension -> {
                        if (extension.payload() instanceof RootSource root) roots.put(root.portalKey(), root);
                        if (extension.payload() instanceof TravelMessage.TravelBegin route) {
                            routes.put(route.token(), route);
                            if (route.sourcePortal().equals(source.getId())) arm = route;
                        }
                        if (extension.payload() instanceof TravelMessage.TravelCancel cancel) routes.remove(cancel.token());
                        if (extension.payload() instanceof TravelMessage.TravelAccept accept) {
                            var prepared = routes.get(accept.token());
                            require(restarted && tick > CROSSING_TICK && prepared != null && prepared.sourcePortal().equals(crossingPortal)
                                && prepared.generation() == accept.generation() && prepared.levelHandle() == accept.levelHandle(),
                                "arrival uses the armed destination");
                            require(accept.dimensionChanged() == crossDimension && (!crossDimension || accept.levelHandle() > 0),
                                "crossing changes level only at the dimension boundary");
                            require(surfaces.values().stream().anyMatch(surface -> {
                                RootSource root = roots.get(surface.portalKey());
                                return root != null && root.geometryRevision() == surface.geometryRevision()
                                    && root.sourceWorld().equals(prepared.sourceWorld())
                                    && surface.geometry().parentPortalKey() == 0 && samples.containsKey(surface.portalKey())
                                    && SeamlessCrossCheck.sameSurface(prepared.sourceGeometry(), surface.geometry());
                            }), "the client has the matching affine transform when the crossing arrives");
                            accepts++;
                            Vec3d eye = crossingEye;
                            request(new TravelMessage.TravelCross(accept.token(), accept.generation(), 1,
                                new TravelMessage.TravelPose(eye.x(), eye.y() - player().getEyeHeight(), eye.z(), 0, 0), eye, eye));
                        }
                        if (extension.payload() instanceof PortalGrabExtension.Gesture reply) {
                            if (reply.action() == Action.OUTLINE) {
                                require(held, "only held portals can show outlines");
                                outline = reply.pose();
                                outlines++;
                            } else {
                                held = reply.action() == Action.HELD;
                                if (!held) outline = null;
                            }
                        }
                    }
                    case ViewStreamMessage.PortalAffine sample -> samples.put(sample.portalKey(), sample);
                    case ViewStreamMessage.Portal portal -> {
                        surfaces.put(portal.portalKey(), portal);
                        samples.remove(portal.portalKey());
                    }
                    case ViewStreamMessage.PortalDrop drop -> {
                        samples.remove(drop.portalKey());
                        surfaces.remove(drop.portalKey());
                        roots.remove(drop.portalKey());
                    }
                    case ViewStreamMessage.SessionReset reset -> {
                        resets++;
                        samples.clear();
                        surfaces.clear();
                        roots.clear();
                        routes.clear();
                        arm = null;
                    }
                    default -> { }
                }
                if ((frame.flags() & ViewStreamLimits.FLAG_LAST) != 0 && accepted) {
                    runtime.clientViews().receivePlay(player(), CODEC.encodeC2S(new ViewStreamMessage.Ack(frame.seq(), tick, 0)));
                }
            }
        }

        private boolean sendMesh(ViewStreamMessage message) throws Exception {
            return runtime.clientViews().receivePlay(player(), CODEC.encodeC2S(message)) == ViewStreamInbound.HANDLED;
        }

        private void claims(ViewStreamMessage.MeshBegin begin) throws Exception {
            meshBegins++;
            var grid = begin.bounds().sectionBounds();
            int key = begin.portalKey();
            int generation = begin.generation();
            var first = new ViewStreamMessage.MeshCoordinate(grid.minX(), grid.minY(), grid.minZ());
            var last = new ViewStreamMessage.MeshCoordinate(grid.maxX(), grid.maxY(), grid.maxZ());
            if (ViewStreamCapability.MESH_REUSE.in(negotiated)) {
                var claim = new ViewStreamMessage.MeshClaim(first.x(), first.y(), first.z(), 71);
                if (sendMesh(new ViewStreamMessage.MeshCached(key, generation, ++sequence, true, List.of(claim, claim)))
                    && sendMesh(new ViewStreamMessage.MeshCached(key, generation, ++sequence, false, List.of(claim)))) {
                    cacheCycles++;
                }
            }
            if (!crossDimension && ViewStreamCapability.LOCAL_MESH.in(negotiated)) {
                var sections = List.of(first, last, first);
                if (sendMesh(new ViewStreamMessage.MeshLocal(key, generation, ++sequence, true, sections, List.of()))
                    && sendMesh(new ViewStreamMessage.MeshLocal(key, generation, ++sequence, false, sections, List.of()))) {
                    localCycles++;
                }
            }
        }

        boolean seen(PortalPose pose) {
            return samples.values().stream().anyMatch(sample -> {
                var plane = sample.apertureToSource();
                return plane.point(Vec3d.ZERO).distance(pose.center()) < 1e-5
                    && plane.point(Vec3d.UNIT_X).distance(pose.point(1, 0.5)) < 1e-5
                    && plane.point(Vec3d.UNIT_Y).distance(pose.point(0.5, 1)) < 1e-5;
            });
        }
    }
}
