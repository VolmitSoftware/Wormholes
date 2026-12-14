#version 330
#extension GL_ARB_separate_shader_objects : require
#include <minecraft:projection.glsl>
#include <minecraft:dynamictransforms.glsl>
layout(location = 0) in vec3 Position;
#ifdef PORTAL_SHAPE
layout(location = 1) in vec2 UV0;
#endif
layout(std140) uniform Portal { vec4 ClipPlane; vec4 TargetSize; vec4 DepthTransform; };
layout(location = 0) out float portalClipDistance;
layout(location = 1) out vec2 portalDepth;
#ifdef PORTAL_SHAPE
layout(location = 2) out float portalEdgeDistance;
#endif
#ifdef PORTAL_COATING
layout(location = 3) out vec3 portalViewPosition;
#endif
#ifdef PORTAL_SURFACE
layout(location = 4) out vec3 portalSurfacePosition;
#endif
#if defined(PORTAL_DIRECT) || defined(DIRECT_DEPTH)
layout(location = 2) out vec3 capture;
layout(location = 3) out vec2 corner;
#endif
void main() {
    portalClipDistance = dot(vec4(Position, 1.0), ClipPlane);
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    portalDepth = gl_Position.zw;
#if defined(PORTAL_DIRECT) || defined(DIRECT_DEPTH)
    // PortalGpuMesh indexes each aperture rectangle as four consecutive corners.
    int vertex = gl_VertexIndex & 3;
    corner = vec2(vertex == 1 || vertex == 2 ? 1.0 : 0.0, vertex >= 2 ? 1.0 : 0.0);
    // Only reproject when the camera rotated or the projection changed since capture.
    capture = ModelOffset.x > 0.5 ? gl_Position.xyw : (inverse(TextureMat) * gl_Position).xyw;
#endif
#ifdef PORTAL_COATING
    portalViewPosition = (ModelViewMat * vec4(Position, 1.0)).xyz;
#endif
#ifdef PORTAL_SURFACE
    portalSurfacePosition = Position;
#endif
    gl_Position.z = gl_Position.w;
#ifdef PORTAL_SHAPE
    portalEdgeDistance = UV0.x;
#endif
}
