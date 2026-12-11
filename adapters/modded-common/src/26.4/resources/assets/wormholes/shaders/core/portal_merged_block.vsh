#version 330
#extension GL_ARB_separate_shader_objects : require

#include <wormholes:merged_frame.glsl>
#include <wormholes:lightmap_atlas.glsl>
#ifdef PULL_VERTICES
#include <wormholes:projection_pulls.glsl>
// The vertex arena as words and as colours: Position, Color, UV0 and UV2 of a block vertex fill seven words
uniform usamplerBuffer PulledVertices;
uniform samplerBuffer PulledColors;
// x: the run's first sub-draw, y: its sub-draw count, z: its index source
layout(push_constant) uniform MergedPull { ivec4 MergedPullRun; };
#else
layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
layout(location = 3) in ivec2 UV2;
#endif

uniform sampler2D LightmapAtlas;

layout(location = 0) out float sphericalVertexDistance;
layout(location = 1) out float cylindricalVertexDistance;
layout(location = 2) out vec4 vertexColor;
layout(location = 3) out vec2 texCoord0;
layout(location = 4) out float portalClipDistance;
layout(location = 5) flat out int portalRow;

void main() {
#ifdef PULL_VERTICES
    int draw;
    int word = pulledVertex(MergedPullRun, gl_VertexIndex, draw) * 7;
    vec3 Position = uintBitsToFloat(uvec3(texelFetch(PulledVertices, word).x, texelFetch(PulledVertices, word + 1).x,
        texelFetch(PulledVertices, word + 2).x));
    vec4 Color = texelFetch(PulledColors, word + 3);
    vec2 UV0 = uintBitsToFloat(uvec2(texelFetch(PulledVertices, word + 4).x, texelFetch(PulledVertices, word + 5).x));
    uint packedLight = texelFetch(PulledVertices, word + 6).x;
    ivec2 UV2 = ivec2(int(packedLight << 16) >> 16, int(packedLight) >> 16);
#else
    int draw = gl_InstanceIndex;
#endif
    int row = projectionDrawRow(draw);
    portalRow = row;
    vec3 offset = projectionDrawOffset(draw);
    vec3 pos = Position + offset;
    portalClipDistance = dot(vec4(pos, 1.0), projectionViewClip(row));
    gl_Position = projectionContentProjection(row) * projectionContentView(row) * vec4(pos, 1.0);
    // A sub-draw whose bounds lie outside the row's view collapses every vertex onto one point outside clip space
    if (!projectionCullKeeps(row, offset + projectionDrawBoundsMin(draw), offset + projectionDrawBoundsMax(draw))) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
    }

    sphericalVertexDistance = length(pos);
    cylindricalVertexDistance = max(length(pos.xz), abs(pos.y));
    vec2 light = clamp(UV2 / 255.0 + 0.5 / 16.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0));
    vertexColor = Color * texture(LightmapAtlas, lightmapAtlasCoordinate(light, projectionLightmapSlot(row),
        float(textureSize(LightmapAtlas, 0).x / 16)));
    texCoord0 = UV0;
}
