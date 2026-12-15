package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.PreparedChunkColumns;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.network.client.ArrivalMessage;
import art.arcane.wormholes.network.client.TravelMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.junit.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReferenceArray;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class PreparedTerrainBuildTest extends MinecraftTestBase {
    @Test
    public void retriesCancelledSectionsAndRepositionsAfterRendererReplacement() throws Exception {
        var game = mock(Minecraft.class);
        var field = Minecraft.class.getField("gameRenderer");
        field.setAccessible(true);
        field.set(game, mock(GameRenderer.class));
        var level = mock(ClientLevel.class);
        var world = mock(ClientWorldLoader.WorldRenderer.class);
        var renderer = mock(LevelRenderer.class);
        var dispatcher = mock(SectionRenderDispatcher.class);
        var view = mock(ViewArea.class);
        var next = mock(ViewArea.class);
        var cache = mock(ClientChunkCache.class, withSettings().extraInterfaces(PreparedChunkColumns.class));
        var column = mock(LevelChunk.class);
        var air = mock(LevelChunkSection.class);
        var blocks = mock(LevelChunkSection.class);
        var landing = SectionPos.of(-2, 5, 1);
        when(air.hasOnlyAir()).thenReturn(true);
        when(level.getChunkSource()).thenReturn(cache);
        when(((PreparedChunkColumns) cache).wormholes$columns()).thenReturn(new AtomicReferenceArray<>(new LevelChunk[]{null, column}));
        when(column.getPos()).thenReturn(new ChunkPos(-2, 1));
        when(column.getSections()).thenReturn(new LevelChunkSection[]{air, blocks});
        when(level.getSectionYFromSectionIndex(1)).thenReturn(5);
        when(world.renderer()).thenReturn(renderer);
        when(renderer.viewArea()).thenReturn(view);
        when(renderer.sectionRenderDispatcher()).thenReturn(dispatcher);
        when(dispatcher.isQueueEmpty()).thenReturn(true);
        when(dispatcher.getFreeBufferCount()).thenReturn(4);
        var slot = mock(RenderSection.class);
        when(slot.getSectionNode()).thenReturn(landing.asLong());
        when(slot.getSectionMesh()).thenReturn(CompiledSectionMesh.UNCOMPILED);
        when(view.getRenderSectionAt(landing.origin())).thenReturn(slot);
        when(next.getRenderSectionAt(landing.origin())).thenReturn(slot);
        TravelMessage.TravelWorld descriptor = new TravelMessage.TravelWorld("minecraft:overworld", "minecraft:overworld",
            1L, false, false, 63, -64, 384);
        var pose = new TravelMessage.TravelPose(-18.5, 82, 20, 90, 0);
        var snapshot = new ArrivalMessage.Prepare(UUID.randomUUID(), 1L, UUID.randomUUID(), descriptor,
            pose, 2, "0".repeat(64), 0L, 0L, 0F, 0F, 100);
        try (var singleton = mockStatic(Minecraft.class);
             var loader = mockStatic(ClientWorldLoader.class);
             var vanilla = mockStatic(WormholesRenderers.class);
             var regions = mockConstruction(RenderRegionCache.class)) {
            singleton.when(Minecraft::getInstance).thenReturn(game);
            loader.when(() -> ClientWorldLoader.worldRenderer(level)).thenReturn(world);
            loader.when(() -> ClientWorldLoader.compiling(any(), anyBoolean())).thenCallRealMethod();
            var prepared = new PreparedTerrainRenderer(level, snapshot);
            assertFalse(prepared.ready());
            prepared.prepare();
            verify(slot).compileAsync(any());
            when(slot.hasCompileTaskScheduled()).thenReturn(true);
            prepared.prepare();
            verify(slot).compileAsync(any());
            assertFalse(prepared.ready());
            when(slot.hasCompileTaskScheduled()).thenReturn(false);
            prepared.prepare();
            verify(slot, times(2)).compileAsync(any());
            when(slot.getSectionMesh()).thenReturn(CompiledSectionMesh.EMPTY);
            prepared.prepare();
            assertTrue(prepared.ready());
            when(renderer.viewArea()).thenReturn(next);
            when(slot.getSectionMesh()).thenReturn(CompiledSectionMesh.UNCOMPILED);
            assertFalse(prepared.ready());
            prepared.prepare();
            verify(next).repositionCamera(landing);
            verify(slot, times(3)).compileAsync(any());
            assertFalse(prepared.ready());
        }
    }
}
