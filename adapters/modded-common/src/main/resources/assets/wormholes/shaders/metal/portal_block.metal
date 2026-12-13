// Lighting for the terrain of a streamed portal view under Metal Shaders. Appended after Metal Shaders' own prelude
// (ShadeFrame, ShadeLook, shadeLit2, shadeShadow, shadeCloudShadow, shadeFogAir2, shadeFinish2), so the view takes
// the same light as the terrain around it. Two positions arrive from the vertex stage: pView is the mesh position
// relative to the mapped eye in destination space (normals, fog distance), pDest is the block's real position in the
// destination relative to the main camera (shadow map, cloud shadow, dynamic lights, haze height).
#ifndef WORMHOLES_PORTAL_BLOCK
#define WORMHOLES_PORTAL_BLOCK

#ifdef SHADE_DYNLIGHT
#define WORMHOLES_DL_PARAMS , constant ShadeDynLights &dl, texture3d<half> dlIrr, texture3d<half> dlDir
#define WORMHOLES_DL_ARGS , wormholesDL, wormholesDLIrr, wormholesDLDir
#else
#define WORMHOLES_DL_PARAMS
#define WORMHOLES_DL_ARGS
#endif

// The view's Portal block: its clip plane, target, depth transform and shade fields, the renderer's frame as the view
// carries it (the camera's own re-based on the view's camera, or in the foreign mode the destination dimension's own),
// the cloud parameters the sky stage marches with, and in the foreign mode the destination's own look.
struct WormholesPortal {
	float4 ClipPlane;
	float4 TargetSize;
	float4 DepthTransform;
	float4 Shade;
	ShadeFrame Frame;
	float4 Clouds[WORMHOLES_CLOUD_FLOAT4S];
	ShadeLook Look;
};

#define WORMHOLES_SHADE_VANILLA 0
#define WORMHOLES_SHADE_LIT_SHADOWED 1
#define WORMHOLES_SHADE_LIT 2
#define WORMHOLES_SHADE_LIT_FOREIGN 3

#ifdef MCOPT_SLOT_PortalShadow
#define WORMHOLES_SHADOW_PARAMS , texture2d<float> wormholesCasterMap
#define WORMHOLES_SHADOW_ARGS , wormholesCasterMap
#else
#define WORMHOLES_SHADOW_PARAMS
#define WORMHOLES_SHADOW_ARGS
#endif

// Use the destination layer's average attenuation below the clouds. The home shadow map
// and dome cannot be projected into another dimension. Clouds[10] is CloudParams.layer.
static half wormholesCloudLight(constant WormholesPortal &portal, float3 p) {
	float4 layer = portal.Clouds[10];
	if (layer.y <= layer.x) return 1.0h;
	float above = smoothstep(layer.x, layer.y, p.y + layer.z);
	return half(1.0 - saturate(portal.Look.clouds0.z) * (1.0 - above));
}

// The caster vertex stage has the same Y inversion as the terrain stage. The texture's
// row zero therefore corresponds to clip Y = -1. Reversed depth grows towards the sun.
static half wormholesOverworldLight(constant WormholesPortal &portal, float3 p, float3 n WORMHOLES_SHADOW_PARAMS) {
	half light = wormholesCloudLight(portal, p);
#ifdef MCOPT_SLOT_PortalShadow
	constant ShadeFrame &f = portal.Frame;
	if (shadeDev(f, SHADE_DEV_NO_SHADOW) || dot(n, f.lightDirWorld.xyz) <= 0.0) return light;
	float3 clip = (f.shadowViewProj[0] * float4(p + n * 0.055, 1.0)).xyz;
	float edge = max(max(abs(clip.x), abs(clip.y)), abs(clip.z * 2.0 - 1.0));
	if (edge >= 0.99) return light;
	float2 xy = (clip.xy * 0.5 + 0.5) * float(wormholesCasterMap.get_width()) - 0.5;
	uint2 base = uint2(xy);
	float2 w = fract(xy);
	float z = clip.z + 0.00025;
	float4 depths = float4(wormholesCasterMap.read(base).r, wormholesCasterMap.read(base + uint2(1, 0)).r,
	                       wormholesCasterMap.read(base + uint2(0, 1)).r, wormholesCasterMap.read(base + uint2(1, 1)).r);
	float4 lit = step(depths, float4(z));
	float visible = mix(mix(lit.x, lit.y, w.x), mix(lit.z, lit.w, w.x), w.y);
	light *= half(mix(visible, 1.0, smoothstep(0.80, 0.99, edge)));
#endif
	return light;
}

