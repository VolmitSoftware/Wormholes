package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.trigger.CameraMovement;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.minecraft.core.SectionPos;
import org.joml.Vector3d;

import java.util.concurrent.TimeUnit;

/** One frame of builds and uploads for a renderer the main view does not drive, in place of Sodium's terrain setup. */
final class SodiumTerrainBuild {
    private static final long RESWEEP_NANOS = TimeUnit.MILLISECONDS.toNanos(100L);

    private SodiumTerrainBuild() {
    }

    /**
     * Call at most once per renderer and frame, which {@code wormholes$claimBuild} is for.
     *
     * @param facing the view whose sections are built first
     * @return whether this frame looked for work and found every section within {@code distance} built
     */
    static boolean run(SodiumPortalRenderer world, Viewport viewport, Viewport facing, Vector3d origin, boolean arrival, float distance) {
        RenderSectionManager sections = world.wormholes$sections();
        SodiumPortalSections internals = (SodiumPortalSections) sections;
        UniformBufferManager uniforms = world.wormholes$uniforms();
        if (internals.wormholes$culling()) {
            // A result that arrives later would replace the task lists of the sweep.
            internals.wormholes$settleCulling();
        }
        world.wormholes$processChunkEvents();
        sections.prepareFrame(origin);
        moveCamera(world, origin);
        sections.prepareRender();
        // Reads the fences of the staging buffers, so it goes before the first upload.
        sections.cleanupAndFlip(uniforms);
        boolean complete = sweepDue(world, origin, arrival) && sweep(world, facing, origin, distance);
        sections.updateChunks(viewport, false);
        sections.processChunkBuilds(viewport, uniforms);
        return complete;
    }

    static long sectionKey(Vector3d position) {
        return SectionPos.asLong(SectionPos.posToSectionCoord(position.x), SectionPos.posToSectionCoord(position.y),
            SectionPos.posToSectionCoord(position.z));
    }

    private static void moveCamera(SodiumPortalRenderer world, Vector3d origin) {
        Vector3d last = world.wormholes$lastCamera();
        if (last != null && !last.equals(origin)) {
            world.wormholes$sections().processGFNIMovement(new CameraMovement(last, origin));
        }
        world.wormholes$lastCamera(origin);
    }

    private static boolean sweepDue(SodiumPortalRenderer world, Vector3d origin, boolean arrival) {
        return arrival || world.wormholes$sweptSection() != sectionKey(origin)
            || world.wormholes$sections().needsUpdate() && System.nanoTime() - world.wormholes$sweptAt() >= RESWEEP_NANOS;
    }

    private static boolean sweep(SodiumPortalRenderer world, Viewport facing, Vector3d origin, float distance) {
        SodiumPortalSections internals = (SodiumPortalSections) world.wormholes$sections();
        Viewport around = new Viewport(HalfSpaceFrustum.OPEN, origin);
        SodiumTaskSweep.Work work = SodiumTaskSweep.collect(internals, around, distance, facing);
        internals.wormholes$taskLists(work.pending());
        world.wormholes$swept(sectionKey(origin), System.nanoTime());
        internals.wormholes$graphUpdated();
        return work.complete();
    }
}
