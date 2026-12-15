#version 330
#extension GL_ARB_separate_shader_objects : require
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
layout(location = 0) out vec4 fragColor;
layout(location = 0) in vec2 layerUV;
void main() {
    float depth = texture(Sampler1, layerUV).r;
    if (depth == 0.0) discard;
    gl_FragDepth = depth;
    fragColor = texture(Sampler0, layerUV);
}
