// Water in a streamed portal view under Metal Shaders: its own water module (waves, refraction of what the view already
// drew, reflections of its sky and clouds, screen-space reflections inside the view, caustics, foam) run with the portal
// camera. The module projects and samples through the ShadeFrame it is handed, so the view's Portal block carries a copy
// of Metal Shaders' live frame whose camera fields are the portal camera's (in the foreign mode the destination
// dimension's own frame); the scene and depth copies it refracts are the view's own, captured before its translucent pass
// with the depth in that frame's projection. Lit, exposed and fogged as the view's terrain is (portal_block.metal).
// Compiled after Metal Shaders' prelude, its weather prelude, its water prelude and the portal block and look sources.
#ifndef WORMHOLES_PORTAL_WATER
#define WORMHOLES_PORTAL_WATER

// Every sky look-up of the water and weather modules (MetalPortalMsl renames shadeSkyLookup to this). The look-up table
// is the camera's dimension's sky, so in another dimension's frame (ShadeFrame.ambientAway.w, set by the view) the texel
// is evaluated for that frame instead, with the look that follows it in the view's Portal block, at the direction the
// table's texel for dir holds.
static float3 wormholesWaterSky(float3 dir, texture2d<half> lut, sampler s, constant ShadeFrame &f, float uMin) {
#ifdef WORMHOLES_SKY_TEXEL
	if (f.ambientAway.w > 0.5) {
		constant WormholesPortal &portal = *(constant WormholesPortal *)((constant char *)&f - 4 * sizeof(float4));
		float2 axis = shadeSkyAxis(f);
		float2 hz = dir.xz;
		float hl2 = dot(hz, hz);
		float c = hl2 > 1e-8 ? dot(hz, axis) * rsqrt(hl2) : 1.0;
		float2 uv = float2(max(sqrt(saturate(0.5 - 0.5 * c)), uMin), sqrt(saturate(dir.y)));
		float3 sky = float3(wormholesSkyTexel(shadeLutDirection(uv, f), f, portal.Look).rgb);
		return dir.y < 0.0 ? sky * mix(1.0, 0.55, saturate(-dir.y * 3.0)) : sky;
	}
#endif
	return shadeSkyLookup(dir, lut, s, f, uMin);
}

