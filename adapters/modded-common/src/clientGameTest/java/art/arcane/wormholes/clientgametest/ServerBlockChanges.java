package art.arcane.wormholes.clientgametest;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

/** Sections of the current level the server changed a block in, kept until their rebuild lands. Render thread only. */
public final class ServerBlockChanges {
    private static final LongOpenHashSet SECTIONS = new LongOpenHashSet();
    private static ClientLevel level;

    private ServerBlockChanges() {
    }

    public static void changed(BlockPos block) {
        sections(Minecraft.getInstance().level).add(SectionPos.asLong(block));
    }

    static LongOpenHashSet sections(ClientLevel current) {
        if (current != level) {
            SECTIONS.clear();
            level = current;
        }
        return SECTIONS;
    }
}
