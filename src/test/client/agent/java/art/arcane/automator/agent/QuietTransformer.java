package art.arcane.automator.agent;

import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.FieldModel;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class QuietTransformer {
    private static final String SDL_VIDEO = "org/lwjgl/sdl/SDLVideo";
    private static final String SDL_MOUSE = "org/lwjgl/sdl/SDLMouse";
    private static final String GLFW = "org/lwjgl/glfw/GLFW";
    private static final ClassDesc SDL_PROPERTIES = ClassDesc.ofInternalName("org/lwjgl/sdl/SDLProperties");
    private static final ClassDesc CHAR_SEQUENCE = ClassDesc.of("java.lang.CharSequence");
    private static final ClassDesc ILLEGAL_STATE = ClassDesc.of("java.lang.IllegalStateException");
    private static final Map<String, Map<String, Rule>> RULES = rules();

    private QuietTransformer() {
    }

    public record Result(byte[] bytes, List<String> patched, List<String> missing) {
    }

    private enum Rule {
        NO_OP, WINDOW_FLAGS, WINDOW_PROPERTIES, GLFW_HINT, GLFW_INPUT_MODE, GLFW_MONITOR, GLFW_CREATE
    }

    public static Set<String> targets() {
        return RULES.keySet();
    }

    public static boolean isTarget(String internalName) {
        return RULES.containsKey(internalName);
    }

    public static Result transform(String internalName, byte[] bytes, ClassLoader loader) {
        Map<String, Rule> rules = RULES.get(internalName);
        if (rules == null) {
            throw new IllegalArgumentException("Not a quiet agent target: " + internalName);
        }
        ClassLoader resolverLoader = loader == null ? ClassLoader.getSystemClassLoader() : loader;
        ClassFile classFile = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
            ClassHierarchyResolver.defaultResolver().orElse(ClassHierarchyResolver.ofResourceParsing(resolverLoader))));
        ClassModel model = classFile.parse(bytes);
        if (!model.thisClass().asInternalName().equals(internalName)) {
            throw new IllegalStateException("Class bytes for " + internalName + " declare " + model.thisClass().asInternalName());
        }
        Constants constants = new Constants(model);
        List<String> patched = new ArrayList<>();
        Set<String> matched = new LinkedHashSet<>();
        for (MethodModel method : model.methods()) {
            Rule rule = rules.get(method.methodName().stringValue());
            if (rule == null) {
                continue;
            }
            validate(internalName, method, rule);
            matched.add(method.methodName().stringValue());
            patched.add(method.methodName().stringValue() + method.methodType().stringValue());
        }
        List<String> missing = new ArrayList<>();
        for (String name : rules.keySet()) {
            if (!matched.contains(name)) {
                missing.add(name);
            }
        }
        byte[] transformed = classFile.transformClass(model, ClassTransform.transformingMethods(
            method -> rules.containsKey(method.methodName().stringValue()),
            (builder, element) -> {
                if (element instanceof CodeModel code) {
                    MethodTypeDesc type = MethodTypeDesc.ofDescriptor(code.parent().orElseThrow().methodType().stringValue());
                    Rule rule = rules.get(code.parent().orElseThrow().methodName().stringValue());
                    if (rule == Rule.NO_OP) {
                        builder.withCode(body -> noOp(body, type));
                    } else {
                        builder.transformCode(code, guard(rule, type, constants));
                    }
                } else {
                    builder.with(element);
                }
            }));
        return new Result(transformed, List.copyOf(patched), List.copyOf(missing));
    }

    private static void validate(String owner, MethodModel method, Rule rule) {
        String name = owner + "." + method.methodName().stringValue() + method.methodType().stringValue();
        if ((method.flags().flagsMask() & ClassFile.ACC_STATIC) == 0 || method.code().isEmpty()) {
            throw new IllegalStateException(name + " is not a static method with code");
        }
        MethodTypeDesc type = MethodTypeDesc.ofDescriptor(method.methodType().stringValue());
        boolean valid = switch (rule) {
            case NO_OP -> type.returnType().equals(ConstantDescs.CD_boolean) || type.returnType().equals(ConstantDescs.CD_void);
            case WINDOW_FLAGS -> type.parameterCount() > 0 && type.parameterType(type.parameterCount() - 1).equals(ConstantDescs.CD_long)
                && type.returnType().equals(ConstantDescs.CD_long);
            case WINDOW_PROPERTIES -> type.parameterCount() == 1 && type.parameterType(0).equals(ConstantDescs.CD_int);
            case GLFW_HINT -> type.parameterCount() == 2 && type.parameterType(0).equals(ConstantDescs.CD_int)
                && type.parameterType(1).equals(ConstantDescs.CD_int);
            case GLFW_INPUT_MODE -> type.parameterCount() == 3 && type.parameterType(1).equals(ConstantDescs.CD_int)
                && type.returnType().equals(ConstantDescs.CD_void);
            case GLFW_MONITOR -> type.parameterCount() >= 2 && type.parameterType(1).equals(ConstantDescs.CD_long)
                && type.returnType().equals(ConstantDescs.CD_void);
            case GLFW_CREATE -> type.parameterCount() == 5 && type.parameterType(3).equals(ConstantDescs.CD_long);
        };
        if (!valid) {
            throw new IllegalStateException(name + " does not have the shape the " + rule + " patch expects");
        }
    }

    private static void noOp(CodeBuilder body, MethodTypeDesc type) {
        if (type.returnType().equals(ConstantDescs.CD_boolean)) {
            body.iconst_1().ireturn();
        } else {
            body.return_();
        }
    }

    private static CodeTransform guard(Rule rule, MethodTypeDesc type, Constants constants) {
        return new CodeTransform() {
            @Override
            public void atStart(CodeBuilder body) {
                switch (rule) {
                    case WINDOW_FLAGS -> {
                        int slot = slot(type, type.parameterCount() - 1);
                        body.lload(slot);
                        maskFlags(body, constants);
                        body.lstore(slot);
                    }
                    case WINDOW_PROPERTIES -> properties(body, constants);
                    case GLFW_HINT -> {
                        Label clear = body.newLabel();
                        Label keep = body.newLabel();
                        int[] hints = {constants.integer("GLFW_VISIBLE"), constants.integer("GLFW_FOCUSED"),
                            constants.integer("GLFW_FOCUS_ON_SHOW"), constants.integer("GLFW_FLOATING")};
                        for (int hint : hints) {
                            body.iload(0).loadConstant(hint).if_icmpeq(clear);
                        }
                        body.goto_(keep);
                        body.labelBinding(clear);
                        body.iconst_0().istore(1);
                        body.labelBinding(keep);
                    }
                    case GLFW_INPUT_MODE -> {
                        Label drop = body.newLabel();
                        Label keep = body.newLabel();
                        int slot = slot(type, 1);
                        body.iload(slot).loadConstant(constants.integer("GLFW_CURSOR")).if_icmpeq(drop);
                        body.iload(slot).loadConstant(constants.integer("GLFW_RAW_MOUSE_MOTION")).if_icmpne(keep);
                        body.labelBinding(drop);
                        body.return_();
                        body.labelBinding(keep);
                    }
                    case GLFW_MONITOR -> {
                        Label keep = body.newLabel();
                        body.lload(slot(type, 1)).lconst_0().lcmp().ifeq(keep);
                        body.return_();
                        body.labelBinding(keep);
                    }
                    case GLFW_CREATE -> {
                        body.lconst_0().lstore(slot(type, 3));
                        // GLFW defaults to a visible, focused window. A caller may reset the
                        // defaults and never set either hint before calling the native binding.
                        for (String hint : List.of("GLFW_VISIBLE", "GLFW_FOCUSED", "GLFW_FOCUS_ON_SHOW", "GLFW_FLOATING")) {
                            body.loadConstant(constants.integer(hint)).iconst_0().invokestatic(ClassDesc.ofInternalName(GLFW),
                                "glfwWindowHint", MethodTypeDesc.ofDescriptor("(II)V"));
                        }
                    }
                    case NO_OP -> throw new IllegalStateException("No-op methods are replaced, not guarded");
                }
            }

            @Override
            public void accept(CodeBuilder body, CodeElement element) {
                body.with(element);
            }
        };
    }

    private static void maskFlags(CodeBuilder body, Constants constants) {
        long strip = constants.number("SDL_WINDOW_FULLSCREEN") | constants.number("SDL_WINDOW_MINIMIZED") | constants.number("SDL_WINDOW_MAXIMIZED")
            | constants.number("SDL_WINDOW_MOUSE_GRABBED") | constants.number("SDL_WINDOW_KEYBOARD_GRABBED")
            | constants.number("SDL_WINDOW_MOUSE_CAPTURE") | constants.number("SDL_WINDOW_MOUSE_RELATIVE_MODE")
            | constants.number("SDL_WINDOW_ALWAYS_ON_TOP");
        long force = constants.number("SDL_WINDOW_HIDDEN") | constants.number("SDL_WINDOW_NOT_FOCUSABLE");
        body.loadConstant(~strip).land().loadConstant(force).lor();
    }

    private static void properties(CodeBuilder body, Constants constants) {
        String flags = constants.text("SDL_PROP_WINDOW_CREATE_FLAGS_NUMBER");
        MethodTypeDesc getNumber = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_int, CHAR_SEQUENCE, ConstantDescs.CD_long);
        MethodTypeDesc setNumber = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int, CHAR_SEQUENCE, ConstantDescs.CD_long);
        MethodTypeDesc setBoolean = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int, CHAR_SEQUENCE, ConstantDescs.CD_boolean);
        body.iload(0).loadConstant(flags).iload(0).loadConstant(flags).lconst_0().invokestatic(SDL_PROPERTIES, "SDL_GetNumberProperty", getNumber);
        maskFlags(body, constants);
        body.invokestatic(SDL_PROPERTIES, "SDL_SetNumberProperty", setNumber);
        requireTrue(body, flags);
        Map<String, Boolean> values = new LinkedHashMap<>();
        values.put("SDL_PROP_WINDOW_CREATE_HIDDEN_BOOLEAN", true);
        values.put("SDL_PROP_WINDOW_CREATE_FOCUSABLE_BOOLEAN", false);
        values.put("SDL_PROP_WINDOW_CREATE_FULLSCREEN_BOOLEAN", false);
        values.put("SDL_PROP_WINDOW_CREATE_MAXIMIZED_BOOLEAN", false);
        values.put("SDL_PROP_WINDOW_CREATE_MINIMIZED_BOOLEAN", false);
        values.put("SDL_PROP_WINDOW_CREATE_MOUSE_GRABBED_BOOLEAN", false);
        values.put("SDL_PROP_WINDOW_CREATE_ALWAYS_ON_TOP_BOOLEAN", false);
        for (Map.Entry<String, Boolean> value : values.entrySet()) {
            String property = constants.text(value.getKey());
            body.iload(0).loadConstant(property);
            if (value.getValue()) {
                body.iconst_1();
            } else {
                body.iconst_0();
            }
            body.invokestatic(SDL_PROPERTIES, "SDL_SetBooleanProperty", setBoolean);
            requireTrue(body, property);
        }
    }

    private static void requireTrue(CodeBuilder body, String property) {
        Label done = body.newLabel();
        body.ifne(done);
        body.new_(ILLEGAL_STATE).dup().loadConstant("Quiet agent could not set window property " + property)
            .invokespecial(ILLEGAL_STATE, ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String)).athrow();
        body.labelBinding(done);
    }

    private static int slot(MethodTypeDesc type, int parameter) {
        int slot = 0;
        for (int index = 0; index < parameter; index++) {
            ClassDesc parameterType = type.parameterType(index);
            slot += parameterType.equals(ConstantDescs.CD_long) || parameterType.equals(ConstantDescs.CD_double) ? 2 : 1;
        }
        return slot;
    }

    private static Map<String, Map<String, Rule>> rules() {
        Map<String, Rule> video = new LinkedHashMap<>();
        for (String name : List.of("SDL_ShowWindow", "SDL_RaiseWindow", "SDL_RestoreWindow", "SDL_MaximizeWindow", "SDL_MinimizeWindow",
            "SDL_SetWindowFullscreen", "SDL_SetWindowMouseGrab", "SDL_SetWindowKeyboardGrab", "SDL_FlashWindow", "SDL_SetWindowAlwaysOnTop",
            "SDL_SetWindowMouseRect", "nSDL_SetWindowMouseRect")) {
            video.put(name, Rule.NO_OP);
        }
        video.put("SDL_CreateWindow", Rule.WINDOW_FLAGS);
        video.put("nSDL_CreateWindow", Rule.WINDOW_FLAGS);
        video.put("SDL_CreatePopupWindow", Rule.WINDOW_FLAGS);
        video.put("SDL_CreateWindowWithProperties", Rule.WINDOW_PROPERTIES);
        Map<String, Rule> mouse = new LinkedHashMap<>();
        for (String name : List.of("SDL_WarpMouseInWindow", "SDL_WarpMouseGlobal", "SDL_SetWindowRelativeMouseMode", "SDL_HideCursor",
            "SDL_CaptureMouse")) {
            mouse.put(name, Rule.NO_OP);
        }
        Map<String, Rule> glfw = new LinkedHashMap<>();
        for (String name : List.of("glfwShowWindow", "glfwFocusWindow", "glfwRequestWindowAttention", "glfwSetCursorPos", "glfwMaximizeWindow",
            "glfwRestoreWindow", "glfwIconifyWindow")) {
            glfw.put(name, Rule.NO_OP);
        }
        glfw.put("glfwWindowHint", Rule.GLFW_HINT);
        glfw.put("glfwSetInputMode", Rule.GLFW_INPUT_MODE);
        glfw.put("glfwSetWindowMonitor", Rule.GLFW_MONITOR);
        glfw.put("glfwCreateWindow", Rule.GLFW_CREATE);
        glfw.put("nglfwCreateWindow", Rule.GLFW_CREATE);
        Map<String, Map<String, Rule>> rules = new LinkedHashMap<>();
        rules.put(SDL_VIDEO, Map.copyOf(video));
        rules.put(SDL_MOUSE, Map.copyOf(mouse));
        rules.put(GLFW, Map.copyOf(glfw));
        return Map.copyOf(rules);
    }

    private static final class Constants {
        private final Map<String, ConstantDesc> values = new LinkedHashMap<>();
        private final String owner;

        private Constants(ClassModel model) {
            owner = model.thisClass().asInternalName();
            for (FieldModel field : model.fields()) {
                field.findAttribute(Attributes.constantValue()).ifPresent(attribute ->
                    values.put(field.fieldName().stringValue(), attribute.constant().constantValue()));
            }
        }

        private ConstantDesc value(String name) {
            ConstantDesc value = values.get(name);
            if (value == null) {
                throw new IllegalStateException(owner + " lacks constant " + name);
            }
            return value;
        }

        private long number(String name) {
            if (value(name) instanceof Long number) {
                return number;
            }
            throw new IllegalStateException(owner + "." + name + " is not a long constant");
        }

        private int integer(String name) {
            if (value(name) instanceof Integer number) {
                return number;
            }
            throw new IllegalStateException(owner + "." + name + " is not an int constant");
        }

        private String text(String name) {
            if (value(name) instanceof String text) {
                return text;
            }
            throw new IllegalStateException(owner + "." + name + " is not a string constant");
        }
    }
}
