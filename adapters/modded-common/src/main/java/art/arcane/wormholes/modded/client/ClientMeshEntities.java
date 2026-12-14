package art.arcane.wormholes.modded.client;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.transform.Affine;
import art.arcane.optics.fidelity.BlockEntitySample;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.frame.OpticTransform;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.ParticlesRenderState;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.world.attribute.AmbientParticle;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import org.slf4j.Logger;
import org.joml.Matrix3f;
import org.joml.Vector3f;
import org.joml.Vector3d;
import org.joml.Vector3fc;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Consumer;

public final class ClientMeshEntities {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ThreadLocal<ClientMeshEntities> ACTIVE = new ThreadLocal<>();
    private final ClientMeshSections.View view;
    private final ClientLevel level;
    private final Long2ObjectOpenHashMap<SectionEntities> sections = new Long2ObjectOpenHashMap<>();
    private final ArrayList<BlockEntity> activeBlockEntities = new ArrayList<>();
    private final IdentityHashMap<EntityRenderState, EntitySource> entitySources = new IdentityHashMap<>();
    private SceneCamera sceneCamera;
    private OpticTransform transform;
    private OpticTransform cells;
    private OpticTransform destinationCells;
    private final int[] cellScratch = new int[3];
    private boolean destinationQueries;
    private final BlockPos.MutableBlockPos queryPosition = new BlockPos.MutableBlockPos();
    private long synchronizedRevision = -1;
    private long animationTick = Long.MIN_VALUE;
    private ViewParticles particles;
    private float extractedPartialTick;
    private boolean drawn;
    private Frustum visible;
    private ViewWeather weather;
    private List<BlockEntityRenderState> blockStates = List.of();
    private List<EntityRenderState> entityStates = List.of();

    public ClientMeshEntities(ClientMeshSections.View view, ClientLevel level) {
        this.view = view;
        this.level = level;
    }

    public static ClientMeshEntities active() {
        return ACTIVE.get();
    }

    public static ClientMeshEntities active(Object level) {
        ClientMeshEntities active = ACTIVE.get();
        return active != null && active.level == level ? active : null;
    }

    /** The view whose destination snapshot answers {@code level}'s reads on this thread, or null. */
    public static ClientMeshEntities inScope(Object level) {
        ClientMeshEntities active = active(level);
        return active != null && active.destinationQueries ? active : null;
    }

    /** Whether {@code level}'s reads answer from a view's destination snapshot on this thread. */
    public static boolean inDestinationScope(Object level) {
        ClientMeshEntities active = active(level);
        return active != null && active.destinationQueries;
    }

    public static boolean hiddenFromWorld(Entity entity) {
        if (!(entity.level() instanceof ClientLevel level)) {
            return false;
        }
        WormholesClient client = WormholesClient.instance();
        if (client == null || !client.viewsAttachedTo(level)) {
            return false;
        }
        int entityId = ProjectedEntityGuard.entityId(entity);
        if (!ClientRenderAccess.assignedEntityId(entityId)) {
            return false;
        }
        ClientProjectedEntities projected = client.tickState().entities();
        return projected != null && projected.meshEntity(entityId) || client.reflections().meshEntity(entityId);
    }

    public static Predicate<? super Entity> worldEntityPredicate(Entity source, Predicate<? super Entity> selector) {
        WormholesClient client = WormholesClient.instance();
        if (client == null) {
            return selector;
        }
        ClientProjectedEntities projected = client.tickState().entities();
        if ((projected == null || !projected.hasMeshEntities()) && !client.reflections().hasMeshEntities()) {
            return selector;
        }
        if (source != null && hiddenFromWorld(source)) {
            return entity -> false;
        }
        return entity -> !hiddenFromWorld(entity) && selector.test(entity);
    }

    public static Consumer<Entity> worldEntityTick(Consumer<Entity> ticker) {
        WormholesClient client = WormholesClient.instance();
        if (client == null) {
            return ticker;
        }
        ClientProjectedEntities projected = client.tickState().entities();
        if ((projected == null || !projected.hasMeshEntities()) && !client.reflections().hasMeshEntities()) {
            return ticker;
        }
        return entity -> {
            if (!hiddenFromWorld(entity)) {
                ticker.accept(entity);
            }
        };
    }

