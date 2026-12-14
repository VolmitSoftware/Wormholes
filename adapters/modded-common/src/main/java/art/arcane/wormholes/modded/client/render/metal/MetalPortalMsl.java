package art.arcane.wormholes.modded.client.render.metal;

import art.arcane.wormholes.modded.client.render.StreamedShading;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Metal Shaders compiles Wormholes' GLSL through SPIRV-Cross and lets a mod rewrite the MSL per pipeline. These rewrites
 * light the portal block pipelines with Metal Shaders' own functions and replace the portal sky stage outright. Every
 * added line sits behind {@code MCOPT_HDR}, which Metal Shaders defines only for the variant it compiles for an HDR
 * target, so the plain variant stays the game's shader.
 */
final class MetalPortalMsl {
    private static final String VERTEX_FLIP = "    out.gl_Position.y = -(out.gl_Position.y);";
    private static final String POSITION_MEMBER = "    float4 gl_Position [[position]];";
    private static final String FRAGMENT_ENTRY = "fragment main0_out main0(";
    private static final String RETURN = "return out;";
    private static final Pattern PORTAL_PARAM = Pattern.compile("constant Portal& (\\w+) \\[\\[buffer\\(");
    private static final Pattern TRANSFORMS_PARAM = Pattern.compile("constant DynamicTransforms& (\\w+) \\[\\[buffer\\(");
    private static final Pattern FOG_PARAM = Pattern.compile("constant Fog& (\\w+) \\[\\[buffer\\(");
    // The position comes from a SectionDraw push constant or ModelOffset on table-backed views.
    // Reuse the game's computed position regardless of how the translator names its buffers.
    private static final Pattern VERTEX_POSITION = Pattern.compile("\\bfloat3\\s+pos\\s*=\\s*in\\.Position\\s*\\+");
    private static final Pattern FRAGMENT_COLOR = Pattern.compile("float4 color = \\((.+) \\* in\\.vertexColor\\) \\* (\\w+)\\.ColorModulator;");
    private static final String VARYINGS = """
        #ifdef MCOPT_HDR
            float3 wormholesView [[user(locn12)]];
            float3 wormholesDest [[user(locn13)]];
            float4 wormholesColor [[user(locn14)]];
            float2 wormholesLight [[user(locn15)]];
            float2 wormholesShade [[user(locn16)]] [[flat]];
        #endif
        """;
    private static final String FRAGMENT_PARAMS = """

        #ifdef MCOPT_HDR
            , constant ShadeFrame& wormholesSF [[buffer(16)]], constant ShadeLook& wormholesSL [[buffer(17)]], constant ShadeGpu& wormholesSG [[buffer(18)]]
            , constant ShadeResources& wormholesSR [[buffer(19)]], depth2d_array<float> wormholesShadow [[texture(16)]], sampler wormholesShadowCmp [[sampler(12)]]
            , texture2d<half> wormholesLut [[texture(17)]], sampler wormholesLutSmplr [[sampler(13)]], float4 wormholesFrag [[position]]
            , constant WormholesPortal& wormholesPortal [[buffer(MCOPT_SLOT_Portal)]]
        #ifdef MCOPT_SLOT_PortalShadow
            , texture2d<float> wormholesCasterMap [[texture(MCOPT_SLOT_PortalShadow)]]
        #endif
        #ifdef SHADE_DYNLIGHT
            , constant ShadeDynLights& wormholesDL [[buffer(24)]], texture3d<half> wormholesDLIrr [[texture(24)]], texture3d<half> wormholesDLDir [[texture(25)]]
        #endif
        #endif
        """;

    private static final String SKY_UNIFORMS = """
        struct DynamicTransforms
        {
            float4x4 ModelViewMat;
            float4x4 TextureMat;
            float4 ColorModulator;
            float3 ModelOffset;
        };

        struct Fog
        {
            float4 FogColor;
            float FogEnvironmentalStart;
            float FogEnvironmentalEnd;
            float FogRenderDistanceStart;
            float FogRenderDistanceEnd;
            float FogSkyEnd;
            float FogCloudsEnd;
        };

        """;

