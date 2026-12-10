#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

// ColorModulator.x 为立方体半径，z 为相机进入轨道的程度。ModelOffset 为指向太阳的方向。
// TextureMat 第 3 列为相机在立方体坐标系中的位置。
layout(location = 0) in vec4 vertexColor;
layout(location = 1) in vec3 cubePosition;

layout(location = 0) out vec4 fragColor;

// 立方体表面的圆角棱具有此半径，与 CubeTime 中相同。
const float EDGE = 32.0;

void main() {
    float inner = ColorModulator.x - EDGE;
    vec3 normal = normalize(cubePosition - clamp(cubePosition, -inner, inner));
    // 行星的昼夜遵循平滑法线。像素下方面的法线由屏幕上位置的斜率得出，用于根据太阳为柱列的侧壁和顶部着色。
    // 剔除只留下朝向相机的面，因此法线被转向相机。
    vec3 view = normalize(cubePosition - TextureMat[3].xyz);
    vec3 faceNormal = normalize(cross(dFdx(cubePosition), dFdy(cubePosition)));
    faceNormal *= -sign(dot(faceNormal, view));
    float planetDay = smoothstep(-0.15, 0.35, dot(normal, ModelOffset));
    float faceDay = smoothstep(-0.15, 0.35, dot(faceNormal, ModelOffset));
    float day = planetDay * (0.4 + 0.6 * faceDay);
    // 夜晚一侧保留暗蓝色，如同星光之下。
    vec3 color = vertexColor.rgb * mix(vec3(0.07, 0.09, 0.16), vec3(1.0), day);
    // 圆盘上一层薄薄的大气雾霭，越靠边缘越浓，仅在白天一侧。
    float rim = pow(1.0 - clamp(dot(normal, -view), 0.0, 1.0), 3.0);
    color = mix(color, vec3(0.45, 0.65, 1.0) * mix(0.15, 1.0, day), rim * 0.6);
    fragColor = vec4(color, smoothstep(0.0, 0.25, ColorModulator.z));
}