    public static boolean interactionTarget(Entity entity) {
        return EntitySelector.CAN_BE_PICKED.test(entity) && !hiddenFromWorld(entity);
    }

    /** Starts a frame of the view: it counts as drawn only once this frame draws it (see {@link #tick}). */
    public void extract(int portalKey, Camera camera, float partialTick, OpticTransform transform) {
        drawn = false;
        entitySources.clear();
        synchronize(transform);
        ArrayList<BlockEntityRenderState> blocks = new ArrayList<>(activeBlockEntities.size());
        ArrayList<EntityRenderState> entities = new ArrayList<>();
        Minecraft minecraft = Minecraft.getInstance();
        BlockEntityRenderDispatcher blockRenderer = minecraft.getBlockEntityRenderDispatcher();
        EntityRenderDispatcher entityRenderer = minecraft.getEntityRenderDispatcher();
        ClientMeshEntities previous = ACTIVE.get();
        ACTIVE.set(this);
        try {
            if (sceneCamera == null) {
                sceneCamera = new SceneCamera();
            }
            WormholesClient client = WormholesClient.instance();
            sceneCamera.update(camera, cameraSpace(client == null ? null : client.session(), portalKey, transform));
            blockRenderer.prepare(sceneCamera.position());
            entityRenderer.prepare(sceneCamera, minecraft.crosshairPickEntity);
            extractedPartialTick = partialTick;
            inDestinationWorld(() -> {
                extractBlocks(blockRenderer, partialTick, blocks);
                extractEntities(portalKey, entityRenderer, partialTick, entities);
            });
        } finally {
            blockRenderer.prepare(camera.position());
            entityRenderer.prepare(camera, minecraft.crosshairPickEntity);
            if (previous == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(previous);
            }
        }
        blockStates = List.copyOf(blocks);
        entityStates = List.copyOf(entities);
    }

    public List<BlockEntityRenderState> blockEntities() {
        return blockStates;
    }

    public List<EntityRenderState> entities() {
        return entityStates;
    }

    public Predicate<EntityRenderState> entityVisibility(CameraRenderState camera, Frustum frustum,
                                                       OpticTransform transform) {
        if (frustum == null || transform == null) {
            return state -> true;
        }
        DestinationFrustum destinationFrustum = new DestinationFrustum(frustum, transform);
        Vec3d eye = transform.inverse().point(new Vec3d(camera.pos.x, camera.pos.y, camera.pos.z));
        EntityRenderDispatcher renderer = Minecraft.getInstance().getEntityRenderDispatcher();
        return state -> entityVisible(state, renderer, destinationFrustum, eye);
    }

    public BlockState blockState(BlockPos position) {
        position = displayPosition(position);
        ClientMeshSections.Section section = view.section(SectionPos.asLong(position));
        return section == null ? Blocks.AIR.defaultBlockState() : section.state(cell(position));
    }

    public BlockEntity blockEntity(BlockPos position) {
        position = displayPosition(position);
        SectionEntities section = sections.get(SectionPos.asLong(position));
        return section == null ? null : section.entities.get(position.asLong());
    }

    public int brightness(LightLayer layer, BlockPos position) {
        position = displayPosition(position);
        ClientMeshSections.Section section = view.section(SectionPos.asLong(position));
        int light = section == null ? -1 : section.light(layer == LightLayer.SKY, cell(position));
        return light >= 0 ? light : destinationQueries ? 0 : level.getLightEngine().getLayerListener(layer).getLightValue(position);
    }

    public int rawBrightness(BlockPos position, int skyDarken) {
        return Math.max(brightness(LightLayer.BLOCK, position), brightness(LightLayer.SKY, position) - skyDarken);
    }

