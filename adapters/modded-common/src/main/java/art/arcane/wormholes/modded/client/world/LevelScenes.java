package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.WormholesClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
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

    public static Lightmap lightmap(ClientLevel level) {
        return SceneRegistry.known(level).atmosphere().lightmap();
    }

    /** The probe for a view into {@code level}. It ticks at the camera once and then with the client. */
    public static EnvironmentAttributeProbe viewProbe(ClientLevel level, Vec3 camera) {
        LevelAtmosphere atmosphere = SceneRegistry.known(level).atmosphere();
        if (level != SceneRegistry.main) {
            atmosphere.prime(camera);
            atmosphere.viewed(camera);
        }
        return atmosphere.probe();
    }

    public static void viewed(ClientLevel level, Vec3 camera) {
        LevelScene scene = SceneRegistry.known(level);
        if (level != SceneRegistry.main) {
            scene.atmosphere().viewed(camera);
        }
    }

    public static FogScope openFog(ClientLevel level) {
        return SceneRegistry.known(level).atmosphere().openFog();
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
        LevelRenderState own = scene.state();
        scene.fit(ClientRenderAccess.mainTarget(minecraft));
        minecraft.level = level;
        scene.lend(ClientRenderAccess.gameState(minecraft).levelRenderState);
        try {
            SceneRegistry.show(level, () -> scene.atmosphere().show(action));
        } finally {
            scene.lend(own);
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
        LevelScene next = SceneRegistry.built(level);
        LevelAtmosphere atmosphere = next.atmosphere();
        atmosphere.enter(eye);
        atmosphere.install();
        next.succeed(SceneRegistry.SCENES.get(SceneRegistry.main));
        next.fit(ClientRenderAccess.mainTarget(Minecraft.getInstance()));
        atmosphere.takeFogOver();
        SceneRegistry.main = level;
    }

    /** The main engine threw its terrain away, so every other engine does too. */
    public static void reloaded() {
        if (SceneRegistry.main == null || SceneRegistry.showingOther()) {
            return;
        }
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            client.arrivals().clear();
        }
        SceneRegistry.reloadOthers();
    }

    public static void tick() {
        for (LevelScene scene : SceneRegistry.SCENES.values()) {
            if (scene.hasAtmosphere()) {
                scene.atmosphere().tickViewed();
            }
            scene.arrival().tick();
        }
        SceneDiscovery.tick();
    }

    /** Ends the frame of every scene that drew, except the main one: vanilla has just done that, even if it was a view before. */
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