    private static final String WATER_PARAMS = """
        #ifdef MCOPT_HDR
            , texture2d<half> wormholesScene [[texture(18)]], depth2d<float> wormholesDepth [[texture(19)]], constant ShadeWaterParams& wormholesWP [[buffer(23)]]
            , texture2d<half> wormholesWaves [[texture(20)]], texture2d<float> wormholesCoarse [[texture(21)]], texture2d<half> wormholesDetail [[texture(22)]]
        #endif
        """;

    private static final String SKY_LOOKUP = "shadeSkyLookup(";
    private static final String WATER_SKY = "wormholesWaterSky(";
    private static final String WATER_SKY_DECLARATION = "static float3 wormholesWaterSky(float3 dir, texture2d<half> lut, sampler s, constant ShadeFrame &f, float uMin = 0.0);\n";

    private static final String CLOUD_SKY = "static CloudResult cloudSky(";
    private static final List<String> CLOUD_SKY_PARAMS = List.of("float3", "int", "int", "int", "float", "constant ShadeFrame &",
        "constant CloudParams &", "texture2d<half>", "texture3d<half>", "texture2d<half>", "sampler", "float", "bool", "float", "thread float &");

    private static final Pattern NOISE_SAMPLE = Pattern.compile("noise\\.sample\\(cloudRep(?:Mip)?, (.*?), level\\(([^()]*)\\)\\)");
    private static final String NOISE_VOLUME = "texture3d<half> noise";
    private static final Pattern FUNCTION_CONSTANT = Pattern.compile("constant (\\w+) (\\w+) \\[\\[function_constant\\(\\d+\\)\\]\\];");
    private static final String NOISE_LAYERS = "texture2d<half> noise";
    /**
     * The storm looks the portal sky's cloud march is built with: both (function constant 3, bits 0 and 1). Metal Shaders
     * builds its own march per value of {@code CloudParams.looks}, which names the looks whose parameters are non-zero this
     * frame; the looks' code reads those parameters and adds nothing while they are zero, so one pipeline with both draws
     * every frame as the mod's pipeline for that frame's value does. The march's other constants (0-2: dev bits, mode
     * bits, style) stay unset, which is the mod's own spelling for reading them from {@code CloudParams} each frame.
     */
    private static final String CLOUD_LOOKS = "#define CLOUD_DEFAULT_SKY_LOOKS 3\n";
    private static final Pattern STAGE_INPUT = Pattern.compile("\\bin\\.|\\buv\\b");
    private static final String LUT_ENTRY = "fragment half4 shade_lut_fs(";
    private static final String LUT_DIRECTION = "float3 dir = shadeLutDirection(uv, f);";
    private static final String SKY_TEXEL = "static half4 wormholesSkyTexel(float3 dir, constant ShadeFrame &f, constant ShadeLook &L) {\n\tfloat3 transmittance;";
    private static final String NOISE_LOOKUP = """
        // Each volume mip starts below the previous one's padded slices (MetalCloudTextures.packSlices).
        constant int wormholesLevelY[7] = {%s};
        static inline half4 wormholesNoise(texture2d<half> atlas, float3 p, float lod) {
            constexpr sampler linear(coord::pixel, address::clamp_to_edge, filter::linear);
            int mip = int(clamp(lod + 0.5, 0.0, 6.0));
            int size = 64 >> mip;
            float3 q = fract(p) * float(size);
            float z = q.z - 0.5;
            int a = int(floor(z)) & (size - 1);
            int b = (a + 1) & (size - 1);
            float2 uv = q.xy + float2(1, wormholesLevelY[mip] + 1);
            float2 lo = float2(a & 7, a >> 3) * float(size + 2);
            float2 hi = float2(b & 7, b >> 3) * float(size + 2);
            return mix(atlas.sample(linear, uv + lo, level(0.0)), atlas.sample(linear, uv + hi, level(0.0)), half(fract(z)));
        }

        """.formatted(IntStream.range(0, MetalCloudTextures.NOISE_MIPS)
            .mapToObj(i -> Integer.toString(MetalCloudTextures.levelOffset(i))).collect(Collectors.joining(", ")));

