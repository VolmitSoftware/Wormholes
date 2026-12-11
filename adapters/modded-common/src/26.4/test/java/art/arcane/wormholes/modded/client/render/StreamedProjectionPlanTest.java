package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.table.ProjectionTable;
import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class StreamedProjectionPlanTest {
    @Test
    public void rowsFollowDepthAndKeepPlanOrderWithinADepth() {
        StreamedProjectionPlan plan = new StreamedProjectionPlan();
        int first = plan.add(ProjectionTable.NO_PARENT, 0);
        int firstChild = plan.add(first, 1);
        int grandchild = plan.add(firstChild, 2);
        int second = plan.add(ProjectionTable.NO_PARENT, 0);
        int secondChild = plan.add(second, 1);
        plan.assignRows();
        assertEquals(0, plan.row(first));
        assertEquals(1, plan.row(second));
        assertEquals(2, plan.row(firstChild));
        assertEquals(3, plan.row(secondChild));
        assertEquals(4, plan.row(grandchild));
        assertEquals(ProjectionTable.NO_PARENT, plan.parentRow(first));
        assertEquals(plan.row(firstChild), plan.parentRow(grandchild));
        assertEquals(plan.row(second), plan.parentRow(secondChild));
        for (int row = 0; row < plan.size(); row++) {
            assertEquals(row, plan.row(plan.index(row)));
        }
    }

    @Test
    public void everyParentRowPrecedesItsChildrenInLargeRandomPlans() {
        Random random = new Random(0x51AB1EL);
        StreamedProjectionPlan plan = new StreamedProjectionPlan();
        for (int frame = 0; frame < 3; frame++) {
            plan.clear();
            int count = 5000 + frame * 1000;
            for (int index = 0; index < count; index++) {
                int parent = index == 0 || random.nextInt(4) == 0 ? ProjectionTable.NO_PARENT : random.nextInt(index);
                plan.add(parent, parent == ProjectionTable.NO_PARENT ? 0 : plan.depth(parent) + 1);
            }
            plan.assignRows();
            assertEquals(count, plan.size());
            boolean[] seen = new boolean[count];
            int previousDepth = 0;
            for (int row = 0; row < count; row++) {
                int index = plan.index(row);
                assertTrue(!seen[index]);
                seen[index] = true;
                assertTrue(plan.depth(index) >= previousDepth);
                previousDepth = plan.depth(index);
                int parentRow = plan.parentRow(index);
                assertTrue(parentRow == ProjectionTable.NO_PARENT ? plan.depth(index) == 0 : parentRow < row);
            }
        }
    }

    @Test
    public void projectionsOutOfPlanOrderAreRefused() {
        StreamedProjectionPlan plan = new StreamedProjectionPlan();
        int root = plan.add(ProjectionTable.NO_PARENT, 0);
        assertThrows(IllegalArgumentException.class, () -> plan.add(root, 2));
        assertThrows(IllegalArgumentException.class, () -> plan.add(5, 1));
        assertThrows(IllegalArgumentException.class, () -> plan.add(ProjectionTable.NO_PARENT, 1));
        assertThrows(IllegalStateException.class, () -> plan.row(root));
    }

    @Test
    public void clearingStartsAnEmptyPlan() {
        StreamedProjectionPlan plan = new StreamedProjectionPlan();
        plan.add(ProjectionTable.NO_PARENT, 0);
        plan.assignRows();
        plan.clear();
        assertEquals(0, plan.size());
        plan.assignRows();
        assertEquals(0, plan.add(ProjectionTable.NO_PARENT, 0));
    }
}
