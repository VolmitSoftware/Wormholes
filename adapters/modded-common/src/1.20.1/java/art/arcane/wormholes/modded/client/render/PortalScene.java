package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.wormholes.modded.client.ClientMeshSections;
import art.arcane.wormholes.modded.client.PortalOpening;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamMessage;
import it.unimi.dsi.fastutil.longs.LongIterable;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.BlockAndTintGetter;

import java.util.function.ObjLongConsumer;

public interface PortalScene {
    ApertureDescriptor geometry();

    default PortalOpening.Frame openingFrame() {
        return PortalOpening.Frame.OPEN;
    }

    default ViewStreamMessage.PortalAffine affine() {
        return null;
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
            || !scene.fullWorld() && !StreamedViewHost.claims(scene.geometry()));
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

    /** A number that changes whenever {@link #sectionKeys()} does, or -1 when the scene keeps none. */
    default long contentRevision() {
        return -1L;
    }

    long revision(long sectionKey);

    default boolean refreshing(long sectionKey) {
        return false;
    }

    /**
     * Draws the scene's entities and block entities into the view being rendered. 1.20.1 has no render-state extraction,
     * so the scene renders its features directly, inside whatever level-query context each one needs.
     */
    default void renderFeatures(PortalFeatureRenderer features) {
    }

    interface MeshIdentity {
        int contextHash();

        boolean sameContext(MeshIdentity other);

        boolean same(MeshIdentity other);

        void references(ObjLongConsumer<Object> consumer);
    }
}
