package art.arcane.wormholes.modded;

import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.GravityLedger;
import art.arcane.optics.gravity.GravityHolder;
import art.arcane.optics.gravity.GravityHooks;
import art.arcane.optics.gravity.GravityTestBase;
import net.minecraft.world.entity.Entity;

import static org.mockito.Mockito.when;

public abstract class MinecraftTestBase extends GravityTestBase {
    protected static <T extends Entity> T worldGravity(T entity) {
        if (entity instanceof GravityHolder holder) {
            when(holder.opticsGravity()).thenReturn(GravityFrame.WORLD);
            when(holder.opticsGravityLedger()).thenReturn(GravityLedger.EMPTY);
            when(holder.opticsGravityEase()).thenReturn(GravityHooks.SETTLED);
        }
        return entity;
    }
}
