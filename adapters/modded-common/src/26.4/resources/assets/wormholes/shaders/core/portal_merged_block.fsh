#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:texture_sampling.glsl>
#include <wormholes:merged_frame.glsl>

uniform sampler2D Sampler0;
uniform sampler2D Owner;

layout(location = 0) in float sphericalVertexDistance;
layout(location = 1) in float cylindricalVertexDistance;
layout(location = 2) in vec4 vertexColor;
layout(location = 3) in vec2 texCoord0;
layout(location = 4) in float portalClipDistance;
layout(location = 5) flat in int portalRow;

layout(location = 0) out vec4 fragColor;

float linear_fog_value(float vertexDistance, float fogStart, float fogEnd) {
    if (vertexDistance <= fogStart) {
        return 0.0;
    } else if (vertexDistance >= fogEnd) {
        return 1.0;
    }

    return (vertexDistance - fogStart) / (fogEnd - fogStart);
}

float total_fog_value(float sphericalVertexDistance, float cylindricalVertexDistance, float environmentalStart, float environmantalEnd, float renderDistanceStart, float renderDistanceEnd) {
    return max(linear_fog_value(sphericalVertexDistance, environmentalStart, environmantalEnd), linear_fog_value(cylindricalVertexDistance, renderDistanceStart, renderDistanceEnd));
}

vec4 apply_fog(vec4 inColor, float sphericalVertexDistance, float cylindricalVertexDistance, float environmentalStart, float environmantalEnd, float renderDistanceStart, float renderDistanceEnd, vec4 fogColor) {
    float fogValue = total_fog_value(sphericalVertexDistance, cylindricalVertexDistance, environmentalStart, environmantalEnd, renderDistanceStart, renderDistanceEnd);
    return vec4(mix(inColor.rgb, fogColor.rgb, fogValue * fogColor.a), inColor.a);
}

void main() {
    if (portalClipDistance > 0.0) discard;
    vec2 pixelSize = 1.0 / vec2(textureSize(Sampler0, 0));
    #ifdef USE_RGSS
    vec4 color = sampleRGSS(Sampler0, texCoord0, pixelSize) * vertexColor;
    #else
    vec4 color = sampleNearest(Sampler0, texCoord0, pixelSize) * vertexColor;
    #endif
    #ifdef ALPHA_CUTOUT
    if (color.a < ALPHA_CUTOUT) {
        discard;
    }
    #endif
    vec4 range = projectionFogRange(portalRow);
    vec4 fogged = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, range.x, range.y, range.z, range.w, projectionFogColor(portalRow));
    if (int(texelFetch(Owner, ivec2(gl_FragCoord.xy), 0).r) != portalRow + 1) discard;
    fragColor = fogged;
}
