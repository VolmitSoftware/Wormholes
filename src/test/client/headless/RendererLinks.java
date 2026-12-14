import java.io.IOException;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.AttributedElement;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.constant.ConstantDescs;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarFile;

/**
 * JDK 25. Pass the packaged Wormholes jar followed by the renderer jars for one target,
 * including the inner Sodium mod jar on NeoForge. No class loading or graphics context.
 * Checks binary references and mixin members. Does not simulate mixin application.
 */
public final class RendererLinks {
    private final Map<String, ClassModel> renderers = new HashMap<>();
    private final Set<String> failures = new TreeSet<>();
    private final Set<String> links = new HashSet<>();
    private String configs;
    private boolean dhShaderHook;
    private boolean voxyHook;
    private int targets;
    private int hooks;

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            throw new IllegalArgumentException("Expected Wormholes.jar and matching renderer jars");
        }
        RendererLinks test = new RendererLinks();
        for (Class<?> type : List.of(Object.class, Enum.class)) {
            String name = type.getName().replace('.', '/');
            try (var input = type.getResourceAsStream("/" + name + ".class")) {
                test.renderers.put(name, ClassFile.of().parse(input.readAllBytes()));
            }
        }
        for (int i = 1; i < args.length; i++) {
            test.read(args[i], true);
        }
        test.read(args[0], false);
        System.out.printf("%d renderer references, %d mixin targets, %d hooks%n",
            test.links.size(), test.targets, test.hooks);
        if (!test.dhShaderHook && test.renderers.containsKey("me/jellysquid/mods/sodium/client/render/SodiumWorldRenderer")
            && test.renderers.containsKey("com/seibel/distanthorizons/core/api/internal/ClientApi")) {
            test.failures.add("No 1.20.1 Distant Horizons shader loader matched the packaged mixins");
        }
        if (test.renderers.containsKey("me/cortex/voxy/client/core/IVoxyRenderSystemHolder") && !test.voxyHook) {
            test.failures.add("Missing portal isolation for Voxy");
        }
        test.failures.forEach(System.err::println);
        if (!test.failures.isEmpty() || test.targets == 0 || test.hooks == 0) {
            throw new AssertionError("Renderer linkage check failed for " + args[0]);
        }
    }

    private static boolean renderer(String owner) {
        return owner.startsWith("org/embeddedt/embeddium/") || owner.startsWith("net/irisshaders/iris/") || owner.startsWith("net/caffeinemc/mods/sodium/")
            || owner.startsWith("me/jellysquid/mods/sodium/") || owner.startsWith("com/seibel/distanthorizons/")
            || owner.startsWith("mcopt/metal/") || owner.startsWith("me/cortex/voxy/");
    }

    private void read(String file, boolean dependency) throws IOException {
        try (JarFile jar = new JarFile(file)) {
            if (!dependency) {
                StringBuilder active = new StringBuilder();
                for (var entry : Collections.list(jar.entries())) {
                    if (entry.getName().startsWith("wormholes.") && entry.getName().endsWith("mixins.json")) {
                        try (var stream = jar.getInputStream(entry)) {
                            active.append(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                        }
                    }
                }
                configs = active.toString();
            }
            for (var entry : Collections.list(jar.entries())) {
                String name = entry.getName();
                if (!name.endsWith(".class") || !(dependency ? renderer(name) : name.startsWith("art/arcane/wormholes/modded/"))) {
                    continue;
                }
                try (var input = jar.getInputStream(entry)) {
                    ClassModel model = ClassFile.of().parse(input.readAllBytes());
                    if (dependency) {
                        renderers.put(model.thisClass().asInternalName(), model);
                    } else {
                        check(model);
                    }
                }
            }
        }
    }

    private void check(ClassModel model) {
        String source = model.thisClass().asInternalName();
        // The overlays may package common mixin classes whose targets exist only on newer versions.
        int prefix = source.indexOf("/mixin/client/");
        if (prefix >= 0 && !configs.contains("\"" + source.substring(prefix + "/mixin/".length()).replace('/', '.') + "\"")) {
            return;
        }
        if (source.endsWith("/EmbeddiumPortalViewportMixin") &&
            !renderers.containsKey("org/embeddedt/embeddium/api/ChunkDataBuiltEvent")) {
            return;
        }
        for (var entry : model.constantPool()) {
            if (entry instanceof MemberRefEntry ref) {
                String owner = ref.owner().asInternalName();
                if (!renderer(owner)) {
                    continue;
                }
                String name = ref.name().stringValue();
                String type = ref.type().stringValue();
                if (links.add(owner + "." + name + type) && !member(owner, name, type)) {
                    failures.add(source + " refers to missing " + owner + "." + name + type);
                }
            }
        }
        for (Annotation mixin : annotations(model)) {
            if (!mixin.className().equalsString("Lorg/spongepowered/asm/mixin/Mixin;")) {
                continue;
            }
            boolean pseudo = annotations(model).stream().anyMatch(a -> a.className().stringValue().endsWith("/Pseudo;"));
            for (String selector : List.of("value", "targets")) {
                for (String owner : values(mixin, selector)) {
                    if (!renderer(owner)) {
                        continue;
                    }
                    if (!renderers.containsKey(owner)) {
                        if (!pseudo) {
                            failures.add(source + " targets missing " + owner);
                        }
                        continue;
                    }
                    if (source.endsWith("/DhPortalShaderSourceMixin") || source.endsWith("/DhPortalGlShaderSourceMixin")) {
                        dhShaderHook = true;
                    }
                    if (source.endsWith("/VoxyPortalRendererMixin")) {
                        voxyHook = true;
                    }
                    targets++;
                    checkHooks(model, owner);
                }
            }
        }
    }

    private boolean member(String owner, String name, String type) {
        ClassModel model = renderers.get(owner);
        if (model == null) {
            return false;
        }
        if (type.startsWith("(")) {
            for (var m : model.methods()) {
                if (m.methodName().equalsString(name) && m.methodType().equalsString(type)) {
                    return true;
                }
            }
        } else {
            for (var f : model.fields()) {
                if (f.fieldName().equalsString(name) && f.fieldType().equalsString(type)) {
                    return true;
                }
            }
        }
        if (name.equals("<init>")) {
            return false;
        }
        return model.superclass().filter(s -> member(s.asInternalName(), name, type)).isPresent()
            || model.interfaces().stream().anyMatch(i -> member(i.asInternalName(), name, type));
    }

    private void checkHooks(ClassModel model, String owner) {
        String source = model.thisClass().asInternalName();
        for (var field : model.fields()) {
            for (var annotation : annotations(field)) {
                if (annotation.className().stringValue().endsWith("/Shadow;")) {
                    require(source, owner, field.fieldName().stringValue(), field.fieldType().stringValue());
                }
            }
        }
        for (var method : model.methods()) {
            var signature = method.methodTypeSymbol();
            for (var annotation : annotations(method)) {
                String kind = annotation.className().stringValue();
                if (kind.endsWith("/Shadow;")) {
                    require(source, owner, method.methodName().stringValue(), signature.descriptorString());
                } else if (kind.endsWith("/Accessor;")) {
                    var type = signature.parameterCount() == 0 ? signature.returnType() : signature.parameterType(0);
                    require(source, owner, values(annotation, "value").getFirst(), type.descriptorString());
                } else if (kind.endsWith("/Invoker;")) {
                    String name = values(annotation, "value").getFirst();
                    var type = name.equals("<init>") ? signature.changeReturnType(ConstantDescs.CD_void) : signature;
                    require(source, owner, name, type.descriptorString());
                }
                for (String selector : values(annotation, "method")) {
                    // Wildcards and methods added by Iris at runtime have no single pre-mixin declaration.
                    if (selector.contains("*") || selector.startsWith("iris$")) {
                        continue;
                    }
                    hooks++;
                    if (renderers.get(owner).methods().stream().noneMatch(m -> m.methodName().equalsString(selector)
                        || (m.methodName().stringValue() + m.methodType().stringValue()).equals(selector))) {
                        failures.add(source + " cannot inject into " + owner + "." + selector);
                    }
                }
            }
        }
    }

    private void require(String source, String owner, String name, String type) {
        hooks++;
        if (!member(owner, name, type)) {
            failures.add(source + " requires missing " + owner + "." + name + type);
        }
    }

    private static List<Annotation> annotations(AttributedElement element) {
        List<Annotation> result = new ArrayList<>();
        element.findAttribute(Attributes.runtimeInvisibleAnnotations()).ifPresent(a -> result.addAll(a.annotations()));
        element.findAttribute(Attributes.runtimeVisibleAnnotations()).ifPresent(a -> result.addAll(a.annotations()));
        return result;
    }

    private static List<String> values(Annotation annotation, String key) {
        List<String> result = new ArrayList<>();
        for (var element : annotation.elements()) {
            if (!element.name().equalsString(key)) {
                continue;
            }
            var values = element.value() instanceof AnnotationValue.OfArray array ? array.values() : List.of(element.value());
            for (var value : values) {
                if (value instanceof AnnotationValue.OfClass cls) {
                    String descriptor = cls.classSymbol().descriptorString();
                    result.add(descriptor.substring(1, descriptor.length() - 1));
                } else if (value instanceof AnnotationValue.OfString string) {
                    result.add(string.stringValue().replace('.', '/'));
                }
            }
        }
        return result;
    }
}