    private final String prelude;
    private final String waterPrelude;
    private final String look;
    private final String skyTexel;
    private final String block;
    private final String water;
    private final String skyVertex;
    private final String skyFragment;
    private final String clouds;

    /**
     * @param prelude      Metal Shaders' shading prelude
     * @param waterPrelude its weather and water module sources for a translucent stage, or empty when the water module is off;
     *                     their sky look-ups go through {@code wormholesWaterSky} (portal_water.metal), which reads the
     *                     destination's sky where the camera's look-up table is another dimension's
     * @param clouds       its cloud march source ({@code clouds.metal}), whose noise volume the sky stage reads from a slice atlas
     * @param skyLut       its sky look-up table pass ({@code sky_lut.metal}), whose texel the sky stage evaluates for another dimension's overworld
     */
    MetalPortalMsl(String prelude, String waterPrelude, String clouds, String skyLut) {
        this.prelude = unspecialized(Objects.requireNonNull(prelude, "prelude"));
        this.waterPrelude = unspecialized(Objects.requireNonNull(waterPrelude, "waterPrelude")).replace(SKY_LOOKUP, WATER_SKY);
        look = resource("portal_look.metal");
        skyTexel = skyTexel(Objects.requireNonNull(skyLut, "skyLut"));
        block = "#define WORMHOLES_CLOUD_FLOAT4S " + StreamedShading.CLOUD_BYTES / 16 + "\n" + resource("portal_block.metal");
        water = waterPrelude.isEmpty() ? "" : waterSource(waterPrelude);
        skyVertex = resource("portal_sky.vs.metal");
        skyFragment = resource("portal_sky.fs.metal");
        this.clouds = layeredNoise(cloudAtmosphere(Objects.requireNonNull(clouds, "clouds")));
    }

    /** Pass the clear sky already evaluated for this ray into the march. Its LUT belongs to the
     * main camera, which can be in the Nether. Keep the module's other callers on their own LUT. */
    static String cloudAtmosphere(String source) {
        int start = source.indexOf(CLOUD_SKY);
        if (start < 0) {
            return source;
        }
        int end = closingParenthesis(source, start + CLOUD_SKY.length() - 1);
        int open = end < 0 ? -1 : source.indexOf('{', end);
        int close = open < 0 ? -1 : closingBrace(source, open);
        if (close < 0) {
            return source;
        }
        String lookup = "shadeSkyLookup(dir, lut, lutS, f)";
        String body = source.substring(end, close).replace(lookup, "(portalSky.x >= 0.0 ? portalSky : " + lookup + ")");
        return source.substring(0, end) + ", float3 portalSky = float3(-1.0)" + body + source.substring(close);
    }

    /** The cloud march, its function constants left unset, with its noise volume parameter and every sample of it rewritten for a layer array. */
    static String layeredNoise(String clouds) {
        if (!clouds.contains(NOISE_VOLUME)) {
            throw new IllegalStateException("The cloud march does not read a noise volume where expected");
        }
        String source = unspecialized(clouds);
        return CLOUD_LOOKS + NOISE_LOOKUP + NOISE_SAMPLE.matcher(source.replace(NOISE_VOLUME, NOISE_LAYERS)).replaceAll("wormholesNoise(noise, $1, $2)");
    }

