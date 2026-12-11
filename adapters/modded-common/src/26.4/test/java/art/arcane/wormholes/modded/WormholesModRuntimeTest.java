package art.arcane.wormholes.modded;

import art.arcane.wormholes.config.WormholesSettings;
import art.arcane.wormholes.menu.MenuCapability;
import art.arcane.wormholes.menu.MenuService;
import art.arcane.wormholes.menu.protocol.MenuClientMessage;
import art.arcane.wormholes.menu.protocol.MenuCodec;
import art.arcane.wormholes.menu.protocol.MenuProtocolException;
import art.arcane.wormholes.modded.mixin.ServerConnectionAccess;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.ParseBox;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.PermissionProviderCheck;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.WorldData;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class WormholesModRuntimeTest extends MinecraftTestBase {
    @Rule
    public TemporaryFolder directory = new TemporaryFolder();

    @Test
    public void commandTreeWithdrawsAfterStopAndReturnsAfterRestart() throws Exception {
        MinecraftServer server = server();
        WormholesModRuntime runtime = new WormholesModRuntime();
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        CommandSourceStack source = mock(CommandSourceStack.class);
        runtime.start(server);
        try {
            runtime.registerCommands(dispatcher);
            for (String name : List.of("wormholes", "wh", "wormhole")) {
                assertEquals(1, dispatcher.execute(name + " status", source));
            }
            runtime.stop();
            for (String name : List.of("wormholes", "wh", "wormhole")) {
                assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(name + " status", source));
            }
            runtime.start(server);
            for (String name : List.of("wormholes", "wh", "wormhole")) {
                assertEquals(1, dispatcher.execute(name + " status", source));
            }
        } finally {
            runtime.stop();
        }
    }

    @Test
    public void commandTreeConvertsToTheServerParseAndSuggestionTrees() {
        MinecraftServer server = server();
        WormholesModRuntime runtime = new WormholesModRuntime();
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        runtime.start(server);
        try {
            runtime.registerCommands(dispatcher);
            Set<CommandNode<CommandSourceStack>> visited = Collections.newSetFromMap(new IdentityHashMap<>());
            int checked = 0;
            for (CommandNode<CommandSourceStack> command : dispatcher.getRoot().getChildren()) {
                checked += requirementsConvert(command, visited);
            }
            assertTrue(checked > 20);
            assertNotNull(ParseBox.fromFullTree(dispatcher));
            assertNotNull(SuggestionBox.fromFullTree(dispatcher));
        } finally {
            runtime.stop();
        }
    }

    private static int requirementsConvert(CommandNode<CommandSourceStack> node, Set<CommandNode<CommandSourceStack>> visited) {
        if (!visited.add(node)) {
            return 0;
        }
        Predicate<CommandSourceStack> requirement = node.getRequirement();
        assertTrue(node.getName(), requirement == Commands.literal("open").getRequirement()
            || requirement instanceof PermissionProviderCheck<?> check
            && (check.test() instanceof PermissionCheck.AlwaysPass || check.test() instanceof PermissionCheck.Require));
        int checked = 1;
        for (CommandNode<CommandSourceStack> child : node.getChildren()) {
            checked += requirementsConvert(child, visited);
        }
        return checked;
    }

    @Test
    public void menuServiceLivesForOneRuntimeStart() {
        MinecraftServer server = server();
        WormholesModRuntime runtime = new WormholesModRuntime();
        runtime.start(server);
        MenuService first = runtime.menus();
        runtime.tick();
        runtime.stop();
        runtime.start(server);
        try {
            assertNotSame(first, runtime.menus());
        } finally {
            runtime.stop();
        }
    }

    @Test
    public void joiningClearsMenuStateLeftByThePreviousConnection() throws MenuProtocolException {
        WormholesModRuntime runtime = new WormholesModRuntime();
        runtime.start(server());
        UUID viewer = UUID.fromString("c1b2c3d4-0000-4000-8000-000000000001");
        ServerPlayer player = mock(ServerPlayer.class);
        when(player.getUUID()).thenReturn(viewer);
        try {
            runtime.menus().receive(viewer, MenuCodec.encodeClient(new MenuClientMessage.Hello(1)));
            assertEquals(Optional.of(new MenuCapability(1)), runtime.menus().capabilities().capability(viewer));

            runtime.playerJoined(player);

            assertEquals(Optional.empty(), runtime.menus().capabilities().capability(viewer));
        } finally {
            runtime.stop();
        }
    }

    @Test
    public void deferredDisconnectKeepsTheNewerConnectionsMenuCapability() throws MenuProtocolException {
        MinecraftServer server = server();
        List<Runnable> deferred = new ArrayList<>();
        doAnswer(invocation -> deferred.add(invocation.getArgument(0, Runnable.class))).when(server).execute(any(Runnable.class));
        WormholesModRuntime runtime = new WormholesModRuntime();
        runtime.start(server);
        UUID viewer = UUID.fromString("c1b2c3d4-0000-4000-8000-000000000002");
        ServerPlayer previous = menuPlayer(viewer);
        ServerPlayer current = menuPlayer(viewer);
        try {
            when(server.isSameThread()).thenReturn(false);
            runtime.playerDisconnected(previous);
            when(server.isSameThread()).thenReturn(true);
            when(server.getPlayerList().getPlayer(viewer)).thenReturn(current);
            runtime.playerJoined(current);
            runtime.menus().receive(viewer, MenuCodec.encodeClient(new MenuClientMessage.Hello(1)));

            for (Runnable task : deferred) {
                task.run();
            }

            assertEquals(1, deferred.size());
            assertEquals(Optional.of(new MenuCapability(1)), runtime.menus().capabilities().capability(viewer));
        } finally {
            runtime.stop();
        }
    }

    @Test
    public void disconnectClearsTheLeavingConnectionsMenuCapability() throws MenuProtocolException {
        WormholesModRuntime runtime = new WormholesModRuntime();
        runtime.start(server());
        UUID viewer = UUID.fromString("c1b2c3d4-0000-4000-8000-000000000003");
        ServerPlayer player = menuPlayer(viewer);
        try {
            runtime.menus().receive(viewer, MenuCodec.encodeClient(new MenuClientMessage.Hello(1)));

            runtime.playerDisconnected(player);

            assertEquals(Optional.empty(), runtime.menus().capabilities().capability(viewer));
        } finally {
            runtime.stop();
        }
    }

    @Test
    public void executesInDueOrderOnServerTicks() {
        MinecraftServer server = server();
        WormholesModRuntime runtime = new WormholesModRuntime();
        runtime.start(server);
        List<Integer> executed = new ArrayList<>();
        runtime.schedule(() -> executed.add(3), 2L);
        runtime.schedule(() -> executed.add(1), 1L);
        runtime.schedule(() -> executed.add(2), 1L);

        runtime.tick();
        assertEquals(List.of(1, 2), executed);
        runtime.tick();
        assertEquals(List.of(1, 2, 3), executed);
        runtime.stop();
    }

    @Test
    public void defersTasksScheduledFromWithinCurrentTick() {
        WormholesModRuntime runtime = new WormholesModRuntime();
        runtime.start(server());
        AtomicInteger calls = new AtomicInteger();
        runtime.schedule(() -> runtime.schedule(calls::incrementAndGet, 0L), 0L);
        runtime.tick();
        assertEquals(0, calls.get());
        runtime.tick();
        assertEquals(1, calls.get());
        runtime.stop();
    }

    @Test
    public void stoppingCancelsPendingTasksAcrossRestart() {
        MinecraftServer server = server();
        WormholesModRuntime runtime = new WormholesModRuntime();
        runtime.start(server);
        AtomicInteger calls = new AtomicInteger();
        assertTrue(runtime.schedule(calls::incrementAndGet, 1L));
        runtime.stop();
        assertFalse(runtime.running());
        runtime.tick();
        assertFalse(runtime.schedule(calls::incrementAndGet, 1L));
        runtime.start(server);
        runtime.tick();
        assertEquals(0, calls.get());
        runtime.stop();
    }

    @Test
    public void refusesWorldOperationsOffServerThread() {
        MinecraftServer server = server();
        WormholesModRuntime runtime = new WormholesModRuntime();
        runtime.start(server);
        when(server.isSameThread()).thenReturn(false);
        assertThrows(IllegalStateException.class, runtime::tick);
        assertThrows(IllegalStateException.class, runtime::leases);
        assertThrows(IllegalStateException.class, runtime::preSend);
        assertThrows(IllegalStateException.class, runtime::menus);
        when(server.isSameThread()).thenReturn(true);
        runtime.stop();
    }

    @Test
    public void acceptsBackgroundSchedulingWithoutRunningThere() throws InterruptedException {
        WormholesModRuntime runtime = new WormholesModRuntime();
        runtime.start(server());
        List<Thread> executingThreads = new ArrayList<>();
        Thread worker = new Thread(() -> runtime.schedule(() -> executingThreads.add(Thread.currentThread()), 1L));
        worker.start();
        worker.join();
        assertTrue(executingThreads.isEmpty());
        runtime.tick();
        assertEquals(List.of(Thread.currentThread()), executingThreads);
        runtime.stop();
    }

    @Test
    public void reloadsWithoutWaitingForGameplayTicks() throws Exception {
        MinecraftServer server = server();
        BlockingQueue<Runnable> serverTasks = new LinkedBlockingQueue<>();
        doAnswer(invocation -> {
            serverTasks.add(invocation.getArgument(0, Runnable.class));
            return null;
        }).when(server).execute(any(Runnable.class));
        WormholesModRuntime runtime = new WormholesModRuntime();
        runtime.start(server);
        try {
            Files.writeString(directory.getRoot().toPath().resolve("config/wormholes/wormholes.toml"),
                "schema = 3\nmetrics = false\n");
            CompletableFuture<WormholesSettings> reload = runtime.configuration().reload();
            Runnable apply = serverTasks.poll(5L, TimeUnit.SECONDS);
            assertNotNull(apply);
            apply.run();
            assertFalse(reload.get(5L, TimeUnit.SECONDS).isMetrics());
        } finally {
            runtime.stop();
        }
    }

    @Test
    public void reloadCommandAcknowledgesBeforeAsyncCompletion() throws Exception {
        MinecraftServer server = server();
        WormholesModRuntime runtime = new WormholesModRuntime();
        runtime.start(server);
        try {
            BlockingQueue<Runnable> serverTasks = new LinkedBlockingQueue<>();
            doAnswer(invocation -> {
                serverTasks.add(invocation.getArgument(0, Runnable.class));
                return null;
            }).when(server).execute(any(Runnable.class));
            CommandSourceStack source = mock(CommandSourceStack.class);
            when(source.permissions()).thenReturn(LevelBasedPermissionSet.OWNER);
            List<String> messages = new ArrayList<>();
            List<Boolean> broadcasts = new ArrayList<>();
            Thread owner = Thread.currentThread();
            doAnswer(invocation -> {
                assertEquals(owner, Thread.currentThread());
                Supplier<Component> message = invocation.getArgument(0);
                messages.add(message.get().getString());
                broadcasts.add(invocation.getArgument(1, Boolean.class));
                return null;
            }).when(source).sendSuccess(any(), anyBoolean());
            CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
            runtime.registerCommands(dispatcher);

            assertEquals(1, dispatcher.execute("wormholes reload", source));
            assertEquals(List.of("Wormholes configuration reload started."), messages);
            assertEquals(List.of(false), broadcasts);

            Runnable applyConfiguration = serverTasks.poll(5L, TimeUnit.SECONDS);
            assertNotNull(applyConfiguration);
            applyConfiguration.run();
            assertEquals(List.of("Wormholes configuration reload started."), messages);

            Runnable applyLocalization = serverTasks.poll(5L, TimeUnit.SECONDS);
            assertNotNull(applyLocalization);
            applyLocalization.run();
            assertEquals(List.of("Wormholes configuration reload started.", "Wormholes configuration reloaded."), messages);
            assertEquals(List.of(false, true), broadcasts);
        } finally {
            runtime.stop();
        }
    }

    @Test
    public void failedStartupReleasesResourcesAndAllowsCorrectedRestart() throws Exception {
        MinecraftServer server = server();
        WormholesModRuntime runtime = new WormholesModRuntime();
        Files.createDirectories(directory.getRoot().toPath().resolve("config/wormholes"));
        Files.writeString(directory.getRoot().toPath().resolve("config/wormholes/wormholes.toml"), "not = [ valid");
        assertThrows(RuntimeException.class, () -> runtime.start(server));
        assertFalse(runtime.running());
        assertFalse(runtime.schedule(() -> { }, 1L));
        Files.writeString(directory.getRoot().toPath().resolve("config/wormholes/wormholes.toml"), "schema = 3\n");
        runtime.start(server);
        assertTrue(runtime.running());
        runtime.stop();
    }

    @Test
    public void eachSingleplayerWorldOpensItsOwnStoreWithinOneSession() {
        Path game = directory.getRoot().toPath();
        Path first = game.resolve("saves/First");
        Path second = game.resolve("saves/Second");
        WormholesModRuntime runtime = new WormholesModRuntime();
        runtime.start(singleplayer(first));
        assertEquals(MinecraftStorePaths.singleplayer(game, first, false), runtime.stores());
        runtime.stop();
        runtime.start(singleplayer(second));
        assertEquals(MinecraftStorePaths.singleplayer(game, second, false), runtime.stores());
        runtime.stop();
        assertTrue(Files.isRegularFile(game.resolve("config/wormholes/wormholes.toml")));
        assertFalse(Files.exists(first.resolve("wormholes/wormholes.toml")));
    }

    @Test
    public void reloadKeepsTheStoreChosenWhenTheWorldOpened() throws Exception {
        Path game = directory.getRoot().toPath();
        Path save = game.resolve("saves/World");
        MinecraftServer server = singleplayer(save);
        BlockingQueue<Runnable> serverTasks = new LinkedBlockingQueue<>();
        doAnswer(invocation -> {
            serverTasks.add(invocation.getArgument(0, Runnable.class));
            return null;
        }).when(server).execute(any(Runnable.class));
        WormholesModRuntime runtime = new WormholesModRuntime();
        runtime.start(server);
        try {
            Files.writeString(game.resolve("config/wormholes/wormholes.toml"),
                "schema = 3\n[main]\nshared-singleplayer-store = true\n");
            CompletableFuture<WormholesSettings> reload = runtime.configuration().reload();
            Runnable apply = serverTasks.poll(5L, TimeUnit.SECONDS);
            assertNotNull(apply);
            apply.run();
            assertTrue(reload.get(5L, TimeUnit.SECONDS).getMain().sharedSingleplayerStore);
            assertEquals(MinecraftStorePaths.singleplayer(game, save, false), runtime.stores());
        } finally {
            runtime.stop();
        }
        runtime.start(server);
        assertEquals(MinecraftStorePaths.singleplayer(game, save, true), runtime.stores());
        runtime.stop();
    }

    private static ServerPlayer menuPlayer(UUID viewer) {
        ServerPlayer player = mock(ServerPlayer.class);
        player.connection = mock(ServerGamePacketListenerImpl.class, withSettings().extraInterfaces(ServerConnectionAccess.class));
        when(((ServerConnectionAccess) player.connection).wormholesConnection()).thenReturn(mock(Connection.class));
        when(player.getUUID()).thenReturn(viewer);
        return player;
    }

    private MinecraftServer singleplayer(Path save) {
        MinecraftServer server = server();
        when(server.isDedicatedServer()).thenReturn(false);
        when(server.getWorldPath(LevelResource.ROOT)).thenReturn(save.resolve("."));
        return server;
    }

    private MinecraftServer server() {
        MinecraftServer server = mock(MinecraftServer.class);
        when(server.isDedicatedServer()).thenReturn(true);
        PlayerList players = mock(PlayerList.class);
        when(players.getPlayers()).thenReturn(List.of());
        when(server.getPlayerList()).thenReturn(players);
        when(server.getRecipeManager()).thenReturn(mock(RecipeManager.class));
        when(server.getWorldData()).thenReturn(mock(WorldData.class));
        when(server.getPort()).thenReturn(25565);
        when(server.getAllLevels()).thenReturn(List.of());
        when(server.isSameThread()).thenReturn(true);
        when(server.getServerDirectory()).thenReturn(directory.getRoot().toPath());
        return server;
    }
}
