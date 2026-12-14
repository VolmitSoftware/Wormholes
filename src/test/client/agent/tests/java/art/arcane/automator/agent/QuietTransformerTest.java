package art.arcane.automator.agent;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.CodeAttribute;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class QuietTransformerTest {
    private static final Set<String> NO_OP = Set.of("SDL_ShowWindow", "SDL_RaiseWindow", "SDL_RestoreWindow", "SDL_MaximizeWindow",
        "SDL_MinimizeWindow", "SDL_SetWindowFullscreen", "SDL_SetWindowMouseGrab", "SDL_SetWindowKeyboardGrab", "SDL_FlashWindow",
        "SDL_SetWindowAlwaysOnTop", "SDL_SetWindowMouseRect", "nSDL_SetWindowMouseRect", "SDL_WarpMouseInWindow", "SDL_WarpMouseGlobal",
        "SDL_SetWindowRelativeMouseMode", "SDL_HideCursor", "SDL_CaptureMouse", "glfwShowWindow", "glfwFocusWindow",
        "glfwRequestWindowAttention", "glfwSetCursorPos", "glfwMaximizeWindow", "glfwRestoreWindow", "glfwIconifyWindow");
    private static final Set<String> GUARDED = Set.of("SDL_CreateWindow", "nSDL_CreateWindow", "SDL_CreatePopupWindow",
        "SDL_CreateWindowWithProperties", "glfwWindowHint", "glfwSetInputMode", "glfwSetWindowMonitor", "glfwCreateWindow", "nglfwCreateWindow");

    public static void main(String[] arguments) throws Exception {
        switch (arguments[0]) {
            case "offline" -> offline(Arrays.copyOfRange(arguments, 1, arguments.length));
            case "loaded" -> loaded();
            case "corrupt" -> corrupt();
            default -> throw new IllegalArgumentException("Unknown mode " + arguments[0]);
        }
    }

    private static void offline(String[] classpaths) throws Exception {
        int checked = 0;
        for (String classpath : classpaths) {
            URL[] urls = Arrays.stream(classpath.split(java.io.File.pathSeparator)).map(QuietTransformerTest::url).toArray(URL[]::new);
            try (URLClassLoader loader = new URLClassLoader(urls, null)) {
                for (String target : QuietTransformer.targets()) {
                    byte[] original = read(loader, target);
                    if (original == null) {
                        continue;
                    }
                    String source = loader.getResource(target + ".class").getPath();
                    checkClass(source.substring(source.lastIndexOf('/', source.indexOf('!')) + 1, source.indexOf('!')), target, original, loader);
                    checked++;
                }
            }
        }
        require(checked >= 3, "Expected SDLVideo, SDLMouse and GLFW in the supplied jars, checked " + checked);
        checkMissingNamesReported();
        checkUnexpectedDescriptorFails();
        require(!QuietTransformer.isTarget("org/lwjgl/sdl/SDLKeyboard"), "Only the three binding classes are targets");
        System.out.println("Quiet agent offline transform passed for " + checked + " binding classes");
    }

    private static void checkClass(String classpath, String target, byte[] original, ClassLoader loader) {
        QuietTransformer.Result result = QuietTransformer.transform(target, original, loader);
        require(result.missing().isEmpty(), target + " in " + classpath + " lacks listed methods " + result.missing());
        require(!result.patched().isEmpty(), target + " patched nothing");
        ClassFile classFile = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
            ClassHierarchyResolver.defaultResolver().orElse(ClassHierarchyResolver.ofResourceParsing(loader))));
        List<VerifyError> errors = classFile.verify(result.bytes());
        require(errors.isEmpty(), target + " fails verification: " + errors);
        ClassModel before = classFile.parse(original);
        ClassModel after = classFile.parse(result.bytes());
        Map<String, MethodModel> patched = new HashMap<>();
        for (MethodModel method : after.methods()) {
            patched.put(key(method), method);
        }
        require(patched.size() == before.methods().size(), target + " changed its method set");
        int noOps = 0;
        int guarded = 0;
        for (MethodModel method : before.methods()) {
            String name = method.methodName().stringValue();
            MethodModel rewritten = patched.get(key(method));
            require(rewritten != null, target + " lost " + key(method));
            require(rewritten.flags().flagsMask() == method.flags().flagsMask(), key(method) + " changed access flags");
            if (NO_OP.contains(name)) {
                checkNoOp(rewritten);
                require(result.patched().contains(name + method.methodType().stringValue()), key(method) + " missing from the patch log");
                noOps++;
            } else if (GUARDED.contains(name)) {
                checkGuarded(method, rewritten);
                require(result.patched().contains(name + method.methodType().stringValue()), key(method) + " missing from the patch log");
                guarded++;
            } else {
                require(Arrays.equals(codeBytes(method), codeBytes(rewritten)), key(method) + " is untargeted but its bytecode changed");
            }
        }
        require(result.patched().size() == noOps + guarded, target + " log lists methods outside the rule set: " + result.patched());
        System.out.println(target + " (" + classpath + "): " + noOps + " no-op, " + guarded + " guarded");
    }

    private static void checkNoOp(MethodModel method) {
        List<Instruction> instructions = instructions(method);
        for (Instruction instruction : instructions) {
            require(!(instruction instanceof InvokeInstruction), key(method) + " still invokes " + instruction);
            require(!(instruction instanceof FieldInstruction), key(method) + " still reads " + instruction);
        }
        Instruction last = instructions.get(instructions.size() - 1);
        require(last instanceof ReturnInstruction, key(method) + " does not end in a return");
        String descriptor = method.methodType().stringValue();
        if (descriptor.endsWith(")Z")) {
            require(instructions.size() == 2 && instructions.get(0) instanceof ConstantInstruction constant
                && Integer.valueOf(1).equals(constant.constantValue()), key(method) + " must return true");
        } else {
            require(descriptor.endsWith(")V") && instructions.size() == 1, key(method) + " must return immediately");
        }
    }

    private static void checkGuarded(MethodModel original, MethodModel rewritten) {
        List<Instruction> before = instructions(original);
        List<Instruction> after = instructions(rewritten);
        require(after.size() > before.size(), key(original) + " gained no guard");
        List<String> tail = after.subList(after.size() - before.size(), after.size()).stream().map(Object::toString).toList();
        List<String> originalText = before.stream().map(Object::toString).toList();
        require(tail.equals(originalText), key(original) + " no longer ends with its original body");
        List<Instruction> guard = after.subList(0, after.size() - before.size());
        String name = original.methodName().stringValue();
        switch (name) {
            case "SDL_CreateWindow", "nSDL_CreateWindow", "SDL_CreatePopupWindow" -> {
                require(constants(guard).contains(8L | 0x80000000L), key(original) + " does not force hidden and not focusable");
                require(constants(guard).stream().anyMatch(value -> value instanceof Long mask && (mask & 1L) == 0L && (mask & 256L) == 0L
                    && (mask & 32768L) == 0L && (mask & 16384L) == 0L && (mask & 1048576L) == 0L && (mask & 8L) != 0L),
                    key(original) + " does not strip fullscreen, grab, capture and relative mode");
            }
            case "SDL_CreateWindowWithProperties" -> {
                List<String> calls = guard.stream().filter(InvokeInstruction.class::isInstance).map(InvokeInstruction.class::cast)
                    .map(call -> call.owner().asInternalName() + "." + call.name().stringValue()).toList();
                require(calls.contains("org/lwjgl/sdl/SDLProperties.SDL_GetNumberProperty")
                    && calls.contains("org/lwjgl/sdl/SDLProperties.SDL_SetNumberProperty")
                    && calls.stream().filter(call -> call.endsWith("SDL_SetBooleanProperty")).count() == 7,
                    key(original) + " does not rewrite its creation properties: " + calls);
                require(constants(guard).containsAll(List.of("SDL.window.create.hidden", "SDL.window.create.focusable",
                    "SDL.window.create.fullscreen", "SDL.window.create.mouse_grabbed", "SDL.window.create.flags")),
                    key(original) + " misses a creation property");
            }
            case "glfwWindowHint" -> require(constants(guard).containsAll(List.of(0x20001, 0x20004, 0x2000C)),
                key(original) + " does not force visibility and focus hints off");
            case "glfwSetInputMode" -> require(constants(guard).containsAll(List.of(0x33001, 0x33005))
                && guard.stream().anyMatch(ReturnInstruction.class::isInstance), key(original) + " does not drop cursor and raw mouse modes");
            case "glfwSetWindowMonitor" -> require(guard.stream().anyMatch(ReturnInstruction.class::isInstance),
                key(original) + " does not drop monitor changes");
            case "glfwCreateWindow", "nglfwCreateWindow" -> {
                require(guard.get(0) instanceof ConstantInstruction zero && Long.valueOf(0L).equals(zero.constantValue())
                    && guard.get(1) instanceof StoreInstruction store && store.slot() == (name.equals("nglfwCreateWindow") ? 4 : 3),
                    key(original) + " does not clear the monitor argument");
                int index = 2;
                for (int hint : new int[] {0x20004, 0x20001, 0x2000C, 0x20007}) {
                    require(guard.get(index++) instanceof ConstantInstruction id && Integer.valueOf(hint).equals(id.constantValue())
                        && guard.get(index++) instanceof ConstantInstruction value && Integer.valueOf(0).equals(value.constantValue())
                        && guard.get(index++) instanceof InvokeInstruction call && call.owner().asInternalName().equals("org/lwjgl/glfw/GLFW")
                        && call.name().stringValue().equals("glfwWindowHint"), key(original) + " does not force off hint " + hint);
                }
            }
            default -> throw new AssertionError("Unexpected guarded method " + name);
        }
    }

    private static void checkMissingNamesReported() {
        byte[] synthetic = ClassFile.of().build(ClassDesc.ofInternalName("org/lwjgl/sdl/SDLMouse"), builder ->
            builder.withMethodBody("SDL_HideCursor", MethodTypeDesc.of(ConstantDescs.CD_boolean), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                code -> code.iconst_0().ireturn()));
        QuietTransformer.Result result = QuietTransformer.transform("org/lwjgl/sdl/SDLMouse", synthetic, ClassLoader.getSystemClassLoader());
        require(result.patched().equals(List.of("SDL_HideCursor()Z")), "Synthetic SDLMouse patch log was " + result.patched());
        require(result.missing().containsAll(List.of("SDL_WarpMouseInWindow", "SDL_WarpMouseGlobal", "SDL_SetWindowRelativeMouseMode",
            "SDL_CaptureMouse")), "Unmatched names were not reported: " + result.missing());
    }

    private static void checkUnexpectedDescriptorFails() {
        byte[] synthetic = ClassFile.of().build(ClassDesc.ofInternalName("org/lwjgl/sdl/SDLMouse"), builder ->
            builder.withMethodBody("SDL_HideCursor", MethodTypeDesc.of(ConstantDescs.CD_long), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                code -> code.lconst_0().lreturn()));
        try {
            QuietTransformer.transform("org/lwjgl/sdl/SDLMouse", synthetic, ClassLoader.getSystemClassLoader());
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("A listed method with an unexpected descriptor was accepted");
    }

    private static void loaded() throws Exception {
        require("true".equals(System.getProperty("automator.quietAgent")), "Agent did not set automator.quietAgent");
        ClassLoader loader = QuietTransformerTest.class.getClassLoader();
        int loadedCount = 0;
        for (String target : QuietTransformer.targets()) {
            String name = target.replace('/', '.');
            if (loader.getResource(target + ".class") == null) {
                continue;
            }
            Class.forName(name, false, loader);
            loadedCount++;
        }
        System.out.println("Loaded " + loadedCount + " binding classes without initialization");
    }

    private static void corrupt() throws Exception {
        ClassLoader loader = new ClassLoader(null) {
            @Override
            protected Class<?> findClass(String name) {
                byte[] garbage = {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0, 0, 69, 0};
                return defineClass(name, garbage, 0, garbage.length);
            }
        };
        try {
            Class.forName("org.lwjgl.sdl.SDLMouse", false, loader);
        } catch (Throwable ignored) {
        }
        System.out.println("Corrupt binding class loaded without halting the JVM");
    }

    private static List<Object> constants(List<Instruction> instructions) {
        List<Object> values = new ArrayList<>();
        for (Instruction instruction : instructions) {
            if (instruction instanceof ConstantInstruction constant) {
                values.add(constant.constantValue());
            }
        }
        return values;
    }

    private static List<Instruction> instructions(MethodModel method) {
        CodeModel code = method.code().orElseThrow(() -> new AssertionError(key(method) + " has no code"));
        List<Instruction> instructions = new ArrayList<>();
        for (CodeElement element : code) {
            if (element instanceof Instruction instruction) {
                instructions.add(instruction);
            }
        }
        return instructions;
    }

    private static byte[] codeBytes(MethodModel method) {
        return method.findAttribute(Attributes.code()).map(CodeAttribute::codeArray).orElse(new byte[0]);
    }

    private static String key(MethodModel method) {
        return method.methodName().stringValue() + method.methodType().stringValue();
    }

    private static byte[] read(ClassLoader loader, String target) throws IOException {
        try (InputStream input = loader.getResourceAsStream(target + ".class")) {
            return input == null ? null : input.readAllBytes();
        }
    }

    private static URL url(String path) {
        try {
            return Path.of(path).toUri().toURL();
        } catch (IOException failure) {
            throw new IllegalArgumentException(path, failure);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
