package art.arcane.wormholes.network.view;

import art.arcane.optics.frame.Frame;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.frame.ViewWindow;
import art.arcane.optics.math.BlockBox;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.volume.ApertureSlab;
import art.arcane.wormholes.network.WireMessage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ViewSideTest {
    @Test
    void cellsTheScanSamplesLandOnTheExitSideSeenFromTheEye() {
        Vec3d localOrigin = new Vec3d(10.5D, 70.0D, -3.5D);
        Vec3d remoteOrigin = new Vec3d(-200.5D, 40.0D, 900.5D);
        Box aperture = new Box(9.0D, 12.0D, 68.0D, 72.0D, -4.0D, -3.0D);
        for (Face localNormal : Face.values()) {
            for (Face remoteNormal : Face.values()) {
                for (Frame remoteFrame : new Frame[]{Frame.canonical(remoteNormal), Frame.canonical(remoteNormal).rotateClockwise()}) {
                    Frame localFrame = Frame.canonical(localNormal);
                    for (boolean eyeFrontSide : new boolean[]{true, false}) {
                        ApertureSlab slab = ApertureSlab.of(aperture, localFrame,
                            ApertureSlab.plane(localFrame, localOrigin.x(), localOrigin.y(), localOrigin.z()), eyeFrontSide, 24.0D, 0.0D);
                        int axis = slab.normalAxis();
                        int[] cell = {(int) Math.floor(localOrigin.x()), (int) Math.floor(localOrigin.y()), (int) Math.floor(localOrigin.z())};
                        cell[axis] = (slab.normalMin() + slab.normalMax()) / 2;
                        OpticTransform toward = ViewWindow.between(localOrigin, localFrame, remoteOrigin, remoteFrame, eyeFrontSide, 0.0D).toward();
                        Vec3d remote = toward.point(new Vec3d(cell[0] + 0.5D, cell[1] + 0.5D, cell[2] + 0.5D));
                        boolean remoteFront = ApertureSlab.side(remoteFrame, remoteOrigin.x(), remoteOrigin.y(), remoteOrigin.z(),
                            remote.x(), remote.y(), remote.z());
                        assertEquals(remoteFront ? ViewSide.FRONT : ViewSide.BACK, ViewSide.seenFrom(eyeFrontSide),
                            localNormal + " -> " + remoteFrame.getNormal() + " eyeFront=" + eyeFrontSide);
                    }
                }
            }
        }
    }

    @Test
    void sidesUnionAndDecodeSafely() {
        assertEquals(ViewSide.BOTH, ViewSide.FRONT.union(ViewSide.BACK));
        assertEquals(ViewSide.BACK, ViewSide.BACK.union(ViewSide.BACK));
        assertTrue(ViewSide.BOTH.covers(ViewSide.FRONT));
        assertEquals(ViewSide.BOTH, ViewSide.ofCode(9));
        for (ViewSide side : ViewSide.values()) {
            assertEquals(side, ViewSide.ofCode(side.code()));
        }
    }

    @Test
    void clipKeepsTheRequestedHalfSpacePlusAMarginForEveryOrientation() {
        Box area = new Box(10.0D, 13.0D, 64.0D, 68.0D, 20.0D, 21.0D);
        Box flat = new Box(10.0D, 13.0D, 64.0D, 65.0D, 20.0D, 24.0D);
        Box wall = new Box(20.0D, 21.0D, 64.0D, 68.0D, 10.0D, 13.0D);
        for (Face normal : Face.values()) {
            Box aperture = normal.axisIndex() == 2 ? area : normal.axisIndex() == 1 ? flat : wall;
            BlockBox full = ViewCaptureBounds.compute(aperture, normal, new ViewCaptureBounds.Options(64, 48, 0.0D, -64, 320));
            assertEquals(full, ViewCaptureBounds.clip(full, aperture, normal, ViewSide.BOTH, 4));
            int axis = normal.axisIndex();
            int planeMin = (int) Math.floor(aperture.min(axis));
            int planeMax = (int) Math.floor(aperture.max(axis));
            BlockBox front = ViewCaptureBounds.clip(full, aperture, normal, ViewSide.FRONT, 4);
            BlockBox back = ViewCaptureBounds.clip(full, aperture, normal, ViewSide.BACK, 4);
            int[] fullMin = mins(full);
            int[] fullMax = maxes(full);
            int[] frontMin = mins(front);
            int[] frontMax = maxes(front);
            int[] backMin = mins(back);
            int[] backMax = maxes(back);
            if (normal.sign() > 0) {
                assertEquals(planeMin - 4, frontMin[axis], normal.name());
                assertEquals(fullMax[axis], frontMax[axis], normal.name());
                assertEquals(fullMin[axis], backMin[axis], normal.name());
                assertEquals(planeMax + 4, backMax[axis], normal.name());
            } else {
                assertEquals(fullMin[axis], frontMin[axis], normal.name());
                assertEquals(planeMax + 4, frontMax[axis], normal.name());
                assertEquals(planeMin - 4, backMin[axis], normal.name());
                assertEquals(fullMax[axis], backMax[axis], normal.name());
            }
            for (int other = 0; other < 3; other++) {
                if (other != axis) {
                    assertEquals(fullMin[other], frontMin[other]);
                    assertEquals(fullMax[other], backMax[other]);
                }
            }
            assertTrue(front.cells() < full.cells() * 0.6D && back.cells() < full.cells() * 0.6D, normal.name());
            Vec3d frontPoint = new Vec3d(aperture.min(0) + normal.x() * 30.0D, aperture.min(1) + normal.y() * 30.0D,
                aperture.min(2) + normal.z() * 30.0D);
            assertTrue(front.contains((int) Math.floor(frontPoint.x()), (int) Math.floor(frontPoint.y()), (int) Math.floor(frontPoint.z())),
                normal.name());
        }
    }

    @Test
    void reachScalesDepthButNeverBelowSixteenBlocks() {
        assertEquals(64, ViewCaptureBounds.scaledReach(64, WireMessage.ViewDemand.FULL_REACH));
        assertEquals(51, ViewCaptureBounds.scaledReach(64, 204));
        assertEquals(16, ViewCaptureBounds.scaledReach(64, 1));
        assertEquals(8, ViewCaptureBounds.scaledReach(8, 1));
    }

    private static int[] mins(BlockBox box) {
        return new int[]{box.minX(), box.minY(), box.minZ()};
    }

    private static int[] maxes(BlockBox box) {
        return new int[]{box.maxX(), box.maxY(), box.maxZ()};
    }
}
