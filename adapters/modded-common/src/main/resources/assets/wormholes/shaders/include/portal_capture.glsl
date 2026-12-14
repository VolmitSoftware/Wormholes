// A turn or subpixel jitter can move an edge sample outside the captured opening.
// Apply the inset in aperture coordinates so slanted edges keep the same protection.
vec2 portalCaptureUV(vec3 capture, vec2 corner) {
    vec2 uv = 0.5 + 0.5 * capture.xy / capture.z;
    mat2 local = mat2(dFdx(corner), dFdy(corner));
    mat2 image = mat2(dFdx(uv), dFdy(uv));
    vec2 guard = min(vec2(0.5), 1.25 * fwidth(corner));
    vec2 delta = clamp(corner, guard, 1.0 - guard) - corner;
    if (any(notEqual(delta, vec2(0.0))) && abs(determinant(local)) > 1e-12) {
        uv += image * (inverse(local) * delta);
    }
    return uv;
}
