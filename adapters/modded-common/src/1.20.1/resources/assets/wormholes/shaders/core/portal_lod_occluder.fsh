#version 150

uniform sampler2D DepthSampler;
uniform mat4 ViewProjInverse;
uniform mat4 LodProjMat;

in vec2 texCoord;

out vec4 fragColor;

// Moves a view depth into the LOD projection, which shares the view's direction and lens but not its near and far planes.
void main() {
    float depth = texture(DepthSampler, texCoord).r;
    if (depth >= 1.0) {
        discard;
    }
    vec4 view = ViewProjInverse * vec4(vec3(texCoord, depth) * 2.0 - 1.0, 1.0);
    vec4 lod = LodProjMat * vec4(view.xyz / view.w, 1.0);
    gl_FragDepth = clamp(lod.z / lod.w * 0.5 + 0.5, 0.0, 1.0);
    fragColor = vec4(0.0);
}
