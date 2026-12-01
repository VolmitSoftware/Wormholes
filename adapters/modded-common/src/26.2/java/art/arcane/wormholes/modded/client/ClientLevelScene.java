package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.gravity.PortalGravity;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.entity.EntityVisualMetadata;
import art.arcane.optics.gravity.MinecraftGravity;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.math.Angles;
import art.arcane.wormholes.modded.MinecraftAcoustics;
import art.arcane.wormholes.modded.MinecraftEntityPackets;
import art.arcane.optics.entity.EntityAnimation;
import art.arcane.wormholes.modded.MinecraftAnimationParticles;
import art.arcane.wormholes.modded.MinecraftPacketBlobs;
import art.arcane.optics.entity.EntitySnapshot;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import art.arcane.wormholes.portal.effects.PortalAnimation;
import art.arcane.optics.fidelity.AcousticsProfile;
import art.arcane.wormholes.render.ProjectedEntityIdentity;
import com.mojang.datafixers.util.Pair;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.RandomSource;
import net.minecraft.world.clock.ClockNetworkState;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import art.arcane.wormholes.modded.MinecraftEntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

public final class ClientLevelScene implements ClientSceneWorld {
    private static final int HEAD_LERP_STEPS = 3;
    private static final double PORTAL_PARTICLE_RANGE_SQUARED = 1024.0D;

    private final ClientLevel level;
    private final Supplier<ClientPacketListener> listener;
    private final MinecraftPacketBlobs blobs;
    private final RandomSource random;
    private final Int2ObjectOpenHashMap<ClientItemMotion> itemMotion = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<UUID> playerProfiles = new Int2ObjectOpenHashMap<>();
    private long failures;

    public ClientLevelScene(ClientLevel level, Supplier<ClientPacketListener> listener) {
        this.level = Objects.requireNonNull(level, "level");
        this.listener = Objects.requireNonNull(listener, "listener");
        this.blobs = new MinecraftPacketBlobs(level.registryAccess());
        this.random = RandomSource.create();
    }

    @Override
    public boolean spawn(int entityId, UUID projectionId, EntitySnapshot visual) {
        ClientPacketListener connection = listener.get();
        EntityType<?> type = type(visual.typeKey());
        if (connection == null || type == null || connection.getLevel() != level || !claimIdentity(projectionId, visual)) {
            return false;
        }
        try {
            if (type == MinecraftEntityTypes.PLAYER) {
                playerInfo(projectionId, visual).handle(connection);
                playerProfiles.put(entityId, projectionId);
            }
            Vec3 velocity = new Vec3(visual.velocityX(), visual.velocityY(), visual.velocityZ());
            int data = hanging(type) ? Direction.getApproximateNearest(visual.lookX(), visual.lookY(), visual.lookZ()).get3DDataValue() : 0;
            new ClientboundAddEntityPacket(entityId, projectionId, visual.x(), visual.y(), visual.z(), visual.pitch(), visual.yaw(), type, data,
                velocity, headYaw(visual)).handle(connection);
            Entity created = level.getEntity(entityId);
            if (created != null) {
                initialize(created, visual);
                return true;
            }
        } catch (RuntimeException failure) {
            failures++;
        }
        removePlayerInfo(entityId, connection);
        return false;
    }

    @Override
    public void move(int entityId, EntitySnapshot visual, EntitySnapshot previous) {
        Entity entity = level.getEntity(entityId);
        if (entity == null) {
            return;
        }
        ClientItemMotion motion = itemMotion.get(entityId);
        if (motion != null) {
            motion.move(visual, previous);
        } else {
            move(entity, visual, previous);
        }
    }

    @Override
    public void tick(int entityId, int portalKey, boolean nativeMesh) {
        Entity entity = level.getEntity(entityId);
        if (nativeMesh && entity != null) {
            entity.noPhysics = true;
            if (entity instanceof Display || entity instanceof LivingEntity) {
                try {
                    WormholesClient client = WormholesClient.instance();
                    if (client == null || !client.meshViews().tickEntity(portalKey, entity)) {
                        ClientEntityTick.begin(entity);
                        entity.tick();
                    }
                } finally {
                    entity.noPhysics = true;
                }
            } else if (!(entity instanceof ItemEntity)) {
                ClientEntityTick.interpolate(entity);
            }
        }
        if (!nativeMesh || !(entity instanceof ItemEntity item)) {
            itemMotion.remove(entityId);
            return;
        }
        ClientItemMotion motion = itemMotion.get(entityId);
        if (motion == null) {
            motion = new ClientItemMotion(item);
            itemMotion.put(entityId, motion);
        }
        motion.tick();
    }

