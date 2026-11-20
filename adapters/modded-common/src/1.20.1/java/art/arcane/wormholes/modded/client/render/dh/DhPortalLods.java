package art.arcane.wormholes.modded.client.render.dh;

import art.arcane.wormholes.modded.mixin.client.CameraPoseAccess;
import art.arcane.wormholes.modded.mixin.client.ClientWorldMinecraftAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.seibel.distanthorizons.core.api.internal.ClientApi;
import com.seibel.distanthorizons.core.api.internal.rendering.DhRenderState;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4fc;
import org.lwjgl.opengl.GL11C;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Lets Distant Horizons draw a portal view's LODs. DH draws one level as seen from the game camera into the game's
 * main target, so a view lends it the destination's level and the main camera moved to the view's eye, from which DH
 * builds its camera-relative offsets and frustum. A stencil layer re-enters the level renderer, whose chunk layer hook
 * starts the DH pass with the layer's own matrices; {@link DhLodPasses} replaces it with {@link #drawLayer()}. A
 * streamed view runs the pass itself through {@link #draw}, with Minecraft's main target pointed at the view's target;
 * inside a shaded view's frame the view's own shader pipeline is current, so the pack's DH programs write the LODs into
 * that pipeline's buffers and its deferred and composite passes light and fog them. Its translucent pass first gets the
 * view's terrain depth through {@link DhTerrainOccluder}.
 * Both clip the LODs at the view's portal plane through {@link DhClipPlanes}. The level only has LODs when DH has
 * loaded it on the client. Render thread only; Distant Horizons must be present.
 */
final class DhPortalLods {
    private static final Field MODEL_VIEW = matrixField("mcModelViewMatrix");
    private static final Field PROJECTION = matrixField("mcProjectionMatrix");
    private static final Constructor<?> MATRIX = matrixConstructor(MODEL_VIEW.getType());
    private static Method wrapperLookup;
    private static Layer layer;
    private static RenderTarget scratch;

    private DhPortalLods() {
    }

    /**
     * Draws {@code destination}'s LODs into {@code target} from {@code eye}, with the view rotation {@code view}, keeping
     * the positive side of the view-space {@code plane}, or everything when it is {@code null}, and only LODs more than
     * {@code nearDepth} blocks along the view axis when it is positive.
     */
    static void draw(ClientLevel destination, RenderTarget target, Vec3 eye, Matrix4fc view, Matrix4fc projection, Vector4fc plane,
                     float nearDepth, boolean translucent) {
        Minecraft minecraft = Minecraft.getInstance();
        RenderTarget main = minecraft.getMainRenderTarget();
        DhRenderState state = ClientApi.RENDER_STATE;
        Object modelView = read(MODEL_VIEW, state);
        Object lens = read(PROJECTION, state);
        if (translucent) {
            DhTerrainOccluder.occlude(target);
        }
        DhClipPlanes.State clip = DhClipPlanes.open(plane, nearDepth);
        Loan lent = lend(destination, eye);
        try {
            write(MODEL_VIEW, state, view);
            write(PROJECTION, state, projection);
            ((ClientWorldMinecraftAccess) minecraft).wormholes$mainRenderTarget(target);
            DhLodPasses.beginView();
            if (translucent) {
                ClientApi.INSTANCE.renderDeferredLodsForShaders();
            } else {
                ClientApi.INSTANCE.renderLods();
            }
        } finally {
            DhLodPasses.endView();
            ((ClientWorldMinecraftAccess) minecraft).wormholes$mainRenderTarget(main);
            lent.close();
            DhClipPlanes.restore(clip);
            restore(MODEL_VIEW, state, modelView);
            restore(PROJECTION, state, lens);
        }
    }

    /**
     * Marks a stencil layer into {@code destination} seen from {@code eye}, clipped at the view-space {@code plane}, until
     * the scope closes.
     */
    static DhPortalRendering.Scope openLayer(ClientLevel destination, Vec3 eye, Vector4fc plane) {
        Layer previous = layer;
        layer = new Layer(destination, eye, plane);
        return () -> layer = previous;
    }

    /**
     * Runs the DH pass for the open stencil layer, in place of the one its level render was about to run, and
     * returns false when no layer is open. DH's own passes reset the stencil reference, so DH draws into a cleared
     * scratch target with the stencil test off and its own portal clip plane, and the scratch target is then blended
     * into the bound target under the layer's stencil test, which keeps the LODs inside the opening.
     */
    static boolean drawLayer() {
        if (layer == null) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        RenderTarget main = minecraft.getMainRenderTarget();
        if (scratch == null || scratch.width != main.width || scratch.height != main.height) {
            if (scratch != null) {
                scratch.destroyBuffers();
            }
            scratch = new TextureTarget(main.width, main.height, false, Minecraft.ON_OSX);
            scratch.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
        }
        boolean stencil = GL11C.glIsEnabled(GL11C.GL_STENCIL_TEST);
        boolean scissor = GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST);
        int stencilFunc = GL11C.glGetInteger(GL11C.GL_STENCIL_FUNC);
        int stencilRef = GL11C.glGetInteger(GL11C.GL_STENCIL_REF);
        int stencilMask = GL11C.glGetInteger(GL11C.GL_STENCIL_VALUE_MASK);
        GL11C.glDisable(GL11C.GL_STENCIL_TEST);
        scratch.clear(Minecraft.ON_OSX);
        DhClipPlanes.State clipped = DhClipPlanes.open(layer.plane(), 0.0F);
        Loan lent = lend(layer.destination(), layer.eye());
        try {
            ((ClientWorldMinecraftAccess) minecraft).wormholes$mainRenderTarget(scratch);
            DhLodPasses.beginView();
            ClientApi.INSTANCE.renderLods();
        } finally {
            DhLodPasses.endView();
            ((ClientWorldMinecraftAccess) minecraft).wormholes$mainRenderTarget(main);
            lent.close();
            // The blend below runs a program that writes no clip distance.
            DhClipPlanes.release();
            enable(GL11C.GL_SCISSOR_TEST, scissor);
            GL11C.glStencilFunc(stencilFunc, stencilRef, stencilMask);
            enable(GL11C.GL_STENCIL_TEST, stencil);
        }
        main.bindWrite(true);
        blend(scratch, main.width, main.height);
        DhClipPlanes.restore(clipped);
        return true;
    }

    private static void enable(int capability, boolean enabled) {
        if (enabled) {
            GL11C.glEnable(capability);
        } else {
            GL11C.glDisable(capability);
        }
    }

    /** Blends {@code source} over the bound target: {@code RenderTarget.blitToScreen}, but at once and blended. */
    private static void blend(RenderTarget source, int width, int height) {
        Matrix4f projection = RenderSystem.getProjectionMatrix();
        VertexSorting sorting = RenderSystem.getVertexSorting();
        ShaderInstance shader = Minecraft.getInstance().gameRenderer.blitShader;
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.colorMask(true, true, true, false);
        shader.setSampler("DiffuseSampler", source.getColorTextureId());
        Matrix4f ortho = new Matrix4f().setOrtho(0.0F, width, height, 0.0F, 1000.0F, 3000.0F);
        RenderSystem.setProjectionMatrix(ortho, VertexSorting.ORTHOGRAPHIC_Z);
        if (shader.MODEL_VIEW_MATRIX != null) {
            shader.MODEL_VIEW_MATRIX.set(new Matrix4f().translation(0.0F, 0.0F, -2000.0F));
        }
        if (shader.PROJECTION_MATRIX != null) {
            shader.PROJECTION_MATRIX.set(ortho);
        }
        shader.apply();
        BufferBuilder builder = RenderSystem.renderThreadTesselator().getBuilder();
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        builder.vertex(0.0D, height, 0.0D).uv(0.0F, 0.0F).color(255, 255, 255, 255).endVertex();
        builder.vertex(width, height, 0.0D).uv(1.0F, 0.0F).color(255, 255, 255, 255).endVertex();
        builder.vertex(width, 0.0D, 0.0D).uv(1.0F, 1.0F).color(255, 255, 255, 255).endVertex();
        builder.vertex(0.0D, 0.0D, 0.0D).uv(0.0F, 1.0F).color(255, 255, 255, 255).endVertex();
        BufferUploader.draw(builder.end());
        shader.clear();
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.disableBlend();
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        RenderSystem.setProjectionMatrix(projection, sorting);
    }

    private static Loan lend(ClientLevel destination, Vec3 eye) {
        Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        DhRenderState state = ClientApi.RENDER_STATE;
        Loan lent = new Loan(camera, camera.getPosition(), state.clientLevelWrapper);
        state.clientLevelWrapper = wrapper(lent.level(), destination);
        ((CameraPoseAccess) camera).wormholes$position(eye);
        return lent;
    }

    private record Layer(ClientLevel destination, Vec3 eye, Vector4fc plane) {
    }

    private record Loan(Camera camera, Vec3 position, IClientLevelWrapper level) implements AutoCloseable {
        @Override
        public void close() {
            ((CameraPoseAccess) camera).wormholes$position(position);
            ClientApi.RENDER_STATE.clientLevelWrapper = level;
        }
    }

    /**
     * DH's own {@code ClientLevelWrapper.getWrapper}. It lives in DH's loader layer, which the DH 2.4 jar ships under
     * a {@code loaderCommon.<loader>.} package prefix and the Forge build compiles against in Fabric names, so it is
     * found by name.
     */
    private static Method wrapperLookup() {
        for (String name : new String[] {"com.seibel.distanthorizons.common.wrappers.world.ClientLevelWrapper",
            "loaderCommon.forge.com.seibel.distanthorizons.common.wrappers.world.ClientLevelWrapper",
            "loaderCommon.fabric.com.seibel.distanthorizons.common.wrappers.world.ClientLevelWrapper"}) {
            try {
                return Class.forName(name, true, DhRenderState.class.getClassLoader()).getMethod("getWrapper", ClientLevel.class);
            } catch (ClassNotFoundException | NoSuchMethodException ignored) {
                // Try the next layout.
            }
        }
        throw new IllegalStateException("Distant Horizons has no client level wrapper this version of Wormholes knows");
    }

    private static IClientLevelWrapper wrapper(IClientLevelWrapper current, ClientLevel level) {
        if (current != null && current.getWrappedMcObject() == level) {
            return current;
        }
        if (wrapperLookup == null) {
            wrapperLookup = wrapperLookup();
        }
        try {
            return (IClientLevelWrapper) wrapperLookup.invoke(null, level);
        } catch (IllegalAccessException | InvocationTargetException failure) {
            throw new IllegalStateException("Unable to wrap " + level.dimension().location() + " for Distant Horizons", failure);
        }
    }

    private static Field matrixField(String name) {
        try {
            return DhRenderState.class.getField(name);
        } catch (NoSuchFieldException failure) {
            throw new IllegalStateException("Distant Horizons render state has no " + name, failure);
        }
    }

    /** DH 2.4 and 3.3 type the render state's matrices differently; both types take a {@code Matrix4fc}. */
    private static Constructor<?> matrixConstructor(Class<?> type) {
        try {
            return type.getConstructor(Matrix4fc.class);
        } catch (NoSuchMethodException failure) {
            throw new IllegalStateException("Distant Horizons matrices cannot be built from " + Matrix4fc.class.getName(), failure);
        }
    }

    private static Object read(Field field, DhRenderState state) {
        try {
            return field.get(state);
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static void write(Field field, DhRenderState state, Matrix4fc value) {
        try {
            field.set(state, MATRIX.newInstance(new Matrix4f(value)));
        } catch (InstantiationException | IllegalAccessException | InvocationTargetException failure) {
            throw new IllegalStateException("Unable to set the Distant Horizons " + field.getName(), failure);
        }
    }

    private static void restore(Field field, DhRenderState state, Object value) {
        try {
            field.set(state, value);
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
