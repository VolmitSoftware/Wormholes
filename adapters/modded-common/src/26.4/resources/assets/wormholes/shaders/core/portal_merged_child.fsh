#version 330
#extension GL_ARB_separate_shader_objects : require
uniform sampler2D Owner;
uniform sampler2D LevelColor;
layout(location = 0) out vec4 fragColor;
void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    if (int(texelFetch(Owner, pixel, 0).r) == 0) discard;
    fragColor = texelFetch(LevelColor, pixel, 0);
}
