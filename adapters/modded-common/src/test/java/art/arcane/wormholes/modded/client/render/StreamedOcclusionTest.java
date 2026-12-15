package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.AperturePolygon;
import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.math.BlockBox;
import art.arcane.optics.math.Box;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.ClientMeshSections;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class StreamedOcclusionTest extends MinecraftTestBase {
    private final Vec3 eye = new Vec3(4.5, 7.5, -6);
    private final AperturePolygon.Plane exit = new AperturePolygon.Plane(0, 0, -1, 1.5);
    private final AABB opening = new AABB(3, 6, 11, 6, 9, 11);

    @Test
    public void eachReflectionUsesTheParentsDisplayedCoordinatesAndSkipsTheClippedHalfSpace() {
        for (int i = 0; i < 48; i++) {
            var map = OpticTransform.of(AxisPermutation.ofIndex(i), -115.5, 100, 1052.25);
            Box box = map.inverse().box(new Box(3, 6, 6, 9, 11, 11));
            var child = new AABB(box.min(0), box.min(1), box.min(2), box.max(0), box.max(1), box.max(2));
            assertTrue(ProjectionOcclusion.inside(eye, exit, true, map, child,
                (x, y, z) -> z == 5 && x >= 3 && x < 6 && y >= 6 && y < 9));
            assertFalse(ProjectionOcclusion.inside(eye, exit, true, map, child,
                (x, y, z) -> z == 5 && (x != 4 || y != 7)));
            assertFalse(ProjectionOcclusion.inside(eye, exit, true, map, child, (x, y, z) -> z < 1));
            assertFalse(ProjectionOcclusion.inside(eye, exit, false, map, child, (x, y, z) -> true));
        }
    }

    @Test
    public void tiltedParentKeepsTheChildVisibleThroughAOneBlockGap() {
        var tilt = new AperturePolygon.Plane(-.6, 0, -.8, 3.9);
        assertTrue(ProjectionOcclusion.inside(eye, tilt, true, OpticTransform.IDENTITY, opening, (x, y, z) -> z == 7));
        assertFalse(ProjectionOcclusion.inside(eye, tilt, true, OpticTransform.IDENTITY, opening,
            (x, y, z) -> z == 7 && (x != 4 || y != 7)));
        assertFalse(ProjectionOcclusion.inside(eye, tilt, true, OpticTransform.IDENTITY, opening,
            (x, y, z) -> .6 * (x + .5) + .8 * (z + .5) < 3.9));
    }

    @Test
    public void staleMissingOrTransparentMeshesDoNotHideTheChild() {
        var view = mock(ClientMeshSections.View.class);
        var section = mock(ClientMeshSections.Section.class);
        when(view.bounds()).thenReturn(new BlockBox(0, 0, 0, 16, 16, 16));
        var stone = cachedState(Blocks.STONE);
        var air = cachedState(Blocks.AIR);
        var glass = cachedState(Blocks.GLASS);
        when(section.state(anyInt())).thenAnswer(call -> ((call.<Integer>getArgument(0) >> 4) & 15) == 5 ? stone : air);
        when(section.revision()).thenReturn(42);
        assertFalse(hidden(view, 42));
        when(view.section(0)).thenReturn(section);
        assertFalse(hidden(view, -1));
        assertFalse(hidden(view, 41));
        assertTrue(hidden(view, 42));
        when(section.state(7 << 8 | 5 << 4 | 4)).thenReturn(glass, air, stone);
        assertFalse(hidden(view, 42));
        assertFalse(hidden(view, 42));
        assertTrue(hidden(view, 42));
        when(view.bounds()).thenReturn(new BlockBox(0, 0, 0, 4, 16, 16));
        assertFalse(hidden(view, 42));
    }

    @Test
    public void negativeCellsAndCrossingASectionBoundaryUseTheMatchingSubmittedSection() {
        var view = mock(ClientMeshSections.View.class);
        var section = mock(ClientMeshSections.Section.class);
        var stone = cachedState(Blocks.STONE);
        when(view.bounds()).thenReturn(new BlockBox(-16, -16, -16, 32, 32, 32));
        long key = SectionPos.asLong(-1, -1, -1);
        when(view.section(key)).thenReturn(section);
        when(section.revision()).thenReturn(99);
        when(section.state(anyInt())).thenReturn(stone);
        var terrain = new StreamedOcclusion(view, k -> k == key ? 99 : -1);
        assertTrue(terrain.fullCube(-2, -7, -16));
        verify(section).state(9 << 8 | 14);
        assertTrue(terrain.fullCube(-2, -7, -15));
        verify(view, times(1)).section(key);
        assertFalse(terrain.fullCube(-2, -7, 0));
        assertTrue(terrain.fullCube(-2, -7, -1));
        verify(view, times(2)).section(key);
    }

    private boolean hidden(ClientMeshSections.View view, int revision) {
        return ProjectionOcclusion.inside(eye, exit, true, OpticTransform.IDENTITY, opening, new StreamedOcclusion(view, k -> revision));
    }
}
