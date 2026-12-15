package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.client.world.ClientWorldLoader;
import art.arcane.wormholes.modded.client.world.PreparedLevels;
import art.arcane.wormholes.modded.mixin.client.ClientLevelParticleAccess;
import art.arcane.wormholes.modded.mixin.client.ParticleEngineAccess;
import art.arcane.wormholes.modded.mixin.client.PreparedPacketAccess;
import art.arcane.wormholes.modded.seamless.RoutedPackets;
import art.arcane.wormholes.network.client.TravelMessage;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ChunkBatchSizeCalculator;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

public final class ResidentLevels {
    private static final Logger LOGGER = LoggerFactory.getLogger("Wormholes");

    private final Consumer<TravelMessage> sender;
    private final long budgetBytes;
    private final RoutedPacketDecoder decoder = new RoutedPacketDecoder();
    private final ChunkBatchSizeCalculator chunkRate = new ChunkBatchSizeCalculator();
    private final Int2ObjectOpenHashMap<ResidentLevel> handles = new Int2ObjectOpenHashMap<>();
    private final List<ResidentLevel> levels = new ArrayList<>();
    private final IntLinkedOpenHashSet unacknowledged = new IntLinkedOpenHashSet();
    private final IntOpenHashSet reopening = new IntOpenHashSet();
    private final ClientParticleLevels particles = new ClientParticleLevels();
    private ClientLevel crossingSource;
    private ResidentLevel returning;
    private int returnHandle;
    private int returnTicks;
    private Routing routing;
    private long clock;
    private LongSupplier otherMemory = () -> 0L;

    public ResidentLevels(Consumer<TravelMessage> sender, long budgetBytes) {
        this.sender = sender;
        this.budgetBytes = budgetBytes;
    }

    public ClientLevel open(TravelMessage.RemoteLevelOpen open) {
        if (Minecraft.getInstance().level == null) {
            return null;
        }
        ResidentLevel departed = takeReturn(open.levelHandle());
        ResidentLevel bound = handles.get(open.levelHandle());
        if (departed == null && bound != null && bound.world().equals(open.world()) && bound.level() != activeLevel()) {
            bound.bind(open, ++clock);
            return bound.level();
        }
        if (bound != null) {
            unbind(bound);
        }
        ResidentLevel resident = departed != null && !departed.bound() && departed.level() != activeLevel()
            && departed.level() != crossingSource && departed.overlaps(open) ? departed : reusable(open);
        if (resident == null) {
            resident = new ResidentLevel(PreparedLevels.create(open.world(), open.environment(), open.center()), open.world());
            levels.add(resident);
            if (ClientWorldLoader.rendererPerLevel()) {
                ClientWorldLoader.worldRenderer(resident.level());
            }
        }
        resident.bind(open, ++clock);
        handles.put(open.levelHandle(), resident);
        reopening.remove(open.levelHandle());
        enforceBudget();
        return resident.level();
    }

    public ClientLevel close(TravelMessage.RemoteLevelClose close) {
        ResidentLevel departed = takeReturn(close.levelHandle());
        ResidentLevel resident = handles.get(close.levelHandle());
        if (resident == null) {
            if (departed != null) {
                enforceBudget();
            }
            return null;
        }
        unbind(resident);
        if (resident.level() == activeLevel()) {
            levels.remove(resident);
        } else {
            ResidentLevel.discardEntities(resident.level());
        }
        enforceBudget();
        return resident.level();
    }

