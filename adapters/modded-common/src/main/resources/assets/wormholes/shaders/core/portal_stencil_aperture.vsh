#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;

#ifdef PORTAL_HISTORY
layout(location = 1) in vec2 UV0;
layout(location = 0) out vec2 corner;
#else
layout(location = 0) out vec2 portalDepth;
#endif
#ifdef PORTAL_COATING
layout(location = 1) out vec3 portalViewPosition;
#endif

#ifdef PORTAL_HISTORY
layout(location = 1) out vec3 capture;
layout(location = 2) flat out float pixelAligned;
#endif
void main() {
#ifdef PORTAL_HISTORY
    pixelAligned = ModelOffset.x;
    capture = pixelAligned > 0.5 ? vec3(0.0, 0.0, 1.0) : (TextureMat * vec4(Position, 1.0)).xyw;
#endif
    vec4 position = ProjMat * ModelViewMat * vec4(Position, 1.0);
#ifdef PORTAL_COATING
    portalViewPosition = (ModelViewMat * vec4(Position, 1.0)).xyz;
#endif
#ifdef WORMHOLES_CLIP_PLANE
    gl_ClipDistance[0] = dot(position, WormholesClipPlane);
#else
    gl_ClipDistance[0] = 1.0;
#endif
#ifdef PORTAL_HISTORY
    corner = UV0;
    gl_Position = position;
#else
    portalDepth = position.zw;
    gl_Position = vec4(position.xy, position.w, position.w);
#endif
}
