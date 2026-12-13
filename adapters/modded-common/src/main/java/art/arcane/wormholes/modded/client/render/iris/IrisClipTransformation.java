package art.arcane.wormholes.modded.client.render.iris;

import io.github.douira.glsl_transformer.ast.node.Identifier;
import io.github.douira.glsl_transformer.ast.node.TranslationUnit;
import io.github.douira.glsl_transformer.ast.node.Version;
import io.github.douira.glsl_transformer.ast.node.abstract_node.ASTNode;
import io.github.douira.glsl_transformer.ast.node.declaration.DeclarationMember;
import io.github.douira.glsl_transformer.ast.node.expression.Expression;
import io.github.douira.glsl_transformer.ast.node.expression.LiteralExpression;
import io.github.douira.glsl_transformer.ast.node.expression.ReferenceExpression;
import io.github.douira.glsl_transformer.ast.node.expression.binary.ArrayAccessExpression;
import io.github.douira.glsl_transformer.ast.node.expression.unary.FunctionCallExpression;
import io.github.douira.glsl_transformer.ast.node.expression.unary.MemberAccessExpression;
import io.github.douira.glsl_transformer.ast.node.type.specifier.ArraySpecifier;
import io.github.douira.glsl_transformer.ast.node.type.struct.StructDeclarator;
import io.github.douira.glsl_transformer.ast.print.ASTPrinter;
import io.github.douira.glsl_transformer.ast.query.Root;
import io.github.douira.glsl_transformer.ast.query.RootSupplier;
import io.github.douira.glsl_transformer.ast.transform.ASTInjectionPoint;
import io.github.douira.glsl_transformer.ast.transform.ASTParser;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;

