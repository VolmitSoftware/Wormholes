package art.arcane.wormholes.modded.clientview;

import art.arcane.optics.interaction.InteractionContext;
import art.arcane.optics.interaction.InteractionScope;
import art.arcane.optics.interaction.ViewPick;
import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Box;
import art.arcane.wormholes.modded.WormholesModRuntime;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Synchronous reads see the destination. No entity movement, tracker update or rotation packet. */
public record PortalInteractionContext(InteractionContext<ServerLevel, PortalPick> view, Vec3 position, Vec3 eye,
                                       BlockPos block, ChunkPos chunk, AABB bounds) {
    private static final InteractionScope<ServerPlayer, PortalInteractionContext> ACTIVE = new InteractionScope<>();

    public static PortalInteractionContext current(Object actor) {
        return actor instanceof ServerPlayer ? ACTIVE.current(actor) : null;
    }

    static void run(ServerPlayer player, ServerLevel world, PortalPick pick, Runnable action) {
        var view = InteractionContext.map(world, pick, pick.portal().sourceToDestination(),
            PortalPick.vector(player.position()), PortalPick.vector(player.getEyePosition()),
            new Angles.Look(player.getYRot(), player.getXRot()), pick.entry(),
            new ViewPick.Reach(player.blockInteractionRange(), player.entityInteractionRange()));
        Vec3 position = PortalPick.point(view.position());
        BlockPos block = BlockPos.containing(position);
        AABB box = player.getBoundingBox();
        Box mapped = view.transform().box(new Box(box.minX, box.maxX, box.minY, box.maxY, box.minZ, box.maxZ));
        var context = new PortalInteractionContext(view, position, PortalPick.point(view.eye()), block,
            new ChunkPos(block.getX() >> 4, block.getZ() >> 4), new AABB(PortalPick.point(mapped.min()), PortalPick.point(mapped.max())));
        try {
            player.gameMode.setLevel(world);
            ACTIVE.run(player, context, action);
        } finally {
            player.gameMode.setLevel(player.level());
        }
    }

    public static boolean menuInRange(Player player, Level level, BlockPos pos) {
        if (!(player instanceof ServerPlayer actor) || !(level instanceof ServerLevel destination)) {
            return false;
        }
        var runtime = WormholesModRuntime.forServer(destination.getServer());
        return runtime != null && runtime.clientViews().menuInRange(actor, destination, pos);
    }
}