    /**
     * Metal Shaders' source with every function constant declared as a plain constant of its type's zero and every test of
     * whether one is defined made false, which is the source unspecialised. The mod specialises its own passes with them;
     * a registered pipeline is built from its function without specialisation, which Metal refuses for a function that
     * declares any. A function constant on an argument has no unspecialised spelling and is refused.
     */
    static String unspecialized(String msl) {
        Matcher declaration = FUNCTION_CONSTANT.matcher(msl);
        StringBuilder out = new StringBuilder();
        List<String> names = new ArrayList<>();
        while (declaration.find()) {
            String type = declaration.group(1);
            String name = declaration.group(2);
            names.add(name);
            declaration.appendReplacement(out, Matcher.quoteReplacement("constant " + type + " " + name + " = " + type + "(0);"));
        }
        declaration.appendTail(out);
        String source = out.toString();
        for (String name : names) {
            source = source.replace("is_function_constant_defined(" + name + ")", "false");
        }
        if (source.contains("function_constant")) {
            throw new IllegalStateException("Metal Shaders' source specialises something other than a constant declaration with a function constant");
        }
        return source;
    }

    /**
     * Why the portal sky stage's call does not fit the cloud march in {@code clouds}, or null when it does. The stage calls
     * {@code cloudSky} with the parameter list Metal Shaders 2.0.2 declares; a mod build that declares another list would fail
     * the sky pipeline's compile, so the caller checks first and keeps the game's sky instead.
     */
    static String cloudSkyMismatch(String clouds) {
        int start = clouds.indexOf(CLOUD_SKY);
        if (start < 0) {
            return "The cloud march declares no cloudSky";
        }
        int open = start + CLOUD_SKY.length() - 1;
        int close = closingParenthesis(clouds, open);
        if (close < 0) {
            return "The cloudSky declaration is not closed";
        }
        List<String> types = new ArrayList<>();
        for (String param : clouds.substring(open + 1, close).split(",")) {
            types.add(paramType(param));
        }
        if (types.size() != CLOUD_SKY_PARAMS.size()) {
            return "cloudSky takes " + types.size() + " parameters where the portal sky passes " + CLOUD_SKY_PARAMS.size();
        }
        for (int index = 0; index < types.size(); index++) {
            if (!types.get(index).equals(CLOUD_SKY_PARAMS.get(index))) {
                return "cloudSky parameter " + (index + 1) + " is " + types.get(index) + " where the portal sky passes " + CLOUD_SKY_PARAMS.get(index);
            }
        }
        return null;
    }

    /** One declared parameter without its name, with whitespace collapsed and a reference written as {@code type &}. */
    private static String paramType(String param) {
        String collapsed = param.strip().replaceAll("\\s+", " ").replaceAll(" ?& ?", " & ");
        int name = collapsed.lastIndexOf(' ');
        String type = name < 0 ? collapsed : collapsed.substring(0, name);
        return type.endsWith("&") ? type.substring(0, type.length() - 1).strip() + " &" : type;
    }

    /**
     * The sky look-up table pass's per-texel radiance as a function of a direction, a frame and a look, or null when the
     * pass does not have the shape this rewrite expects (a fragment that derives its direction from the texel and reads
     * nothing else of its stage).
     */
    static String skyTexel(String lut) {
        int entry = lut.indexOf(LUT_ENTRY);
        int direction = entry < 0 ? -1 : lut.indexOf(LUT_DIRECTION, entry);
        int open = entry < 0 ? -1 : lut.indexOf('{', entry);
        if (direction < 0 || open > direction) {
            return null;
        }
        int close = closingBrace(lut, open);
        if (close < 0) {
            return null;
        }
        String body = lut.substring(direction + LUT_DIRECTION.length(), close + 1);
        if (STAGE_INPUT.matcher(body).find()) {
            return null;
        }
        return SKY_TEXEL + body + "\n";
    }

    /** Whether the sky stage can draw an overworld the camera is not in (the sky look-up table's texel was found). */
    boolean foreignSky() {
        return skyTexel != null;
    }

    // Metal 2.0.3 passes the active water settings to the detail sampler.
    private static String waterSource(String prelude) {
        String source = resource("portal_water.metal");
        return prelude.contains("shadeWaterDetailIn(ShadeWaterIn w, constant ShadeFrame &f, constant ShadeWaterParams")
            ? source.replace("shadeWaterDetailIn(wi, pf, detailTexture)", "shadeWaterDetailIn(wi, pf, wp, detailTexture)")
            : source;
    }

