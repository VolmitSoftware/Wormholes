package art.arcane.wormholes.modded.client.render.metal;

import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** The rewrites against the MSL that Metal Shaders' SPIRV-Cross translation emits for the portal block pipelines. */
public class MetalPortalMslTest {
    private static final String PRELUDE = "// prelude\n";
    private static final String WATER = "// water\nconstant bool WATER_GI_SET [[function_constant(43)]];\n"
        + "constant bool waterGiEnabled = is_function_constant_defined(WATER_GI_SET) && WATER_GI_SET;\n";
    private static final String CLOUDS = "constant int CLOUD_FC_DEV [[function_constant(0)]];\nconstant int CLOUD_FC_MODE [[function_constant(1)]];\n"
        + "constant float CLOUD_FC_STYLE [[function_constant(2)]];\nconstant bool cloudFc = is_function_constant_defined(CLOUD_FC_DEV) && is_function_constant_defined(CLOUD_FC_MODE) && is_function_constant_defined(CLOUD_FC_STYLE);\n"
        + "constant int CLOUD_FC_SKY_LOOKS [[function_constant(3)]];\nconstant int cloudLooks = is_function_constant_defined(CLOUD_FC_SKY_LOOKS) ? CLOUD_FC_SKY_LOOKS : CLOUD_DEFAULT_SKY_LOOKS;\n"
        + "constant int cloudFcDev = cloudFc ? CLOUD_FC_DEV : 0;\nconstant int cloudFcMode = cloudFc ? CLOUD_FC_MODE : 0;\nconstant float cloudFcStyle = cloudFc ? CLOUD_FC_STYLE : 0.0;\n"
        + "static float cloudDensity(float3 p, texture3d<half> noise) {\n\thalf4 n = noise.sample(cloudRepMip, n3 * CLOUD_NOISE_SCALE, level(lod));\n"
        + "\thalf4 m = q >= 2 ? noise.sample(cloudRepMip, cloudNoisePos(xz[0], yq[0], c) * CLOUD_DETAIL_SCALE, level(lod + 1.0)) : half4(0.0h);\n"
        + "\thalf4 o = noise.sample(cloudRep, n3 * CLOUD_NOISE_SCALE, level(lod));\n}\n";
    private static final String SKY_LUT = "fragment half4 shade_lut_fs(ShadeLutOut in [[stage_in]], constant ShadeFrame &f [[buffer(16)]], constant ShadeLook &L [[buffer(17)]]) {\n"
        + "\tfloat2 uv = (in.position.xy - 0.5) / float2(SHADE_LUT_W - 1, SHADE_LUT_H - 1);\n\tfloat3 transmittance;\n\tfloat3 dir = shadeLutDirection(uv, f);\n"
        + "\tfloat3 sky = shadeSkyRadiance(dir, f, transmittance, true, false);\n\tif (L.skyGoldZ.w > 0.0) { sky *= L.look2b.rgb; }\n"
        + "\treturn half4(half3(min(shadeAwaySunset(sky, dir, f), 60000.0)), 1.0h);\n}\n";
    private final MetalPortalMsl msl = new MetalPortalMsl(PRELUDE, "", CLOUDS, SKY_LUT);
    private final MetalPortalMsl water = new MetalPortalMsl(PRELUDE, WATER, CLOUDS, SKY_LUT);

    @Test
    public void vertexStageAddsViewDestinationColourLightAndShadeOutputsBehindTheHdrDefine() {
        String patched = msl.blockVertex(resource("portal_solid.vs.metal"));
        assertTrue(patched.contains("float3 wormholesView [[user(locn12)]];"));
        assertTrue(patched.contains("out.wormholesView = (_94.TextureMat * float4(pos, 0.0)).xyz;"));
        assertTrue(patched.contains("float2 wormholesShade [[user(locn16)]] [[flat]];"));
        assertTrue(patched.contains("out.wormholesDest = (_94.TextureMat * float4(pos, 1.0)).xyz;"));
        assertTrue(patched.contains("out.wormholesLight = float2(in.UV2) * (1.0 / 240.0);"));
        assertTrue(patched.contains("out.wormholesShade = _83.Shade.xy;"));
        assertTrue(patched.indexOf("out.wormholesShade") < patched.indexOf("out.gl_Position.y = -(out.gl_Position.y);"));
        assertEquals(2, patched.split("#ifdef MCOPT_HDR", -1).length - 1);
    }

