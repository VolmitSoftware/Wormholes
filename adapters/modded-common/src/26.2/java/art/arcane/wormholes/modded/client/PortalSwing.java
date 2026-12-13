package art.arcane.wormholes.modded.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;

final class PortalSwing {
    private PortalSwing() {}

    static void swing(boolean attack) {
        var player = Minecraft.getInstance().player;
        player.swing(InteractionHand.MAIN_HAND);
    }
}
