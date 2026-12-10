#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

// 位置位于立方体坐标系中，从立方体中心算起。TextureMat 由 CubeSky 按与大气相同的方式打包：
// 第 0-2 列将相机所在面的坐标系转换为立方体坐标系，第 3 列是相机在立方体坐标系中的位置。
layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;

layout(location = 0) out vec4 vertexColor;
layout(location = 1) out vec3 cubePosition;

void main() {
    vec3 direction = transpose(mat3(TextureMat)) * (Position - TextureMat[3].xyz);
    // 每个顶点沿其视线射线移到裁剪范围内的固定距离处。屏幕上的画面保持不变。
    gl_Position = ProjMat * ModelViewMat * vec4(normalize(direction) * 40.0, 1.0);
#ifdef CLEAR_DEPTH
    // 开阔天空的深度。
    gl_Position.z = 0.0;
#else
    // 真实位置的深度，比其视深度大 1e-7，与原版的反向深度相同，但处于极薄的带内，
    // 使所有地形都位于行星前方。作为视深度的倒数，它在屏幕上的每个三角形内均匀变化。
    // 顶点位于其射线上 40 / length 的位置，因此其 w 就是真实视深度的这一比例。
    gl_Position.z = 4.0e-6 / length(direction);
#endif
    vertexColor = Color;
    cubePosition = Position;
}
