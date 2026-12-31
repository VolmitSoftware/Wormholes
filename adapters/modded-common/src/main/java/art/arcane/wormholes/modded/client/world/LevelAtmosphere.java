package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.mixin.client.SceneCameraAccess;
import art.arcane.wormholes.modded.mixin.client.SceneGameRendererAccess;
import art.arcane.wormholes.modded.mixin.client.SceneLightmapAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.phys.Vec3;

/** Light, environment probe and fog of one level. */
public final class LevelAtmosphere {
    private static final long STALE_NANOS = 100_000_000L;

    private final ClientLevel level;
    private final Lightmap lightmap;
    private final EnvironmentAttributeProbe probe;
    private final LevelFog fog;
    private Vec3 viewedFrom;
    private long tickedAt;
    private boolean ticked;
    private boolean closed;

    private LevelAtmosphere(ClientLevel level, Lightmap lightmap, EnvironmentAttributeProbe probe, LevelFog fog) {
        this.level = level;
        this.lightmap = lightmap;
        this.probe = probe;
        this.fog = fog;
    }

    /** Wraps what the game uses now, which has been ticking for this level. */
    static LevelAtmosphere installed(ClientLevel level) {
        LevelAtmosphere atmosphere = new LevelAtmosphere(level, installedLightmap(), camera().attributeProbe(), LevelFog.installed());
        atmosphere.ticked = true;
        atmosphere.tickedAt = System.nanoTime();
        return atmosphere;
    }

    static LevelAtmosphere create(ClientLevel level) {
        return new LevelAtmosphere(level, new Lightmap(), new EnvironmentAttributeProbe(), new LevelFog());
    }

    public Lightmap lightmap() {
        return lightmap;
    }

    public EnvironmentAttributeProbe probe() {
        return probe;
    }

    /** Ticks the probe where the player arrives. A stale probe would blend from its old place and make sky and fog blink. */
    void enter(Vec3 eye) {
        viewedFrom = null;
        if (!ticked || System.nanoTime() - tickedAt > STALE_NANOS) {
            probe.reset();
        }
        tick(eye);
    }

    /** Gives a probe that never ticked its first values. */
    void prime(Vec3 camera) {
        if (!ticked) {
            tick(camera);
        }
    }

    void viewed(Vec3 camera) {
        viewedFrom = camera;
    }

    void tickViewed() {
        if (viewedFrom != null) {
            Vec3 camera = viewedFrom;
            viewedFrom = null;
            tick(camera);
        }
    }

    /** Makes this light map and probe the ones the game uses. */
    void install() {
        install(lightmap, probe);
    }

    /** Runs {@code action} with this light, probe and fog in place of the game's. */
    void show(Runnable action) {
        Lightmap outerLightmap = installedLightmap();
        EnvironmentAttributeProbe outerProbe = camera().attributeProbe();
        install();
        try (FogScope scope = fog.open()) {
            action.run();
        } finally {
            install(outerLightmap, outerProbe);
        }
    }

    FogScope openFog() {
        return fog.open();
    }

    void takeFogOver() {
        fog.takeOver();
    }

    void close() {
        if (!closed && installedLightmap() != lightmap) {
            closed = true;
            lightmap.close();
        }
    }

    private void tick(Vec3 position) {
        probe.tick(level, position);
        ticked = true;
        tickedAt = System.nanoTime();
    }

    private static void install(Lightmap lightmap, EnvironmentAttributeProbe probe) {
        SceneGameRendererAccess game = (SceneGameRendererAccess) Minecraft.getInstance().gameRenderer;
        ((SceneCameraAccess) camera()).wormholes$attributeProbe(probe);
        game.wormholes$lightmap(lightmap);
        ((SceneLightmapAccess) game.wormholes$lightmapExtractor()).wormholes$needsUpdate(true);
    }

    private static Lightmap installedLightmap() {
        return ((SceneGameRendererAccess) Minecraft.getInstance().gameRenderer).wormholes$lightmap();
    }

    private static Camera camera() {
        return ClientRenderAccess.mainCamera(Minecraft.getInstance());
    }
}
