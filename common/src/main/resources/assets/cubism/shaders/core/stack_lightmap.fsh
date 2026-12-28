#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

// The lightmap repeats every 16 rows, and the scissor picks the rows, see FaceLightmaps#stack.
void main() {
    fragColor = texelFetch(InSampler, ivec2(gl_FragCoord.xy) & 15, 0);
}