    @Test
    public void vertexStageUsesTheSectionPushConstantPositionOn264() {
        String source = resource("portal_solid.vs.metal").replace("_94.ModelOffset", "_67.SectionOffset.xyz");
        String patched = msl.blockVertex(source);
        assertTrue(patched.contains("float3 pos = in.Position + _67.SectionOffset.xyz;"));
        assertTrue(patched.contains("out.wormholesDest = (_94.TextureMat * float4(pos, 1.0)).xyz;"));
    }

    @Test
    public void fragmentStageLightsTheGamesColourBeforeItReturns() {
        String source = resource("portal_cutout_rgss.fs.metal");
        String patched = msl.blockFragment(source);
        assertTrue(patched.startsWith(PRELUDE));
        assertTrue(patched.contains("#define WORMHOLES_PORTAL_BLOCK"));
        assertTrue(patched.contains("#define WORMHOLES_PORTAL_LOOK"));
        assertTrue(patched.indexOf("#define WORMHOLES_PORTAL_LOOK") < patched.indexOf("#define WORMHOLES_PORTAL_BLOCK"));
        assertTrue(patched.contains("#define WORMHOLES_CLOUD_FLOAT4S 35\n"));
        assertTrue(patched.contains("wormholesSF, wormholesPortal, wormholesSL, wormholesSG, wormholesSR WORMHOLES_DL_ARGS"));
        assertTrue(patched.contains("constant ShadeFrame& wormholesSF [[buffer(16)]]"));
        assertTrue(patched.contains("float4 wormholesTexel = sampleRGSS(Sampler0, Sampler0Smplr, param, param_1);"));
        assertTrue(patched.contains("float4 color = (wormholesTexel * in.vertexColor) * _403.ColorModulator;"));
        assertTrue(patched.contains("float4 wormholesAlbedo = (wormholesTexel * in.wormholesColor) * _403.ColorModulator;"));
        assertEquals(patched.indexOf("sampleRGSS(Sampler0,"), patched.lastIndexOf("sampleRGSS(Sampler0,"));
        assertTrue(patched.contains("out.fragColor = wormholesShadeBlock(out.fragColor, wormholesAlbedo, in.wormholesView, in.wormholesDest, in.wormholesLight, in.wormholesShade,"));
        assertTrue(patched.contains("float4(_340.FogEnvironmentalStart, _340.FogEnvironmentalEnd, _340.FogRenderDistanceStart, _340.FogRenderDistanceEnd)"));
        int lit = patched.indexOf("wormholesShadeBlock(out.fragColor");
        assertTrue(lit > patched.indexOf("calculateFinalColor(param_2"));
        assertTrue(lit < patched.lastIndexOf("return out;"));
        assertTrue(patched.lastIndexOf("discard_fragment();") < patched.indexOf("float4 wormholesAlbedo"));
        assertTrue(patched.contains("    float2 wormholesShade [[user(locn16)]] [[flat]];\n#endif\n};"));
    }

