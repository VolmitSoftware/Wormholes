package art.arcane.automator.agent;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;

public final class QuietAgent {
    private static final int HALT_CODE = 86;

    private QuietAgent() {
    }

    public static void premain(String arguments, Instrumentation instrumentation) {
        for (Class<?> loaded : instrumentation.getAllLoadedClasses()) {
            if (QuietTransformer.isTarget(loaded.getName().replace('.', '/'))) {
                halt("Quiet agent started after " + loaded.getName() + " was loaded unpatched", null);
            }
        }
        instrumentation.addTransformer(new Transformer());
        System.setProperty("automator.quietAgent", "true");
        System.err.println("Quiet agent active for " + String.join(", ", QuietTransformer.targets()).replace('/', '.'));
    }

    private static void halt(String message, Throwable cause) {
        System.err.println(message);
        if (cause != null) {
            cause.printStackTrace();
        }
        System.err.flush();
        Runtime.getRuntime().halt(HALT_CODE);
    }

    private static final class Transformer implements ClassFileTransformer {
        @Override
        public byte[] transform(ClassLoader loader, String className, Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
            if (className == null || !QuietTransformer.isTarget(className)) {
                return null;
            }
            String name = className.replace('/', '.');
            try {
                QuietTransformer.Result result = QuietTransformer.transform(className, bytes, loader);
                for (String missing : result.missing()) {
                    System.err.println("Quiet agent found no method " + missing + " in " + name);
                }
                System.err.println("Quiet agent patched " + name + ": " + String.join(", ", result.patched()));
                return result.bytes();
            } catch (Throwable failure) {
                halt("Quiet agent failed to patch " + name + "; stopping before it loads unpatched", failure);
                return null;
            }
        }
    }
}
