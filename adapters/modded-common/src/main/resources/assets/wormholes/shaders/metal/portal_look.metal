// What a streamed portal view into another dimension needs beyond Metal Shaders' prelude to be shown as that dimension
// is: its exposure and its grade, both from the destination's own look the view's Portal block carries. Compiled after
// the prelude, ahead of the portal block and sky stages.
#ifndef WORMHOLES_PORTAL_LOOK
#define WORMHOLES_PORTAL_LOOK

// Small views use the destination's daylight and weather. As the aperture fills the screen the
// previous histogram measures the portal itself. Undo the meter's division by its exposure before
// applying the destination's highlight correction. A dark foreground must never boost the portal.
static inline float wormholesForeignExposure(constant ShadeLook &vl, constant ShadeGpu &g, float2 coverage) {
	float reference = max(vl.exposureRef.x, 1e-6) * exp2(vl.grade0.x);
	float weight = smoothstep(0.5, 1.0, coverage.x * coverage.y);
	if (weight == 0.0 || g.exposure.z <= 0.0) return reference;
	float mean = g.scene.x + log2(g.exposure.z);
	float delta = log2(max(vl.exposureRef.z, 1e-4)) - mean;
	return reference * exp2(weight * clamp(delta * vl.exposureRef.y, -vl.exposureCfg.x, 0.0));
}

// Pre-exposed radiance graded by the destination's look, returned as the value the camera's look grades to the same
// display colour (shadeLdrToHdr's inverse chain without its cap on white), so Metal Shaders' post shows the destination
// with its own tone curve, white balance and colour grade.
static inline float3 wormholesRegrade(float3 c, constant ShadeLook &vl, constant ShadeLook &L) {
	float3 y = shadeDisplay(c, vl);
	y = (y - L.grade2.rgb) / max(L.grade3.rgb, 1e-3);
	y = max(shadeRows(L.gradeOutInv, max(y, 0.0)), 0.0);
	return max(shadeRows(L.gradeInInv, shadeLottesInverse(y, L.tonemap)), 0.0);
}

#endif
