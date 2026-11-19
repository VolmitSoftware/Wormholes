package art.arcane.wormholes.qa;

import com.seibel.distanthorizons.core.api.internal.ClientApi;
import com.seibel.distanthorizons.core.api.internal.rendering.DhRenderState;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.ModList;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Dev clients load Distant Horizons remapped to Mojang names, but its {@code LevelRenderer} and {@code LightTexture}
 * mixins name their targets by SRG names, which no dev class carries, so the hooks never apply and DH draws nothing.
 * This replays them from Forge's render stage events, at the nearest stage to each of DH's chunk layer injections, so
 * QA runs see LODs. Production clients run SRG names and use DH's own hooks.
 */
public final class QaDistantHorizons {
    private QaDistantHorizons() {
    }

    public static void start() {
        if (ModList.get().isLoaded("distanthorizons")) {
            MinecraftForge.EVENT_BUS.addListener(QaDistantHorizons::stage);
        }
    }

    private static void stage(RenderLevelStageEvent event) {
        RenderLevelStageEvent.Stage stage = event.getStage();
        boolean lods = stage == RenderLevelStageEvent.Stage.AFTER_SKY;
        boolean fadeOpaque = stage == RenderLevelStageEvent.Stage.AFTER_CUTOUT_MIPPED_BLOCKS_BLOCKS;
        boolean deferred = stage == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS;
        boolean fadeTransparent = stage == RenderLevelStageEvent.Stage.AFTER_TRIPWIRE_BLOCKS;
        if (!lods && !fadeOpaque && !deferred && !fadeTransparent) {
            return;
        }
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        try {
            DhRenderState state = ClientApi.RENDER_STATE;
            setMatrix(state, "mcModelViewMatrix", event.getPoseStack().last().pose());
            setMatrix(state, "mcProjectionMatrix", event.getProjectionMatrix());
            setFrameTime(state, Minecraft.getInstance().getDeltaFrameTime());
            // The DH 2.4 jar ships its loader layer under a loaderCommon.forge. package prefix.
            Method wrapper = Class.forName("loaderCommon.forge.com.seibel.distanthorizons.common.wrappers.world.ClientLevelWrapper", true,
                DhRenderState.class.getClassLoader()).getMethod("getWrapper", ClientLevel.class);
            state.clientLevelWrapper = (com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper) wrapper.invoke(null, level);
            if (lods) {
                Field pixels = LightTexture.class.getDeclaredField("lightPixels");
                pixels.setAccessible(true);
                Class<?> render = Class.forName("loaderCommon.forge.com.seibel.distanthorizons.common.wrappers.minecraft.MinecraftRenderWrapper",
                    true, DhRenderState.class.getClassLoader());
                Object instance = render.getField("INSTANCE").get(null);
                render.getMethod("updateLightmap", NativeImage.class, com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper.class)
                    .invoke(instance, pixels.get(Minecraft.getInstance().gameRenderer.lightTexture()), state.clientLevelWrapper);
            }
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
        if (lods) {
            ClientApi.INSTANCE.renderLods();
        } else if (fadeOpaque) {
            ClientApi.INSTANCE.renderFadeOpaque();
        } else if (deferred) {
            ClientApi.INSTANCE.renderDeferredLodsForShaders();
        } else {
            ClientApi.INSTANCE.renderFadeTransparent();
        }
    }

    private static void setMatrix(DhRenderState state, String name, Matrix4fc value) throws ReflectiveOperationException {
        Field field = DhRenderState.class.getField(name);
        field.set(state, field.getType().getConstructor(Matrix4fc.class).newInstance(new Matrix4f(value)));
    }

    private static void setFrameTime(DhRenderState state, float value) throws ReflectiveOperationException {
        for (String name : new String[] {"frameTime", "partialTickTime"}) {
            try {
                DhRenderState.class.getField(name).setFloat(state, value);
                return;
            } catch (NoSuchFieldException ignored) {
                // DH 2.4 names it frameTime, DH 3.3 partialTickTime.
            }
        }
    }
}
