// Dividing aperture distances by the captured clip W gives four linear edge
// equations in the captured image, even for an almost edge-on rectangle.
bool portalInside(vec4 distances) {
    return all(greaterThanEqual(distances, vec4(0.0)));
}

vec2 portalCaptureUV(vec3 capture, vec2 corner, vec2 size) {
    vec2 uv = 0.5 + 0.5 * capture.xy / capture.z;
    vec2 pixel = uv * size;
    vec4 edge = vec4(corner, 1.0 - corner) / capture.z;
    mat2 image = mat2(dFdx(pixel), dFdy(pixel));
    mat2x4 local = mat2x4(dFdx(edge), dFdy(edge));
    if (!(abs(determinant(image)) > 1e-12)) return uv;
    mat2x4 slope = local * inverse(image);
    vec4 width = abs(slope[0]) + abs(slope[1]);
    // Keep the original filter across the interior. The margin allows for raster rounding.
    if (portalInside(edge - 1.01 * width)) return uv;

    // Try the nearest texel first, then the other three in the bilinear footprint.
    vec2 near = floor(pixel) + 0.5;
    vec2 delta = near - pixel;
    vec4 d = edge + slope * delta - 0.005 * width;
    if (portalInside(d)) return near / size;
    vec2 stepDir = mix(vec2(1.0), vec2(-1.0), greaterThan(delta, vec2(0.0)));
    vec4 dx = slope[0] * stepDir.x;
    vec4 dy = slope[1] * stepDir.y;
    if (portalInside(d + dx)) near.x += stepDir.x;
    else if (portalInside(d + dy)) near.y += stepDir.y;
    else if (portalInside(d + dx + dy)) near += stepDir;
    else {
        // A subpixel tip may have no covered neighbour. Walk toward the projected
        // centre just far enough to contain a complete nearest-sample footprint.
        mat2 basis = mat2(slope[0].xy - slope[0].zw, slope[1].xy - slope[1].zw);
        if (!(abs(determinant(basis)) > 1e-24)) return uv;
        vec2 inward = inverse(basis) * (edge.zw - edge.xy);
        vec4 growth = slope * inward;
        vec4 t = (0.51 * width - edge) / max(growth, vec4(1e-15));
        float travel = clamp(max(max(t.x, t.y), max(t.z, t.w)), 0.0, 1.0);
        vec2 candidate = floor(pixel + travel * inward) + 0.5;
        // The centre itself can be behind the eye or outside a clipped capture.
        if (portalInside(edge + slope * (candidate - pixel)) &&
            all(greaterThan(candidate, vec2(0.0))) && all(lessThan(candidate, size))) {
            near = candidate;
        }
    }
    return near / size;
}