    @Test
    public void translucentStageTriesTheWaterModuleFirstWhenItIsOn() {
        String source = resource("portal_cutout_rgss.fs.metal");
        String patched = water.translucentFragment(source);
        assertTrue(patched.contains("// water\nconstant bool WATER_GI_SET = bool(0);\nconstant bool waterGiEnabled = false && WATER_GI_SET;\n"));
        assertTrue(patched.contains("#define WORMHOLES_PORTAL_WATER"));
        assertTrue(patched.contains("constant WormholesPortal& wormholesPortal [[buffer(MCOPT_SLOT_Portal)]]"));
        assertTrue(patched.contains("texture2d<half> wormholesScene [[texture(18)]]"));
        int tried = patched.indexOf("bool wormholesIsWater = wormholesShadeWater(out.fragColor, in.texCoord0, in.wormholesView");
        int lit = patched.indexOf("if (!wormholesIsWater) out.fragColor = wormholesShadeBlock(out.fragColor");
        assertTrue(tried > 0 && lit > tried && lit < patched.lastIndexOf("return out;"));
        assertTrue(water.shadesWater());
        assertTrue(!msl.shadesWater());
        assertTrue(!msl.translucentFragment(source).contains("wormholesShadeWater"));
        assertTrue(!water.blockFragment(source).contains("wormholesShadeWater"));
    }

    @Test
    public void waterDetailAcceptsBothMetalSignatures() {
        String fragment = resource("portal_cutout_rgss.fs.metal");
        String current = "static inline float4 shadeWaterDetailIn(ShadeWaterIn w, constant ShadeFrame &f, constant ShadeWaterParams &wp, texture2d<half> waves);";
        assertTrue(new MetalPortalMsl(PRELUDE, current, CLOUDS, SKY_LUT).translucentFragment(fragment)
            .contains("shadeWaterDetailIn(wi, pf, wp, detailTexture)"));
        assertTrue(water.translucentFragment(fragment).contains("shadeWaterDetailIn(wi, pf, detailTexture)"));
    }

    @Test
    public void skyStagesCarryTheUniformStructsTheyBind() {
        String vertex = msl.skyVertex();
        String fragment = msl.skyFragment();
        assertTrue(vertex.startsWith(PRELUDE));
        assertTrue(vertex.contains("struct DynamicTransforms"));
        assertTrue(vertex.contains("[[buffer(MCOPT_SLOT_DynamicTransforms)]]"));
        assertTrue(fragment.contains("struct Fog"));
        assertTrue(fragment.contains("shadeCloudsDome(dir, sl, sr.cloudDome)"));
        assertTrue(fragment.contains("[[buffer(MCOPT_SLOT_Fog)]]"));
        assertTrue(fragment.contains("cloudSky(dir, int(c.march.x), int(c.march.y), 2, jitter, pf, c, weather, noise, skyLut, skyLutSmplr,"));
        assertTrue(fragment.contains("fallback, atmosphere)"));
        assertTrue(fragment.contains("foreign ? c.march.x > 0.0"));
        assertTrue(fragment.contains("texture2d<half> noise [[texture(MCOPT_SLOT_CloudNoise)]]"));
        assertTrue(fragment.indexOf("static inline half4 wormholesNoise(") < fragment.indexOf("static float cloudDensity("));
    }

    @Test
    public void theSkyStageCallsTheCloudMarchMetalShadersShips() {
        assertNull(MetalPortalMsl.cloudSkyMismatch(resource("clouds-2.0.2-cloudsky.metal")));
    }

    @Test
    public void onlyTheCloudMarchReceivesTheDestinationAtmosphere() {
        String signature = "static CloudResult cloudSky(float3 dir)";
        String lookup = "shadeSkyLookup(dir, lut, lutS, f)";
        String next = "float3 other() { return " + lookup + "; }";
        String source = signature + " { if (test) { return " + lookup + "; } return " + lookup + "; }" + next;
        String patched = MetalPortalMsl.cloudAtmosphere(source);
        assertTrue(patched.contains("float3 dir, float3 portalSky = float3(-1.0)"));
        assertEquals(2, patched.split("portalSky.x >= 0.0", -1).length - 1);
        assertTrue(patched.endsWith(next));
        assertEquals(signature, MetalPortalMsl.cloudAtmosphere(signature));
    }

