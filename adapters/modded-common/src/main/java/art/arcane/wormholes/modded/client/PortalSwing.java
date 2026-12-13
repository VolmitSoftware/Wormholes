package art.arcane.wormholes.modded.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;

final class PortalSwing {
    private PortalSwing() {}

    static void swing(boolean attack) {
        var player = Minecraft.getInstance().player;
        var stack = player.getMainHandItem();
        player.swing(InteractionHand.MAIN_HAND, attack ? stack.getAttackAnimation() : stack.getInteractAnimation(), false);
    }
}
