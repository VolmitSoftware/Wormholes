package art.arcane.wormholes.clientgametest;

import net.irisshaders.iris.targets.RenderTarget;

public final class IrisTextureNames {
    private IrisTextureNames() {
    }

    public static int main(RenderTarget target) {
        return target.getMainTexture();
    }

    public static int alternate(RenderTarget target) {
        return target.getAltTexture();
    }
}
