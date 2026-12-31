package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.mixin.client.SceneAtmosphereAccess;
import art.arcane.wormholes.modded.mixin.client.SceneCameraAccess;
import art.arcane.wormholes.modded.mixin.client.SceneFogAccess;
import art.arcane.wormholes.modded.mixin.client.SceneGameRendererAccess;
import art.arcane.wormholes.modded.mixin.client.SceneLightmapAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.fog.environment.AtmosphericFogEnvironment;
import net.minecraft.client.renderer.fog.environment.FogEnvironment;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.phys.Vec3;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class LevelAtmosphereTest extends MinecraftTestBase {
    private final ClientLevel level = mock(ClientLevel.class);
    private final Camera camera = mock(Camera.class, withSettings().extraInterfaces(SceneCameraAccess.class));
    private final GameRenderer game = mock(GameRenderer.class, withSettings().extraInterfaces(SceneGameRendererAccess.class));
    private final LightmapRenderStateExtractor light = mock(LightmapRenderStateExtractor.class,
        withSettings().extraInterfaces(SceneLightmapAccess.class));
    private final AtmosphericFogEnvironment environment = mock(AtmosphericFogEnvironment.class,
        withSettings().extraInterfaces(SceneAtmosphereAccess.class));
    private Lightmap lightmap = mock(Lightmap.class);
    private EnvironmentAttributeProbe probe = mock(EnvironmentAttributeProbe.class);
    private float rain = 0.3F;
    private MockedStatic<Minecraft> singleton;
    private MockedStatic<ClientRenderAccess> render;
    private MockedStatic<SceneFogAccess> fog;
    private MockedConstruction<Lightmap> lightmaps;
    private MockedConstruction<EnvironmentAttributeProbe> probes;
    private LevelAtmosphere home;

    @Before
    public void startInOneLevel() throws ReflectiveOperationException {
        Minecraft minecraft = mock(Minecraft.class);
        Field field = Minecraft.class.getDeclaredField("gameRenderer");
        field.setAccessible(true);
        field.set(minecraft, game);
        SceneGameRendererAccess installed = (SceneGameRendererAccess) game;
        when(installed.wormholes$lightmap()).thenAnswer(call -> lightmap);
        when(installed.wormholes$lightmapExtractor()).thenReturn(light);
        doAnswer(call -> lightmap = call.getArgument(0)).when(installed).wormholes$lightmap(any());
        when(camera.attributeProbe()).thenAnswer(call -> probe);
        doAnswer(call -> probe = call.getArgument(0)).when((SceneCameraAccess) camera).wormholes$attributeProbe(any());
        SceneAtmosphereAccess values = (SceneAtmosphereAccess) environment;
        when(values.wormholes$rainFogMultiplier()).thenAnswer(call -> rain);
        doAnswer(call -> rain = call.getArgument(0)).when(values).wormholes$rainFogMultiplier(anyFloat());
        singleton = mockStatic(Minecraft.class);
        singleton.when(Minecraft::getInstance).thenReturn(minecraft);
        render = mockStatic(ClientRenderAccess.class);
        render.when(() -> ClientRenderAccess.mainCamera(minecraft)).thenReturn(camera);
        fog = mockStatic(SceneFogAccess.class);
        fog.when(SceneFogAccess::wormholes$environments).thenReturn(List.<FogEnvironment>of(environment));
        lightmaps = mockConstruction(Lightmap.class);
        probes = mockConstruction(EnvironmentAttributeProbe.class);
        home = LevelAtmosphere.installed(level);
    }

    @After
    public void closeMocks() {
        probes.close();
        lightmaps.close();
        fog.close();
        render.close();
        singleton.close();
    }

    @Test
    public void nestedFogScopesKeepTheValuesOfEveryLevelApart() {
        LevelAtmosphere first = LevelAtmosphere.create(level);
        LevelAtmosphere second = LevelAtmosphere.create(level);
        try (FogScope outer = first.openFog()) {
            assertEquals(0.0F, rain, 0.0F);
            rain = 0.5F;
            try (FogScope inner = second.openFog()) {
                assertEquals(0.0F, rain, 0.0F);
                rain = 0.7F;
            }
            assertEquals(0.5F, rain, 0.0F);
        }
        assertEquals(0.3F, rain, 0.0F);
        try (FogScope outer = second.openFog()) {
            assertEquals(0.7F, rain, 0.0F);
            try (FogScope inner = first.openFog()) {
                assertEquals(0.5F, rain, 0.0F);
            }
        }
        assertEquals(0.3F, rain, 0.0F);
    }

    @Test
    public void aViewBackIntoAnOuterLevelUsesTheFogThatLevelHasNow() {
        LevelAtmosphere other = LevelAtmosphere.create(level);
        rain = 0.6F;
        try (FogScope outer = other.openFog()) {
            try (FogScope inner = home.openFog()) {
                assertEquals(0.6F, rain, 0.0F);
            }
            assertEquals(0.0F, rain, 0.0F);
        }
        assertEquals(0.6F, rain, 0.0F);
    }

    @Test
    public void changingOverLeavesEachLevelWithItsOwnFog() {
        LevelAtmosphere next = LevelAtmosphere.create(level);
        next.takeFogOver();
        assertEquals(0.0F, rain, 0.0F);
        rain = 0.8F;
        home.takeFogOver();
        assertEquals(0.3F, rain, 0.0F);
        next.takeFogOver();
        assertEquals(0.8F, rain, 0.0F);
    }

    @Test
    public void aMissingFogEnvironmentIsLeftAlone() {
        fog.when(SceneFogAccess::wormholes$environments).thenReturn(List.of());
        LevelAtmosphere next = LevelAtmosphere.create(level);
        try (FogScope scope = next.openFog()) {
            assertEquals(0.3F, rain, 0.0F);
        }
        next.takeFogOver();
        assertEquals(0.3F, rain, 0.0F);
    }

    @Test
    public void showingPutsTheLightAndProbeOfTheGameBackAfterAFailure() {
        Lightmap homeLightmap = lightmap;
        EnvironmentAttributeProbe homeProbe = probe;
        LevelAtmosphere next = LevelAtmosphere.create(level);
        try {
            next.show(() -> {
                assertSame(next.lightmap(), lightmap);
                assertSame(next.probe(), probe);
                throw new IllegalStateException("drawing failed");
            });
        } catch (IllegalStateException expected) {
            assertEquals("drawing failed", expected.getMessage());
        }
        assertSame(homeLightmap, lightmap);
        assertSame(homeProbe, probe);
        assertEquals(0.3F, rain, 0.0F);
        verify((SceneLightmapAccess) light, times(2)).wormholes$needsUpdate(true);
    }

    @Test
    public void closingFreesTheLightmapOnceAndNeverTheOneInUse() {
        LevelAtmosphere next = LevelAtmosphere.create(level);
        home.close();
        verify(home.lightmap(), never()).close();
        next.install();
        next.close();
        verify(next.lightmap(), never()).close();
        home.install();
        next.close();
        next.close();
        verify(next.lightmap()).close();
    }

    @Test
    public void onlyAStaleProbeStartsOverOnArrival() {
        Vec3 eye = new Vec3(8.0D, 70.0D, 8.0D);
        LevelAtmosphere next = LevelAtmosphere.create(level);
        next.enter(eye);
        next.enter(eye);
        verify(next.probe()).reset();
        verify(next.probe(), times(2)).tick(level, eye);
    }

    @Test
    public void aViewedProbeTicksOncePerView() {
        Vec3 eye = new Vec3(8.0D, 70.0D, 8.0D);
        LevelAtmosphere next = LevelAtmosphere.create(level);
        next.prime(eye);
        next.prime(eye);
        verify(next.probe()).tick(level, eye);
        next.viewed(eye);
        next.tickViewed();
        next.tickViewed();
        verify(next.probe(), times(2)).tick(level, eye);
    }
}
