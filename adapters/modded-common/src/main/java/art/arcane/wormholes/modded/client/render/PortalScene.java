package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.wormholes.modded.client.ClientMeshSections;
import art.arcane.wormholes.modded.client.PortalOpening;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamMessage;
import it.unimi.dsi.fastutil.longs.LongIterable;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.renderer.state.level.ParticlesRenderState;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.client.multiplayer.ClientLevel;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.ObjLongConsumer;

public interface PortalScene {
    ApertureDescriptor geometry();

    default PortalOpening.Frame openingFrame() {
        return PortalOpening.Frame.OPEN;
    }

    default ViewStreamMessage.PortalAffine affine() {
        return null;
    }

    default ApertureCoating coating() {
        return ApertureCoating.NONE;
    }

    default ViewStyle style() {
        return ViewStyle.NONE;
    }

    default ClientLevel sourceLevel() {
        return null;
    }

    default boolean sourceExpired() {
        return false;
    }

    /** A rigid native claim at the original coordinates cannot draw a moved surface. */
    static boolean streamedRoot(PortalScene scene) {
        return scene.geometry().parentPortalKey() == 0 && (scene.affine() != null
            || !scene.fullWorld() && !PortalStencilRenderer.instance().claims(scene.geometry()));
    }

    default boolean fullWorld() {
        return false;
    }

    /** Blocks in this projection's content coordinates. Travel and synthetic scenes may have no block stream. */
    default ClientMeshSections.View terrain() {
        return null;
    }

    default boolean empty(long sectionKey) {
        return false;
    }

    default EnvironmentState environment() {
        return null;
    }

    /** Blocks past the aperture that hold real content, or {@link Integer#MAX_VALUE} when the whole view does. */
    default int contentReach() {
        return Integer.MAX_VALUE;
    }

    BlockAndTintGetter world(long sectionKey);

    default MeshIdentity meshContext() {
        return null;
    }

    default MeshIdentity meshIdentity(long sectionKey) {
        return null;
    }

    default boolean matchesMeshIdentity(long sectionKey, MeshIdentity retained) {
        return retained != null && retained.same(meshIdentity(sectionKey));
    }

    LongIterable sectionKeys();

    /** Advances whenever a section key is added or removed or a section's content changes. */
    long contentRevision();

    long revision(long sectionKey);

    default boolean refreshing(long sectionKey) {
        return false;
    }

    default List<BlockEntityRenderState> blockEntities() {
        return List.of();
    }

    default List<EntityRenderState> entities() {
        return List.of();
    }

    default Predicate<EntityRenderState> entityVisibility(CameraRenderState camera, Frustum frustum) {
        return state -> true;
    }

    /** The view's particles inside {@code frustum}, in destination coordinates, or null when it has none. */
    default ParticlesRenderState particles(Frustum frustum) {
        return null;
    }

    /**
     * Extracts the destination's weather into {@code state} with {@code renderer}, raining at {@code rain}; returns the
     * destination eye the weather is relative to, or null when the view has none.
     */
    default Vec3 weather(WeatherEffectRenderer renderer, WeatherRenderState state, float rain) {
        return null;
    }

    interface MeshIdentity {
        int contextHash();

        boolean sameContext(MeshIdentity other);

        boolean same(MeshIdentity other);

        void references(ObjLongConsumer<Object> consumer);
    }
}