    public void route(TravelMessage.RoutedPacket fragment) {
        ResidentLevel resident = handles.get(fragment.levelHandle());
        if (resident == null) {
            if (reopening.add(fragment.levelHandle())) {
                LOGGER.info("Resident level {} is not open here; asking the server to reopen it", fragment.levelHandle());
                sender.accept(new TravelMessage.RemoteLevelReopen(fragment.levelHandle()));
            }
            return;
        }
        List<byte[]> payloads;
        try {
            payloads = decoder.accept(fragment);
        } catch (IllegalArgumentException failure) {
            LOGGER.warn("Discarding routed packets for resident level {}", fragment.levelHandle(), failure);
            decoder.forget(fragment.levelHandle());
            return;
        }
        if (payloads.isEmpty()) {
            return;
        }
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection == null) {
            return;
        }
        for (byte[] payload : payloads) {
            Packet<? super ClientGamePacketListener> packet;
            try {
                packet = RoutedPackets.decode(RoutedPackets.inbound(connection.getConnection(), connection.registryAccess()), payload);
            } catch (RuntimeException failure) {
                LOGGER.warn("Unable to decode a routed packet for resident level {}", fragment.levelHandle(), failure);
                continue;
            }
            apply(resident, connection, packet);
        }
        unacknowledged.add(fragment.levelHandle());
    }

    public void withLevel(ClientLevel level, Runnable action) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientPacketListener connection = minecraft.getConnection();
        if (connection == null || level == null) {
            action.run();
            return;
        }
        PreparedPacketAccess access = (PreparedPacketAccess) connection;
        ClientLevel previousLevel = minecraft.level;
        ClientLevel previousConnectionLevel = connection.getLevel();
        ClientLevel.ClientLevelData previousData = access.wormholes$data();
        Routing outer = routing;
        routing = new Routing(outer == null ? previousLevel : outer.active());
        minecraft.level = level;
        access.wormholes$level(level);
        access.wormholes$data(level.getLevelData());
        try {
            ClientWorldLoader.withWorldRenderer(level, action);
        } finally {
            routing = outer;
            if (minecraft.level == level && minecraft.getConnection() == connection) {
                minecraft.level = previousLevel;
                access.wormholes$level(previousConnectionLevel);
                access.wormholes$data(previousData);
            }
        }
    }

    public void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.getConnection() == null || routing != null) {
            return;
        }
        if (returning != null && --returnTicks <= 0) {
            returning = null;
            enforceBudget();
        }
        ClientLevel active = minecraft.level;
        for (int index = 0; index < levels.size(); index++) {
            ResidentLevel resident = levels.get(index);
            ClientLevel level = resident.level();
            if (!resident.bound() || level == active || level == crossingSource) {
                continue;
            }
            withLevel(level, () -> {
                if (resident.consumeParticleView()) {
                    particles.withLevel((ParticleEngineAccess) minecraft.particleEngine, level, () -> {
                        tickLevel(level);
                        level.tickBlockEntities();
                        BlockPos eye = BlockPos.containing(resident.particleEye());
                        level.animateTick(eye.getX(), eye.getY(), eye.getZ());
                        minecraft.particleEngine.tick();
                    });
                } else {
                    tickLevel(level);
                }
            });
        }
        ClientWorldLoader.tick();
        acknowledge();
    }

    public void viewRadius(int radius) {
        for (ResidentLevel resident : levels) {
            resident.level().getChunkSource().updateViewRadius(radius);
        }
    }

    public int count() {
        return levels.size();
    }

    public boolean has(int handle) {
        return handles.containsKey(handle);
    }

    public ClientLevel level(int handle) {
        ResidentLevel resident = handles.get(handle);
        return resident == null ? null : resident.level();
    }

    public int handle(ClientLevel level) {
        ResidentLevel resident = find(level);
        return resident == null ? 0 : resident.handle();
    }

    public boolean resident(ClientLevel level) {
        return find(level) != null;
    }

    /**
     * The resident level of {@code dimension} whose chunks still follow the server, or the level last left while the server
     * has yet to bind it; null when neither is of {@code dimension}.
     */
    public ClientLevel retained(String dimension) {
        ResidentLevel latest = null;
        for (ResidentLevel resident : levels) {
            if (resident.level() == activeLevel()) {
                continue;
            }
            if (resident.bound() && resident.level().dimension().identifier().toString().equals(dimension)) {
                return resident.level();
            }
            if (latest == null || resident.used() > latest.used()) {
                latest = resident;
            }
        }
        return latest != null && !latest.bound() && latest.level().dimension().identifier().toString().equals(dimension)
            ? latest.level() : null;
    }

    public ClientLevel activeLevel() {
        return routing == null ? Minecraft.getInstance().level : routing.active();
    }

    /** Extract the destination's groups with the portal camera. Never draw home particles in another level. */
    public void extractParticles(ClientLevel level, Vec3 eye, Runnable extract) {
        ResidentLevel resident = find(level);
        if (resident != null) {
            resident.viewedFrom(eye);
        }
        particles.withLevel((ParticleEngineAccess) Minecraft.getInstance().particleEngine, level, extract);
    }

    public boolean particle(ClientLevel level, ParticleOptions options, boolean always, boolean decreased,
                            double x, double y, double z, double xa, double ya, double za) {
        if (!muted(level)) {
            return false;
        }
        ResidentLevel resident = find(level);
        var engine = Minecraft.getInstance().particleEngine;
        if (resident != null && resident.particleEye() != null && ((ParticleEngineAccess) engine).wormholes$level() == level
            && (always || resident.particleEye().distanceToSqr(x, y, z) <= 1024.0D
                && ((ClientLevelParticleAccess) level).wormholes$particleLevel(decreased) != ParticleStatus.MINIMAL)) {
            engine.createParticle(options, x, y, z, xa, ya, za);
        }
        return true;
    }

    boolean viewed(ClientLevel level) {
        ResidentLevel resident = find(level);
        return resident != null && resident.particleEye() != null;
    }

    public boolean muted(Object level) {
        if (!(level instanceof ClientLevel clientLevel) || clientLevel == activeLevel()) {
            return false;
        }
        return clientLevel == crossingSource || find(clientLevel) != null;
    }

    public boolean routing() {
        return routing != null;
    }

    public ClientLevel redirectTarget() {
        if (routing != null || crossingSource == null || !Minecraft.getInstance().isSameThread()) {
            return null;
        }
        return crossingSource;
    }

    public void crossing(ClientLevel source) {
        crossingSource = source;
    }

    public ClientLevel crossingSource() {
        return crossingSource;
    }

    public void otherMemory(LongSupplier memory) {
        otherMemory = memory;
    }

    public long bytes() {
        ClientLevel active = activeLevel();
        long total = 0L;
        for (ResidentLevel resident : levels) {
            if (resident.level() != active) {
                total += resident.bytes();
            }
        }
        return total;
    }

    public void clear() {
        clear(null);
    }

    /** A column of {@code level} was received, replaced or dropped. */
    public void columnChanged(ClientLevel level, int chunkX, int chunkZ) {
        ResidentLevel resident = find(level);
        if (resident != null) {
            resident.columnChanged(chunkX, chunkZ);
        }
    }

    public void clear(ClientLevel keep) {
        ClientLevel active = Minecraft.getInstance().level;
        for (ResidentLevel resident : levels) {
            if (resident.level() != keep && resident.level() != active) {
                forget(resident.level());
            }
        }
        levels.clear();
        handles.clear();
        unacknowledged.clear();
        decoder.clear();
        reopening.clear();
        particles.clear();
        crossingSource = null;
        returning = null;
    }

    ClientParticleLevels particles() {
        return particles;
    }

    public void retire(ClientLevel level) {
        retire(level, 0);
    }

    // The server sends TravelAccept, then rebinds its handle to the world just left.
    // It adopts the columns already here and will not resend them on the way back.
    void retire(ClientLevel level, int handle) {
        ResidentLevel resident = find(level);
        if (resident == null) {
            TravelMessage.TravelWorld world = ((ClientTravelWorld) level).wormholes$travelWorld();
            if (world == null) {
                return;
            }
            resident = new ResidentLevel(level, world);
            levels.add(resident);
        }
        resident.touch(++clock);
        if (handle > 0 && !resident.bound()) {
            returning = resident;
            returnHandle = handle;
            returnTicks = 40; // Bound the hold if a peer never opens or closes its return route.
        } else {
            enforceBudget();
        }
    }

    private ResidentLevel takeReturn(int handle) {
        if (returning == null || handle != returnHandle) {
            return null;
        }
        ResidentLevel departed = returning;
        returning = null;
        return departed;
    }

    private void apply(ResidentLevel resident, ClientPacketListener connection, Packet<? super ClientGamePacketListener> packet) {
        boolean chunk = packet instanceof ClientboundLevelChunkWithLightPacket;
        if (chunk) {
            chunkRate.onBatchStart();
        }
        try {
            if (packet instanceof ClientboundLevelParticlesPacket && resident.level() != activeLevel()) {
                var client = WormholesClient.instance();
                if (client != null) {
                    client.meshViews().inDestination(resident.level(), home -> packet.handle(connection));
                }
                if (resident.particleEye() != null) {
                    withLevel(resident.level(), () -> particles.withLevel((ParticleEngineAccess) Minecraft.getInstance().particleEngine,
                        resident.level(), () -> packet.handle(connection)));
                }
            } else {
                withLevel(resident.level(), () -> packet.handle(connection));
            }
        } catch (RuntimeException failure) {
            LOGGER.warn("Unable to apply routed {} to resident level {}", packet.type(), resident.handle(), failure);
            return;
        }
        if (chunk) {
            chunkRate.onBatchFinished(1);
        }
        if (packet instanceof ClientboundAddEntityPacket added) {
            removeDuplicates(resident.level(), added.getId());
        }
    }

    private void removeDuplicates(ClientLevel owner, int id) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel active = activeLevel();
        if (active != null && active != owner && !active.dimension().equals(owner.dimension())) {
            Entity existing = active.getEntity(id);
            if (existing != null && existing != minecraft.player) {
                active.removeEntity(id, Entity.RemovalReason.DISCARDED);
            }
        }
        for (ResidentLevel other : levels) {
            ClientLevel level = other.level();
            if (level != owner && level != active && !level.dimension().equals(owner.dimension()) && level.getEntity(id) != null) {
                level.removeEntity(id, Entity.RemovalReason.DISCARDED);
            }
        }
    }

    private void tickLevel(ClientLevel level) {
        try {
            level.tickEntities();
            level.tick(() -> true);
            level.update();
        } catch (RuntimeException failure) {
            LOGGER.warn("Unable to tick resident level {}", level.dimension().identifier(), failure);
        }
    }

    private void acknowledge() {
        if (unacknowledged.isEmpty()) {
            return;
        }
        int hint = Math.max(1, Math.min(TravelMessage.MAX_CHUNKS_PER_TICK_HINT, Math.round(chunkRate.getDesiredChunksPerTick())));
        for (int handle : unacknowledged) {
            int sequence = decoder.lastSequence(handle);
            if (sequence >= 0 && handles.containsKey(handle)) {
                sender.accept(new TravelMessage.RemoteViewAck(handle, sequence, hint));
            }
        }
        unacknowledged.clear();
    }

    private ResidentLevel reusable(TravelMessage.RemoteLevelOpen open) {
        ClientLevel active = activeLevel();
        ResidentLevel best = null;
        for (ResidentLevel resident : levels) {
            if (resident == returning || resident.bound() || resident.level() == active || resident.level() == crossingSource || !resident.overlaps(open)) {
                continue;
            }
            if (best == null || resident.used() > best.used()) {
                best = resident;
            }
        }
        return best;
    }

    private ResidentLevel find(ClientLevel level) {
        for (ResidentLevel resident : levels) {
            if (resident.level() == level) {
                return resident;
            }
        }
        return null;
    }

    private void unbind(ResidentLevel resident) {
        handles.remove(resident.handle());
        decoder.forget(resident.handle());
        unacknowledged.remove(resident.handle());
        reopening.remove(resident.handle());
        resident.unbind(++clock);
    }

    private void enforceBudget() {
        long total = bytes();
        long available = Math.max(0L, budgetBytes - otherMemory.getAsLong());
        ClientLevel active = activeLevel();
        while (total > available) {
            ResidentLevel oldest = null;
            for (ResidentLevel resident : levels) {
                if (resident == returning || resident.bound() || resident.level() == active || resident.level() == crossingSource) {
                    continue;
                }
                if (oldest == null || resident.used() < oldest.used()) {
                    oldest = resident;
                }
            }
            if (oldest == null) {
                return;
            }
            total -= oldest.bytes();
            levels.remove(oldest);
            forget(oldest.level());
        }
    }

    private void forget(ClientLevel level) {
        particles.forget(level);
        ClientWorldLoader.forget(level);
        ResidentLevel.discardEntities(level);
    }

    private record Routing(ClientLevel active) {
    }
}
