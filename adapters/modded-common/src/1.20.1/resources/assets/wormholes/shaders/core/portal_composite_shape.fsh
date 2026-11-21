#version 150

uniform sampler2D Sampler0;
uniform vec4 TargetSize;

in float portalClipDistance;
in vec2 portalDepth;
in float portalEdgeDistance;

out vec4 fragColor;

// A view drawn at a fraction of the screen's resolution is upscaled with Catmull-Rom over the 4x4 texels around each
// sample, clamped to the nearest 2x2 so the filter's sharpening never rings past the source's own range.
vec4 viewColor(vec2 uv) {
    ivec2 size = textureSize(Sampler0, 0);
    if (float(size.x) >= TargetSize.x - 0.5 && float(size.y) >= TargetSize.y - 0.5) {
        return texture(Sampler0, uv);
    }
    vec2 position = uv * vec2(size) - 0.5;
    vec2 base = floor(position);
    vec2 f = position - base;
    vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f));
    vec2 w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
    vec2 w2 = f * (0.5 + f * (2.0 - 1.5 * f));
    vec2 w3 = f * f * (-0.5 + 0.5 * f);
    float wx[4] = float[4](w0.x, w1.x, w2.x, w3.x);
    float wy[4] = float[4](w0.y, w1.y, w2.y, w3.y);
    ivec2 origin = ivec2(base) - 1;
    ivec2 limit = size - 1;
    vec4 sum = vec4(0.0);
    vec4 low = vec4(1.0e9);
    vec4 high = vec4(-1.0e9);
    for (int y = 0; y < 4; y++) {
        for (int x = 0; x < 4; x++) {
            vec4 texel = texelFetch(Sampler0, clamp(origin + ivec2(x, y), ivec2(0), limit), 0);
            sum += texel * (wx[x] * wy[y]);
            if (x == 1 || x == 2) {
                if (y == 1 || y == 2) {
                    low = min(low, texel);
                    high = max(high, texel);
                }
            }
        }
    }
    return clamp(sum, low, high);
}

void main() {
    if (portalClipDistance > 0.0) {
        discard;
    }
    float depth = (portalDepth.x / portalDepth.y) * 0.5 + 0.5;
    if (depth < 0.0) {
        discard;
    }
    gl_FragDepth = min(depth, 1.0);
    fragColor = viewColor((gl_FragCoord.xy - TargetSize.zw) / TargetSize.xy);
}