    void synchronize(OpticTransform transform) {
        if (!transform.equals(this.transform)) {
            this.transform = transform;
            cells = transform.cellAligned();
            destinationCells = cells.inverse();
            sections.clear();
            synchronizedRevision = -1;
            animationTick = Long.MIN_VALUE;
        }
        long revision = view.contentRevision();
        if (synchronizedRevision == revision) {
            return;
        }
        for (LongIterator iterator = sections.keySet().iterator(); iterator.hasNext();) {
            if (view.section(iterator.nextLong()) == null) {
                iterator.remove();
            }
        }
        for (LongIterator iterator = view.sectionKeys().iterator(); iterator.hasNext();) {
            long key = iterator.nextLong();
            ClientMeshSections.Section snapshot = view.section(key);
            SectionEntities cached = sections.get(key);
            if (cached != null && cached.snapshot == snapshot) {
                continue;
            }
            Long2ObjectOpenHashMap<BlockEntity> entities = new Long2ObjectOpenHashMap<>();
            if (snapshot.hasEntityBlocks()) {
                for (int cell = 0; cell < 4096; cell++) {
                    BlockState state = snapshot.state(cell);
                    if (!(state.getBlock() instanceof EntityBlock block)) {
                        continue;
                    }
                    BlockPos position = new BlockPos((SectionPos.x(key) << 4) + (cell & 15),
                        (SectionPos.y(key) << 4) + (cell >> 8), (SectionPos.z(key) << 4) + ((cell >> 4) & 15));
                    destinationCells.cellInto(position.getX(), position.getY(), position.getZ(), cellScratch);
                    BlockPos nativePosition = new BlockPos(cellScratch[0], cellScratch[1], cellScratch[2]);
                    BlockEntity entity = cached == null ? null : cached.entities.get(position.asLong());
                    if (entity != null && entity.getBlockState().is(state.getBlock())) {
                        entity.setBlockState(state);
                    } else {
                        entity = block.newBlockEntity(nativePosition, state);
                        if (entity == null) {
                            continue;
                        }
                        entity.setLevel(level);
                    }
                    BlockEntitySample sample = snapshot.blockEntity(cell);
                    if (sample != null) {
                        load(entity, sample);
                    }
                    entities.put(position.asLong(), entity);
                }
            }
            sections.put(key, new SectionEntities(snapshot, entities));
        }
        activeBlockEntities.clear();
        for (SectionEntities section : sections.values()) {
            activeBlockEntities.addAll(section.entities.values());
        }
        synchronizedRevision = revision;
    }

    void animate(long tick) {
        if (animationTick == tick) {
            return;
        }
        animationTick = tick;
        for (BlockEntity entity : activeBlockEntities) {
            clientTick(entity);
        }
    }

    /** Runs the client ticker the block gives its entity, as the level does for its own block entities. */
    private <T extends BlockEntity> void clientTick(T entity) {
        @SuppressWarnings("unchecked")
        BlockEntityType<T> type = (BlockEntityType<T>) entity.getType();
        BlockState state = entity.getBlockState();
        BlockEntityTicker<T> ticker = state.getTicker(level, type);
        if (ticker != null) {
            ticker.tick(level, entity.getBlockPos(), state, entity);
        }
    }

    /**
     * One client tick of the view: its block entities tick, the destination around the mapped eye emits particles, and
     * the view's particles move, all reading the view's snapshot. A view the latest frame did not draw does none of this
     * and drops its particles, as the level drops them when the player leaves; emission resumes when it is drawn. Ticks
     * with no frame between them keep the latest frame's answer, so a frame rate below the tick rate loses nothing.
     */
    public void tick(int portalKey, Camera camera, OpticTransform transform) {
        if (!drawn) {
            if (particles != null) {
                particles.clear();
            }
            return;
        }
        synchronize(transform);
        if (sceneCamera == null) {
            sceneCamera = new SceneCamera();
        }
        WormholesClient client = WormholesClient.instance();
        sceneCamera.update(camera, cameraSpace(client == null ? null : client.session(), portalKey, transform));
        ViewParticles view = particles();
        Vec3 eye = sceneCamera.position();
        inDestinationWorld(() -> {
            animate(level.getGameTime());
            view.tick(eye);
        });
    }

    /**
     * Whether the destination block at {@code position} emits this tick: only blocks inside what the view showed in its last
     * drawn frame do, so emission scales with the aperture rather than with the cube around the mapped eye.
     */
    public boolean emits(BlockPos position) {
        return visible != null && visible.isVisible(new AABB(position));
    }

