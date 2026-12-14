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
import art.arcane.wormholes.network.client.ClientViewExtensions;
import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import art.arcane.wormholes.network.client.PortalGrabExtension;
import art.arcane.wormholes.network.client.TravelExtension;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.nexus.FrameIo;
import art.arcane.wormholes.portal.PortalType;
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

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import static art.arcane.wormholes.modded.clientview.MinecraftClientViewExtensions.CODEC;

/** Test-only Fabric 26.4 mod. Install only on an isolated disposable server. */
public final class MotionServerProbe implements ModInitializer {
    private static final Path ENABLE = Path.of("motion-probe.enabled");
    private static final Path PLACEMENT = Path.of("motion-probe.saved");
    private static final long CAPS = ViewStreamCapability.of(ViewStreamCapability.PLATES, ViewStreamCapability.MESH_RENDER,
        ViewStreamCapability.AFFINE_PORTALS, ViewStreamCapability.LOCAL_MESH, ViewStreamCapability.MESH_EMPTY, ViewStreamCapability.MESH_REUSE,
        ViewStreamCapability.BRICK_CACHE, ViewStreamCapability.DEST_LIGHT) | ClientViewExtensions.PORTAL_GRAB | ClientViewExtensions.PORTAL_GRAB_SNAP | ClientViewExtensions.REMOTE_VIEW
        | ClientViewExtensions.SEAMLESS_TRAVEL | ClientViewExtensions.ROOT_SOURCE | ClientViewExtensions.PORTAL_USE
        | ClientViewExtensions.PORTAL_ACTION;
    private static final BlockPos TARGET = new BlockPos(12, 111, -2);
    private static final int CYCLES = 60;
    private static final int CYCLE_TICKS = 8;
    private static final int CROSSING_TICK = CYCLES * CYCLE_TICKS + 70;
    private boolean restarted;
    private boolean crossDimension;
    private boolean dimensionReset;
    private int tick;
    private boolean done;
    private WormholesModRuntime runtime;
    private MinecraftPortal source;
    private Peer editor;
    private Peer observer;
    private PortalPose released;
    private final FrameIo io = FrameIo.none().withOffset(5, 0, 0).withAction(FrameIo.RedstoneAction.CLOSE);
    private BlockPos oldInput;
    private BlockPos newInput;

    @Override
    public void onInitialize() {
        if (Files.isRegularFile(ENABLE)) {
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
                    editor.send(Action.GRAB, 0);
                }
                case 49 -> {
                    require(editor.held, "regrab");
                    editor.player().setShiftKeyDown(false);
                    editor.send(Action.DISTANCE, -2);
                    editor.send(Action.YAW, 7);
                }
                case 55 -> {
                    released = source.pose();
                    require(source.hasPose(), "second preview");
                    editor.send(Action.RELEASE_FREE, 0);
                    editor.player().setShiftKeyDown(true);
                }
                case 65 -> {
                    require(!editor.held && released.equals(source.pose()), "release persists");
                    require(observer.seen(released), "observer sees released pose");
                    editor.send(Action.GRAB, 0);
                }
                case 70 -> {
                    require(editor.held, "regrab moved portal");
                    editor.send(Action.SIZE, -2);
                }
                case 75 -> {
                    require(!released.equals(source.pose()), "second resize");
                    editor.player().setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                }
                case 82 -> {
                    require(!editor.held && released.equals(source.pose()), "losing the wand restores last release");
                    newInput = MinecraftNexus.control(source, io).south();
                    require(newInput.getZ() > oldInput.getZ() + 2, "redstone input moved with portal");
                    server.overworld().setBlockAndUpdate(oldInput, Blocks.REDSTONE_BLOCK.defaultBlockState());
                }
                case 87 -> {
                    require(source.isOutgoingTraversalsEnabled() && source.isIncomingTraversalsEnabled(), "old redstone input ignored");
                    server.overworld().setBlockAndUpdate(newInput, Blocks.REDSTONE_BLOCK.defaultBlockState());
                }
                case 92 -> {
                    require(!source.isOutgoingTraversalsEnabled() && !source.isIncomingTraversalsEnabled(), "first real redstone pulse closes moved portal");
                    server.overworld().removeBlock(newInput, false);
                    runtime.nexus().wire(editor.player(), source, io.withAction(FrameIo.RedstoneAction.OPEN));
                }
                case 96 -> server.overworld().setBlockAndUpdate(newInput, Blocks.REDSTONE_BLOCK.defaultBlockState());
                case 102 -> {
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
            case 70 -> {
                require(player.getX() < 4, "approach stays local");
                var point = source.pose().center().subtract(source.pose().normal().multiply(0.35));
                player.setPos(point.x(), point.y() - player.getEyeHeight(), point.z());
            }
            case 88 -> {
                require(player.level() == destination() && Math.abs(player.getX() - 12.5) < 1, "crossing reaches linked exit");
                require(dimensionReset == crossDimension, "dimension reset matches the crossing");
                editor.connection.acknowledgePosition();
                pass("restart");
            }
        }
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

    private final class Peer {
        final MinecraftGameTestPlayer connection;
        final Map<Integer, ViewStreamMessage.PortalAffine> samples = new HashMap<>();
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

        Peer(String name) {
            connection = MinecraftGameTestPlayer.connect(runtime, runtime.server().overworld(), name);
            // EmbeddedChannel considers every thread its event loop. Serialize the
            // asynchronous view stream with vanilla packets and the tick's drain.
            MinecraftServer server = runtime.server();
            connection.channel().pipeline().addLast(new ChannelOutboundHandlerAdapter() {
                @Override
                public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
                    server.execute(() -> context.write(message, promise));
                }

                @Override
                public void flush(ChannelHandlerContext context) {
                    server.execute(context::flush);
                }
            });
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
            connection.acknowledgePosition();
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
                        if (extension.payload() instanceof TravelMessage.TravelBegin route && route.sourcePortal().equals(source.getId())) {
                            arm = route;
                        }
                        if (extension.payload() instanceof PortalGrabExtension.Gesture reply) held = reply.action() == Action.HELD;
                    }
                    case ViewStreamMessage.PortalAffine sample -> samples.put(sample.portalKey(), sample);
                    case ViewStreamMessage.Portal portal -> samples.remove(portal.portalKey());
                    case ViewStreamMessage.PortalDrop drop -> samples.remove(drop.portalKey());
                    case ViewStreamMessage.SessionReset reset -> {
                        require(crossDimension && restarted && tick > CROSSING_TICK && !dimensionReset
                            && reset.reason() == ViewStreamMessage.ResetReason.DIMENSION && player().level() == destination(),
                            "single dimension reset after crossing");
                        dimensionReset = true;
                        samples.clear();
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