// result: the shaded water when this returns true. uv: the atlas coordinate; pView is relative to the mapped eye in destination axes. pDest, light, shade, frag, fog: as
// wormholesShadeBlock; rawColor: the raw vertex colour (the biome's water tint times vanilla ambient occlusion).
static bool wormholesShadeWater(thread float4 &result, float2 uv, float3 pView, float3 pDest, float2 light, float2 shade, float4 rawColor, float4 frag,
                                float4 fog, constant WormholesPortal &portal, texture2d<half> lut, sampler lutS, depth2d_array<float> shadowMap, sampler cmp,
                                constant ShadeFrame &f, constant ShadeLook &L, constant ShadeGpu &g, constant ShadeResources &R,
                                texture2d<half> sceneCopy, depth2d<float> depthCopy, constant ShadeWaterParams &wp, texture2d<half> waves,
                                texture2d<float> coarse, texture2d<half> detailTexture WORMHOLES_SHADOW_PARAMS) {
	int sprite = int(shadeQuadMax(float(shadeWaterSprite(uv, shadeWaterSpriteTol(dfdx(uv), dfdy(uv)), wp))));
	int mode = int(shade.x + 0.5);
	bool foreign = mode == WORMHOLES_SHADE_LIT_FOREIGN;
	constant ShadeFrame &pf = portal.Frame;
	// the light, look and exposure the view's terrain takes: the camera's, or in the foreign mode the destination's
	constant ShadeFrame &lf = foreign ? pf : f;
	constant ShadeLook &lk = foreign ? portal.Look : L;
	bool overworld = lf.flags.x == SHADE_DIM_OVERWORLD;
	if (sprite <= 0 || wp.state.x <= 0.5 || mode == WORMHOLES_SHADE_VANILLA || (!overworld && !shadeDimsLit(lf)) || shadeDev(f, SHADE_DEV_NO_WATER)
		|| shadeDev(f, SHADE_DEV_FLAT_LIGHT)) {
		return false;
	}
	float3 dpx = dfdx(pView), dpy = dfdy(pView);
	float2 du = dfdx(uv), dv = dfdy(uv);
	float3 raw = cross(dpx, dpy);
	bool flipped = dot(raw, pView) > 0.0;
	float3 nf = raw * rsqrt(max(dot(raw, raw), 1e-30));
	if (flipped) nf = -nf;
	half3 n = half3(nf);
	half3 a = abs(n);
	half amax = max(max(a.x, a.y), a.z);
	if (amax >= 0.9h) n = half3(a.x == amax ? sign(n.x) : 0.0h, a.x != amax && a.y == amax ? sign(n.y) : 0.0h, a.x != amax && a.y != amax ? sign(n.z) : 0.0h);
	// Use camera-relative derivatives even for distant exits where pDest loses sub-block precision.
	float3 nd = nf;
	half blockLight = half(saturate(light.x)), skyLight = half(saturate(light.y));
	// the camera's shadow map and cloud shadow cover its own dimension only; Metal Shaders' water asks the map wherever the
	// surface has any sky light (ShadeFrame.ambientGround.w), the End's everywhere, the Nether's nowhere
	half shadow = foreign && overworld ? wormholesOverworldLight(portal, pView, nd WORMHOLES_SHADOW_ARGS) : half(1.0);
	if (mode == WORMHOLES_SHADE_LIT_SHADOWED && f.flags.z != 0) {
		bool end = f.flags.x == SHADE_DIM_END;
		half skyMin = f.ambientGround.w > 0.5 ? half(0.0) : half(0.3);
		if (end || (overworld && skyLight > skyMin)) {
			float3 ps = pDest + f.lightDirWorld.xyz * 0.05;
			shadow = n.y > 0.5h && L.waterShadow.x > 0.0 ? shadeShadowSoft(shadowMap, cmp, f, ps, half3(nd), L.waterShadow.x, frag.xy, L.waterShadow.z)
			                                            : shadeShadow(shadowMap, cmp, f, ps, half3(nd), false);
		}
		if (overworld && skyLight > skyMin && shadow > 0.0h) shadow *= half(shadeCloudShadow(pDest, L, R.cloudShadow));
	}
	half3 up = half3(0.0h, 1.0h, 0.0h);
	ShadeWaterIn wi;
	wi.p = pView;
	wi.nFace = float3(n);
	wi.footprint = max(length(dpx), length(dpy));
	float2 flow = shadeWaterFlowDir(dpx, dpy, du, dv);
	wi.flowDir = sprite == 2 && n.y > 0.5h ? flow : float2(0.0);
	wi.pixel = frag.xy;
	// the surface's depth in the frame's projection, which the scene depth copy was re-projected into
	float4 clip = pf.viewProj * float4(pView, 1.0);
	wi.depth = clip.z / clip.w;
	wi.tint = half3(rawColor.rgb);
	wi.sky = skyLight;
	wi.shadow = shadow;
	{
		float b = float(blockLight), s = saturate(float(skyLight) * 2.0), c = 1.0 - s * s;
		wi.cave = half4(half(smoothstep(0.3, 0.8, b) * lk.waterShadow.w), half(c * lk.eye.z), half(saturate(c * lk.eye.y)), half(lk.bloom.w));
	}
	wi.dxz = float4(dpx.xz, dpy.xz);
	wi.detail = float4(0.0);
#ifdef SHADE_WATER_DETAIL
	if ((n.y > 0.5h || (n.y < -0.5h && SHADE_CAMERA_UNDERWATER(pf))) && wp.state.w > 0.5) wi.detail = shadeWaterDetailIn(wi, pf, detailTexture);
#endif
#ifdef SHADE_WATER_SWELL
	// the open-water swell as Metal Shaders' own terrain pass sets it (terrain_own.metal)
	wi.swell = float4(0.0);
#ifdef MCOPT_HDR
	if (n.y > 0.5h && sprite == 1 && wp.swell.x > 0.0 && !SHADE_CAMERA_UNDERWATER(pf)) {
		float amp = wp.swell.x * (1.0 + 0.8 * wp.state.z) * (1.0 + 0.6 * pf.weather.y) * shadeWaterOpen(pView, pf, wp, R.waterOpen);
#ifndef SHADE_PRICE_NOSWELL
		if (amp > 0.0) {
#ifdef SHADE_WATER_SWELL_BAKED
			if (wp.far.w > 0.5) wi.swell = shadeWaterSwellSample(shadeWaterXZ(pView.xz, pf), wi.dxz, amp, R.waterSwell);
#else
			wi.swell = wp.far.w > 0.5 ? shadeWaterSwellSample(shadeWaterXZ(pView.xz, pf), wi.dxz, amp, R.waterSwell)
			                          : shadeWaterSwell(shadeWaterXZ(pView.xz, pf), shadeWaterTime(pf), wi.dxz, amp);
#endif
		}
#endif
	}
#endif
#endif
#if defined(SHADE_WAVE_BAKE) && !defined(SHADE_LEAN_NOFALLS)
	if (shadeWaterIsFall(float(n.y), lk.bloom.w, wp)) wi.nFace = shadeWaterFallNormal(wi, pf, waves);
#endif
	wi.lit = shadeLit2(half3(1.0h), up, skyLight, blockLight, shadow, false, false, lf, lk);
	float ex = foreign ? wormholesForeignExposure(lk, g, portal.TargetSize.xy * pf.screen.zw) : shadeExposure(f, g);
	wi.exposure = ex;
	wi.prevExposure = 0.0;
	wi.look = &lk;
	wi.res = &R;
	wi.fog = SHADE_CAMERA_UNDERWATER(pf) ? shadeLdrToHdr(lf.fogColor.rgb, lk) / max(ex, 1e-6) : float3(0.0);
	float3 radiance = shadeWaterSurface(wi, pf, wp, lut, lutS, sceneCopy, depthCopy, sceneCopy, waves, coarse);
#if defined(SHADE_WAVE_BAKE) && !defined(SHADE_LEAN_NOFALLS)
	if (shadeWaterIsFall(float(n.y), lk.bloom.w, wp)) radiance = mix(radiance, wi.lit * 0.55, shadeWaterFallFoam(pView, float3(n), wi.footprint, lk.bloom.w, pf));
#endif
	if (foreign) {
		float3 pv = pView;
		float3 c = shadeFinish2(radiance, shadeVanillaFog(pv, pf.fogRange.xy, pf.fogRange.zw), pf, lk, ex);
		// Scene reflections and the refracted bottom already carry the destination grade.
		result = float4(c, 1.0);
		return true;
	}
	float vanillaFog = shadeVanillaFog(pView, fog.xy, fog.zw);
	// outside the overworld the camera's final pass fogs the view from its depth, as it fogs Metal Shaders' own water
	if (overworld) radiance = shadeFogAir2(radiance, pView, vanillaFog, 0.0, lut, lutS, f, L, &R);
	result = float4(shadeFinish2(radiance, vanillaFog, f, L, ex), 1.0);
	return true;
}

#endif