    @Test
    public void aCloudMarchTakingOtherArgumentsIsReportedInsteadOfCompiled() {
        String older = "static CloudResult cloudSky(float3 dir, int steps, int lsteps, int q, float jitter, constant ShadeFrame &f, constant CloudParams &c,\n"
            + "                            texture2d<half> weather, texture3d<half> noise, texture2d<half> lut, sampler lutS, float foot) {";
        String mismatch = MetalPortalMsl.cloudSkyMismatch(older);
        assertNotNull(mismatch);
        assertTrue(mismatch, mismatch.contains("12") && mismatch.contains("15"));
        String retyped = resource("clouds-2.0.2-cloudsky.metal").replace("bool allowAlto", "int allowAlto");
        assertNotNull(MetalPortalMsl.cloudSkyMismatch(retyped));
        assertNotNull(MetalPortalMsl.cloudSkyMismatch("// no march"));
    }

    @Test
    public void cloudMarchReadsItsNoiseVolumeAsLayers() {
        String layered = MetalPortalMsl.layeredNoise(CLOUDS);
        assertTrue(layered.contains("static float cloudDensity(float3 p, texture2d<half> noise) {"));
        assertTrue(layered.contains("half4 n = wormholesNoise(noise, n3 * CLOUD_NOISE_SCALE, lod);"));
        assertTrue(layered.contains("half4 m = q >= 2 ? wormholesNoise(noise, cloudNoisePos(xz[0], yq[0], c) * CLOUD_DETAIL_SCALE, lod + 1.0) : half4(0.0h);"));
        assertTrue(layered.contains("half4 o = wormholesNoise(noise, n3 * CLOUD_NOISE_SCALE, lod);"));
        assertTrue(!layered.contains("texture3d"));
        assertTrue(!layered.contains("function_constant") && !layered.contains("is_function_constant_defined"));
        assertTrue(layered.contains("constant int CLOUD_FC_DEV = int(0);"));
        assertTrue(layered.contains("constant bool cloudFc = false && false && false;"));
        assertTrue(layered.contains("constant int cloudLooks = false ? CLOUD_FC_SKY_LOOKS : CLOUD_DEFAULT_SKY_LOOKS;"));
        assertTrue(layered.startsWith("#define CLOUD_DEFAULT_SKY_LOOKS 3\n"));
        assertThrows(IllegalStateException.class, () -> MetalPortalMsl.layeredNoise("// no volume"));
    }

    @Test
    public void everyFunctionConstantInMetalShadersSourceIsLeftUnset() {
        String source = "constant bool SO_WFAR_SET [[function_constant(41)]];\nconstant float LEVEL [[function_constant(7)]];\n"
            + "constant bool SO_WFAR = is_function_constant_defined(SO_WFAR_SET) && SO_WFAR_SET;\n";
        String unset = MetalPortalMsl.unspecialized(source);
        assertEquals("constant bool SO_WFAR_SET = bool(0);\nconstant float LEVEL = float(0);\nconstant bool SO_WFAR = false && SO_WFAR_SET;\n", unset);
        assertTrue(!water.skyFragment().contains("function_constant"));
        assertTrue(!water.translucentFragment(resource("portal_cutout_rgss.fs.metal")).contains("function_constant"));
        assertThrows(IllegalStateException.class,
            () -> MetalPortalMsl.unspecialized("fragment float4 f(constant Look &look [[buffer(20), function_constant(GI_LOOK)]]) {}"));
    }

