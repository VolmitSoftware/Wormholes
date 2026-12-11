package art.arcane.wormholes.modded.client.render.iris;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class IrisConstructionBudgetTest {
    @Test
    public void eachFrameAllowsOnePipelineConstruction() {
        IrisConstructionBudget budget = new IrisConstructionBudget();
        assertTrue(budget.available(1));
        budget.spend(1);
        assertFalse(budget.available(1));
        assertTrue(budget.available(2));
        budget.spend(2);
        assertFalse(budget.available(2));
        assertTrue(budget.available(3));
    }

    @Test
    public void clearingTheBudgetReleasesTheCurrentFrame() {
        IrisConstructionBudget budget = new IrisConstructionBudget();
        budget.spend(4);
        assertFalse(budget.available(4));
        budget.clear();
        assertTrue(budget.available(4));
    }
}
