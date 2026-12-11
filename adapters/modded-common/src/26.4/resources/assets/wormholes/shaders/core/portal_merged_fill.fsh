#version 330
#extension GL_ARB_separate_shader_objects : require
#include <wormholes:merged_frame.glsl>
uniform sampler2D Owner;
uniform sampler2D SkyLayer;
// x: the sky layer this draw copies, or 0 for the fog colour of owners without a sky
layout(push_constant) uniform MergedDraw { ivec4 MergedDrawInfo; };
layout(location = 0) out vec4 fragColor;
void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    int owner = int(texelFetch(Owner, pixel, 0).r) - 1;
    if (owner < 0) discard;
    ivec4 sky = projectionSky(owner);
    if (MergedDrawInfo.x == 0) {
        if (sky.z != 0) discard;
        fragColor = projectionFogColor(owner);
    } else {
        if (sky.z == 0 || sky.x != MergedDrawInfo.x) discard;
        fragColor = texelFetch(SkyLayer, pixel, 0);
    }
}
