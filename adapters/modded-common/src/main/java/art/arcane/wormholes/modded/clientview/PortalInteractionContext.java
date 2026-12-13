package art.arcane.wormholes.modded.clientview;

import art.arcane.optics.math.Angles;
import art.arcane.wormholes.modded.WormholesModRuntime;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/** Synchronous host callbacks see the destination. The entity stays registered in its original level. */
public interface PortalInteractionContext {
    ServerLevel wormholes$interactionLevel(ServerLevel level);

    static void run(ServerPlayer player, ServerLevel world, PortalPick pick, Runnable action) {
        PortalInteractionContext context = (PortalInteractionContext) player;
        // BlockPlaceContext copies the hit, then reads orientation directly from the player.
        var source = new Angles.Look(player.getYRot(), player.getXRot());
        var facing = pick.portal().sourceToDestination().look(source);
        ServerLevel previous = context.wormholes$interactionLevel(world);
        try {
            player.gameMode.setLevel(world);
            player.setYRot(facing.yaw());
            player.setXRot(facing.pitch());
            action.run();
        } finally {
            context.wormholes$interactionLevel(previous);
            player.gameMode.setLevel(player.level());
            player.setYRot(source.yaw());
            player.setXRot(source.pitch());
        }
    }

    static boolean menuInRange(Player player, Level level, BlockPos pos) {
        if (!(player instanceof ServerPlayer actor) || !(level instanceof ServerLevel destination)) {
            return false;
        }
        var runtime = WormholesModRuntime.forServer(destination.getServer());
        return runtime != null && runtime.clientViews().menuInRange(actor, destination, pos);
    }
}