    /** Takes a particle the destination emits while this view's scope is active; false when the world should take it. */
    public boolean particle(ParticleOptions options, boolean always, boolean decreased, double x, double y, double z,
                            double xa, double ya, double za) {
        if (!destinationQueries) {
            return false;
        }
        particles().add(options, always, decreased, x, y, z, xa, ya, za);
        return true;
    }

    /** The view's particles inside {@code frustum}, in destination coordinates, as the last extracted camera sees them; marks the view drawn. */
    public ParticlesRenderState particles(Frustum frustum, OpticTransform transform) {
        drawn = true;
        if (particles == null || sceneCamera == null || frustum == null || transform == null) {
            return null;
        }
        DestinationFrustum destination = new DestinationFrustum(frustum, transform);
        visible = destination;
        ParticlesRenderState[] result = new ParticlesRenderState[1];
        inDestinationWorld(() -> result[0] = particles.extract(destination, sceneCamera, extractedPartialTick));
        return result[0];
    }

    /**
     * Extracts the destination's weather around the mapped eye into {@code state}, as the level extracts its own around the
     * camera; returns that eye, the origin the weather's vertices are relative to, or null before the view has a camera.
     */
    public Vec3 weather(WeatherEffectRenderer renderer, WeatherRenderState state, float rain) {
        if (sceneCamera == null) {
            return null;
        }
        weather().rain(rain);
        Vec3 eye = sceneCamera.position();
        inDestinationWorld(() -> ClientRenderAccess.extractWeather(renderer, level, extractedPartialTick, eye, state));
        return eye;
    }

    /** The destination's rain level; valid inside this view's scope. */
    public float rainLevel() {
        return weather().rain();
    }

    /** The destination's motion-blocking surface at native column (x, z); valid inside this view's scope. */
    public int surface(int x, int z) {
        return weather().surface(x, z);
    }

    /** What falls at native {@code position} in the destination; valid inside this view's scope. */
    public Biome.Precipitation precipitation(BlockPos position) {
        return weather().precipitation(position);
    }

    /** The ambient particles the destination's biome emits at native {@code position}; valid inside this view's scope. */
    public List<AmbientParticle> ambientParticles(BlockPos position) {
        return weather().ambientParticles(position);
    }

    private ViewWeather weather() {
        if (weather == null) {
            weather = new ViewWeather(this, level);
        }
        return weather;
    }

    void displayCell(int x, int y, int z, int[] display) {
        cells.cellInto(x, y, z, display);
    }

    /** The view's section holding native cell (x, y, z), or null; {@code display} receives the cell's display position. */
    ClientMeshSections.Section displaySection(int x, int y, int z, int[] display) {
        cells.cellInto(x, y, z, display);
        return view.section(SectionPos.asLong(display[0] >> 4, display[1] >> 4, display[2] >> 4));
    }

    boolean drawn() {
        return drawn;
    }

    public net.minecraft.client.particle.ParticleEngine particleEngine() {
        return particles().engine();
    }

    private ViewParticles particles() {
        if (particles == null) {
            particles = new ViewParticles(level);
        }
        return particles;
    }

    public void tickEntity(Entity entity, OpticTransform transform) {
        synchronize(transform);
        ClientMeshEntities previous = ACTIVE.get();
        boolean previousQueries = destinationQueries;
        ACTIVE.set(this);
        destinationQueries = true;
        try {
            entity.commonTick();
            entity.tick();
        } finally {
            destinationQueries = previousQueries;
            if (previous == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(previous);
            }
        }
    }

    void inDestinationWorld(Runnable extraction) {
        ClientMeshEntities previous = ACTIVE.get();
        boolean previousQueries = destinationQueries;
        ACTIVE.set(this);
        destinationQueries = true;
        try {
            extraction.run();
        } finally {
            destinationQueries = previousQueries;
            if (previous == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(previous);
            }
        }
    }

