package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.math.BlockBox;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.PortalFeatureRenderer;
import art.arcane.wormholes.modded.client.render.PortalScene;
import art.arcane.wormholes.network.client.ClientViewExtensions;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.longs.LongIterable;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockAndTintGetter;

import java.util.Objects;

/**
 * Turns the session's streamed mesh sections into {@link PortalScene}s for {@link ClientPortalRenderer}, one per portal
 * whose source is the level the player is in. 1.20.1 has no render-state extraction, so each scene draws its block
 * entities and entities directly when the renderer asks for its features.
 */
public final class ClientMeshViews {
    private final Int2ObjectOpenHashMap<Scene> scenes = new Int2ObjectOpenHashMap<>();
    private final LongLinkedOpenHashSet changedNeighbors = new LongLinkedOpenHashSet();

    public void update(ClientViewSession session, ClientLevel level) {
        String levelWorld = level.dimension().location().toString();
        session.bindSourceWorld(levelWorld);
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        for (IntIterator iterator = scenes.keySet().iterator(); iterator.hasNext();) {
            int key = iterator.nextInt();
            if (!session.active() || session.portal(key) == null || session.meshes().view(key) == null) {
                renderer.remove(key);
                iterator.remove();
            }
        }
        if (!session.active()) {
            return;
        }
        for (ClientPortal portal : session.portals().values()) {
            ClientMeshSections.View view = session.meshes().view(portal.portalKey());
            if (view == null) {
                continue;
            }
            Scene scene = scenes.get(portal.portalKey());
            String boundSource = session.rootSourceWorld(portal.portalKey());
            String sourceWorld = session.has(ClientViewExtensions.ROOT_SOURCE) || boundSource != null ? boundSource
                : scene == null ? levelWorld : scene.sourceWorld;
            if (sourceWorld == null || !sourceWorld.equals(levelWorld) || scene != null && !scene.sourceWorld.equals(sourceWorld)) {
                continue;
            }
            EnvironmentState environment = session.environment(portal.portalKey());
            OpticTransform transform = environment == null ? null : environment.transform();
            EnvironmentState.Dimension dimension = environment == null ? null : environment.dimension();
            ClientMeshSections.Identity identity = view.identity();
            int blendRadius = Minecraft.getInstance().options.biomeBlendRadius().get();
            boolean contentUnchanged = scene != null && scene.view == view && Objects.equals(scene.transform, transform)
                && Objects.equals(scene.identity, identity) && Objects.equals(scene.dimension, dimension) && scene.blendRadius == blendRadius;
            boolean terrainUnchanged = contentUnchanged && Objects.equals(scene.bounds, view.bounds());
            if (!terrainUnchanged || scene.level != level || !scene.surfaceGeometry.sameSurface(portal.geometry())) {
                boolean levelChanged = scene != null && scene.level != level;
                // The same view under new bounds or another depth keeps its meshes: the sections it no longer holds arrive as changes.
                boolean retain = contentUnchanged
                    && scene.surfaceGeometry.sameContentSurface(portal.geometry().withDepth(scene.surfaceGeometry.depthBlocks()))
                    && (!levelChanged || identity != null && scene.level.registryAccess() == level.registryAccess());
                ClientMeshEntities features = retain && !levelChanged ? scene.features : new ClientMeshEntities(view, level);
                PortalScene.MeshIdentity context = ClientMeshWorld.meshContext(new ClientMeshWorld.Snapshot(view, 0L,
                    level.registryAccess(), environment, blendRadius));
                scene = new Scene(portal.portalKey(), portal.geometry(), view, level, sourceWorld, features, session, transform, dimension,
                    identity, blendRadius, view.bounds(), context);
                scenes.put(portal.portalKey(), scene);
                if (retain) {
                    renderer.refreshScene(portal.portalKey(), scene, levelChanged);
                } else {
                    renderer.replaceScene(portal.portalKey(), scene);
                    view.changed().clear();
                    continue;
                }
            }
            invalidateNeighbors(renderer, portal.portalKey(), view);
            for (LongIterator iterator = view.changed().iterator(); iterator.hasNext();) {
                renderer.invalidate(portal.portalKey(), iterator.nextLong(), true);
            }
            view.changed().clear();
        }
    }

