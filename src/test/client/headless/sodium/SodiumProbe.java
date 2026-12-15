/** Load Sodium's arena package together so the transformed base class and its subclasses share package access. */
public final class SodiumProbe {
    private static final String ARENA = "net.caffeinemc.mods.sodium.client.gpu.arena.";
    private static final String TARGET = ARENA + "DefragmentingBufferArena";

    public static void main(String[] args) throws Exception {
        var loader = RendererMixinProbe.transformFamily(TARGET, "client.SodiumPortalDefragMixin", ARENA);
        loader.loadClass(ARENA + "ArenaCheck").getMethod("run").invoke(null);
    }
}
