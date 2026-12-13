package art.arcane.wormholes.modded;

import art.arcane.optics.plate.ChunkLeasePlatform;
import art.arcane.wormholes.modded.mixin.SeamlessChunkMapAccess;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.TicketStorage;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public final class MinecraftChunkLeasePlatform implements ChunkLeasePlatform<ServerLevel>, AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger("Wormholes");
    private static final TicketType PORTAL_VIEW = new TicketType(TicketType.NO_TIMEOUT,
        TicketType.FLAG_LOADING | TicketType.FLAG_KEEP_DIMENSION_ACTIVE);
    private static final TicketType PORTAL_ARRIVAL = new TicketType(TicketType.NO_TIMEOUT,
        TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE);
    private static final int ARRIVAL_RADIUS = 2;
    private static final int ARRIVAL_TICKING_RADIUS = ARRIVAL_RADIUS - 1;
    private static final int FULL_LEVEL = ChunkLevel.byStatus(ChunkStatus.FULL);

    private final MinecraftServer server;
    private final ChunkLoadRequests<ServerLevel> requests;

    public MinecraftChunkLeasePlatform(WormholesModRuntime runtime) {
        this.server = runtime.server();
        this.requests = new ChunkLoadRequests<>(new Chunks(server));
    }

    public static void holdArrival(ServerLevel world, int chunkX, int chunkZ) {
        world.getChunkSource().addTicketWithRadius(PORTAL_ARRIVAL, new ChunkPos(chunkX, chunkZ), ARRIVAL_RADIUS);
    }

    /** Whether players' own loading tickets already hold every column the arrival ticket at this column keeps ticking. */
    public static boolean arrivalLoadedByPlayers(ServerLevel world, int chunkX, int chunkZ) {
        TicketStorage tickets = world.getChunkSource().getDataStorage().computeIfAbsent(TicketStorage.TYPE);
        for (int dx = -ARRIVAL_TICKING_RADIUS; dx <= ARRIVAL_TICKING_RADIUS; dx++) {
            for (int dz = -ARRIVAL_TICKING_RADIUS; dz <= ARRIVAL_TICKING_RADIUS; dz++) {
                if (!playerLoading(tickets.getTickets(ChunkPos.pack(chunkX + dx, chunkZ + dz)))) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean playerLoading(List<Ticket> tickets) {
        for (int index = 0; index < tickets.size(); index++) {
            if (tickets.get(index).getType() == TicketType.PLAYER_LOADING) {
                return true;
            }
        }
        return false;
    }

    public static void releaseArrival(ServerLevel world, int chunkX, int chunkZ) {
        world.getChunkSource().removeTicketWithRadius(PORTAL_ARRIVAL, new ChunkPos(chunkX, chunkZ), ARRIVAL_RADIUS);
    }

    public void tick() {
        requests.tick();
    }

    @Override
    public CompletionStage<Boolean> add(ServerLevel world, int chunkX, int chunkZ) {
        CompletableFuture<Boolean> ready = new CompletableFuture<>();
        if (server.isSameThread()) {
            requests.request(world, chunkX, chunkZ, ready);
        } else {
            server.execute(() -> requests.request(world, chunkX, chunkZ, ready));
        }
        return ready;
    }

    @Override
    public CompletionStage<Boolean> remove(ServerLevel world, int chunkX, int chunkZ) {
        return CompletableFuture.supplyAsync(() -> {
            requests.cancel(world, chunkX, chunkZ);
            world.getChunkSource().removeTicketWithRadius(PORTAL_VIEW, new ChunkPos(chunkX, chunkZ), 0);
            return true;
        }, server);
    }

    @Override
    public void reportFailure(Throwable error) {
        LOGGER.error("Wormholes chunk lease failed", error);
    }

    @Override
    public void close() {
        requests.close();
    }

    private record Chunks(MinecraftServer server) implements ChunkLoadRequests.Chunks<ServerLevel> {
        @Override
        public void hold(ServerLevel world, int chunkX, int chunkZ) {
            world.getChunkSource().addTicketWithRadius(PORTAL_VIEW, new ChunkPos(chunkX, chunkZ), 0);
        }

        @Override
        public boolean loaded(ServerLevel world, int chunkX, int chunkZ) {
            return world.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
        }

        @Override
        public boolean scheduled(ServerLevel world, int chunkX, int chunkZ) {
            ChunkHolder holder = holder(world, chunkX, chunkZ);
            return holder != null && holder.getTicketLevel() <= FULL_LEVEL;
        }

        @Override
        public boolean present(ServerLevel world) {
            return server.getLevel(world.dimension()) == world;
        }

        @Override
        public CompletionStage<Boolean> load(ChunkLoadRequests.Request<ServerLevel> request) {
            ServerLevel world = request.world();
            int chunkX = request.chunkX();
            int chunkZ = request.chunkZ();
            ServerChunkCache chunks = world.getChunkSource();
            return holder(world, chunkX, chunkZ).scheduleChunkGenerationTask(ChunkStatus.FULL, chunks.chunkMap)
                .thenApplyAsync(result -> finishLoad(request, chunks, result), server);
        }

        @Override
        public void reportFailure(Throwable failure) {
            LOGGER.error("Wormholes chunk lease failed", failure);
        }

        private static boolean finishLoad(ChunkLoadRequests.Request<ServerLevel> request, ServerChunkCache chunks,
                                          ChunkResult<ChunkAccess> result) {
            int chunkX = request.chunkX();
            int chunkZ = request.chunkZ();
            if (result == GenerationChunkHolder.UNLOADED_CHUNK) {
                throw new CancellationException("Portal view chunk load cancelled: " + chunkX + ", " + chunkZ);
            }
            if (!result.isSuccess()) {
                throw new IllegalStateException("Portal view chunk load failed: " + chunkX + ", " + chunkZ + ": " + result.getError());
            }
            if (request.cancelled()) {
                throw new CancellationException("Portal view chunk request released: " + chunkX + ", " + chunkZ);
            }
            if (chunks.getChunkNow(chunkX, chunkZ) == null) {
                throw new IllegalStateException("Portal view chunk did not load: " + chunkX + ", " + chunkZ);
            }
            return true;
        }

        private static ChunkHolder holder(ServerLevel world, int chunkX, int chunkZ) {
            return ((SeamlessChunkMapAccess) world.getChunkSource().chunkMap).wormholesVisibleChunk(ChunkPos.pack(chunkX, chunkZ));
        }
    }
}
