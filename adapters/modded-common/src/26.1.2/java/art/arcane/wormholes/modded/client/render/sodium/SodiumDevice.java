package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.gl.device.RenderDevice;

final class SodiumDevice {
    private SodiumDevice() {
    }

    /**
     * Runs Sodium device work from outside Sodium's own render calls. Never nest calls: Sodium does not count its managed
     * sections, so leaving the inner one ends the outer one.
     */
    static void managed(Runnable work) {
        RenderDevice.enterManagedCode();
        try {
            work.run();
        } finally {
            RenderDevice.exitManagedCode();
        }
    }
}