    static void move(Entity entity, EntitySnapshot visual, EntitySnapshot previous) {
        boolean metadataChanged = visual.metadata() != previous.metadata() && visual.metadata() != null && visual.metadata().length > 0;
        if (metadataChanged) {
            visualState(entity, EntityVisualMetadata.decode(visual.metadata()));
        }
        if (visual.x() != previous.x() || visual.y() != previous.y() || visual.z() != previous.z()
            || visual.yaw() != previous.yaw() || visual.pitch() != previous.pitch()) {
            entity.moveOrInterpolateTo(new Vec3(visual.x(), visual.y(), visual.z()), visual.yaw(), visual.pitch());
        }
        if (visual.lookX() != previous.lookX() || visual.lookY() != previous.lookY() || visual.lookZ() != previous.lookZ()
            || metadataChanged && !gravity(visual).equals(gravity(previous))) {
            entity.lerpHeadTo(headYaw(visual), HEAD_LERP_STEPS);
        }
        if (visual.velocityX() != previous.velocityX() || visual.velocityY() != previous.velocityY()
            || visual.velocityZ() != previous.velocityZ()) {
            entity.lerpMotion(new Vec3(visual.velocityX(), visual.velocityY(), visual.velocityZ()));
        }
        if (visual.onGround() != previous.onGround()) {
            entity.setOnGround(visual.onGround());
        }
    }

    static void initialize(Entity entity, EntitySnapshot visual) {
        if (visual.metadata() != null && visual.metadata().length > 0) {
            visualState(entity, EntityVisualMetadata.decode(visual.metadata()));
        }
        entity.setYRot(visual.yaw());
        entity.setXRot(visual.pitch());
        entity.yRotO = visual.yaw();
        entity.xRotO = visual.pitch();
        if (entity instanceof LivingEntity living) {
            living.yBodyRot = visual.yaw();
            living.yBodyRotO = visual.yaw();
            living.setYHeadRot(headYaw(visual));
            living.yHeadRotO = headYaw(visual);
        }
    }

    static void visualState(Entity entity, EntityVisualMetadata visual) {
        boolean resized = false;
        if (entity instanceof LivingEntity living) {
            AttributeInstance scale = living.getAttribute(Attributes.SCALE);
            if (scale != null && (scale.getBaseValue() != visual.effectiveScale() || !scale.getModifiers().isEmpty())) {
                scale.removeModifiers();
                scale.setBaseValue(visual.effectiveScale());
                resized = true;
            }
        }
        PortalGravity.present(entity, visual.gravity(), 0);
        if (resized) {
            entity.refreshDimensions();
        }
    }

    static float headYaw(EntitySnapshot visual) {
        Vec3d local = gravity(visual).toLocal(new Vec3d(visual.lookX(), visual.lookY(), visual.lookZ()));
        return local.x() * local.x() + local.z() * local.z() < 1.0E-12D
            ? visual.yaw() : Angles.yaw(local.x(), local.z());
    }

    private static GravityFrame gravity(EntitySnapshot visual) {
        return visual.metadata() == null || visual.metadata().length == 0 ? GravityFrame.WORLD
            : EntityVisualMetadata.decode(visual.metadata()).gravity();
    }

    @Override
    public void event(int entityId, EntityAnimation event) {
        Entity entity = level.getEntity(entityId);
        if (entity == null) {
            return;
        }
        if (event.hurt()) {
            entity.animateHurt(event.yaw());
        } else {
            ClientPacketListener connection = listener.get();
            if (connection != null) {
                MinecraftEntityPackets.animation(entityId, event.animation()).handle(connection);
            }
        }
    }

    @Override
    public void metadata(int entityId, byte[] metadata) {
        ClientPacketListener connection = listener.get();
        if (connection == null || metadata == null || metadata.length == 0 || level.getEntity(entityId) == null) {
            return;
        }
        try {
            visualState(level.getEntity(entityId), EntityVisualMetadata.decode(metadata));
            List<SynchedEntityData.DataValue<?>> values = blobs.readMetadata(metadata);
            if (!values.isEmpty()) {
                new ClientboundSetEntityDataPacket(entityId, values).handle(connection);
            }
        } catch (RuntimeException failure) {
            failures++;
        }
    }

