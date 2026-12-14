package art.arcane.wormholes.modded.clientview;

import art.arcane.optics.interaction.HeldAction;
import art.arcane.wormholes.modded.clientview.PortalPick.Target;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.render.client.session.ClientViewTravel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;

import java.util.function.Function;

/** Per-player remote input. The server owns the clock and re-picks at most once per mining tick. */
final class PortalMining {
    private final HeldAction<TravelMessage.PortalUse> held = new HeldAction<>();
    private ServerLevel world;
    private BlockPos pos;
    private BlockState state;
    private GameType mode;
    private ItemStack tool;
    private int breaker;
    private int slot;
    private int stage;
    private float progress;

    void input(ClientViewTravel<?> travel, TravelMessage.PortalAction action, long tick) {
        switch (action.input()) {
            case START -> {
                if (action.action() <= held.id()) {
                    return;
                }
                cancel(travel);
                if (!held.start(action.action(), action.target(), tick)) {
                    clear(travel);
                }
            }
            case HOLD -> {
                held.hold(action.action(), action.sequence(), action.target(), tick);
                if (held.target() == null && world != null) {
                    clear(travel);
                }
            }
            case CANCEL -> {
                if (held.cancel(action.action(), action.sequence())) {
                    clear(travel);
                }
            }
        }
    }

    void tick(ClientViewTravel<?> travel, ServerPlayer player, long tick, MinecraftClientViewService.InteractionHook hook,
              Function<TravelMessage.PortalUse, Target> resolve) {
        var step = held.step(tick, 5);
        if (step == HeldAction.Step.IDLE) {
            return;
        }
        if (step == HeldAction.Step.EXPIRED || player.containerMenu != player.inventoryMenu) {
            clear(travel);
            return;
        }
        Target target = resolve.apply(held.target());
        if (target == null) {
            cancel(travel);
            return;
        }
        if (step == HeldAction.Step.ADVANCE) {
            target.run(player, () -> advance(travel, player, target, hook));
        }
    }

    private void advance(ClientViewTravel<?> travel, ServerPlayer player, Target target, MinecraftClientViewService.InteractionHook hook) {
        if (world == null && hook.interact(player, InteractionHand.MAIN_HAND, target.pick().hit(), true) != InteractionResult.PASS) {
            cancel(travel);
            return;
        }
        if (target.pick().hit() instanceof EntityHitResult entity) {
            cancel(travel);
            if (entity.getEntity().isAttackable() && entity.getEntity() != player && entity.getEntity().isAlive()) {
                player.attack(entity.getEntity());
            }
            return;
        }
        BlockHitResult hit = (BlockHitResult) target.pick().hit();
        BlockPos block = hit.getBlockPos();
        ServerLevel level = target.level();
        BlockState current = level.getBlockState(block);
        ItemStack stack = player.getMainHandItem();
        GameType gameType = player.gameMode.getGameModeForPlayer();
        if (current.isAir() || !level.getWorldBorder().isWithinBounds(block)
            || player.blockActionRestricted(level, block, gameType)
            || !stack.canDestroyBlock(current, level, block, player)
            || world != null && (world != level || state != current || !pos.equals(block) || mode != gameType
                || slot != player.getInventory().getSelectedSlot() || !ItemStack.matches(tool, stack))) {
            cancel(travel);
            return;
        }
        if (world == null) {
            breaker = player.getId();
            world = level;
            pos = block;
            state = current;
            tool = stack.copy();
            slot = player.getInventory().getSelectedSlot();
            mode = gameType;
            stage = -1;
            progress = 0;
            if (!player.isCreative()) {
                state.attack(level, pos, player);
                if (level.getBlockState(pos) != state) {
                    cancel(travel);
                    return;
                }
            }
        }
        player.resetLastActionTime();
        progress += player.isCreative() ? 1 : state.getDestroyProgress(player, level, pos);
        if (progress >= 1) {
            try {
                boolean destroyed = player.gameMode.destroyBlock(block);
                target.update(player, block);
                if (destroyed && level.getBlockState(block) != state) {
                    travel.sendTravel(new TravelMessage.BlockBroken(held.target(), net.minecraft.world.level.block.Block.getId(state)));
                }
            } finally {
                cancel(travel);
            }
        } else if (!(progress > 0)) {
            cancel(travel);
        } else {
            int next = (int) (progress * 10);
            if (stage != next) {
                stage = next;
                travel.sendTravel(new TravelMessage.BreakProgress(held.id(), stage));
                level.destroyBlockProgress(player.getId(), pos, stage);
            }
        }
    }

    void cancel(ClientViewTravel<?> travel) {
        if (held.target() != null) {
            held.cancel();
            clear(travel);
        }
    }

    private void clear(ClientViewTravel<?> travel) {
        discard();
        travel.sendTravel(new TravelMessage.BreakProgress(held.id(), -1));
    }

    void discard() {
        held.cancel();
        if (world != null && stage >= 0) {
            world.destroyBlockProgress(breaker, pos, -1);
        }
        world = null;
        tool = null;
        state = null;
    }
}