// Metal normally applies haze in post using the camera's depth. Through a foreign aperture
// that depth stops at the portal. Integrate the destination air here, using its horizon table.
static float3 wormholesOverworldAir(float3 radiance, float3 p, constant ShadeFrame &f, constant ShadeLook &L) {
	if (f.fogColor.a >= 0.5 || !shadeFeature(L, SHADE_FEATURE_HAZE)) return radiance;
	float d = length(p);
	float aerial = shadeAerialMix(d, p.y / max(d, 1e-4), f, L);
	float edge = 0.0;
	if (L.fogMisc.z > 0.0) {
		float2 q = p.xz * p.xz;
		edge = smoothstep(L.fogMisc.y * L.fogMisc.z, L.fogMisc.z, sqrt(sqrt(dot(q, q))));
	}
	float3 transmission;
	float3 haze = shadeHazeInscatter(p, f, L, 1.0, transmission);
	return mix(radiance * transmission + haze, shadeHorizon(p, f), mix(aerial, 1.0, edge));
}

// vanilla: the game's lightmapped, fogged colour (its alpha is kept); albedoSrgb: atlas texel x raw vertex colour x
// ColorModulator; light: lightmap coordinates / 240 (x block, y sky); shade: x the shade mode, y the sign of the
// source-to-destination rotation's determinant; fog: the Fog uniform's environmental and render distance ranges; f: the
// renderer's live frame (the camera's; pDest is relative to its camera); portal: the view's Portal block, whose frame and,
// in the foreign mode, look are the destination dimension's own.
static float4 wormholesShadeBlock(float4 vanilla, float4 albedoSrgb, float3 pView, float3 pDest, float2 light, float2 shade, float4 frag,
                                  float4 fog, texture2d<half> lut, sampler lutS, depth2d_array<float> shadowMap, sampler cmp,
                                  constant ShadeFrame &f, constant WormholesPortal &portal, constant ShadeLook &L, constant ShadeGpu &g,
                                  constant ShadeResources &R WORMHOLES_DL_PARAMS WORMHOLES_SHADOW_PARAMS) {
	float3 dpx = dfdx(pView), dpy = dfdy(pView);
	int mode = int(shade.x + 0.5);
	float3 nf = cross(dpx, dpy);
	float3 n = nf * rsqrt(max(dot(nf, nf), 1e-30));
	bool flipped = dot(n, pView) > 0.0;
	// The translated shadow position can lose sub-block detail many chunks from the main camera.
	float3 nd = flipped ? -n : n;
	if (mode == WORMHOLES_SHADE_LIT_FOREIGN && !shadeDev(f, SHADE_DEV_FLAT_LIGHT)) {
		// another dimension's frame and look, as Metal Shaders shades that dimension's terrain around its own camera: the
		// overworld's sun and sky light with cloud attenuation, the
		// Nether's and the End's light and fog medium from the dims module; then exposed and graded as that dimension is
		constant ShadeFrame &vf = portal.Frame;
		constant ShadeLook &vl = portal.Look;
		bool overworld = vf.flags.x == SHADE_DIM_OVERWORLD;
		if (overworld || shadeDimsLit(vf)) {
			float3 pv = pView;
			half3 albedo = shadeToLinear(half3(saturate(albedoSrgb.rgb)));
			half block = half(saturate(light.x)), sky = half(saturate(light.y));
			float3 radiance = overworld ? shadeLit2(albedo, half3(nd), sky, block, wormholesOverworldLight(portal, pv, nd WORMHOLES_SHADOW_ARGS), false, false, vf, vl, 1.0, pv)
			                            : shadeLitDims(albedo, half3(nd), block, half(1.0), false, false, pv, vf, vl);
			if (overworld) radiance = wormholesOverworldAir(radiance, pv, vf, vl);
			float ex = wormholesForeignExposure(vl, g, portal.TargetSize.xy * vf.screen.zw);
			float3 c = shadeFinish2(radiance, shadeVanillaFog(pv, vf.fogRange.xy, vf.fogRange.zw), vf, vl, ex);
#ifdef MCOPT_SHADE_DIMS
			if (!overworld && vl.dimTint.x > 0.0) c = shadeDimsFog(c, pv, true, vf, vl, ex, false, R.milkyWay);
#endif
			return float4(wormholesRegrade(c, vl, L), vanilla.a);
		}
	}
	// outside the overworld the dims module lights the view as it lights the terrain around it, when it is on and the view
	// shows the same kind of sky the camera is under; the End's key light is shadowed in the camera's own dimension
	bool dimsLit = f.flags.x != SHADE_DIM_OVERWORLD && mode != WORMHOLES_SHADE_VANILLA && mode != WORMHOLES_SHADE_LIT_FOREIGN && shadeDimsLit(f)
		&& !shadeDev(f, SHADE_DEV_FLAT_LIGHT);
	if (dimsLit) {
		half3 albedo = shadeToLinear(half3(saturate(albedoSrgb.rgb)));
		half block = half(saturate(light.x));
		half shadow = half(1.0);
		if (mode == WORMHOLES_SHADE_LIT_SHADOWED && f.flags.x == SHADE_DIM_END && f.flags.z != 0) shadow = shadeShadow(shadowMap, cmp, f, pDest, half3(nd), false);
		float3 radiance = shadeLitDims(albedo, half3(nd), block, shadow, false, false, pDest, f, L);
		return float4(shadeFinish2(radiance, shadeVanillaFog(pView, fog.xy, fog.zw), f, L, shadeExposure(f, g)), vanilla.a);
	}
	if (mode == WORMHOLES_SHADE_VANILLA || mode == WORMHOLES_SHADE_LIT_FOREIGN || f.flags.x != SHADE_DIM_OVERWORLD || shadeDev(f, SHADE_DEV_FLAT_LIGHT)) {
		// the game's lightmapped colour, converted as Metal Shaders converts its own terrain outside the overworld; the
		// view's meshes carry no directional face shade (PortalTerrainMaterials.PER_PIXEL), so it is applied here per pixel
		// from the face's axis, as Metal Shaders does for its flattened meshes
		half3 axis = half3(flipped ? -n : n);
		half3 a = abs(axis);
		half amax = max(max(a.x, a.y), a.z);
		if (amax >= 0.9h) axis = half3(a.x == amax ? sign(axis.x) : 0.0h, a.x != amax && a.y == amax ? sign(axis.y) : 0.0h, a.x != amax && a.y != amax ? sign(axis.z) : 0.0h);
		return float4(shadeVanillaOut(vanilla.rgb * float(shadeVanillaFace(axis, f.flags.x)), L), vanilla.a);
	}
	half3 albedo = shadeToLinear(half3(saturate(albedoSrgb.rgb)));
	int debug = f.flags.w;
	if (debug == 3) albedo = half3(0.45h);
	half block = half(saturate(light.x)), sky = half(saturate(light.y));
	float ex = shadeExposure(f, g);
	half3 hn = half3(nd);
	half shadow = half(1.0);
	if (mode == WORMHOLES_SHADE_LIT_SHADOWED && sky > 0.3h) {
		if (f.flags.z != 0) shadow = shadeShadow(shadowMap, cmp, f, pDest + f.lightDirWorld.xyz * 0.05, hn, false);
		shadow *= half(shadeCloudShadow(pDest, L, R.cloudShadow));
	}
	float3 radiance = shadeLit2(albedo, hn, sky, block, shadow, false, false, f, L);
	if (L.flash.w > 0.0) {
		half gk = shadeSkyCurve(sky);
		float ndl = saturate(dot(nd, L.flash.xyz)) * 0.65 + 0.35;
		radiance += float3(albedo) * float3(0.78, 0.86, 1.0) * (L.flash.w * ndl * float(gk * gk));
	}
	if (mode == WORMHOLES_SHADE_LIT_SHADOWED) {
		radiance += shadeDynamicLights(shadeDynIn(pDest, nd, float3(albedo), frag.xy, sky, block, SHADE_DYN_ENTITY), f, L, &R);
#ifdef SHADE_DYNLIGHT
		radiance += float3(albedo) * f.ambientBlock.xyz * shadeDynamicLightsVol(dl, dlIrr, dlDir, pDest, nd, false, block);
#endif
	}
	float vanillaFog = shadeVanillaFog(pView, fog.xy, fog.zw);
	radiance = shadeFogAir2(radiance, pView, vanillaFog, 0.0, lut, lutS, f, L, &R);
	float3 rgb = shadeFinish2(radiance, vanillaFog, f, L, ex);
	if (debug == 2) rgb = shadeVanillaOut(nd * 0.5 + 0.5, L);
	if (debug == 1) rgb = shadeVanillaOut(float3(0.25 + 0.75 * float(shadow)), L);
	return float4(rgb, vanilla.a);
}

#endif
