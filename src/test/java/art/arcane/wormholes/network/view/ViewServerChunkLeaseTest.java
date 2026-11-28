package art.arcane.wormholes.network.view;

import art.arcane.optics.math.BlockBox;

import art.arcane.wormholes.chunk.BukkitChunkLeaseProvider;
import art.arcane.optics.plate.ChunkLease;
import art.arcane.optics.plate.ChunkLeasePlatform;
import art.arcane.optics.plate.ChunkLeaseRegistry;
import art.arcane.optics.spi.OpticsScheduler;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ViewServerChunkLeaseTest {
    private static final UUID WORLD_ID = UUID.fromString("40000000-0000-0000-0000-000000000001");
    private static final World WORLD = world();

    @AfterEach
    void tearDown() {
        BukkitChunkLeaseProvider.shutdown();
    }

    @Test
    void viewCloseDoesNotRemoveTicketRetainedByArrival() {
        ManualPlatform platform = new ManualPlatform();
        ChunkLeaseRegistry<World> registry = new ChunkLeaseRegistry<>(
            platform,
            platform,
            new ChunkLeaseRegistry.Options(0L, 0L, 3)
        );
        BukkitChunkLeaseProvider.install(registry);
        ChunkLease arrival = registry.retain(WORLD, WORLD_ID, 4, -7);
        BlockBox box = BlockBox.spanning(64, 0, -112, 64, 15, -112);
        ViewServer.TicketLease view = new ViewServer.TicketLease(UUID.randomUUID(), WORLD, box, true,
            (world, chunkX, chunkZ) -> CompletableFuture.completedFuture(Boolean.valueOf(true)));

        view.close();

        assertEquals(1, platform.addCalls);
        assertEquals(0, platform.removeCalls);
        assertTrue(arrival.ready().join());

        arrival.close();
        platform.runAllScheduled();
        assertEquals(1, platform.removeCalls);
    }

    @Test
    void aLazyLeaseRetainsOnlyTheColumnsItIsAskedFor() {
        ManualPlatform platform = new ManualPlatform();
        ChunkLeaseRegistry<World> registry = new ChunkLeaseRegistry<>(
            platform,
            platform,
            new ChunkLeaseRegistry.Options(0L, 0L, 3)
        );
        BukkitChunkLeaseProvider.install(registry);
        BlockBox box = BlockBox.spanning(0, 0, 0, 63, 15, 63);
        ViewServer.TicketLease view = new ViewServer.TicketLease(UUID.randomUUID(), WORLD, box, false,
            (world, chunkX, chunkZ) -> CompletableFuture.completedFuture(Boolean.valueOf(true)));

        assertEquals(0, platform.addCalls);
        view.hold(0, 0);
        view.hold(0, 0);
        view.hold(3, 2);
        view.hold(40, 40);
        assertEquals(2, platform.addCalls);

        view.close();
        platform.runAllScheduled();
        assertEquals(2, platform.removeCalls);
    }

    @Test
    void anEagerLeaseSkipsColumnsThatAreNotGenerated() {
        ManualPlatform platform = new ManualPlatform();
        ChunkLeaseRegistry<World> registry = new ChunkLeaseRegistry<>(
            platform,
            platform,
            new ChunkLeaseRegistry.Options(0L, 0L, 3)
        );
        BukkitChunkLeaseProvider.install(registry);
        BlockBox box = BlockBox.spanning(0, 0, 0, 63, 15, 63);

        ViewServer.TicketLease view = new ViewServer.TicketLease(UUID.randomUUID(), WORLD, box, true,
            (world, chunkX, chunkZ) -> CompletableFuture.completedFuture(Boolean.valueOf(chunkX == 0)));

        assertEquals(4, platform.addCalls);
        view.close();
        platform.runAllScheduled();
        assertEquals(4, platform.removeCalls);
    }

    @Test
    void aClosedLeaseIgnoresAColumnReportedGeneratedAfterwards() {
        ManualPlatform platform = new ManualPlatform();
        ChunkLeaseRegistry<World> registry = new ChunkLeaseRegistry<>(
            platform,
            platform,
            new ChunkLeaseRegistry.Options(0L, 0L, 3)
        );
        BukkitChunkLeaseProvider.install(registry);
        BlockBox box = BlockBox.spanning(0, 0, 0, 15, 15, 15);
        CompletableFuture<Boolean> presence = new CompletableFuture<Boolean>();
        ViewServer.TicketLease view = new ViewServer.TicketLease(UUID.randomUUID(), WORLD, box, true,
            (world, chunkX, chunkZ) -> presence);

        view.close();
        presence.complete(Boolean.TRUE);
        view.hold(0, 0);

        assertEquals(0, platform.addCalls);
    }

    private static World world() {
        return (World) Proxy.newProxyInstance(
            World.class.getClassLoader(),
            new Class<?>[]{World.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "getUID" -> WORLD_ID;
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == arguments[0];
                case "toString" -> "ViewServerTestWorld";
                default -> throw new UnsupportedOperationException(method.getName());
            }
        );
    }

    private static final class ManualPlatform implements ChunkLeasePlatform<World>, OpticsScheduler<Player, World> {
        private final Queue<Runnable> scheduled = new ArrayDeque<>();
        private int addCalls;
        private int removeCalls;

        @Override
        public CompletionStage<Boolean> add(World world, int chunkX, int chunkZ) {
            addCalls++;
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public CompletionStage<Boolean> remove(World world, int chunkX, int chunkZ) {
            removeCalls++;
            return CompletableFuture.completedFuture(true);
        }

        @Override
        public boolean schedule(Runnable command, long delayMillis) {
            return scheduled.offer(command);
        }

        @Override
        public void reportFailure(Throwable error) {
        }

        @Override
        public boolean runForObserver(Player observer, Runnable task) {
            throw new AssertionError("chunk leases never run observer tasks");
        }

        @Override
        public boolean runForRegion(World world, int chunkX, int chunkZ, Runnable task) {
            throw new AssertionError("chunk leases never run region tasks");
        }

        @Override
        public Executor compute() {
            throw new AssertionError("chunk leases never use the compute executor");
        }

        @Override
        public long tick() {
            return 0L;
        }

        private void runAllScheduled() {
            while (!scheduled.isEmpty()) {
                scheduled.remove().run();
            }
        }
    }
}
