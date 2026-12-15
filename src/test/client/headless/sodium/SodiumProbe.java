/** Load Sodium's arena package together so the transformed base class and its subclasses share package access. */
public final class SodiumProbe extends ClassLoader {
    private static final String ARENA = "net.caffeinemc.mods.sodium.client.gpu.arena.";
    private static final String TARGET = ARENA + "DefragmentingBufferArena";
    private final byte[] transformed;

    private SodiumProbe(byte[] transformed) {
        super(SodiumProbe.class.getClassLoader());
        this.transformed = transformed;
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (!name.startsWith(ARENA)) return super.loadClass(name, resolve);
        synchronized (getClassLoadingLock(name)) {
            Class<?> cls = findLoadedClass(name);
            if (cls == null) {
                try {
                    byte[] bytes = name.equals(TARGET) ? transformed : RendererMixinProbe.bytes(name);
                    if (bytes == null) throw new ClassNotFoundException(name);
                    cls = defineClass(name, bytes, 0, bytes.length);
                } catch (Exception failure) {
                    throw new ClassNotFoundException(name, failure);
                }
            }
            if (resolve) resolveClass(cls);
            return cls;
        }
    }

    public static void main(String[] args) throws Exception {
        var loader = new SodiumProbe(RendererMixinProbe.transform(TARGET, "client.SodiumPortalDefragMixin"));
        loader.loadClass(ARENA + "ArenaCheck").getMethod("run").invoke(null);
    }
}
