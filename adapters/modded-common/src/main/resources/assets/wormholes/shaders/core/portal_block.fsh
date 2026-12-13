#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:oit.glsl>
#include <minecraft:texture_sampling.glsl>

uniform sampler2D Sampler0;
#ifdef PORTAL_SHADOW
// Read by the Metal fragment stage for streamed Overworld lighting.
uniform sampler2D PortalShadow;
#endif

layout(location = 0) in float sphericalVertexDistance;
layout(location = 1) in float cylindricalVertexDistance;
layout(location = 2) in vec4 vertexColor;
layout(location = 3) in vec2 texCoord0;

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

vec4 calculateFinalColor(vec4 color) {
    #ifdef OIT_ACCUMULATE
    color = sampleColorForAccumulation(color);
    vec4 fogColor = vec4(FogColor.rgb * color.a, FogColor.a);
    #else
    vec4 fogColor = FogColor;
    #endif

    return apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, fogColor);
}

layout(location = 4) in float portalClipDistance;

void main() {
    if (portalClipDistance > 0.0) discard;
    vec2 pixelSize = 1.0 / vec2(textureSize(Sampler0, 0));
    #ifdef USE_RGSS
    vec4 color = sampleRGSS(Sampler0, texCoord0, pixelSize) * vertexColor * ColorModulator;
    #else
    vec4 color = sampleNearest(Sampler0, texCoord0, pixelSize) * vertexColor * ColorModulator;
    #endif
    #ifdef ALPHA_CUTOUT
    if (color.a < ALPHA_CUTOUT) {
        discard;
    }
    #endif

    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, color.a);
    #else
    fragColor = calculateFinalColor(color);
    #endif
}