    /** Whether translucent stages shade water with Metal Shaders' water module. */
    boolean shadesWater() {
        return !water.isEmpty();
    }

    /** The portal block vertex stage with the raw colour, lightmap, view and destination positions and shade mode as extra outputs. */
    String blockVertex(String msl) {
        String portal = param(PORTAL_PARAM, msl, "Portal");
        String transforms = param(TRANSFORMS_PARAM, msl, "DynamicTransforms");
        if (!VERTEX_POSITION.matcher(msl).find() || !msl.contains(VERTEX_FLIP) || !msl.contains(POSITION_MEMBER)) {
            throw new IllegalStateException("The portal block vertex stage does not have the expected shape");
        }
        String outputs = """
            #ifdef MCOPT_HDR
                out.wormholesView = (%2$s.TextureMat * float4(pos, 0.0)).xyz;
                out.wormholesDest = (%2$s.TextureMat * float4(pos, 1.0)).xyz;
                out.wormholesColor = in.Color;
                out.wormholesLight = float2(in.UV2) * (1.0 / 240.0);
                out.wormholesShade = %1$s.Shade.xy;
            #endif
            """.formatted(portal, transforms);
        return msl.replace(POSITION_MEMBER, VARYINGS + POSITION_MEMBER).replace(VERTEX_FLIP, outputs + VERTEX_FLIP);
    }

    /** The portal block fragment stage lit by Metal Shaders after the game's own colour, cutout and fog have run. */
    String blockFragment(String msl) {
        return blockFragment(msl, false);
    }

    /** The translucent portal block fragment stage: water through Metal Shaders' water module, everything else lit as a block. */
    String translucentFragment(String msl) {
        return blockFragment(msl, shadesWater());
    }

    private String blockFragment(String msl, boolean shadeWater) {
        int entry = msl.indexOf(FRAGMENT_ENTRY);
        int inStart = msl.indexOf("struct main0_in\n{");
        int inEnd = inStart < 0 ? -1 : msl.indexOf("};", inStart);
        Matcher color = FRAGMENT_COLOR.matcher(msl);
        if (entry < 0 || inEnd < 0 || !color.find()) {
            throw new IllegalStateException("The portal block fragment stage does not have the expected shape");
        }
        String signature = msl.substring(entry, msl.indexOf('{', entry));
        String fog = param(FOG_PARAM, signature, "Fog");
        int close = closingParenthesis(msl, entry + FRAGMENT_ENTRY.length() - 1);
        int returned = msl.lastIndexOf(RETURN);
        if (close < 0 || returned < close) {
            throw new IllegalStateException("The portal block fragment stage has no return to light");
        }
        // RGSS can perform four texture reads. Both lighting paths need the same unmodulated texel.
        String sampled = "float4 wormholesTexel = " + color.group(1) + ";\n    "
            + "float4 color = (wormholesTexel * in.vertexColor) * " + color.group(2) + ".ColorModulator;";
        String fogRange = "float4(%1$s.FogEnvironmentalStart, %1$s.FogEnvironmentalEnd, %1$s.FogRenderDistanceStart, %1$s.FogRenderDistanceEnd)".formatted(fog);
        String lit = """
            #ifdef MCOPT_HDR
                float4 wormholesAlbedo = (wormholesTexel * in.wormholesColor) * %3$s.ColorModulator;
                %1$sout.fragColor = wormholesShadeBlock(out.fragColor, wormholesAlbedo, in.wormholesView, in.wormholesDest, in.wormholesLight, in.wormholesShade,
                    wormholesFrag, %2$s,
                    wormholesLut, wormholesLutSmplr, wormholesShadow, wormholesShadowCmp, wormholesSF, wormholesPortal, wormholesSL, wormholesSG, wormholesSR WORMHOLES_DL_ARGS WORMHOLES_SHADOW_ARGS);
            #endif
                """.formatted(shadeWater ? waterGate(fogRange) : "", fogRange, color.group(2));
        StringBuilder patched = new StringBuilder(msl.length() + prelude.length() + waterPrelude.length() + block.length() + water.length() + 2048);
        patched.append(prelude).append('\n').append(look).append('\n');
        if (shadeWater) {
            // The main camera owns the reflection history. Portal water has its own scene and depth.
            patched.append("\n#undef SHADE_WATER_RHIST\n").append(WATER_SKY_DECLARATION).append(waterPrelude).append('\n');
        }
        patched.append(block).append('\n');
        if (shadeWater) {
            if (skyTexel != null) {
                patched.append("#define WORMHOLES_SKY_TEXEL 1\n").append(skyTexel);
            }
            patched.append(water).append('\n');
        }
        patched.append(msl, 0, inEnd).append(VARYINGS);
        patched.append(msl, inEnd, close).append(FRAGMENT_PARAMS);
        if (shadeWater) {
            patched.append(WATER_PARAMS);
        }
        patched.append(msl, close, color.start()).append(sampled);
        patched.append(msl, color.end(), returned).append(lit);
        patched.append(msl, returned, msl.length());
        return patched.toString();
    }

