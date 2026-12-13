#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D LayerDepth;
#ifdef PLACED
uniform sampler2D ViewDepth;
uniform sampler2D PreviousPlaced;
#else
uniform sampler2D LayerColor;
#endif

layout(std140) uniform PackScene {
    vec4 Region;
    vec4 Scene;
    mat4 Reproject;
    vec4 Device;
};

const mat3 REC709_TO_REC2020 = mat3(0.6274, 0.3293, 0.0433, 0.0691, 0.9195, 0.0114, 0.0164, 0.0880, 0.8956);

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

void main() {
    vec2 full = (texCoord - Region.zw) / Region.xy;
    if (any(lessThan(full, vec2(0.0))) || any(greaterThan(full, vec2(1.0)))) {
        discard;
    }
    float depth = texture(LayerDepth, full).r;
    if (depth == 0.0) {
        discard;
    }
    gl_FragDepth = depth;
#ifdef PLACED
    float view = texture(ViewDepth, full).r;
    vec4 previous = Reproject * vec4(full * 2.0 - 1.0, Device.x > 0.5 ? view : view * 2.0 - 1.0, 1.0);
    vec4 previousPlane = Reproject * vec4(full * 2.0 - 1.0, Device.x > 0.5 ? depth : depth * 2.0 - 1.0, 1.0);
    bool seen = false;
    float gap = 0.0;
    if (previous.w > 0.0 && previousPlane.w > 0.0) {
        vec2 previousFull = previous.xy / previous.w * 0.5 + 0.5;
        seen = all(greaterThanEqual(previousFull, vec2(0.0))) && all(lessThanEqual(previousFull, vec2(1.0)))
            && texture(PreviousPlaced, previousFull * Region.xy + Region.zw).r > -1.5;
        // how far apart, in the pack's render texels, the plane and the true depth put this texel in the previous frame
        gap = length((previousPlane.xy / previousPlane.w * 0.5 + 0.5 - previousFull) * Region.xy * vec2(textureSize(PreviousPlaced, 0)));
    }
    fragColor = vec4(seen ? view : -1.0, gap, 0.0, 0.0);
#else
    // view layer decoded with the sRGB transfer function; pack working-space transfer measured by the probe when that lands
    vec3 encoded = texture(LayerColor, full).rgb;
    vec3 linear = mix(encoded / 12.92, pow((encoded + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), encoded));
    fragColor = vec4(Scene.x > 0.5 ? linear * REC709_TO_REC2020 : linear, 1.0);
#endif
}