    private boolean entityVisible(EntityRenderState state, EntityRenderDispatcher renderer, DestinationFrustum frustum,
                                  Vec3d eye) {
        EntitySource source = entitySources.get(state);
        if (source == null || state.nameTag != null || state.scoreText != null || state.appearsGlowing()) {
            return true;
        }
        ClientMeshEntities previous = ACTIVE.get();
        boolean previousQueries = destinationQueries;
        if (source.destinationQueries()) {
            ACTIVE.set(this);
            destinationQueries = true;
        } else {
            ACTIVE.remove();
        }
        try {
            frustum.tested = false;
            frustum.visible = false;
            boolean rendered = renderer.shouldRender(source.entity(), frustum, eye.x(), eye.y(), eye.z(), source.partialTick());
            return rendered || !frustum.tested || frustum.visible;
        } finally {
            destinationQueries = previousQueries;
            if (previous == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(previous);
            }
        }
    }

    private BlockPos displayPosition(BlockPos position) {
        if (!destinationQueries) {
            return position;
        }
        int x = position.getX();
        int y = position.getY();
        int z = position.getZ();
        cells.cellInto(x, y, z, cellScratch);
        return queryPosition.set(cellScratch[0], cellScratch[1], cellScratch[2]);
    }

    private void extractBlocks(BlockEntityRenderDispatcher dispatcher, float partialTick, List<BlockEntityRenderState> states) {
        for (BlockEntity entity : activeBlockEntities) {
            BlockEntityRenderer<BlockEntity, BlockEntityRenderState> renderer = dispatcher.getRenderer(entity);
            if (renderer == null) {
                continue;
            }
            Vec3 eye = sceneCamera.position();
            if (!entity.getType().isValid(entity.getBlockState()) || !renderer.shouldRender(entity, eye)) {
                continue;
            }
            BlockEntityRenderState state = renderer.createRenderState();
            renderer.extractRenderState(entity, state, partialTick, eye, null);
            states.add(state);
        }
    }

