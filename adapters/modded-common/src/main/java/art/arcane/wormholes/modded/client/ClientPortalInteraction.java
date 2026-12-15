package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.interaction.ProgressPreview;
import art.arcane.optics.interaction.ViewPick;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.MinecraftPortalTools;
import art.arcane.wormholes.modded.clientview.PortalPick;
import art.arcane.wormholes.modded.mixin.client.ParticleEngineAccess;
import art.arcane.wormholes.network.client.ClientViewExtensions;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.render.client.session.SeamlessCrossCheck;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Consumer;

/** Single pick shared by input and all render passes. Remote coordinates never enter the local game mode. */
public final class ClientPortalInteraction {
    private final ClientSeamlessTravel travel;
    private final Consumer<TravelMessage> sender;
    private PortalPick.Aim aim = PortalPick.Aim.LOCAL;
    private TravelMessage.PortalUse held;
    private long action;
    private long sequence;
    private final ProgressPreview preview = new ProgressPreview(10);
    private int retryAt;
    private int hitTicks;
    private boolean enabled;

    ClientPortalInteraction(ClientSeamlessTravel travel, Consumer<TravelMessage> sender) {
        this.travel = travel;
        this.sender = sender;
    }

    public void pick(ClientViewSession session) {
        Minecraft game = Minecraft.getInstance();
        aim = trace(game, session, ClipContext.Fluid.NONE);
        enabled = session != null && session.has(ClientViewExtensions.PORTAL_ACTION);
        if (held != null && (aim.target() == null || !held.equals(aim.target().request()))) {
            stop();
        }
        if (aim.captured() && game.hitResult != null && game.hitResult.getType() != HitResult.Type.MISS) {
            var point = game.hitResult.getLocation();
            game.hitResult = BlockHitResult.miss(point, Direction.UP, BlockPos.containing(point));
            game.crosshairPickEntity = null;
        }
    }

    private PortalPick.Aim trace(Minecraft game, ClientViewSession session, ClipContext.Fluid fluid) {
        var player = game.player;
        if (session == null || !session.active() || !session.has(ClientViewExtensions.PORTAL_USE)
            || player == null || player != game.getCameraEntity() || game.level == null || player.isSpectator()
            || MinecraftPortalTools.isWand(player.getMainHandItem()) || travel.pending()
            || !travel.armed() && session.portals().isEmpty()) {
            return PortalPick.Aim.LOCAL;
        }
        var barriers = new ArrayList<ViewPick.Opening<TravelMessage.TravelBegin>>();
        for (ClientPortal portal : session.portals().values()) {
            if (!portal.nested() && session.matchesSource(portal.portalKey(), game.level)
                && !travel.hasSurface(portal.geometry(), session.rootSourceWorld(portal.portalKey()))) {
                barriers.add(ViewPick.Opening.<TravelMessage.TravelBegin>readOnly(new UUID(0, portal.portalKey()),
                    portal.geometryRevision(), portal.geometry()).withAffine(session.affine(portal.portalKey())));
            }
        }
        PortalPick.Aim result = PortalPick.aim(player, travel.interactionArms(), this::level, barriers, fluid,
            arm -> session.affine(arm.sourceGeometry(), arm.sourceWorld()));
        if (result.target() != null) {
            var source = result.target().portal().sourceGeometry();
            for (var portal : session.portals().values()) {
                if (portal.nested()) {
                    var parent = session.portal(portal.geometry().parentPortalKey());
                    if (parent != null && SeamlessCrossCheck.sameSurface(source, parent.geometry())
                        && result.target().crosses(portal.geometry(), session.affine(portal.portalKey()))) {
                        return new PortalPick.Aim(ViewPick.Outcome.READ_ONLY, null);
                    }
                }
            }
        }
        return result;
    }

    private ClientLevel level(TravelMessage.TravelBegin arm) {
        return arm.resident() ? travel.residents().level(arm.levelHandle()) : Minecraft.getInstance().level;
    }

    public boolean pickItem(ClientViewSession session) {
        if (!aim.captured()) {
            return false;
        }
        if (aim.target() != null && !travel.pending() && session.active() && session.has(ClientViewExtensions.PORTAL_PICK)) {
            stop();
            sendTarget(new TravelMessage.PortalPickItem(aim.target().request(), Minecraft.getInstance().hasControlDown()));
        }
        return true;
    }

    boolean use(ClientViewSession session) {
        if (!aim.captured()) {
            return false;
        }
        stop();
        var game = Minecraft.getInstance();
        var fluid = PortalPick.useFluid(game.player);
        var use = fluid == ClipContext.Fluid.NONE ? aim : trace(game, session, fluid);
        if (use.target() != null && !travel.pending() && session.active()) {
            sendTarget(use.target().request());
            PortalSwing.swing(false);
        }
        // A bucket can cast its own ray even when Minecraft's crosshair hit is a miss.
        // Keep it from using a hidden local block behind an empty opening.
        return use.captured() && (use.outcome() != ViewPick.Outcome.EMPTY
            || PortalPick.usesItemRay(game.player.getMainHandItem()) || PortalPick.usesItemRay(game.player.getOffhandItem()));
    }

