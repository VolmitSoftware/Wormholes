package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.world.ClientWorldLoader;
import art.arcane.wormholes.modded.client.world.PreparedTerrainRenderer;
import art.arcane.wormholes.modded.mixin.client.ArrivalLevelAccess;
import art.arcane.wormholes.modded.mixin.client.PreparedPacketAccess;
import art.arcane.wormholes.network.client.ArrivalChunkBuffer;
import art.arcane.wormholes.network.client.ArrivalMessage;
import art.arcane.wormholes.network.client.TravelMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.UUID;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class PreparedArrivalIdleTest extends MinecraftTestBase {
    @Test
    public void settledTerrainSleepsUntilAReloadAndStillChecksMemory() throws Exception {
        var game = mock(Minecraft.class);
        var connection = mock(ClientPacketListener.class, withSettings().extraInterfaces(PreparedPacketAccess.class));
        var level = mock(ClientLevel.class, withSettings().extraInterfaces(ArrivalLevelAccess.class));
        var cache = mock(ClientChunkCache.class, withSettings().extraInterfaces(PreparedChunkColumns.class));
        var light = mock(LevelLightEngine.class);
        when(game.getConnection()).thenReturn(connection);
        when(level.getChunkSource()).thenReturn(cache);
        when(cache.getLightEngine()).thenReturn(light);
        when(((ArrivalLevelAccess) level).wormholes$pendingLight()).thenReturn(new ArrayDeque<>());
        var messages = new ArrayList<ArrivalMessage>();
        var arrivals = new ClientArrivalPreparation(messages::add, 512L << 20);
        var world = new TravelMessage.TravelWorld("minecraft:overworld", "minecraft:overworld", 0L, false, false, 63, -64, 384);
        var landing = new TravelMessage.TravelPose(8.5, 64, 8.5, 0F, 0F);
        var prepare = new ArrivalMessage.Prepare(UUID.randomUUID(), 1L, UUID.randomUUID(), world,
            landing, 1, "0".repeat(64), 0L, 0L, 0F, 0F, 100);
        try (var singleton = mockStatic(Minecraft.class);
             var loader = mockStatic(ClientWorldLoader.class);
             var renderers = mockConstruction(PreparedTerrainRenderer.class)) {
            singleton.when(Minecraft::getInstance).thenReturn(game);
            loader.when(() -> ClientWorldLoader.withWorldRenderer(eq(level), any(Runnable.class))).thenAnswer(call -> {
                call.<Runnable>getArgument(1).run();
                return null;
            });
            var active = ClientArrivalPreparation.class.getDeclaredField("stage");
            active.setAccessible(true);
            var constructor = active.getType().getDeclaredConstructor(ClientArrivalPreparation.class, ArrivalMessage.Prepare.class, ClientLevel.class);
            constructor.setAccessible(true);
            var stage = constructor.newInstance(arrivals, prepare, level);
            active.set(arrivals, stage);
            var bufferField = stage.getClass().getDeclaredField("buffer");
            bufferField.setAccessible(true);
            var buffer = (ArrivalChunkBuffer) bufferField.get(stage);
            for (int z = -1; z <= 1; z++) {
                for (int x = -1; x <= 1; x++) {
                    buffer.accept(new ArrivalMessage.Chunk(prepare.token(), 1, x, z, 0, 1, 1, new byte[]{1}));
                }
            }
            var renderer = renderers.constructed().getFirst();
            when(renderer.ready()).thenReturn(true);
            for (int tick = 0; tick < 40; tick++) {
                arrivals.tick();
            }
            assertEquals(ArrivalMessage.Readiness.RENDER, arrivals.diagnostics().readiness());
            assertEquals(2, messages.size());
            verify(renderer).prepare();
            verify(level).pollLightUpdates();
            verify((PreparedChunkColumns) cache, atMost(2)).wormholes$columns();

            when(renderer.ready()).thenReturn(false);
            arrivals.tick();
            verify(renderer, times(2)).prepare();
            when(renderer.ready()).thenReturn(true);
            arrivals.tick();
            verify(renderer, times(2)).prepare();
            assertEquals(2, messages.size());

            when(light.hasLightWork()).thenReturn(true, false);
            arrivals.tick();
            verify(renderer, times(3)).prepare();
            verify(level, times(3)).pollLightUpdates();
            assertEquals(2, messages.size());

            arrivals.otherMemory(() -> 512L << 20);
            arrivals.tick();
            assertNull(arrivals.diagnostics().token());
            assertEquals(ArrivalMessage.Readiness.REJECTED, ((ArrivalMessage.Ready) messages.getLast()).readiness());
            loader.verify(() -> ClientWorldLoader.forget(level));
        }
    }
}
