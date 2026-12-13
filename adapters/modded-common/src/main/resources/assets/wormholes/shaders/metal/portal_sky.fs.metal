// Both Overworld paths march the supplied cloud layer along the mapped camera ray. Only the
// local dimension can use the live sky LUT and cloud dome. A remote sky evaluates its own LUT
// texel and uses the destination's packed weather, sunlight and look.
struct WormholesSkyOut {
	float4 position [[position]];
	float3 dir [[user(locn0)]];
};

struct WormholesPortal {
	float4 ClipPlane;
	float4 TargetSize;
	float4 DepthTransform;
	float4 Shade;
	ShadeFrame Frame;
	CloudParams Clouds;
	ShadeLook Look;
};

fragment float4 main0(WormholesSkyOut in [[stage_in]], constant ShadeFrame& sf [[buffer(16)]], constant ShadeLook& sl [[buffer(17)]],
                      constant ShadeGpu& sg [[buffer(18)]], constant ShadeResources& sr [[buffer(19)]],
                      texture2d<half> skyLut [[texture(17)]], sampler skyLutSmplr [[sampler(13)]],
                      constant Fog& fog [[buffer(MCOPT_SLOT_Fog)]], constant WormholesPortal& portal [[buffer(MCOPT_SLOT_Portal)]],
                      texture2d<half> weather [[texture(MCOPT_SLOT_CloudWeather)]], texture2d<half> noise [[texture(MCOPT_SLOT_CloudNoise)]]) {
	float3 dir = normalize(in.dir);
	float ex = shadeExposure(sf, sg);
	constant ShadeFrame &pf = portal.Frame;
	constant ShadeLook &vl = portal.Look;
	bool foreign = pf.flags.x != sf.flags.x;
	float viewPixelAngle = 2.0 * atan(1.0 / max(abs(pf.proj[1][1]), 1e-3)) * pf.screen.w;
#ifdef MCOPT_SHADE_DIMS
	if (portal.Shade.w > 1.5) {
		if (foreign) {
			float3 end = shadeOut(shadeEndSky(dir, pf, vl, sr.milkyWay, viewPixelAngle), pf, wormholesForeignExposure(vl, sg, portal.TargetSize.xy * pf.screen.zw));
			return float4(wormholesRegrade(end, vl, sl), 1.0);
		}
		return float4(shadeOut(shadeEndSky(dir, pf, sl, sr.milkyWay, viewPixelAngle), pf, ex), 1.0);
	}
#endif
	if (pf.flags.x != SHADE_DIM_OVERWORLD) {
		return float4(shadeVanillaOut(fog.FogColor.rgb, sl), 1.0);
	}
	constant ShadeLook &look = foreign ? vl : sl;
	float3 atmosphere = shadeSkyLookup(dir, skyLut, skyLutSmplr, pf);
	float3 sky = shadeSkyRadiance2(dir, skyLut, skyLutSmplr, pf, look, sr.milkyWay, viewPixelAngle);
#ifdef WORMHOLES_SKY_TEXEL
	if (foreign) {
		float3 across = float3(dir.x, 0.0, dir.z);
		across = dot(across, across) > 1e-8 ? normalize(across) : float3(1.0, 0.0, 0.0);
		float3 remote = float3(wormholesSkyTexel(dir.y < 0.0 ? across : dir, pf, look).rgb);
		if (dir.y < 0.0) remote *= mix(1.0, 0.55, saturate(-dir.y * 3.0));
		sky += remote - atmosphere;
		atmosphere = remote;
		ex = wormholesForeignExposure(look, sg, portal.TargetSize.xy * pf.screen.zw);
	}
#endif
	float3 fl = float3(0.0);
	if (look.flash.w > 0.0) {
		fl = float3(0.78, 0.86, 1.0) * (look.flash.w * 0.35 * (0.35 + 0.65 * pow(saturate(dot(dir, look.flash.xyz) * 0.5 + 0.5), 3.0)));
	}
#ifdef MCOPT_HDR
	float4 clouds = float4(0.0, 0.0, 0.0, 1.0);
	constant CloudParams &c = portal.Clouds;
	bool march = foreign ? c.march.x > 0.0 : sl.clouds0.w > 0.5;
	if (march && portal.Shade.z > 0.5 && c.art.w < 0.5) {
		float2 pixel = floor(in.position.xy);
		float seed = cloudMode(c, CLOUD_MODE_STABLE) ? shadeHash01(shadeHash3(int3(int2(pixel), 0), 0x2c1b3c6du)) : shadeNoise(pixel, 0);
		float jitter = fract(seed + float(pf.flags2.x & 1023) * 0.6180339887);
		float fallback = c.march.z;
		CloudResult marched = cloudSky(dir, int(c.march.x), int(c.march.y), 2, jitter, pf, c, weather, noise, skyLut, skyLutSmplr,
		                               max(c.windDir.w, viewPixelAngle), true, 0.0, fallback, atmosphere);
		clouds = float4(min(marched.S, 60000.0), marched.T);
	} else if (!foreign) {
		clouds = shadeCloudsDome(dir, sl, sr.cloudDome);
	}
	sky = sky * clouds.a + clouds.rgb;
	sky += fl * (march ? 0.4 + 0.6 * (1.0 - clouds.a) : 1.0);
#else
	sky += fl;
#endif
	float vanillaSky = dir.y <= 0.0 ? 1.0 : saturate(min(16.0 / max(dir.y, 1e-3), 512.0) / max(pf.fogSky.x, 1.0));
	float3 color = shadeFinish2(sky, vanillaSky, pf, look, ex);
	return float4(foreign ? wormholesRegrade(color, look, sl) : color, 1.0);
}
