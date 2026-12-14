package art.arcane.wormholes.modded.client;

import art.arcane.optics.frame.Similarity;
import art.arcane.optics.interaction.ViewPick;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.ViewStreamMessage.PortalAffine;
import art.arcane.optics.transform.Quaternion;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.clientview.PortalPick;
import art.arcane.wormholes.network.client.TravelMessage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class MovingPortalPickTest extends MinecraftTestBase {
    private static final PortalPose ENTRY = new PortalPose(new Vec3d(30, 70, 8), Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, 90), 3, 3);
    private static final PortalPose EXIT = new PortalPose(new Vec3d(120, 70, 45), Quaternion.axisAngleDegrees(Vec3d.UNIT_X, -90), 3, 3);
    private static final BlockPos TARGET = new BlockPos(120, 68, 45);
    private final Player actor = mock(Player.class);
    private final Level local = mock(Level.class);
    private final Level remote = mock(Level.class);
    private final TravelMessage.TravelBegin route = mock(TravelMessage.TravelBegin.class);

    @Before
    public void world() {
        var world = mock(TravelMessage.TravelWorld.class);
        when(route.world()).thenReturn(world);
        when(world.dimension()).thenReturn(Level.NETHER.identifier().toString());
        when(route.sourcePortal()).thenReturn(UUID.randomUUID());
        when(route.sourceWorld()).thenReturn(Level.OVERWORLD.identifier().toString());
        when(route.sourceGeometry()).thenReturn(ClientViewHarness.geometry());
        when(route.sourceToDestination()).thenReturn(Similarity.IDENTITY);
        when(actor.level()).thenReturn(local);
        when(local.dimension()).thenReturn(Level.OVERWORLD);
        when(remote.dimension()).thenReturn(Level.NETHER);
        when(actor.blockInteractionRange()).thenReturn(5.0);
        when(actor.getEyePosition()).thenReturn(new Vec3(32, 70, 8));
        when(actor.getLookAngle()).thenReturn(new Vec3(-1, 0, 0));
        for (Level level : List.of(local, remote)) {
            when(level.hasChunksAt(any(BlockPos.class), any(BlockPos.class))).thenReturn(true);
        }
        when(local.clip(any())).thenReturn(BlockHitResult.miss(Vec3.ZERO, Direction.NORTH, BlockPos.ZERO));
        when(remote.clip(any())).thenReturn(new BlockHitResult(new Vec3(120, 68.1, 45), Direction.UP, TARGET, false));
    }

    private PortalAffine sample(double scale) {
        return new PortalAffine(1, 1, ENTRY.affine(), ENTRY.toward(EXIT, scale), ShapeDescriptor.FULL);
    }

    private PortalPick.Aim pick(PortalAffine sample) {
        return PortalPick.aim(actor, List.of(route), arm -> remote, List.of(), ClipContext.Fluid.NONE, arm -> sample);
    }

    @Test
    public void twoRotatedEndsMapTheRemainingReachIntoTheOtherDimension() {
        assertFalse(pick(null).captured());
        var aim = pick(sample(1));
        assertEquals(ViewPick.Outcome.HIT, aim.outcome());
        assertEquals(TARGET, ((BlockHitResult) aim.target().hit()).getBlockPos());
        assertEquals(0, aim.target().entry().distance(ENTRY.center()), 1e-8);
        var ray = org.mockito.ArgumentCaptor.forClass(ClipContext.class);
        verify(remote).clip(ray.capture());
        assertEquals(0, ray.getValue().getFrom().distanceTo(new Vec3(120, 70, 45)), 1e-6);
        assertEquals(0, ray.getValue().getTo().distanceTo(new Vec3(120, 67, 45)), 1e-6);
    }

    @Test
    public void downscaledReachCannotUseTheFullLocalRangeAfterCrossing() {
        assertEquals(ViewPick.Outcome.EMPTY, pick(sample(.5)).outcome());
        assertEquals(ViewPick.Outcome.HIT, pick(sample(2)).outcome());
    }

    @Test
    public void closerSourceObstacleWinsBeforeTheDestinationIsTouched() {
        when(local.clip(any())).thenReturn(new BlockHitResult(new Vec3(31, 70, 8), Direction.EAST, new BlockPos(31, 70, 8), false));
        assertFalse(pick(sample(1)).captured());
        verify(remote, never()).clip(any());
    }

    @Test
    public void missingRemoteChunkCapturesTheClickWithoutEditingBehindTheSource() {
        when(remote.hasChunksAt(any(BlockPos.class), any(BlockPos.class))).thenReturn(false);
        var aim = pick(sample(1));
        assertEquals(ViewPick.Outcome.UNAVAILABLE, aim.outcome());
        assertTrue(aim.captured());
        assertNull(aim.target());
        verify(remote, never()).clip(any());
    }

    @Test
    public void nearerMovedReadOnlyOpeningBlocksAnArmedLink() {
        var barrier = ViewPick.Opening.<TravelMessage.TravelBegin>readOnly(UUID.randomUUID(), 1, ClientViewHarness.geometry());
        var near = new PortalPose(new Vec3d(31, 70, 8), ENTRY.rotation(), 2, 2);
        var mask = new PortalAffine(2, 1, near.affine(), near.toward(EXIT, 1), ShapeDescriptor.FULL);
        var aim = PortalPick.aim(actor, List.of(route), arm -> remote, List.of(barrier.withAffine(mask)), ClipContext.Fluid.NONE, arm -> sample(1));
        assertEquals(ViewPick.Outcome.READ_ONLY, aim.outcome());
        verify(remote, never()).clip(any());
    }
}
