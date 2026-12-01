package art.arcane.optics.gravity;

import art.arcane.optics.crossing.GravityEase;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.GravityLedger;
import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.math.Face;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class GravityRuntimeTest extends GravityTestBase {
    private static final String ADAPT = "adapt:gravity_shift";
    private static final AxisPermutation ABOUT_SOUTH = AxisPermutation.of(Face.U, Face.W, Face.S);

    @Test
    public void wallTurnThenSameAxisPortalEndsOnTheCeilingAndClearingAdaptLeavesThePortal() {
        Entity entity = holder();

        assertTrue(GravityRuntime.turnLocal(entity, ADAPT, ABOUT_SOUTH, 8, 0));
        assertEquals(Face.E, GravityRuntime.frame(entity).down());
        assertTrue(GravityRuntime.turnWorld(entity, "wormholes:portal", ABOUT_SOUTH, 0, 0));
        assertEquals(Face.U, GravityRuntime.frame(entity).down());
        assertTrue(GravityRuntime.turnedBy(entity, ADAPT));

        assertTrue(GravityRuntime.clear(entity, ADAPT, 0, 0));
        assertEquals(Face.E, GravityRuntime.frame(entity).down());
        assertFalse(GravityRuntime.turnedBy(entity, ADAPT));
        assertTrue(GravityRuntime.turnedBy(entity, "wormholes:portal"));
    }

    @Test
    public void clearingASourceThatNeverTurnedChangesNothing() {
        Entity entity = holder();
        GravityRuntime.turnWorld(entity, "wormholes:portal", ABOUT_SOUTH, 0, 0);

        assertFalse(GravityRuntime.clear(entity, ADAPT));
        assertEquals(Face.E, GravityRuntime.frame(entity).down());
    }

    @Test
    public void clearAllReturnsToTheWorldFrame() {
        Entity entity = holder();
        GravityRuntime.turnLocal(entity, ADAPT, ABOUT_SOUTH, 0, 0);
        GravityRuntime.turnWorld(entity, "wormholes:portal", ABOUT_SOUTH, 0, 0);

        assertTrue(GravityRuntime.clearAll(entity, "death"));
        assertEquals(GravityFrame.WORLD, GravityRuntime.frame(entity));
        assertTrue(((GravityHolder) entity).opticsGravityLedger().isEmpty());
    }

    @Test
    public void vetoesRefuseAndListenersHearChanges() {
        Entity entity = holder();
        List<GravityChange> heard = new ArrayList<>();
        GravityRuntime.listen("test:listener", (changed, change) -> {
            if (changed == entity) {
                heard.add(change);
            }
        });
        GravityRuntime.veto("test:veto", (changed, change) -> changed == entity && change.source().equals("test:refused"));

        assertFalse(GravityRuntime.turnLocal(entity, "test:refused", ABOUT_SOUTH, 0, 0));
        assertEquals(GravityFrame.WORLD, GravityRuntime.frame(entity));
        assertTrue(GravityRuntime.turnLocal(entity, ADAPT, ABOUT_SOUTH, 8, 0));

        assertEquals(1, heard.size());
        assertEquals(GravityChange.Kind.TURN_LOCAL, heard.getFirst().kind());
        assertEquals(GravityFrame.WORLD, heard.getFirst().from());
        assertEquals(Face.E, heard.getFirst().to().down());
    }

    @Test
    public void aTurnRecordsItsEase() {
        Entity entity = holder();

        GravityRuntime.turnLocal(entity, ADAPT, ABOUT_SOUTH, 8, 0);

        GravityEase ease = ((GravityHolder) entity).opticsGravityEase();
        assertEquals(GravityFrame.WORLD, ease.from());
        assertEquals(Face.E, ease.to().down());
        assertEquals(8, ease.ticks());
    }

    @Test
    public void sourcesMustBeNamespaced() {
        Entity entity = holder();
        try {
            GravityRuntime.turnLocal(entity, "nonamespace", ABOUT_SOUTH, 0, 0);
            throw new AssertionError("Expected a refusal");
        } catch (IllegalArgumentException expected) {
            assertEquals(GravityFrame.WORLD, GravityRuntime.frame(entity));
        }
    }

    @Test
    public void legacyWormholesFrameLoadsAsAPortalTurn() {
        GravityLedger ledger = GravityPersistence.read("", ABOUT_SOUTH.index());

        assertEquals(1, ledger.turns().size());
        assertEquals("wormholes:portal", ledger.turns().getFirst().source());
        assertEquals(Face.E, ledger.frame().down());
    }

    @Test
    public void savedLedgerRoundTripsAndUnreadableLedgersAreDropped() {
        GravityLedger ledger = GravityLedger.EMPTY.turn("wormholes:portal", GravityLedger.LOCAL, ABOUT_SOUTH);

        assertEquals(ledger, GravityPersistence.read(GravityPersistence.write(ledger), -1));
        assertEquals(GravityLedger.EMPTY, GravityPersistence.read("9;broken", -1));
        assertEquals(null, GravityPersistence.write(GravityLedger.EMPTY));
    }

    static Entity holder() {
        Entity entity = mock(Entity.class, withSettings().extraInterfaces(GravityHolder.class));
        GravityHolder holder = (GravityHolder) entity;
        State state = new State();
        when(holder.opticsGravity()).thenAnswer(invocation -> state.frame);
        doAnswer(invocation -> state.frame = invocation.getArgument(0)).when(holder).opticsGravity(any(GravityFrame.class));
        when(holder.opticsGravityLedger()).thenAnswer(invocation -> state.ledger);
        doAnswer(invocation -> state.ledger = invocation.getArgument(0)).when(holder).opticsGravityLedger(any(GravityLedger.class));
        when(holder.opticsGravityEase()).thenAnswer(invocation -> state.ease);
        doAnswer(invocation -> state.ease = invocation.getArgument(0)).when(holder).opticsGravityEase(any(GravityEase.class));
        when(entity.level()).thenReturn(mock(Level.class));
        when(entity.position()).thenReturn(new Vec3(7.0D, 70.0D, -3.0D));
        when(entity.getPose()).thenReturn(Pose.STANDING);
        when(entity.getDimensions(Pose.STANDING)).thenReturn(EntityDimensions.scalable(0.6F, 1.8F));
        return entity;
    }

    private static final class State {
        private GravityFrame frame = GravityFrame.WORLD;
        private GravityLedger ledger = GravityLedger.EMPTY;
        private GravityEase ease = GravityHooks.SETTLED;
    }
}