    public boolean attack(boolean initial, boolean down) {
        Minecraft game = Minecraft.getInstance();
        if (!down || !aim.captured() || game.player == null || game.player.isUsingItem() || travel.pending()) {
            stop();
            return false;
        }
        if (game.gameMode.isDestroying()) {
            game.gameMode.stopDestroyBlock();
        }
        if (!enabled || aim.target() == null || game.player.isHandsBusy()) {
            return true;
        }
        var request = aim.target().request();
        if (request.entity() && !initial) {
            return true;
        }
        if (held == null) {
            if (!initial && game.player.tickCount < retryAt) {
                return true;
            }
            action++;
            sequence = 0;
            sendTarget(new TravelMessage.PortalAction(request, action, sequence, TravelMessage.Input.START));
            if (request.entity()) {
                game.player.resetAttackStrengthTicker();
            } else {
                held = request;
                preview.reset();
                hitTicks = 0;
            }
        } else if (!initial) {
            send(TravelMessage.Input.HOLD);
        }
        if (held != null && aim.target().hit() instanceof BlockHitResult hit && !game.player.isCreative()) {
            var arm = aim.target().portal();
            var world = level(arm);
            if (world != null) {
                var state = world.getBlockState(hit.getBlockPos());
                preview.advance(state.getDestroyProgress(game.player, world, hit.getBlockPos()));
                if (preview.acknowledged() && !initial) {
                    effects(arm, hit.getBlockPos(), state, hit.getDirection(), hitTicks++ % 4 == 0);
                }
            }
        }
        PortalSwing.swing(true);
        return true;
    }

    void broken(TravelMessage.TravelBegin arm, TravelMessage.BlockBroken broken) {
        effects(arm, BlockPos.of(broken.target().target()), Block.stateById(broken.state()), null, true);
    }

    private void effects(TravelMessage.TravelBegin arm, BlockPos pos, BlockState state, Direction face, boolean audible) {
        var game = Minecraft.getInstance();
        var destination = level(arm);
        if (destination == null || game.level == null || state.isAir()
            || !arm.sourceWorld().equals(game.level.dimension().identifier().toString())) {
            return;
        }
        if (audible) {
            var sample = ClientPlacedTravel.sample(arm);
            var center = new Vec3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            var point = sample == null ? arm.sourceToDestination().inverse().point(center)
                : sample.sourceToDestination().inverse().point(center);
            PortalBlockEffects.sound(game.level, destination, point, state, face == null);
        }
        Consumer<ClientLevel> particles = world -> {
            if (face == null) {
                world.addDestroyBlockEffect(pos, state);
            } else {
                PortalBlockEffects.chip(world, pos, face);
            }
        };
        WormholesClient.instance().meshViews().inView(arm, game.level, particles);
        if (destination == game.level || travel.residents().viewed(destination)) {
            travel.residents().particles().withLevel((ParticleEngineAccess) game.particleEngine, destination,
                () -> particles.accept(destination));
        }
    }

    private void sendTarget(TravelMessage request) {
        // Minecraft handles clicks before sending this tick's movement. The server re-picks against
        // its own world, so send the look used for this pick first. Holds keep the original target.
        var player = Minecraft.getInstance().player;
        player.connection.send(new ServerboundMovePlayerPacket.Rot(player.getYRot(), player.getXRot(),
            player.onGround(), player.horizontalCollision));
        sender.accept(request);
    }

    private void send(TravelMessage.Input input) {
        sender.accept(new TravelMessage.PortalAction(held, action, ++sequence, input));
    }

    void progress(TravelMessage.BreakProgress progress) {
        if (progress.action() == action && held != null) {
            if (progress.stage() >= 0) {
                preview.confirm(progress.stage());
            } else {
                preview.reset();
                held = null;
                var player = Minecraft.getInstance().player;
                retryAt = player == null ? 0 : player.tickCount + 5;
            }
        }
    }

    private void stop() {
        if (held != null) {
            send(TravelMessage.Input.CANCEL);
            held = null;
        }
        preview.reset();
    }

    void clear() {
        aim = PortalPick.Aim.LOCAL;
        held = null;
        preview.reset();
        retryAt = 0;
    }

    public record Highlight(ClientLevel world, BlockPos pos, int stage) {}

    /** The per-frame parts of the remote outline that can change while the camera only rotates. */
    public record HighlightKey(TravelMessage.PortalUse target, BlockState state, int stage) {}

    public HighlightKey highlightKey() {
        PortalPick pick = aim.target();
        if (pick == null || !(pick.hit() instanceof BlockHitResult hit)) {
            return null;
        }
        ClientLevel world = level(pick.portal());
        return world == null ? null : new HighlightKey(pick.request(), world.getBlockState(hit.getBlockPos()), preview.stage());
    }

    public Highlight highlight(ApertureDescriptor surface) {
        PortalPick pick = aim.target();
        if (pick == null || !(pick.hit() instanceof BlockHitResult hit) || surface.parentPortalKey() != 0
            || !SeamlessCrossCheck.sameSurface(pick.portal().sourceGeometry(), surface)) {
            return null;
        }
        ClientLevel world = level(pick.portal());
        return world == null ? null : new Highlight(world, hit.getBlockPos(), preview.stage());
    }
}
