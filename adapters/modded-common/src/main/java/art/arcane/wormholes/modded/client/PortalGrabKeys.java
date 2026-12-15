package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import net.minecraft.client.Minecraft;

final class PortalGrabKeys {
    static Action action(boolean controls) {
        Minecraft game = Minecraft.getInstance();
        return PortalGrabInput.adjustment(game.hasAltDown(), game.hasShiftDown(), game.hasControlDown(), controls);
    }
}
