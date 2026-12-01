package art.arcane.wormholes.render.view;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.client.MeshPlan;
import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.math.BlockBox;
import art.arcane.optics.math.Face;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.wormholes.network.view.RemoteViewCache;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class RemoteProjectionContentBoundsTest {
    private static final OpticTransform TOWARD = OpticTransform.of(AxisPermutation.of(Face.N, Face.U, Face.E), -128, 96, 33);
    private static final ApertureDescriptor GEOMETRY = new ApertureDescriptor(-17, 63, -33, Face.S.ordinal(), false, 0, false, 9, 5,
        new long[] {(1L << 45) - 1}, ShapeDescriptor.FULL, 0, 0.75F, 1, 256, 0, 0, 0, 0, 0, 0, 0, 0.0D, 0, 1, List.of());

    @Test
    void heldBoxMapsBackToTheReachItWasServedFor() {
        BlockBox served = TOWARD.box(MeshPlan.bounds(GEOMETRY.withDepth(64)), 0);
        BlockBox bounds = view(BlockBox.spanning(served.minX(), -64, served.minZ(), served.maxX(), 319, served.maxZ())).contentBounds(TOWARD);
        assertEquals(64, MeshPlan.reach(GEOMETRY, bounds));
    }

    @Test
    void onlyTheBuildLimitLeavesTheHeightOpen() {
        BlockBox plan = MeshPlan.bounds(GEOMETRY.withDepth(64));
        BlockBox served = TOWARD.box(BlockBox.spanning(plan.minX(), 30, plan.minZ(), plan.maxX(), 200, plan.maxZ()), 0);
        assertEquals(126, served.minY());
        int below = (int) Math.floor(GEOMETRY.apertureArea().getYa()) - 30;
        assertEquals(Math.min(64, below), MeshPlan.reach(GEOMETRY, view(served).contentBounds(TOWARD)));
    }

    @Test
    void nothingHeldReachesNothing() {
        assertEquals(0, MeshPlan.reach(GEOMETRY, view(null).contentBounds(TOWARD)));
    }

    @SuppressWarnings("unchecked")
    private static RemoteProjectionView<String, String, Object, Object> view(BlockBox held) {
        RemoteViewCache.RemoteView<String, Object, Object> remote = mock(RemoteViewCache.RemoteView.class);
        when(remote.getBox()).thenReturn(held);
        when(remote.environment()).thenReturn(environment());
        return new RemoteProjectionView<>(remote, new RemoteProjectionView.Options<>("minecraft:air", state -> state, biome -> -1));
    }

    private static EnvironmentState environment() {
        EnvironmentState.Color color = new EnvironmentState.Color(0.2F, 0.4F, 0.8F);
        EnvironmentState.ColorAlpha alpha = new EnvironmentState.ColorAlpha(1.0F, 1.0F, 1.0F, 1.0F);
        return new EnvironmentState(6000L,
            new EnvironmentState.Sky(EnvironmentState.Skybox.OVERWORLD, 1.0F, 2.0F, 3.0F, 0.2F, alpha, color, 2, 0.0F, 0.0F),
            new EnvironmentState.Fog(color, 30.0F, 900.0F, 800.0F, 700.0F, color, -8.0F, 96.0F),
            new EnvironmentState.Lighting(color, 0.85F, color, color), new EnvironmentState.Clouds(alpha, 192.0F), OpticTransform.IDENTITY,
            new EnvironmentState.Dimension(-64, 384, true, EnvironmentState.CardinalLighting.DEFAULT, 63.0D, false),
            new EnvironmentState.World("minecraft:overworld", 6000L, "minecraft:plains", 63, 7, 15, 256, true, 0.1F,
                EnvironmentState.EyeMedium.NONE, false), 1.0F);
    }
}
