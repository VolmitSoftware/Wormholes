package art.arcane.wormholes.modded.clientview;

import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.entity.EntitySnapshot;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.junit.Test;

import java.util.UUID;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class MinecraftClientViewObserverTest extends MinecraftTestBase {
    @Test
    public void observerMatchesOnlyItsOwnProjectedId() {
        MinecraftClientViewScene scene = new MinecraftClientViewScene(mock(WormholesModRuntime.class),
            mock(MinecraftClientViewPortalAccess.class));
        MinecraftClientViewPeer observer = mock(MinecraftClientViewPeer.class);
        UUID source = UUID.randomUUID();
        when(observer.id()).thenReturn(source);
        UUID projected = scene.projectedId(source);
        assertNotEquals(source, projected);
        EntitySnapshot self = EntitySnapshot.full(projected, "minecraft:player", 0, 64, 0, 1.8, 0, 0, 1, 0, 0,
            0, 0, 0, true, "", "", "", null, null, EntitySnapshot.EMPTY, EntitySnapshot.EMPTY, 0);
        assertTrue(scene.isObserver(observer, self));
        when(observer.id()).thenReturn(UUID.randomUUID());
        assertFalse(scene.isObserver(observer, self));
    }

    @Test
    public void nestedViewsLeaveTheObserverBodyToTheClient() {
        MinecraftClientViewPortalAccess access = mock(MinecraftClientViewPortalAccess.class);
        MinecraftClientViewScene scene = new MinecraftClientViewScene(mock(WormholesModRuntime.class), access);
        MinecraftClientViewPeer observer = mock(MinecraftClientViewPeer.class);
        ServerPlayer player = mock(ServerPlayer.class);
        ServerLevel world = mock(ServerLevel.class);
        UUID portalId = UUID.randomUUID();
        UUID child = UUID.randomUUID();
        Vec3d eye = new Vec3d(0.0D, 65.6D, 0.0D);
        when(observer.meshDepth()).thenReturn(64);
        when(observer.player()).thenReturn(player);
        when(player.level()).thenReturn(world);
        when(player.getEyePosition()).thenReturn(new Vec3(eye.x(), eye.y(), eye.z()));
        when(access.portal(observer, child)).thenReturn(mock(MinecraftPortal.class));
        OpticTransform transform = OpticTransform.translation(0.0D, 0.0D, -4.0D);
        Vec3d parentEye = transform.inverse().point(eye);
        when(observer.nestedContext(child)).thenReturn(new MinecraftClientViewPeer.NestedContext(portalId, parentEye,
            transform.inverse().point(parentEye), world, transform));
        assertFalse(scene.observerVisible(observer, child));
    }
}
