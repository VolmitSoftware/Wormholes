#version 330
#extension GL_ARB_separate_shader_objects : require
#include <wormholes:merged_frame.glsl>
uniform sampler2D Owner;
uniform sampler2D LevelColor;
uniform sampler2D LevelDepth;
layout(location = 0) out vec4 fragColor;
void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    int owner = int(texelFetch(Owner, pixel, 0).r) - 1;
    if (owner < 0) discard;
    fragColor = texelFetch(LevelColor, pixel, 0);
    vec4 depthTransform = projectionDepthTransform(owner);
    vec2 uv = gl_FragCoord.xy / vec2(textureSize(LevelDepth, 0));
    float stored = texture(LevelDepth, uv).r;
    if (stored == 0.0) {
        gl_FragDepth = 0.0;
        return;
    }
    vec4 root = projectionDepthToRoot(owner) * vec4(uv * 2.0 - 1.0, (stored - depthTransform.y) / depthTransform.x, 1.0);
    gl_FragDepth = clamp((root.z / root.w) * depthTransform.x + depthTransform.y, 0.0, 1.0);
}
