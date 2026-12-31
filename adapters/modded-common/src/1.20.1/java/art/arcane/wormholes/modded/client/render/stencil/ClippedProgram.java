package art.arcane.wormholes.modded.client.render.stencil;

/** A core program that takes the clip plane of the open view. */
public interface ClippedProgram {
    /** Brings the plane of this program up to date. The program has to be in use. */
    void wormholes$uploadClipPlane();
}
