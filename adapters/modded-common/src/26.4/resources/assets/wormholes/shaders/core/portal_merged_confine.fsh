#version 330
#extension GL_ARB_separate_shader_objects : require
uniform sampler2D Owner;
#ifdef RESTORE
uniform sampler2D Kept;
#endif
// x: the row whose pixels this leaves alone
layout(push_constant) uniform MergedDraw { ivec4 MergedDrawInfo; };
layout(location = 0) out vec4 fragColor;
void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    int owner = int(texelFetch(Owner, pixel, 0).r) - 1;
    if (owner == MergedDrawInfo.x) discard;
    fragColor = vec4(0.0);
#ifdef RESTORE
    gl_FragDepth = texelFetch(Kept, pixel, 0).r;
#else
    gl_FragDepth = 1.0;
#endif
}
