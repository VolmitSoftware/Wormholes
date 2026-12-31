package art.arcane.wormholes.modded.client.world;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.world.phys.Vec3;

/** The scene of every client level, and the only place that makes one of them Minecraft's. Render thread only. */
public final class LevelScenes {
    private LevelScenes() {
    }

    /** Takes over what Minecraft draws with, the first time a level is loaded. */
    public static void trackCurrent() {
        SceneRegistry.track();
    }

    /** The level the player is in, or null before the first one was tracked. */
    public static ClientLevel mainLevel() {
        return SceneRegistry.main;
    }

    /** The scene of {@code level} with an engine to draw it; the first call for a level is expensive. */
    public static LevelScene scene(ClientLevel level) {
        return SceneRegistry.built(level);
    }

    /** The renderer of a level the player is not in, or null when it has none. */
    public static LevelRenderer residentRenderer(ClientLevel level) {
        LevelScene scene = level == SceneRegistry.main ? null : SceneRegistry.SCENES.get(level);
        return scene == null ? null : scene.renderer();
    }

    public static LightTexture lightTexture(ClientLevel level) {
        return SceneRegistry.known(level).atmosphere().lightTexture();
    }

    public static void viewed(ClientLevel level, Vec3 camera) {
        LevelScene scene = SceneRegistry.known(level);
        if (level != SceneRegistry.main) {
            scene.drawn();
        }
    }

    /** Runs {@code action} with the engine of {@code level} installed as Minecraft's. */
    public static void show(ClientLevel level, Runnable action) {
        SceneRegistry.show(level, action);
    }

    /** Runs {@code action} with {@code level} standing in for the main level in the game's own frame. */
    public static void standIn(ClientLevel level, Runnable action) {
        Minecraft minecraft = Minecraft.getInstance();
        LevelScene scene = SceneRegistry.built(level);
        ClientLevel home = minecraft.level;
        minecraft.level = level;
        try {
            SceneRegistry.show(level, () -> scene.atmosphere().show(action));
        } finally {
            minecraft.level = home;
        }
        scene.drawn();
    }

    public static boolean showing(ClientLevel level) {
        return SceneRegistry.showing(level);
    }

    public static boolean showingOther() {
        return SceneRegistry.showingOther();
    }

    /** Moves the player into {@code level}. Engines keep their terrain: a reload here is the hitch residents exist to avoid. */
    public static void enter(ClientLevel level, Vec3 eye) {
        if (level == SceneRegistry.main) {
            return;
        }
        LevelScene next = SceneRegistry.built(level);
        LevelAtmosphere atmosphere = next.atmosphere();
        atmosphere.enter(eye);
        atmosphere.install();
        next.succeed(SceneRegistry.SCENES.get(SceneRegistry.main));
        next.renderer().needsUpdate();
        atmosphere.takeFogOver();
        SceneRegistry.main = level;
    }

    /** The main engine threw its terrain away, so every other engine does too. */
    public static void reloaded() {
        if (SceneRegistry.main != null && !SceneRegistry.showingOther()) {
            SceneRegistry.reloadOthers();
        }
    }

    /** {@code renderer} loaded its post chains from new resources. */
    public static void resourcesReloaded(LevelRenderer renderer) {
        PooledRenderer.resourcesReloaded(renderer);
    }

    /** Ticks the light and renderer of every level but the main one, which vanilla ticks. */
    public static void tick() {
        for (LevelScene scene : SceneRegistry.SCENES.values()) {
            if (scene.level() == SceneRegistry.main) {
                continue;
            }
            if (scene.built()) {
                scene.renderer().tick();
            }
            if (scene.hasAtmosphere()) {
                scene.atmosphere().tick();
            }
        }
    }

    /** Ends the frame of every scene that drew, except the main one. */
    public static void endFrame() {
        SceneRegistry.endFrame();
    }

    public static void release(ClientLevel level) {
        SceneRegistry.release(level);
    }

    /** Drops every level and leaves Minecraft with the engine it uses now. */
    public static void releaseAll() {
        SceneRegistry.releaseAll();
    }

    /** Points {@code level} at the main engine. */
    public static void bindMainRenderer(ClientLevel level) {
        SceneEngine.bindInstalled(level);
    }

    public static void rebuildMainTerrain() {
        SceneEngine.rebuildInstalled();
    }

    public static void sectionDirty(int x, int y, int z) {
        SceneEngine.installedSectionDirty(x, y, z);
    }
}
