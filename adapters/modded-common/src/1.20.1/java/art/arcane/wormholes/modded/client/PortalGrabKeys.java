package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import net.minecraft.client.gui.screens.Screen;

final class PortalGrabKeys {
    static Action action(boolean controls) {
        return PortalGrabInput.adjustment(Screen.hasAltDown(), Screen.hasShiftDown(), Screen.hasControlDown(), controls);
    }
}
