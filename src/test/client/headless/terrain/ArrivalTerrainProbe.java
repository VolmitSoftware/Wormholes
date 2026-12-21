import art.arcane.wormholes.modded.client.world.ArrivalTerrainUpdates;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LevelHeightAccessor;

/** A packaged 26.4.1 arrival hook must see both world edits and player edits on the actual tracker. */
public final class ArrivalTerrainProbe {
    private static final String TARGET = "net.minecraft.client.SectionUpdateTracker";

    public static void main(String[] args) throws Exception {
        var loader = RendererMixinProbe.transformFamily(TARGET, "client.ArrivalTerrainUpdatesMixin", TARGET);
        var type = loader.loadClass(TARGET);
        var tracker = (ArrivalTerrainUpdates) type.getConstructor(LevelHeightAccessor.class, int.class)
            .newInstance(LevelHeightAccessor.create(-64, 384), 2);
        type.getMethod("repositionCamera", SectionPos.class).invoke(tracker, SectionPos.of(-17, 4, 33));
        var dirty = type.getMethod("setDirty", int.class, int.class, int.class, boolean.class);
        var state = type.getMethod("getDirtyState", long.class).invoke(tracker, SectionPos.asLong(-17, 4, 33));
        long initial = tracker.wormholes$terrainRevision();
        for (boolean player : new boolean[]{false, true}) {
            state.getClass().getMethod("setNotDirty").invoke(state);
            dirty.invoke(tracker, -17, 4, 33, player);
            if (!(boolean) state.getClass().getMethod("isDirty").invoke(state)
                || tracker.wormholes$columnUnchanged(-17, 33, initial)
                || !tracker.wormholes$columnUnchanged(-18, 33, initial)
                || tracker.wormholes$terrainRevision() != ++initial) {
                throw new AssertionError("Missed tracker edit, player=" + player);
            }
        }
        long before = initial;
        for (int i = 0; i < 4096; i++) {
            dirty.invoke(tracker, -17 + i * 32, 4, 33 - i * 32, (i & 1) != 0);
        }
        long now = tracker.wormholes$terrainRevision();
        if (now - before != 4096 || tracker.wormholes$columnUnchanged(-17, 33, before)
            || tracker.wormholes$columnUnchanged(-17 + 4095 * 32, 33 - 4095 * 32, now - 1)
            || !tracker.wormholes$columnUnchanged(-17, 33, now) || !tracker.wormholes$columnUnchanged(-18, 33, before)) {
            throw new AssertionError("Incorrect column state after repeated coordinate aliases");
        }
        System.out.println("Arrival terrain tracker passed world and player edits and 4096 column aliases");
    }
}
