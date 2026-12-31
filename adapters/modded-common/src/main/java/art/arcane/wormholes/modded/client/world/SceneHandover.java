package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/** Gives the scene that was prepared for an arrival to the level the player arrives in. */
final class SceneHandover {
    private SceneHandover() {
    }

    /** Either everything is handed over and every other scene is released, or a failure leaves all of them as they were. */
    static void run(ClientLevel prepared, ClientLevel destination, Vec3 eye) {
        SceneRegistry.track();
        LevelScene next = SceneRegistry.SCENES.get(prepared);
        LevelScene previous = SceneRegistry.SCENES.get(SceneRegistry.main);
        if (next == null || !next.built() || previous == null || next == previous) {
            throw new IllegalStateException("Prepared arrival renderer is missing or already installed");
        }
        LevelScene owner = SceneRegistry.known(destination);
        LevelAtmosphere incoming = owner.atmosphere();
        LevelAtmosphere outgoing = previous.atmosphere();
        next.fit(ClientRenderAccess.mainTarget(Minecraft.getInstance()));
        incoming.enter(eye);
        Runnable registered = SceneEngine.registered(destination);
        next.move(destination);
        next.succeed(previous);
        try {
            incoming.install();
            incoming.takeFogOver();
        } catch (RuntimeException failure) {
            next.move(prepared);
            registered.run();
            previous.succeed(next);
            outgoing.install();
            outgoing.takeFogOver();
            throw failure;
        }
        next.swapAtmosphere(owner);
        SceneRegistry.keepOnly(next);
    }
}
