package art.arcane.wormholes.modded.clientview;

import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;

public final class PortalBlockHit extends BlockHitResult {
    private final Level destination;
    private final float yaw;

    PortalBlockHit(BlockHitResult hit, Level destination, float yaw) {
        super(hit.getLocation(), hit.getDirection(), hit.getBlockPos(), hit.isInside());
        this.destination = destination;
        this.yaw = yaw;
    }

    public UseOnContext context(Player player, InteractionHand hand) {
        return new UseOnContext(destination, player, hand, player.getItemInHand(hand), this) {
            @Override
            public float getRotation() {
                return yaw;
            }

            @Override
            public Direction getHorizontalDirection() {
                return Direction.fromYRot(yaw);
            }
        };
    }
}
