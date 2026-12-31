import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.sodium.SodiumCheck;
import art.arcane.wormholes.modded.client.render.stencil.PortalViewRenderer;
import art.arcane.wormholes.modded.client.render.stencil.ViewNesting;

import java.lang.reflect.Proxy;
import java.util.Arrays;

public final class VoxyProbe {
    private static final String TARGET = "me.cortex.voxy.client.core.IVoxyRenderSystemHolder";

    public static void main(String[] args) throws Exception {
        SodiumCheck.run();
        ClassLoader loader = VoxyProbe.class.getClassLoader();
        byte[] result = RendererMixinProbe.transform(TARGET, "client.VoxyPortal");
        Class<?> cls = new ClassLoader(loader) {
            Class<?> define() {
                return defineClass(TARGET, result, 0, result.length);
            }
        }.define();
        if (!WormholesRenderers.installed(WormholesRenderers.VOXY)) throw new AssertionError("Voxy missing");
        // Defining the transformed interface also checks the JVM return type after mixin remapping.
        var hook = Arrays.stream(cls.getDeclaredMethods())
            .filter(m -> m.getName().endsWith("wormholes$outerRenderer")).findFirst().orElseThrow();
        hook.setAccessible(true);
        Object holder = Proxy.newProxyInstance(cls.getClassLoader(), new Class<?>[]{cls}, (proxy, method, params) -> null);
        var renderer = PortalViewRenderer.instance();
        var field = renderer.getClass().getDeclaredField("nesting");
        field.setAccessible(true);
        ViewNesting nesting = (ViewNesting) field.get(renderer);
        for (int mask = 0; mask < 256; mask++) {
            nesting.beginFrame(8);
            for (int i = 0; i < 8; i++) {
                if (hook.invoke(null, holder) != (i == 0 ? holder : null)) throw new AssertionError(i);
                if (hook.invoke(null, (Object) null) != null) throw new AssertionError();
                nesting.enter((mask & (1 << i)) != 0);
            }
            for (int i = 8; i > 0; i--) {
                if (hook.invoke(null, holder) != null) throw new AssertionError(i);
                nesting.exit();
            }
            if (hook.invoke(null, holder) != holder) throw new AssertionError(mask);
        }
        System.out.println("PASS Voxy holder isolation and restoration at depths 0..8, 256 mirror paths");
    }
}