    /**
     * Invalidates each neighbour whose mesh read a cell the change altered: one with a non-air cell within reach of the
     * changed section, where that section's facing cells now differ in block or light.
     */
    private void invalidateNeighbors(ClientPortalRenderer renderer, int portalKey, ClientMeshSections.View view) {
        changedNeighbors.clear();
        for (LongIterator iterator = view.changed().iterator(); iterator.hasNext();) {
            long section = iterator.nextLong();
            int readers = 0;
            for (int index = 0; index < 27; index++) {
                ClientMeshSections.Section neighbor = index == 13 ? null : view.section(neighbor(section, index));
                if (neighbor != null && (neighbor.reach() & 1 << 26 - index) != 0) {
                    readers |= 1 << index;
                }
            }
            int stale = ClientMeshSections.neighborChanges(view.previous(section), view.section(section), readers);
            for (int index = 0; index < 27; index++) {
                long neighbor = neighbor(section, index);
                if ((stale & 1 << index) != 0 && changedNeighbors.add(neighbor)) {
                    renderer.invalidate(portalKey, neighbor, false);
                }
            }
        }
    }

    private static long neighbor(long section, int index) {
        return SectionPos.asLong(SectionPos.x(section) + index % 3 - 1, SectionPos.y(section) + index / 9 - 1,
            SectionPos.z(section) + index / 3 % 3 - 1);
    }

    public boolean tickEntity(int portalKey, Entity entity) {
        Scene scene = scenes.get(portalKey);
        if (scene == null || scene.level != entity.level() || scene.sourceExpired() || scene.session.meshes().view(portalKey) != scene.view) {
            return false;
        }
        EnvironmentState environment = scene.environment();
        if (environment == null) {
            return false;
        }
        scene.features.tickEntity(entity, environment.transform());
        return true;
    }

    public void detach() {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        for (int key : scenes.keySet()) {
            renderer.remove(key);
        }
        scenes.clear();
    }

    public void clear() {
        scenes.clear();
        ClientPortalRenderer.instance().clear();
    }

    private record Scene(int portalKey, ApertureDescriptor surfaceGeometry, ClientMeshSections.View view, ClientLevel level,
                         String sourceWorld, ClientMeshEntities features, ClientViewSession session, OpticTransform transform,
                         EnvironmentState.Dimension dimension, ClientMeshSections.Identity identity, int blendRadius,
                         BlockBox bounds, PortalScene.MeshIdentity meshContext) implements PortalScene {
        @Override
        public ClientMeshSections.View terrain() {
            return view;
        }

        @Override
        public ClientLevel sourceLevel() {
            return level;
        }

        @Override
        public boolean sourceExpired() {
            return session.portal(portalKey) == null || session.meshes().view(portalKey) != view
                || session.has(ClientViewExtensions.ROOT_SOURCE) && !sourceWorld.equals(session.rootSourceWorld(portalKey));
        }

        @Override
        public ApertureDescriptor geometry() {
            return session.portal(portalKey).geometry();
        }

        @Override
        public PortalOpening.Frame openingFrame() {
            ClientPortal portal = session.portal(portalKey);
            return portal == null ? PortalOpening.Frame.OPEN : portal.openingFrame();
        }

        @Override
        public ViewStreamMessage.PortalAffine affine() {
            return session.renderAffine(portalKey);
        }

        @Override
        public EnvironmentState environment() {
            return session.environment(portalKey);
        }

        @Override
        public int contentReach() {
            return session.contentReach(portalKey);
        }

        @Override
        public void renderFeatures(PortalFeatureRenderer renderer) {
            EnvironmentState environment = environment();
            if (environment != null) {
                features.render(portalKey, renderer, environment.transform());
            }
        }

        @Override
        public boolean empty(long sectionKey) {
            ClientMeshSections.Section section = view.section(sectionKey);
            return section != null && section.empty();
        }

        @Override
        public BlockAndTintGetter world(long sectionKey) {
            return new ClientMeshWorld(new ClientMeshWorld.Snapshot(view, sectionKey, level.registryAccess(), environment(), blendRadius));
        }

        @Override
        public PortalScene.MeshIdentity meshContext() {
            if (meshContext == null) {
                return null;
            }
            EnvironmentState current = environment();
            return current != null && identity.equals(view.identity()) && bounds.equals(view.bounds())
                && dimension.equals(current.dimension()) && identity.matchesEnvironment(current) ? meshContext : null;
        }

        @Override
        public PortalScene.MeshIdentity meshIdentity(long sectionKey) {
            return ClientMeshWorld.meshIdentity(new ClientMeshWorld.Snapshot(view, sectionKey, level.registryAccess(), environment(), blendRadius));
        }

        @Override
        public boolean matchesMeshIdentity(long sectionKey, PortalScene.MeshIdentity retained) {
            return ClientMeshWorld.matchesMeshIdentity(view, sectionKey, level.registryAccess(), meshContext(), retained);
        }

        @Override
        public LongIterable sectionKeys() {
            return view.sectionKeys();
        }

        @Override
        public long contentRevision() {
            return view.contentRevision();
        }

        @Override
        public long revision(long sectionKey) {
            ClientMeshSections.Section section = view.section(sectionKey);
            return section == null ? -1 : section.revision();
        }
    }
}
