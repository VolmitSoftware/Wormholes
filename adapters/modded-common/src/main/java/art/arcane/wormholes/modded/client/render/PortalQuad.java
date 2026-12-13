package art.arcane.wormholes.modded.client.render;

import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;

/** One finished block quad as a block tesselator emits it: four vertices with their final colour and light. */
public final class PortalQuad {
    public final float[] x = new float[4];
    public final float[] y = new float[4];
    public final float[] z = new float[4];
    public final float[] u = new float[4];
    public final float[] v = new float[4];
    public final int[] color = new int[4];
    public final int[] light = new int[4];
    public float normalX;
    public float normalY;
    public float normalZ;
    public ChunkSectionLayer layer;
    /** The face the model built the quad for, which may differ from its geometric normal. */
    public Direction face;
    /** The block atlas sprite the quad samples, or null when the tesselator cannot tell. */
    public TextureAtlasSprite sprite;

    @FunctionalInterface
    public interface Sink {
        void accept(PortalQuad quad);
    }
}