    @Override
    public void equipment(int entityId, byte[] equipment) {
        ClientPacketListener connection = listener.get();
        if (connection == null || equipment == null || equipment.length == 0 || level.getEntity(entityId) == null) {
            return;
        }
        try {
            List<MinecraftPacketBlobs.Equipment> items = blobs.readEquipment(equipment);
            List<Pair<EquipmentSlot, ItemStack>> slots = new ArrayList<>(items.size());
            for (MinecraftPacketBlobs.Equipment item : items) {
                slots.add(Pair.of(item.slot(), item.item()));
            }
            if (!slots.isEmpty()) {
                new ClientboundSetEquipmentPacket(entityId, slots).handle(connection);
            }
        } catch (RuntimeException failure) {
            failures++;
        }
    }

    @Override
    public void remove(int entityId, EntitySnapshot visual) {
        itemMotion.remove(entityId);
        if (level.getEntity(entityId) != null) {
            level.removeEntity(entityId, Entity.RemovalReason.DISCARDED);
        }
        removePlayerInfo(entityId, listener.get());
    }

    @Override
    public void particle(String key, double x, double y, double z, double spread, double speed, int count) {
        ParticleOptions options = particle(key);
        if (options == null) {
            return;
        }
        for (int i = 0; i < Math.max(1, count); i++) {
            portalParticle(options, x + random.nextGaussian() * spread, y + random.nextGaussian() * spread, z + random.nextGaussian() * spread,
                random.nextGaussian() * speed, random.nextGaussian() * speed, random.nextGaussian() * speed);
        }
    }

    @Override
    public void weatherParticle(String key, double x, double y, double z, double spread) {
        ParticleOptions options = particle(key);
        if (options != null) {
            level.addParticle(options, x + random.nextGaussian() * spread, y + random.nextGaussian() * spread, z + random.nextGaussian() * spread,
                0.0D, 0.0D, 0.0D);
        }
    }

    @Override
    public void burst(String key, double x, double y, double z, double spreadHorizontal, double spreadVertical, double speed, int count) {
        ParticleOptions options = particle(key);
        if (options != null) {
            spawn(options, x, y, z, count, spreadHorizontal, spreadVertical, spreadHorizontal, speed);
        }
    }

    @Override
    public void emission(PortalAnimation.ParticleEmission emission) {
        Vec3d position = emission.position();
        Vec3d spread = emission.spread();
        spawn(MinecraftAnimationParticles.options(emission.type()), position.x(), position.y(), position.z(), emission.count(), spread.x(),
            spread.y(), spread.z(), emission.speed());
    }

    @Override
    public void dust(double x, double y, double z, int rgb, float scale) {
        portalParticle(new DustParticleOptions(rgb & 0xFFFFFF, scale <= 0.0F ? 1.0F : scale), x, y, z, 0.0D, 0.0D, 0.0D);
    }

    @Override
    public void sound(String key, double x, double y, double z, float volume, float pitch, AcousticsProfile.SoundClass soundClass) {
        Identifier id = Identifier.tryParse(key);
        if (id == null) {
            return;
        }
        level.playLocalSound(x, y, z, SoundEvent.createVariableRangeEvent(id), MinecraftAcoustics.source(soundClass), volume, pitch, false);
    }

    @Override
    public float rain() {
        return level.getRainLevel(1.0F);
    }

    @Override
    public float thunder() {
        float rain = level.getRainLevel(1.0F);
        return rain <= 0.0F ? 0.0F : Math.min(1.0F, level.getThunderLevel(1.0F) / rain);
    }

    @Override
    public void weather(float rain, float thunder) {
        level.setRainLevel(rain);
        level.setThunderLevel(thunder);
    }

    @Override
    public boolean hasClock() {
        return clockHolder().isPresent();
    }

    @Override
    public long clock() {
        Optional<Holder<WorldClock>> holder = clockHolder();
        return holder.map(clock -> level.clockManager().getTotalTicks(clock)).orElse(0L);
    }

    @Override
    public void clock(long ticks) {
        Optional<Holder<WorldClock>> holder = clockHolder();
        if (holder.isEmpty()) {
            return;
        }
        float rate = ((ClientClockRate) level.clockManager()).wormholes$rate(holder.get());
        level.clockManager().handleUpdates(level.getGameTime(), Map.of(holder.get(), new ClockNetworkState(ticks, 0.0F, rate)));
        level.environmentAttributes().invalidateTickCache();
    }