    @Test
    public void theSkyLookUpTablesTexelBecomesAFunctionOfDirectionFrameAndLook() {
        String texel = MetalPortalMsl.skyTexel(SKY_LUT);
        assertNotNull(texel);
        assertTrue(texel.startsWith("static half4 wormholesSkyTexel(float3 dir, constant ShadeFrame &f, constant ShadeLook &L) {\n\tfloat3 transmittance;"));
        assertTrue(texel.contains("float3 sky = shadeSkyRadiance(dir, f, transmittance, true, false);"));
        assertTrue(texel.contains("return half4(half3(min(shadeAwaySunset(sky, dir, f), 60000.0)), 1.0h);\n}"));
        assertTrue(!texel.contains("uv") && !texel.contains("in.position") && !texel.contains("shadeLutDirection"));
        String fragment = msl.skyFragment();
        assertTrue(msl.foreignSky());
        assertTrue(fragment.contains("#define WORMHOLES_SKY_TEXEL 1\nstatic half4 wormholesSkyTexel("));
        assertTrue(fragment.indexOf("static half4 wormholesSkyTexel(") < fragment.indexOf("fragment float4 main0("));
        assertTrue(fragment.contains("#define WORMHOLES_PORTAL_LOOK"));
    }

    @Test
    public void waterSkyLookUpsGoThroughTheDestinationSkyAfterItsTexelIsDeclared() {
        String source = resource("portal_cutout_rgss.fs.metal");
        String lookup = "float3 sky = shadeSkyLookup(r, lut, lutS, f);\n";
        String patched = new MetalPortalMsl(PRELUDE, WATER + lookup, CLOUDS, SKY_LUT).translucentFragment(source);
        int declared = patched.indexOf("static float3 wormholesWaterSky(float3 dir, texture2d<half> lut, sampler s, constant ShadeFrame &f, float uMin = 0.0);");
        int called = patched.indexOf("float3 sky = wormholesWaterSky(r, lut, lutS, f);");
        int texel = patched.indexOf("#define WORMHOLES_SKY_TEXEL 1\nstatic half4 wormholesSkyTexel(");
        int defined = patched.indexOf("static float3 wormholesWaterSky(float3 dir, texture2d<half> lut, sampler s, constant ShadeFrame &f, float uMin) {");
        assertTrue(declared > 0 && called > declared && texel > called && defined > texel);
        assertTrue(!patched.contains(lookup));
        String readsTexel = SKY_LUT.replace("float3 sky = shadeSkyRadiance(dir,", "float3 sky = uv.x * shadeSkyRadiance(dir,");
        String withoutTexel = new MetalPortalMsl(PRELUDE, WATER + lookup, CLOUDS, readsTexel).translucentFragment(source);
        assertTrue(!withoutTexel.contains("WORMHOLES_SKY_TEXEL 1") && withoutTexel.contains("float3 sky = wormholesWaterSky(r, lut, lutS, f);"));
    }

    @Test
    public void aSkyLookUpTableOfAnotherShapeLeavesTheForeignOverworldSkyOut() {
        String readsTexel = SKY_LUT.replace("float3 sky = shadeSkyRadiance(dir,", "float3 sky = uv.x * shadeSkyRadiance(dir,");
        assertNull(MetalPortalMsl.skyTexel(readsTexel));
        assertNull(MetalPortalMsl.skyTexel(SKY_LUT.replace("shadeLutDirection(uv, f)", "shadeLutDir(uv, f)")));
        assertNull(MetalPortalMsl.skyTexel("// no pass"));
        MetalPortalMsl other = new MetalPortalMsl(PRELUDE, "", CLOUDS, readsTexel);
        assertTrue(!other.foreignSky());
        assertTrue(!other.skyFragment().contains("WORMHOLES_SKY_TEXEL 1"));
    }

    @Test
    public void unexpectedStageShapesAreRefused() {
        assertThrows(IllegalStateException.class, () -> msl.blockVertex("vertex main0_out main0() {}"));
        assertThrows(IllegalStateException.class, () -> msl.blockFragment("fragment main0_out main0() { return out; }"));
    }

    private static String resource(String name) {
        try (InputStream in = MetalPortalMslTest.class.getResourceAsStream("/wormholes/metal/" + name)) {
            return new String(Objects.requireNonNull(in, name).readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