import java.util.BitSet;
import java.util.EnumMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class IrisClipTransformation {
    public static final String UNIFORM = "wormholes_ClipPlane";
    public static final String VIEW_UNIFORM = "wormholes_ViewClipPlane";
    public static final String WORLD_UNIFORM = "wormholes_WorldClipPlane";
    public static final String DISTANT_DEPTH = "wormholes_ClipDepth";
    public static final int MAX_DISTANCES = 8;
    public static final String APERTURE_BLOCK = "wormholes_Aperture";
    public static final String APERTURE_PLANE = "wormholes_AperturePlane";
    public static final String APERTURE_CASTER_BLOCK = "wormholes_ApertureCaster";

    private static final String APERTURE_CELLS = "wormholes_ApertureCells";
    private static final String APERTURE_KEEP = "wormholes_ApertureKeep";
    private static final String APERTURE_CUT = "wormholes_ApertureCut";
    private static final String APERTURE_MIN = "wormholes_ApertureMin";
    private static final String APERTURE_MAX = "wormholes_ApertureMax";
    private static final String APERTURE_CAPPED = "wormholes_ApertureCapped";

    private static final String MAIN = "wormholes_clipMain";
    private static final String APERTURE_DISTANCE = "wormholes_ApertureDistance";
    private static final String APERTURE_MAIN = "wormholes_apertureMain";
    private static final Pattern VERSION = Pattern.compile("(?m)^\\s*#\\s*version\\s+(\\d+)\\b");
    private static final Pattern EARLY_FRAGMENT_TESTS = Pattern.compile("\\bearly_fragment_tests\\b");

    private IrisClipTransformation() {
    }

    public static String uniform(int distance) {
        return UNIFORM + distance;
    }

    public static String viewUniform(int distance) {
        return VIEW_UNIFORM + distance;
    }

    public static String worldUniform(int distance) {
        return WORLD_UNIFORM + distance;
    }

    public static Map<PatchShaderType, String> transform(Map<PatchShaderType, String> sources) {
        return transform(sources, Mode.NEAR);
    }

    public static Map<PatchShaderType, String> transformDistant(Map<PatchShaderType, String> sources) {
        return transform(sources, Mode.DISTANT);
    }

    /**
     * Clips a shadow program by its camera-relative position against {@link #WORLD_UNIFORM}: a layer's shadow map then
     * holds only what the layer shows, so a cut block's cap is not shadowed by the part of the block the cut removed.
     */
    public static Map<PatchShaderType, String> transformShadow(Map<PatchShaderType, String> sources) {
        return transform(sources, Mode.SHADOW);
    }

    /**
     * Clips a program on a device without clip distances: the vertex stage hands the fragment stage its model-view position's
     * distance to {@link #APERTURE_PLANE} (block {@link #APERTURE_BLOCK}), and the fragment stage discards the far side before
     * the pack's own main runs. A zero plane discards nothing.
     */
    public static Map<PatchShaderType, String> transformAperture(Map<PatchShaderType, String> sources) {
        return transformAperture(sources, false);
    }

    /**
     * Clips a shadow program to what a view's cut leaves of the destination: a fragment is discarded only on the far side of
     * the plane and only in a block the cut passes through inside the aperture, so the cut-away part of a capped block casts
     * nothing while every other block casts as it does in the destination. Block {@link #APERTURE_CASTER_BLOCK} carries the
     * map from the program's model-view space to the view's content space, the kept side's plane, the cut plane and the
     * box of block centres it caps, its {@code w} the plane's reach across one block.
     */
    public static Map<PatchShaderType, String> transformApertureCaster(Map<PatchShaderType, String> sources) {
        return transformAperture(sources, true);
    }

    private static Map<PatchShaderType, String> transformAperture(Map<PatchShaderType, String> sources, boolean caster) {
        for (PatchShaderType stage : new PatchShaderType[]{PatchShaderType.GEOMETRY, PatchShaderType.TESS_CONTROL, PatchShaderType.TESS_EVAL}) {
            if (sources.get(stage) != null) {
                throw new IllegalArgumentException("Aperture clipping does not pass through a " + stage + " stage");
            }
        }
        String vertexSource = sources.get(PatchShaderType.VERTEX);
        String fragmentSource = sources.get(PatchShaderType.FRAGMENT);
        if (vertexSource == null || fragmentSource == null) {
            throw new IllegalArgumentException("Aperture clipping needs a vertex and a fragment stage");
        }
        if (EARLY_FRAGMENT_TESTS.matcher(fragmentSource).find()) {
            throw new IllegalArgumentException("Aperture clipping cannot discard after early fragment tests");
        }
        ASTParser parser = new ASTParser();
        TranslationUnit vertex = parseAperture(parser, vertexSource);
        TranslationUnit fragment = parseAperture(parser, fragmentSource);
        Root vertexRoot = vertex.getRoot();
        String world = worldPosition(vertexRoot);
        if (world == null) {
            throw new IllegalArgumentException("Aperture clipping reaches no model-view position");
        }
        String model = sodium(vertexRoot) ? "u_ModelViewMatrix" : "iris_transforms.ModelViewMat";
        boolean midBlock = vertexRoot.identifierIndex.has("at_midBlock");
        parser.getLexer().version = vertex.getVersionStatement().version;
        vertexRoot.indexBuildSession(() -> {
            if (caster) {
                vertex.parseAndInjectNode(parser, ASTInjectionPoint.BEFORE_FUNCTIONS, "layout(std140) uniform " + APERTURE_CASTER_BLOCK
                    + " { mat4 " + APERTURE_CELLS + "; vec4 " + APERTURE_KEEP + "; vec4 " + APERTURE_CUT + "; vec4 " + APERTURE_MIN
                    + "; vec4 " + APERTURE_MAX + "; };");
                vertex.parseAndInjectNode(parser, ASTInjectionPoint.BEFORE_FUNCTIONS, "flat out float " + APERTURE_CAPPED + ";");
                if (!midBlock) {
                    vertex.parseAndInjectNode(parser, ASTInjectionPoint.BEFORE_FUNCTIONS, "in vec4 at_midBlock;");
                }
            } else {
                vertex.parseAndInjectNode(parser, ASTInjectionPoint.BEFORE_FUNCTIONS,
                    "layout(std140) uniform " + APERTURE_BLOCK + " { vec4 " + APERTURE_PLANE + "; };");
            }
            vertex.parseAndInjectNode(parser, ASTInjectionPoint.BEFORE_FUNCTIONS, "out float " + APERTURE_DISTANCE + ";");
            vertexRoot.rename("main", APERTURE_MAIN);
            String body;
            if (caster) {
                String centre = APERTURE_CELLS + " * (" + model + " * (" + world + " + vec4(at_midBlock.xyz * (127.0 / 64.0), 0.0)))";
                body = APERTURE_DISTANCE + " = dot(" + APERTURE_CELLS + " * (" + model + " * " + world + "), " + APERTURE_KEEP + "); "
                    + "vec4 wormholes_apertureCentre = " + centre + "; "
                    + APERTURE_CAPPED + " = abs(dot(wormholes_apertureCentre, " + APERTURE_CUT + ")) < " + APERTURE_MIN + ".w"
                    + " && all(greaterThanEqual(wormholes_apertureCentre.xyz, " + APERTURE_MIN + ".xyz))"
                    + " && all(lessThanEqual(wormholes_apertureCentre.xyz, " + APERTURE_MAX + ".xyz)) ? 1.0 : 0.0;";
            } else {
                body = APERTURE_DISTANCE + " = dot(" + model + " * " + world + ", " + APERTURE_PLANE + ");";
            }
            vertex.parseAndInjectNode(parser, ASTInjectionPoint.END, "void main() { " + APERTURE_MAIN + "(); " + body + " }");
        });
        parser.getLexer().version = fragment.getVersionStatement().version;
        fragment.getRoot().indexBuildSession(() -> {
            fragment.parseAndInjectNode(parser, ASTInjectionPoint.BEFORE_FUNCTIONS, "in float " + APERTURE_DISTANCE + ";");
            String discarded = APERTURE_DISTANCE + " < 0.0";
            if (caster) {
                fragment.parseAndInjectNode(parser, ASTInjectionPoint.BEFORE_FUNCTIONS, "flat in float " + APERTURE_CAPPED + ";");
                discarded = discarded + " && " + APERTURE_CAPPED + " > 0.5";
            }
            fragment.getRoot().rename("main", APERTURE_MAIN);
            fragment.parseAndInjectNode(parser, ASTInjectionPoint.END, "void main() { if (" + discarded + ") { discard; } "
                + APERTURE_MAIN + "(); }");
        });
        EnumMap<PatchShaderType, String> result = new EnumMap<>(PatchShaderType.class);
        result.putAll(sources);
        result.put(PatchShaderType.VERTEX, ASTPrinter.printSimple(vertex));
        result.put(PatchShaderType.FRAGMENT, ASTPrinter.printSimple(fragment));
        return result;
    }

    private static TranslationUnit parseAperture(ASTParser parser, String source) {
        Matcher version = VERSION.matcher(source);
        if (!version.find()) {
            throw new IllegalArgumentException("Shader has no version directive");
        }
        parser.getLexer().version = Version.fromNumber(Integer.parseInt(version.group(1)));
        TranslationUnit tree = parser.parseTranslationUnit(RootSupplier.PREFIX_UNORDERED_ED_EXACT, source);
        for (Identifier identifier : tree.getRoot().nodeIndex.getStream(Identifier.class).toList()) {
            String name = identifier.getName();
            if (name.startsWith(APERTURE_BLOCK) || name.equals(APERTURE_MAIN) || name.equals("wormholes_apertureCentre")) {
                throw new IllegalArgumentException("Shader uses reserved portal clipping identifier: " + name);
            }
        }
        return tree;
    }

    private static Map<PatchShaderType, String> transform(Map<PatchShaderType, String> sources, Mode mode) {
        ASTParser parser = new ASTParser();
        EnumMap<PatchShaderType, TranslationUnit> trees = new EnumMap<>(PatchShaderType.class);
        BitSet occupied = new BitSet(MAX_DISTANCES);
        for (Map.Entry<PatchShaderType, String> source : sources.entrySet()) {
            if (source.getValue() == null || source.getKey() == PatchShaderType.COMPUTE) {
                continue;
            }
            Matcher version = VERSION.matcher(source.getValue());
            if (!version.find()) {
                throw new IllegalArgumentException("Shader has no version directive");
            }
            parser.getLexer().version = Version.fromNumber(Integer.parseInt(version.group(1)));
            TranslationUnit tree = parser.parseTranslationUnit(RootSupplier.PREFIX_UNORDERED_ED_EXACT, source.getValue());
            inspect(tree, occupied);
            trees.put(source.getKey(), tree);
        }
        int distance = occupied.nextClearBit(0);
        if (distance >= MAX_DISTANCES) {
            throw new IllegalArgumentException("Shader uses every available clip distance");
        }
        PatchShaderType emitting = emittingStage(trees);
        boolean distant = mode == Mode.DISTANT;
        String world = mode == Mode.SHADOW && emitting == PatchShaderType.VERTEX ? worldPosition(trees.get(emitting).getRoot()) : null;
        if (mode == Mode.SHADOW && world == null) {
            throw new IllegalArgumentException("Shadow program reaches no camera-relative position at its final stage");
        }
        String distantProjection = distant && emitting != PatchShaderType.VERTEX ? distantProjection(trees, emitting) : null;
        EnumMap<PatchShaderType, String> result = new EnumMap<>(PatchShaderType.class);
        result.putAll(sources);
        for (Map.Entry<PatchShaderType, TranslationUnit> entry : trees.entrySet()) {
            TranslationUnit tree = entry.getValue();
            parser.getLexer().version = tree.getVersionStatement().version;
            boolean resized = resizeDeclarations(parser, tree, distance);
            if (entry.getKey() == emitting) {
                inject(parser, tree, emitting, distance, distant, distantProjection, world);
            }
            if (resized || entry.getKey() == emitting) {
                result.put(entry.getKey(), ASTPrinter.printSimple(tree));
            }
        }
        return result;
    }

    private static void inspect(TranslationUnit tree, BitSet occupied) {
        for (Identifier identifier : tree.getRoot().nodeIndex.getStream(Identifier.class).toList()) {
            String name = identifier.getName();
            if (name.startsWith(UNIFORM) || name.startsWith(VIEW_UNIFORM) || name.startsWith(WORLD_UNIFORM) || name.equals(MAIN) || name.equals(DISTANT_DEPTH)) {
                throw new IllegalArgumentException("Shader uses reserved portal clipping identifier: " + name);
            }
            if (!name.equals("gl_ClipDistance")) {
                continue;
            }
            ASTNode parent = identifier.getParent();
            if (parent instanceof DeclarationMember || parent instanceof StructDeclarator) {
                continue;
            }
            if (!(parent instanceof ReferenceExpression || parent instanceof MemberAccessExpression)
                || !(parent.getParent() instanceof ArrayAccessExpression access)
                || access.getLeft() != parent
                || !(access.getRight() instanceof LiteralExpression literal) || !literal.isInteger()) {
                throw new IllegalArgumentException("Shader clip distances require literal component indexes");
            }
            long index = literal.getInteger();
            if (index < 0 || index >= MAX_DISTANCES) {
                throw new IllegalArgumentException("Shader clip distance index exceeds device limits");
            }
            occupied.set((int) index);
        }
    }

    private static PatchShaderType emittingStage(Map<PatchShaderType, TranslationUnit> trees) {
        if (trees.containsKey(PatchShaderType.GEOMETRY)) {
            return PatchShaderType.GEOMETRY;
        }
        if (trees.containsKey(PatchShaderType.TESS_EVAL)) {
            return PatchShaderType.TESS_EVAL;
        }
        if (trees.containsKey(PatchShaderType.VERTEX)) {
            return PatchShaderType.VERTEX;
        }
        throw new IllegalArgumentException("Shader has no vertex emitting stage");
    }

    private static boolean resizeDeclarations(ASTParser parser, TranslationUnit tree, int distance) {
        boolean resized = false;
        for (Identifier identifier : tree.getRoot().nodeIndex.getStream(Identifier.class).toList()) {
            if (!identifier.getName().equals("gl_ClipDistance")) {
                continue;
            }
            ArraySpecifier array = switch (identifier.getParent()) {
                case DeclarationMember member -> member.getArraySpecifier();
                case StructDeclarator member -> member.getArraySpecifier();
                default -> null;
            };
            if (array == null) {
                continue;
            }
            if (array.getDimensions().size() != 1) {
                throw new IllegalArgumentException("Shader clip distance declaration must be one dimensional");
            }
            Expression dimension = array.getDimensions().getFirst();
            if (dimension == null) {
                continue;
            }
            if (!(dimension instanceof LiteralExpression literal) || !literal.isInteger()) {
                throw new IllegalArgumentException("Shader clip distance array size must be literal");
            }
            if (literal.getInteger() <= distance) {
                dimension.replaceByAndDelete(parser.parseExpression(tree.getRoot(), Integer.toString(distance + 1)));
                resized = true;
            }
        }
        return resized;
    }

    private static String distantProjection(Map<PatchShaderType, TranslationUnit> trees, PatchShaderType stage) {
        TranslationUnit emitting = trees.get(stage);
        TranslationUnit vertex = trees.get(PatchShaderType.VERTEX);
        for (TranslationUnit tree : new TranslationUnit[]{emitting, vertex}) {
            if (tree == null) {
                continue;
            }
            for (String projection : new String[]{"dhProjection", "iris_ProjectionMatrix"}) {
                for (Identifier identifier : tree.getRoot().nodeIndex.getStream(Identifier.class).toList()) {
                    if (identifier.getName().equals(projection) && identifier.getParent() instanceof ReferenceExpression) {
                        return projection;
                    }
                }
            }
        }
        throw new IllegalArgumentException("Distant shader has no projection uniform");
    }

    private static void inject(ASTParser parser, TranslationUnit tree, PatchShaderType stage, int distance,
                               boolean distant, String distantProjection, String world) {
        Root root = tree.getRoot();
        String view = world != null || distant || stage != PatchShaderType.VERTEX ? null : viewPosition(root);
        String uniform = world != null ? worldUniform(distance) : view != null ? viewUniform(distance) : uniform(distance);
        String position = world != null ? world : view != null ? view : "gl_Position";
        if (distant) {
            if (stage == PatchShaderType.VERTEX) {
                if (!root.identifierIndex.has("getVertexPosition")) {
                    throw new IllegalArgumentException("Distant vertex shader has no decoded camera-relative position");
                }
                position = "getVertexPosition()";
            } else {
                String inverse = distantProjection.equals("dhProjection") ? "dhProjectionInverse" : "iris_ProjectionMatrixInverse";
                position = "iris_ModelViewMatrixInverse * " + inverse + " * vec4(gl_Position.xy, dot(gl_Position.zw, "
                    + DISTANT_DEPTH + "), gl_Position.w)";
            }
        }
        String assignment = "gl_ClipDistance[" + distance + "] = dot(" + position + ", " + uniform + ")";
        root.indexBuildSession(() -> {
            tree.parseAndInjectNode(parser, ASTInjectionPoint.BEFORE_FUNCTIONS, "uniform vec4 " + uniform + ";");
            if (distant && stage != PatchShaderType.VERTEX) {
                tree.parseAndInjectNode(parser, ASTInjectionPoint.BEFORE_FUNCTIONS, "uniform vec2 " + DISTANT_DEPTH + ";");
                String inverse = distantProjection.equals("dhProjection") ? "dhProjectionInverse" : "iris_ProjectionMatrixInverse";
                for (String matrix : new String[]{"iris_ModelViewMatrixInverse", inverse}) {
                    if (!root.identifierIndex.has(matrix)) {
                        tree.parseAndInjectNode(parser, ASTInjectionPoint.BEFORE_FUNCTIONS, "uniform mat4 " + matrix + ";");
                    }
                }
            }
            if (stage == PatchShaderType.GEOMETRY) {
                injectEmissions(parser, tree, assignment);
                return;
            }
            root.rename("main", MAIN);
            tree.parseAndInjectNode(parser, ASTInjectionPoint.END, "void main() { " + MAIN + "(); " + assignment + "; }");
        });
    }

    /**
     * The view-space position of the vertex as the program's own model-view places it, before any projection: a pack may
     * remap clip space after projecting (temporal upscaling, jitter), which no clip-space plane can follow. Null where the
     * program reaches no model-view position, which then clips its final clip-space position.
     */
    private static String viewPosition(Root root) {
        String world = worldPosition(root);
        if (world == null) {
            return null;
        }
        return (sodium(root) ? "u_ModelViewMatrix" : "iris_transforms.ModelViewMat") + " * " + world;
    }

    /** The vertex position relative to the camera, before the program's model-view rotates it into its view. */
    private static String worldPosition(Root root) {
        if (sodium(root)) {
            return "getVertexPosition()";
        }
        if (!root.identifierIndex.has("iris_transforms")) {
            return null;
        }
        String position = root.identifierIndex.has("iris_cloudPos") ? "iris_cloudPos"
            : root.identifierIndex.has("iris_Position") ? "iris_Position" : null;
        if (position == null) {
            return null;
        }
        if (offsetPlaced(root)) {
            position = position + " + iris_transforms.ModelOffset";
        }
        return "vec4(" + position + ", 1.0)";
    }

    private static boolean sodium(Root root) {
        return root.identifierIndex.has("u_ModelViewMatrix") && root.identifierIndex.has("getVertexPosition");
    }

    private static boolean offsetPlaced(Root root) {
        for (Identifier identifier : root.identifierIndex.get("ModelOffset")) {
            if (identifier.getParent() instanceof MemberAccessExpression) {
                return true;
            }
        }
        return false;
    }

    private enum Mode {
        NEAR,
        DISTANT,
        SHADOW
    }

    private static void injectEmissions(ASTParser parser, TranslationUnit tree, String assignment) {
        Root root = tree.getRoot();
        for (FunctionCallExpression call : root.nodeIndex.getStream(FunctionCallExpression.class).toList()) {
            if (call.getFunctionName() == null) {
                continue;
            }
            String name = call.getFunctionName().getName();
            if (name.equals("EmitVertex") || name.equals("EmitStreamVertex")) {
                String emission = ASTPrinter.printSimple(call);
                call.replaceByAndDelete(parser.parseExpression(root, "(" + assignment + ", " + emission + ")"));
            }
        }
    }
}
