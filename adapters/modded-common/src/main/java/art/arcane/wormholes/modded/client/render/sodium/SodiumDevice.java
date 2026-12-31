package art.arcane.wormholes.modded.client.render.sodium;

final class SodiumDevice {
    private SodiumDevice() {
    }

    /** Runs Sodium device work. Never nest calls: where Sodium has managed sections, leaving the inner one ends the outer one. */
    static void managed(Runnable work) {
        work.run();
    }
}
