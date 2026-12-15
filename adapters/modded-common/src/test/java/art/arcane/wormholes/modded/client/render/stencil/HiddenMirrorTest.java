package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.portal.ApertureKind;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.joml.Matrix4f;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.function.Function;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class HiddenMirrorTest extends MinecraftTestBase {
    private final BlockState air = cachedState(Blocks.AIR);
    private final BlockState stone = cachedState(Blocks.STONE);
    private final ClientLevel level = mock(ClientLevel.class);
    private final ClientChunkCache chunks = mock(ClientChunkCache.class);
    private final LevelChunk chunk = mock(LevelChunk.class);
    private final PortalView first = mirror(40, 70, 20, Face.N, false);
    private final PortalView second = mirror(40, 70, 44, Face.S, false);
    private final List<PortalView> mirrors = List.of(first, second);
    private final Vec3d eye = new Vec3d(41.5, 71.62, 30.5);
    private Function<BlockPos, BlockState> blocks;
    private int lookups;
    private int attempts;

    @Before
    public void loaded() {
        when(level.getChunkSource()).thenReturn(chunks);
        when(chunks.getChunkNow(anyInt(), anyInt())).thenReturn(chunk);
        when(chunk.getBlockState(any())).thenAnswer(call -> {
            lookups++;
            return blocks.apply(call.getArgument(0));
        });
        blocks = p -> p.getZ() == 25 ? stone : air;
    }

    @Test
    public void solidWallEliminatesTheEntireReflectionTreeBeforeDestinationLookup() {
        for (boolean zeroToOne : new boolean[]{true, false}) {
            var camera = facing(new Matrix4f(), zeroToOne);
            assertTrue(collect(mirrors, camera, 0).isEmpty());
            assertEquals(0, attempts);
            assertTrue(lookups > 0 && lookups < 64);
            lookups = 0;
        }
    }

    @Test
    public void offsetWallsHideTheWholePairUntilThereIsOneLineOfSight() {
        var camera = facing(new Matrix4f(), true);
        for (int order : new int[]{-1, 1}) {
            blocks = p -> (p.getZ() == 26 && order * (p.getX() - 41) <= 0
                || p.getZ() == 23 && order * (p.getX() - 41) >= 0) ? stone : air;
            assertTrue(collect(mirrors, camera, 0).isEmpty());
            assertEquals(0, attempts);
            var wall = blocks;
            blocks = p -> p.getX() == 41 && p.getY() == 71 ? air : wall.apply(p);
            assertEquals(List.of(first), collect(mirrors, camera, 0));
            assertEquals(List.of(second), collect(mirrors, PortalViewSelection.through(camera, first), 1));
            attempts = 0;
        }
    }

    @Test
    public void breakingOneBlockRestoresBothReflectionsImmediatelyEvenIfTheVirtualEyeIsBehindTheWall() {
        var camera = facing(new Matrix4f(), false);
        assertTrue(collect(mirrors, camera, 0).isEmpty());
        blocks = p -> p.getZ() == 25 && (p.getX() != 40 || p.getY() != 71)
            ? stone : air;
        assertEquals(List.of(first), collect(mirrors, camera, 0));
        assertEquals(List.of(second), collect(mirrors, PortalViewSelection.through(camera, first), 1));
        blocks = p -> p.getZ() == 25 ? stone : air;
        assertTrue(collect(mirrors, camera, 0).isEmpty());
    }

    @Test
    public void glassSlabsLeavesFluidsInvisibleBlocksAndMissingChunksCannotHideAReflection() {
        var camera = facing(new Matrix4f(), true);
        for (var block : List.of(Blocks.GLASS, Blocks.TINTED_GLASS, Blocks.STONE_SLAB, Blocks.OAK_LEAVES, Blocks.WATER,
            Blocks.BARRIER, Blocks.AIR, Blocks.IRON_BARS, Blocks.ICE, Blocks.OAK_TRAPDOOR)) {
            BlockState state = cachedState(block);
            blocks = p -> p.getZ() == 25 ? state : air;
            assertEquals(block.toString(), List.of(first), collect(mirrors, camera, 0));
        }
        clearInvocations(chunks);
        when(chunks.getChunkNow(anyInt(), anyInt())).thenReturn(null);
        blocks = p -> stone;
        assertEquals(List.of(first), collect(mirrors, camera, 0));
        verify(chunks).getChunkNow(2, 1);
        verify(chunks, never()).getChunk(anyInt(), anyInt(), any(), eq(true));
        verify(level, never()).getBlockState(any());
    }

    @Test
    public void opaqueFloorAndCeilingSuppressOnlyRootMirrors() {
        BlockState deepslate = cachedState(Blocks.DEEPSLATE);
        for (int direction : new int[]{-1, 1}) {
            var surface = mirror(40, 71 + direction * 10, 29, direction < 0 ? Face.U : Face.D, true);
            var camera = facing(new Matrix4f().lookAlong(0, direction, 0, 0, 0, 1), false);
            blocks = p -> air;
            assertEquals(List.of(surface), collect(List.of(surface), camera, 0));
            blocks = p -> p.getY() == 71 + 3 * direction ? deepslate : air;
            assertTrue(collect(List.of(surface), camera, 0).isEmpty());
            assertEquals(List.of(surface), collect(List.of(surface), camera, 1));
        }
    }

    @Test
    public void frustumAndSideRejectionCostNoTerrainLookups() {
        var camera = facing(new Matrix4f(), false);
        PortalView offscreen = mirror(70, 70, 20, Face.N, false);
        assertTrue(collect(List.of(offscreen, second), camera, 0).isEmpty());
        assertEquals(0, lookups);
        assertEquals(0, attempts);
    }

    @Test
    public void wallsHideOrdinaryDoorsAndReverseViewsBeforeTheDestinationIsQueried() {
        var camera = facing(new Matrix4f(), false);
        var destination = mock(ClientLevel.class);
        for (var kind : PortalView.Kind.values()) {
            int type = switch (kind) {
                case ARM -> ApertureKind.DOOR;
                case RETURN -> ApertureKind.VANILLA_REPLACEMENT;
                default -> ApertureKind.FRAME;
            };
            var geometry = new ApertureDescriptor(40, 70, 20, Face.N.ordinal(), false, 0, kind == PortalView.Kind.MIRROR,
                3, 3, new long[]{511L}, ShapeDescriptor.FULL, 0, 0, 0, 80, 4, 0, 0, 0, 0, 0, type, 0, 0, 0L, List.of());
            var view = new PortalView(kind, kind.name(), level, destination, PortalSurface.of(geometry), Similarity.IDENTITY, 4);
            var views = List.of(view);
            attempts = 0;
            blocks = p -> p.getZ() == 25 ? stone : air;
            assertTrue(kind.name(), collect(views, camera, 0).isEmpty());
            assertEquals(0, attempts);
            blocks = p -> p.getZ() == 25 && p.getY() != 71 ? stone : air;
            assertEquals(views, collect(views, camera, 0));
            assertEquals(1, attempts);
        }
        verifyNoInteractions(destination);
    }

    @Test
    public void mirrorSkipsAHiddenReflectionButIgnoresBlocksBehindTheClipPlane() {
        var reflected = PortalViewSelection.through(facing(new Matrix4f(), false), first);
        // The reflected camera is at z=10.5. The view only begins at z=20.5.
        blocks = p -> p.getZ() <= 20 ? stone : air;
        assertEquals(List.of(second), collect(mirrors, reflected, 1));
        blocks = p -> p.getZ() == 36 ? stone : air;
        assertTrue(collect(mirrors, reflected, 1).isEmpty());
        blocks = p -> p.getZ() == 36 && (p.getX() != 41 || p.getY() != 71) ? stone : air;
        assertEquals(List.of(second), collect(mirrors, reflected, 1));
    }

    @Test
    public void standingInTheOpeningStillPreparesItsCamera() {
        var camera = facing(new Matrix4f(), false);
        var close = new PortalViewSelection.Camera(new Vec3d(41.5, 71.62, 20.6), camera.view(), camera.projection(),
            null, camera.window(), null, false);
        blocks = p -> stone;
        assertEquals(List.of(first), collect(List.of(first), close, 0));
        assertEquals(0, lookups);
    }

    private PortalView mirror(int x, int y, int z, Face face, boolean front) {
        var geometry = new ApertureDescriptor(x, y, z, face.ordinal(), front, 0, true, 3, 3, new long[]{511L},
            ShapeDescriptor.FULL, 0, 0, 0, 80, 4, 0, 0, 0, 0, 0, 0, 0, 0, 0L, List.of());
        return new PortalView(PortalView.Kind.MIRROR, geometry, level, level, PortalSurface.of(geometry),
            Similarity.of(PortalSurface.mirrorTransform(geometry), 1), 4);
    }

    private PortalViewSelection.Camera facing(Matrix4f view, boolean zeroToOne) {
        var projection = new Matrix4f().setPerspective((float) Math.toRadians(70), 16f / 9f, 200, .05f, zeroToOne);
        return new PortalViewSelection.Camera(eye, view, projection, null, PortalViewSelection.Window.FULL, null, zeroToOne);
    }

    private List<PortalView> collect(List<PortalView> roots, PortalViewSelection.Camera camera, int depth) {
        var options = new PortalViewSelection.Options(level, depth, 4, 128, view -> {
            attempts++;
            return true;
        });
        return PortalViewSelection.collect(List.of(), roots, options, camera);
    }
}
