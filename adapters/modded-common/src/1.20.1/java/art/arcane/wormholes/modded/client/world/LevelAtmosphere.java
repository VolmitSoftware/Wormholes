package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.mixin.client.SceneGameRendererAccess;
import art.arcane.wormholes.modded.mixin.client.SceneLightmapAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.world.phys.Vec3;

/** Light and fog of one level. */
public final class LevelAtmosphere {
    private final ClientLevel level;
    private final LightTexture lightTexture;
    private final LevelFog fog;
    private boolean closed;

    private LevelAtmosphere(ClientLevel level, LightTexture lightTexture, LevelFog fog) {
        this.level = level;
        this.lightTexture = lightTexture;
        this.fog = fog;
    }

    static LevelAtmosphere installed(ClientLevel level) {
        return new LevelAtmosphere(level, installedLight(), LevelFog.installed());
    }

    static LevelAtmosphere create(ClientLevel level) {
        Minecraft minecraft = Minecraft.getInstance();
        LightTexture lightTexture = new LightTexture(minecraft.gameRenderer, minecraft);
        outdated(lightTexture);
        return new LevelAtmosphere(level, lightTexture, new LevelFog());
    }

    /** The light of this level as it is now. */
    public LightTexture lightTexture() {
        update();
        return lightTexture;
    }

    void tick() {
        lightTexture.tick();
    }

    /** Nothing here depends on the place, unlike the environment probes of later versions. */
    void enter(Vec3 eye) {
    }

    /** Makes this light the one the game uses. */
    void install() {
        install(lightTexture);
    }

    /** Runs {@code action} with this light and fog in place of the game's. */
    void show(Runnable action) {
        LightTexture outer = installedLight();
        install();
        update();
        try (FogScope scope = fog.open()) {
            action.run();
        } finally {
            install(outer);
        }
    }

    void takeFogOver() {
        fog.takeOver();
    }

    void close() {
        if (!closed && installedLight() != lightTexture) {
            closed = true;
            Minecraft.getInstance().getTextureManager().release(((SceneLightmapAccess) lightTexture).wormholes$location());
        }
    }

    // The light texture reads the level from the game.
    private void update() {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel current = minecraft.level;
        minecraft.level = level;
        try {
            lightTexture.updateLightTexture(minecraft.getFrameTime());
        } finally {
            minecraft.level = current;
        }
    }

    private static void install(LightTexture lightTexture) {
        ((SceneGameRendererAccess) Minecraft.getInstance().gameRenderer).wormholes$lightTexture(lightTexture);
        outdated(lightTexture);
    }

    private static void outdated(LightTexture lightTexture) {
        ((SceneLightmapAccess) lightTexture).wormholes$needsUpdate(true);
    }

    private static LightTexture installedLight() {
        return Minecraft.getInstance().gameRenderer.lightTexture();
    }
}
