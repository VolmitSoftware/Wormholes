#version 330
#extension GL_ARB_separate_shader_objects : require
uniform sampler2D Sampler0;
layout(std140) uniform SceneDepth { mat4 ClippedToFrame; };
layout(location = 0) out vec4 fragColor;
// A view's depth drawn with the aperture's clip plane as its near plane, re-projected into the same view's projection without it.
void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    float stored = texelFetch(Sampler0, pixel, 0).r;
    fragColor = vec4(0.0);
    if (stored == 0.0) {
        gl_FragDepth = 0.0;
        return;
    }
    vec2 ndc = (gl_FragCoord.xy / vec2(textureSize(Sampler0, 0))) * 2.0 - 1.0;
    vec4 frame = ClippedToFrame * vec4(ndc, stored, 1.0);
    gl_FragDepth = clamp(frame.z / frame.w, 0.0, 1.0);
}
