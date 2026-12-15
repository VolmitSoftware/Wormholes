import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Check the packaged gameplay hooks without initializing a client, graphics context or sound device. */
public final class PortalGrabProbe {
    private static final String INPUT = "art/arcane/wormholes/modded/client/PortalGrabInput";

    public static void main(String[] args) throws Exception {
        boolean legacyFabric = args[0].equals("fabric-1.20.1");
        boolean legacy = legacyFabric || args[0].equals("forge-1.20.1");
        // Legacy Forge's development jar uses official method names directly.
        if (legacy && !legacyFabric) System.setProperty("mixin.env.disableRefMap", "true");
        var transformer = legacy
            ? RendererMixinProbe.boot("wormholes.client-a.mixins.json", List.of("client.PortalGrab", "client.PortalLevelRendererMixin"))
            : RendererMixinProbe.boot("wormholes.mixins.json", List.of("client.PortalGrab"));
        check(transformer, legacyFabric ? "net.minecraft.class_309" : "net.minecraft.client.KeyboardHandler", "shift");
        check(transformer, legacyFabric ? "net.minecraft.class_312" : "net.minecraft.client.MouseHandler", "scroll");
        check(transformer, legacyFabric ? "net.minecraft.class_310" : "net.minecraft.client.Minecraft", "attack", "attack", "tick", "use");
        check(transformer, legacyFabric ? "net.minecraft.class_761" : "net.minecraft.client.renderer.LevelRenderer",
            "drawOutline", "showOutline");
        System.out.println("PASS controls " + args[0]);
    }

    private static void check(IMixinTransformer transformer, String target, String... expected) throws Exception {
        var node = new ClassNode();
        new ClassReader(RendererMixinProbe.transform(target, transformer)).accept(node, ClassReader.SKIP_DEBUG);
        var calls = new ArrayList<String>();
        for (var method : node.methods) {
            for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call && call.owner.equals(INPUT)) {
                    calls.add(call.name);
                }
            }
        }
        Collections.sort(calls);
        if (!calls.equals(List.of(expected))) {
            throw new AssertionError(target + " expected " + List.of(expected) + " but found " + calls);
        }
        System.out.println(target + " " + calls);
    }
}
