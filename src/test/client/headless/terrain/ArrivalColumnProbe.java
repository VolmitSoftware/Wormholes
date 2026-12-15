import art.arcane.optics.render.RenderRole;
import art.arcane.wormholes.modded.client.PreparedChunkColumns;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.SharedConstants;
import net.minecraft.core.SectionPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.objenesis.ObjenesisStd;

import static org.mockito.Mockito.*;

/** Exercise the two packaged cache mixins together, including vanilla's double-buffered change sets. */
public final class ArrivalColumnProbe {
    private static final String CACHE = "net.minecraft.client.multiplayer.ClientChunkCache";

    public static void main(String[] args) throws Exception {
        var loader = RendererMixinProbe.transformFamily(CACHE, "client.PreparedChunk", CACHE, CACHE + "$Storage");
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var type = loader.loadClass(CACHE);
        var cache = (PreparedChunkColumns) new ObjenesisStd().newInstance(type);
        var constructor = loader.loadClass(CACHE + "$Storage").getDeclaredConstructor(type, int.class);
        constructor.setAccessible(true);
        var storage = type.getDeclaredField("storage");
        storage.setAccessible(true);
        storage.set(cache, constructor.newInstance(cache, 4));
        var flip = type.getMethod("flipUpdateTrackingSets");
        var loaded = type.getMethod("addedLoadedChunks");
        var empty = type.getMethod("addedEmptySections");
        var filled = type.getMethod("removedEmptySections");
        var first = column(-2);
        var second = column(2);
        try (var modules = mockStatic(WormholesRenderers.class)) {
            if (!cache.wormholes$retainColumn(first)) throw new AssertionError("Failed to retain first column");
            clearInvocations(first);
            cache.wormholes$announceColumns();
            verify(first, never()).getSections();
            flip.invoke(cache);
            if (!cache.wormholes$retainColumn(second)) throw new AssertionError("Failed to retain second column");
            clearInvocations(second);
            cache.wormholes$announceColumns();
            verify(first).getSections();
            verify(second, never()).getSections();
            if (!loaded.invoke(cache).equals(LongSet.of(first.getPos().pack(), second.getPos().pack()))
                || !empty.invoke(cache).equals(LongSet.of(SectionPos.asLong(-2, -4, 1), SectionPos.asLong(2, -4, 1)))
                || !filled.invoke(cache).equals(LongSet.of(SectionPos.asLong(-2, -3, 1), SectionPos.asLong(2, -3, 1)))) {
                throw new AssertionError("Lost arriving columns or section emptiness while merging the buffers");
            }
            var edit = type.getMethod("onSectionEmptinessChanged", int.class, int.class, int.class, boolean.class);
            edit.invoke(cache, 2, -4, 1, false);
            cache.wormholes$announceColumns();
            if (((LongSet) empty.invoke(cache)).contains(SectionPos.asLong(2, -4, 1))
                || !((LongSet) filled.invoke(cache)).contains(SectionPos.asLong(2, -4, 1))) {
                throw new AssertionError("Lost a newer emptiness change while announcing a resident column");
            }
            flip.invoke(cache);
            cache.wormholes$announceColumns();
            verify(first, times(2)).getSections();
            verify(second).getSections();
            flip.invoke(cache);
            modules.when(() -> WormholesRenderers.owns(RenderRole.TERRAIN, WormholesRenderers.SODIUM)).thenReturn(true);
            clearInvocations(first, second);
            cache.wormholes$announceColumns();
            verifyNoInteractions(first, second);
            if (!((LongSet) loaded.invoke(cache)).isEmpty()) throw new AssertionError("Duplicated Sodium column discovery");
        }
        System.out.println("Arrival columns passed pending, mixed, and Sodium terrain checks");
    }

    private static LevelChunk column(int x) {
        LevelChunk chunk = mock(LevelChunk.class);
        when(chunk.getPos()).thenReturn(new ChunkPos(x, 1));
        LevelChunkSection air = mock(LevelChunkSection.class);
        when(air.hasOnlyAir()).thenReturn(true);
        LevelChunkSection solid = mock(LevelChunkSection.class);
        when(chunk.getSections()).thenReturn(new LevelChunkSection[]{air, solid});
        when(chunk.getSectionYFromSectionIndex(0)).thenReturn(-4);
        when(chunk.getSectionYFromSectionIndex(1)).thenReturn(-3);
        return chunk;
    }
}
