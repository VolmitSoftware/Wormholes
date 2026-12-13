package art.arcane.wormholes.modded.client.render;

import net.caffeinemc.mods.sodium.api.texture.SpriteUtil;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.sprite.Material;

import java.util.ArrayList;
import java.util.List;

/**
 * Keeps the animated textures of streamed view meshes animating. Sodium advances an animated sprite only in ticks after
 * something marked it active, and marks the sprites of its own visible sections each frame; a view mesh samples the same
 * atlas but Sodium never sees it drawn, so every frame a view draws a section, its animated sprites are marked here.
 * Without Sodium every sprite animates and nothing is recorded.
 */
public final class PortalSpriteActivity {
    private static final boolean TRACKING = WormholesRenderers.installed(WormholesRenderers.SODIUM);
    private static final TextureAtlasSprite[] NONE = new TextureAtlasSprite[0];

    private PortalSpriteActivity() {
    }

    public static Collector collector() {
        return TRACKING ? new Collector() : Collector.IDLE;
    }

    /** Marks the sprites a section that is on screen this frame samples. */
    public static void drawn(TextureAtlasSprite[] sprites) {
        for (TextureAtlasSprite sprite : sprites) {
            Sodium.mark(sprite);
        }
    }

    /** The distinct animated sprites one mesh samples, gathered while it is built. */
    public static class Collector {
        private static final Collector IDLE = new Collector() {
            @Override
            public void add(TextureAtlasSprite sprite) {
            }

            @Override
            public void add(FluidModel fluid) {
            }
        };
        private final List<TextureAtlasSprite> sprites = new ArrayList<>(0);

        /** Adds the still, flowing and overlay sprites a fluid's faces sample. */
        public void add(FluidModel fluid) {
            add(fluid.stillMaterial());
            add(fluid.flowingMaterial());
            add(fluid.overlayMaterial());
        }

        private void add(Material.Baked material) {
            if (material != null) {
                add(material.sprite());
            }
        }

        public void add(TextureAtlasSprite sprite) {
            if (sprite == null || !sprite.contents().isAnimated()) {
                return;
            }
            for (TextureAtlasSprite known : sprites) {
                if (known == sprite) {
                    return;
                }
            }
            sprites.add(sprite);
        }

        public TextureAtlasSprite[] sprites() {
            return sprites.isEmpty() ? NONE : sprites.toArray(NONE);
        }
    }

    private static final class Sodium {
        private static void mark(TextureAtlasSprite sprite) {
            SpriteUtil.INSTANCE.markSpriteActive(sprite);
        }
    }
}