    private void load(BlockEntity entity, BlockEntitySample sample) {
        if (!BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()).toString().equals(sample.typeKey())) {
            return;
        }
        try {
            CompoundTag tag = NbtIo.read(new DataInputStream(new ByteArrayInputStream(sample.nbt())),
                NbtAccounter.create(BlockEntitySample.MAX_NBT_BYTES * 16L));
            entity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Unable to load portal block entity {} at {}", sample.typeKey(), entity.getBlockPos(), failure);
        }
    }

    private void extractEntities(int portalKey, EntityRenderDispatcher renderer, float partialTick, List<EntityRenderState> states) {
        WormholesClient client = WormholesClient.instance();
        if (client == null) {
            return;
        }
        ClientProjectedEntities projected = client.tickState().entities();
        if (projected != null) {
            extractProjectedEntities(portalKey, projected, renderer, partialTick, states);
        }
        extractLocalEntities(client.localMeshes().entities(portalKey), renderer, partialTick, states);
        extractEntity(client.reflections().entity(portalKey), renderer, partialTick, states);
        LocalPlayer viewer = Minecraft.getInstance().player;
        ClientViewSession session = client.session();
        ClientPortal portal = session == null ? null : session.portal(portalKey);
        EnvironmentState environment = session == null ? null : session.environment(portalKey);
        if (viewer != null && portal != null && environment != null && showsViewer(portal.geometry().mirror(), viewer.isSpectator(),
            environment.world().dimensionKey(), viewer.level().dimension().identifier().toString(),
            view.section(SectionPos.asLong(viewer.blockPosition())) != null)) {
            extractEntity(viewer, renderer, partialTick, states);
        }
    }

    /**
     * Whether a view draws the local player's body: the server never streams a viewer to itself, so a view onto the
     * viewer's own world adds it here, as a level render through the view would. A mirror shows its reflection instead.
     * A viewer outside every section the view holds stands where the view shows nothing, so it is left out.
     */
    static boolean showsViewer(boolean mirror, boolean spectator, String destinationWorld, String viewerWorld, boolean held) {
        return held && !mirror && !spectator && destinationWorld != null && destinationWorld.equals(viewerWorld);
    }

    void extractProjectedEntities(int portalKey, ClientProjectedEntities projected, EntityRenderDispatcher renderer, float partialTick,
                                  List<EntityRenderState> states) {
        projected.forEachEntity(portalKey, id -> extractEntity(level.getEntity(id), renderer, partialTick, states));
    }

    void extractLocalEntities(Set<UUID> local, EntityRenderDispatcher renderer, float partialTick, List<EntityRenderState> states) {
        if (local.isEmpty()) {
            return;
        }
        ClientMeshEntities previous = ACTIVE.get();
        ACTIVE.remove();
        try {
            for (Entity entity : level.entitiesForRendering()) {
                if (local.contains(entity.getUUID()) && !hiddenFromWorld(entity)) {
                    extractEntity(entity, renderer, partialTick, states);
                }
            }
        } finally {
            if (previous == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(previous);
            }
        }
    }

    private void extractEntity(Entity entity, EntityRenderDispatcher renderer, float partialTick, List<EntityRenderState> states) {
        if (entity != null && !entity.isRemoved()) {
            EntityRenderState state = renderer.extractEntity(entity, partialTick);
            states.add(state);
            entitySources.put(state, new EntitySource(entity, partialTick, ACTIVE.get() == this && destinationQueries));
        }
    }

    static Affine cameraSpace(ClientViewSession session, int portalKey, OpticTransform destination) {
        if (session == null || session.portal(portalKey) == null) {
            return Affine.of(destination).inverse();
        }
        List<Affine> ancestors = new ArrayList<>();
        ClientPortal portal = session.portal(portalKey);
        for (int depth = 0; depth < ViewStreamLimits.MAX_GEOMETRY_DEPTH && portal != null; depth++) {
            EnvironmentState environment = session.environment(portal.portalKey());
            if (environment == null) {
                return Affine.of(destination).inverse();
            }
            ancestors.addFirst(destinationSpace(portal.geometry(), environment, session.renderAffine(portal.portalKey())));
            portal = portal.geometry().parentPortalKey() == 0 ? null : session.portal(portal.geometry().parentPortalKey());
        }
        Affine space = Affine.IDENTITY;
        for (Affine ancestor : ancestors) {
            space = ancestor.compose(space);
        }
        return space;
    }

    static Affine destinationSpace(ApertureDescriptor geometry, EnvironmentState environment, ViewStreamMessage.PortalAffine sample) {
        if (sample != null) {
            return sample.sourceToDestination();
        }
        Affine destination = Affine.of(environment.transform()).inverse();
        if (environment.scale() == 1.0F) {
            return destination;
        }
        Frame canonical = Frame.canonical(geometry.facingDirection());
        double[] center = {geometry.originX(), geometry.originY(), geometry.originZ()};
        center[canonical.getRight().axisIndex()] += geometry.apertureWidth() / 2.0D;
        center[canonical.getUp().axisIndex()] += geometry.apertureHeight() / 2.0D;
        center[geometry.facingDirection().axisIndex()] = geometry.planeCoordinate();
        return destination.compose(Affine.about(new Vec3d(center[0], center[1], center[2]), Affine.scale(1.0D / environment.scale())));
    }

    private static int cell(BlockPos position) {
        return ((position.getY() & 15) << 8) | ((position.getZ() & 15) << 4) | (position.getX() & 15);
    }

    private record EntitySource(Entity entity, float partialTick, boolean destinationQueries) {
    }

    static final class DestinationFrustum extends Frustum {
        private final Frustum display;
        private final OpticTransform transform;
        private boolean tested;
        private boolean visible;

        DestinationFrustum(Frustum display, OpticTransform transform) {
            super(display);
            this.display = display;
            this.transform = transform;
        }

        @Override
        public boolean isVisible(AABB bounds) {
            tested = true;
            if (!Double.isFinite(bounds.getSize())) {
                visible = true;
                return true;
            }
            double minX = bounds.minX * transform.permutation().x().x() + bounds.minY * transform.permutation().y().x()
                + bounds.minZ * transform.permutation().z().x() + transform.translationX();
            double minY = bounds.minX * transform.permutation().x().y() + bounds.minY * transform.permutation().y().y()
                + bounds.minZ * transform.permutation().z().y() + transform.translationY();
            double minZ = bounds.minX * transform.permutation().x().z() + bounds.minY * transform.permutation().y().z()
                + bounds.minZ * transform.permutation().z().z() + transform.translationZ();
            double maxX = bounds.maxX * transform.permutation().x().x() + bounds.maxY * transform.permutation().y().x()
                + bounds.maxZ * transform.permutation().z().x() + transform.translationX();
            double maxY = bounds.maxX * transform.permutation().x().y() + bounds.maxY * transform.permutation().y().y()
                + bounds.maxZ * transform.permutation().z().y() + transform.translationY();
            double maxZ = bounds.maxX * transform.permutation().x().z() + bounds.maxY * transform.permutation().y().z()
                + bounds.maxZ * transform.permutation().z().z() + transform.translationZ();
            boolean result = display.isVisible(new AABB(Math.min(minX, maxX), Math.min(minY, maxY), Math.min(minZ, maxZ),
                Math.max(minX, maxX), Math.max(minY, maxY), Math.max(minZ, maxZ)));
            visible |= result;
            return result;
        }

        @Override
        public boolean pointInFrustum(double x, double y, double z) {
            return display.pointInFrustum(x * transform.permutation().x().x() + y * transform.permutation().y().x()
                    + z * transform.permutation().z().x() + transform.translationX(),
                x * transform.permutation().x().y() + y * transform.permutation().y().y() + z * transform.permutation().z().y()
                    + transform.translationY(),
                x * transform.permutation().x().z() + y * transform.permutation().y().z() + z * transform.permutation().z().z()
                    + transform.translationZ());
        }
    }

    static final class SceneCamera extends Camera {
        private final Vector3f forward = new Vector3f();
        private final Vector3f up = new Vector3f();
        private final Vector3f left = new Vector3f();
        private final Matrix3f orientation = new Matrix3f();
        private final Vector3d forwardBasis = new Vector3d();
        private final Vector3d upBasis = new Vector3d();
        private final Vector3d leftBasis = new Vector3d();
        private Camera source;

        void update(Camera source, Affine rootToDestination) {
            this.source = source;
            Vec3 eye = source.position();
            Vec3d nativeEye = rootToDestination.point(new Vec3d(eye.x, eye.y, eye.z));
            setPosition(nativeEye.x(), nativeEye.y(), nativeEye.z());
            transform(rootToDestination, source.forwardVector(), forwardBasis);
            transform(rootToDestination, source.upVector(), upBasis);
            forwardBasis.cross(upBasis, leftBasis).negate().normalize();
            forwardBasis.cross(leftBasis, upBasis).normalize();
            forward.set((float) forwardBasis.x, (float) forwardBasis.y, (float) forwardBasis.z);
            up.set((float) upBasis.x, (float) upBasis.y, (float) upBasis.z);
            left.set((float) leftBasis.x, (float) leftBasis.y, (float) leftBasis.z);
            float yaw = (float) Math.toDegrees(Math.atan2(-forward.x, forward.z));
            float pitch = (float) Math.toDegrees(Math.asin(Math.max(-1.0F, Math.min(1.0F, -forward.y))));
            setRotation(yaw, pitch);
            // JOML 1.10.8 and 1.10.9 disagree on lookAlong's forward sign. Map the
            // camera's local +X, +Y and +Z axes to right, up and back explicitly.
            orientation.set(-left.x, -left.y, -left.z, up.x, up.y, up.z, -forward.x, -forward.y, -forward.z);
            rotation().setFromNormalized(orientation).normalize();
            setEntity(source.entity());
        }

        @Override
        public boolean isDetached() {
            return source.isDetached();
        }

        @Override
        public boolean isInitialized() {
            return source.isInitialized();
        }

        @Override
        public Vector3fc forwardVector() {
            return forward;
        }

        @Override
        public Vector3fc upVector() {
            return up;
        }

        @Override
        public Vector3fc leftVector() {
            return left;
        }

        private void transform(Affine rootToDestination, Vector3fc direction, Vector3d result) {
            Vec3d vector = rootToDestination.vector(new Vec3d(direction.x(), direction.y(), direction.z()));
            result.set(vector.x(), vector.y(), vector.z()).normalize();
        }
    }

    private record SectionEntities(ClientMeshSections.Section snapshot, Long2ObjectOpenHashMap<BlockEntity> entities) {
    }
}
