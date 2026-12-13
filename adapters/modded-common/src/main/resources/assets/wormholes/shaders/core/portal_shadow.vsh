#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec3 Position;
layout(location = 2) in vec2 UV0;
layout(location = 0) out vec2 texCoord0;
layout(std140) uniform ShadowProjection { mat4 LightMatrix; };
layout(push_constant) uniform SectionDraw { vec4 SectionOffset; };

void main() {
    gl_Position = LightMatrix * vec4(Position + SectionOffset.xyz, 1.0);
    texCoord0 = UV0;
}