    @Override
    public long gameTime() {
        return level.getGameTime();
    }

    public long failures() {
        return failures;
    }

    private Optional<Holder<WorldClock>> clockHolder() {
        return level.dimensionType().defaultClock();
    }

    private boolean claimIdentity(UUID projectionId, EntitySnapshot visual) {
        Entity holder = level.getEntity(projectionId);
        if (holder == null) {
            return true;
        }
        if (!ProjectedEntityGuard.visualCopy(holder)) {
            return false;
        }
        remove(holder.getId(), visual);
        return true;
    }

    private void removePlayerInfo(int entityId, ClientPacketListener connection) {
        UUID projectionId = playerProfiles.remove(entityId);
        if (connection != null && projectionId != null) {
            new ClientboundPlayerInfoRemovePacket(List.of(projectionId)).handle(connection);
        }
    }

    private ClientboundPlayerInfoUpdatePacket playerInfo(UUID projectionId, EntitySnapshot visual) {
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
        try {
            buffer.writeEnumSet(EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER, ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED, ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LATENCY,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_HAT), ClientboundPlayerInfoUpdatePacket.Action.class);
            buffer.writeVarInt(1);
            buffer.writeUUID(projectionId);
            buffer.writeUtf(ProjectedEntityIdentity.NAMING.labelText(visual.playerName()), 16);
            boolean texture = visual.textureValue() != null && !visual.textureValue().isEmpty();
            buffer.writeVarInt(texture ? 1 : 0);
            if (texture) {
                buffer.writeUtf("textures");
                buffer.writeUtf(visual.textureValue());
                boolean signed = visual.textureSignature() != null && !visual.textureSignature().isEmpty();
                buffer.writeBoolean(signed);
                if (signed) {
                    buffer.writeUtf(visual.textureSignature());
                }
            }
            buffer.writeVarInt(0);
            buffer.writeBoolean(false);
            buffer.writeVarInt(0);
            buffer.writeBoolean(true);
            return ClientboundPlayerInfoUpdatePacket.STREAM_CODEC.decode(buffer);
        } finally {
            buffer.release();
        }
    }

    private void spawn(ParticleOptions options, double x, double y, double z, int count, double spreadX, double spreadY, double spreadZ,
                       double speed) {
        if (count == 0) {
            portalParticle(options, x, y, z, speed * spreadX, speed * spreadY, speed * spreadZ);
            return;
        }
        for (int i = 0; i < count; i++) {
            double offsetX = random.nextGaussian() * spreadX;
            double offsetY = random.nextGaussian() * spreadY;
            double offsetZ = random.nextGaussian() * spreadZ;
            double velocityX = random.nextGaussian() * speed;
            double velocityY = random.nextGaussian() * speed;
            double velocityZ = random.nextGaussian() * speed;
            portalParticle(options, x + offsetX, y + offsetY, z + offsetZ, velocityX, velocityY, velocityZ);
        }
    }

    // Portal effects mark the portal itself, so they are forced past the vanilla Particles option, whose Minimal level
    // drops every unforced particle. Forcing also skips the vanilla 32 block range, so that cut-off is applied here.
    private void portalParticle(ParticleOptions options, double x, double y, double z, double velocityX, double velocityY, double velocityZ) {
        if (ClientRenderAccess.mainCamera(Minecraft.getInstance()).position().distanceToSqr(x, y, z) <= PORTAL_PARTICLE_RANGE_SQUARED) {
            level.addParticle(options, true, false, x, y, z, velocityX, velocityY, velocityZ);
        }
    }

    private static ParticleOptions particle(String key) {
        Identifier id = key == null ? null : Identifier.tryParse(key);
        if (id == null) {
            return null;
        }
        ParticleType<?> type = BuiltInRegistries.PARTICLE_TYPE.getOptional(id).orElse(null);
        return type instanceof ParticleOptions options ? options : null;
    }

    private static EntityType<?> type(String key) {
        Identifier id = key == null ? null : Identifier.tryParse(key);
        return id == null ? null : BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
    }

    private static boolean hanging(EntityType<?> type) {
        return type == MinecraftEntityTypes.ITEM_FRAME || type == MinecraftEntityTypes.GLOW_ITEM_FRAME || type == MinecraftEntityTypes.PAINTING;
    }
}
