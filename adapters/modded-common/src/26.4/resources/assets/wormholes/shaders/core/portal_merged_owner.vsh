#version 330
#extension GL_ARB_separate_shader_objects : require
#include <wormholes:merged_frame.glsl>
#ifdef PULL_VERTICES
#include <wormholes:projection_pulls.glsl>
uniform usamplerBuffer PulledVertices;
// x: the run's first sub-draw, y: its sub-draw count, z: its index source
layout(push_constant) uniform MergedPull { ivec4 MergedPullRun; };
#else
layout(location = 0) in vec3 Position;
#ifdef PORTAL_SHAPE
layout(location = 1) in vec2 UV0;
#endif
#endif
layout(location = 0) out float portalClipDistance;
layout(location = 1) out vec2 portalDepth;
layout(location = 2) flat out int portalRow;
#ifdef PORTAL_SHAPE
layout(location = 3) out float portalEdgeDistance;
#endif
#ifdef PORTAL_COATING
layout(location = 4) out vec3 portalViewPosition;
#endif
void main() {
#ifdef PULL_VERTICES
    int row;
#ifdef PORTAL_SHAPE
    int word = pulledVertex(MergedPullRun, gl_VertexIndex, row) * 5;
    vec2 UV0 = uintBitsToFloat(uvec2(texelFetch(PulledVertices, word + 3).x, texelFetch(PulledVertices, word + 4).x));
#else
    int word = pulledVertex(MergedPullRun, gl_VertexIndex, row) * 3;
#endif
    vec3 Position = uintBitsToFloat(uvec3(texelFetch(PulledVertices, word).x, texelFetch(PulledVertices, word + 1).x,
        texelFetch(PulledVertices, word + 2).x));
#else
    int row = gl_InstanceIndex;
#endif
    portalRow = row;
    portalClipDistance = dot(vec4(Position, 1.0), projectionApertureClip(row));
    gl_Position = projectionApertureProjection(row) * projectionApertureView(row) * vec4(Position, 1.0);
#ifdef PORTAL_COATING
    // Kept apart from gl_Position so the coating's depth matches the owner pass it is tested against.
    portalViewPosition = (projectionApertureView(row) * vec4(Position, 1.0)).xyz;
#endif
    portalDepth = gl_Position.zw;
    gl_Position.z = gl_Position.w;
#ifdef PORTAL_SHAPE
    portalEdgeDistance = UV0.x;
#endif
}