    /** The portal sky vertex stage: a full-screen quad whose ray follows the portal camera into the destination's orientation. */
    String skyVertex() {
        return prelude + "\n" + SKY_UNIFORMS + skyVertex;
    }

    /** The portal sky fragment stage: Metal Shaders' sky along that ray and its clouds marched along it. */
    String skyFragment() {
        String texel = skyTexel == null ? "" : "#define WORMHOLES_SKY_TEXEL 1\n" + skyTexel;
        return prelude + "\n" + clouds + "\n" + look + "\n" + texel + SKY_UNIFORMS + skyFragment;
    }

    /** The water module's try at the fragment, which leaves the block lighting to run when the fragment is not water it shades. */
    private static String waterGate(String fogRange) {
        return "bool wormholesIsWater = wormholesShadeWater(out.fragColor, in.texCoord0, in.wormholesView, in.wormholesDest, in.wormholesLight, in.wormholesShade,\n"
            + "        in.wormholesColor, wormholesFrag, " + fogRange + ", wormholesPortal, wormholesLut, wormholesLutSmplr, wormholesShadow, wormholesShadowCmp,\n"
            + "        wormholesSF, wormholesSL, wormholesSG, wormholesSR, wormholesScene, wormholesDepth, wormholesWP, wormholesWaves, wormholesCoarse, wormholesDetail WORMHOLES_SHADOW_ARGS);\n"
            + "    if (!wormholesIsWater) ";
    }

    private static String param(Pattern pattern, String msl, String name) {
        Matcher matcher = pattern.matcher(msl);
        if (!matcher.find()) {
            throw new IllegalStateException("The portal block stage binds no " + name + " uniform");
        }
        return matcher.group(1);
    }

    private static int closingBrace(String msl, int open) {
        int depth = 0;
        for (int index = open; index < msl.length(); index++) {
            char character = msl.charAt(index);
            if (character == '{') {
                depth++;
            } else if (character == '}' && --depth == 0) {
                return index;
            }
        }
        return -1;
    }

    private static int closingParenthesis(String msl, int open) {
        int depth = 0;
        for (int index = open; index < msl.length(); index++) {
            char character = msl.charAt(index);
            if (character == '(') {
                depth++;
            } else if (character == ')' && --depth == 0) {
                return index;
            }
        }
        return -1;
    }

    private static String resource(String name) {
        try (InputStream in = MetalPortalMsl.class.getResourceAsStream("/assets/wormholes/shaders/metal/" + name)) {
            return new String(Objects.requireNonNull(in, name).readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not read the Metal portal shader " + name, failure);
        }
    }
}
