#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

const int FLAG_MASK_DIR = 7;
const int FLAG_INSIDE_FACE = 1 << 4;
const int FLAG_USE_TOP_COLOR = 1 << 5;
const int FLAG_EXTRA_Z = 1 << 6;
const int FLAG_EXTRA_X = 1 << 7;

layout(std140) uniform CloudInfo {
    vec4 CloudColor;
    vec3 CloudOffset;
    vec3 CellSize;
};

uniform isamplerBuffer CloudFaces;

layout(location = 0) out float vertexDistance;
layout(location = 1) out vec4 vertexColor;
// 立方体世界：该层所在面坐标系中的位置。W 为立方体的渐隐距离，在立方体外为 0。
layout(location = 2) out vec4 cubeClip;

/*
// 下方的顶点函数应生成与此数组中索引对应的 vec3，但使用更少的常量
const vec3[] vertices = vec3[](
    // Bottom face
    vec3(1, 0, 0),
    vec3(1, 0, 1),
    vec3(0, 0, 1),
    vec3(0, 0, 0),
    // Top face
    vec3(0, 1, 0),
    vec3(0, 1, 1),
    vec3(1, 1, 1),
    vec3(1, 1, 0),
    // North face
    vec3(0, 0, 0),
    vec3(0, 1, 0),
    vec3(1, 1, 0),
    vec3(1, 0, 0),
    // South face
    vec3(1, 0, 1),
    vec3(1, 1, 1),
    vec3(0, 1, 1),
    vec3(0, 0, 1),
    // West face
    vec3(0, 0, 1),
    vec3(0, 1, 1),
    vec3(0, 1, 0),
    vec3(0, 0, 0),
    // East face
    vec3(1, 0, 0),
    vec3(1, 1, 0),
    vec3(1, 1, 1),
    vec3(1, 0, 1)
);
*/

const int packedX = 0xF03CC3;
const int packedY = 0x6666F0;
const int packedZ = 0xC3F066;

vec3 vertex(int index) {
    vec3 pos = vec3(0);
    pos.x = float((packedX >> index) & 1);
    pos.y = float((packedY >> index) & 1);
    pos.z = float((packedZ >> index) & 1);
    return pos;
}

const vec4[] faceColors = vec4[](
    // 底面
    vec4(0.7, 0.7, 0.7, 1.0),
    // 顶面
    vec4(1.0, 1.0, 1.0, 1.0),
    // 北面
    vec4(0.8, 0.8, 0.8, 1.0),
    // 南面
    vec4(0.8, 0.8, 0.8, 1.0),
    // 西面
    vec4(0.9, 0.9, 0.9, 1.0),
    // 东面
    vec4(0.9, 0.9, 0.9, 1.0)
);

// 立方体世界：面坐标系中某点处的太阳光照，基于核心半边长为 ColorModulator.w 的圆角立方体。
vec3 cubeDay(vec3 local) {
    vec3 cube = mat3(TextureMat) * local;
    vec3 beyond = cube - clamp(cube, -ColorModulator.w, ColorModulator.w);
    // 在地表深处，点位于核心内部，取从中心出发的方向。
    vec3 normal = normalize(dot(beyond, beyond) > 1.0e-6 ? beyond : cube);
    return mix(vec3(0.08, 0.09, 0.13), vec3(1.0), smoothstep(-0.15, 0.35, dot(normal, TextureMat[3].xyz)));
}

void main() {
    int quadVertex = gl_VertexIndex % 4;
    int index = (gl_VertexIndex / 4) * 3;

    int cellX = texelFetch(CloudFaces, index).r;
    int cellZ = texelFetch(CloudFaces, index + 1).r;
    int dirAndFlags = texelFetch(CloudFaces, index + 2).r;
    int direction = dirAndFlags & FLAG_MASK_DIR;
    bool isInsideFace = (dirAndFlags & FLAG_INSIDE_FACE) == FLAG_INSIDE_FACE;
    bool useTopColor = (dirAndFlags & FLAG_USE_TOP_COLOR) == FLAG_USE_TOP_COLOR;
    cellX = (cellX << 1) | ((dirAndFlags & FLAG_EXTRA_X) >> 7);
    cellZ = (cellZ << 1) | ((dirAndFlags & FLAG_EXTRA_Z) >> 6);
    vec3 faceVertex = vertex((direction * 4) + (isInsideFace ? 3 - quadVertex : quadVertex));
    vec3 pos = (faceVertex * CellSize) + (vec3(cellX, 0, cellZ) * CellSize) + CloudOffset;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);

    cubeClip = vec4(ModelOffset + pos, ColorModulator.x < 0.0 ? ColorModulator.y : 0.0);
    vertexDistance = fog_spherical_distance(pos);
    vertexColor = (useTopColor ? faceColors[1] : faceColors[direction]) * CloudColor;
    // 立方体世界：云的昼夜遵循其在圆角立方体上所处位置的太阳。在地面上，相机的颜色保留其色调和天气，
    // 并按云处的太阳相对于相机处的太阳进行转换，因此另一个面上方的云亮度与其本地时间一致。从轨道上看则只由太阳照亮。
    if (ColorModulator.x < 0.0) {
        vec3 day = cubeDay(cubeClip.xyz);
        vec3 ground = min(vertexColor.rgb * day / cubeDay(ModelOffset), vec3(1.0));
        vec3 lit = (useTopColor ? faceColors[1] : faceColors[direction]).rgb * day;
        vertexColor.rgb = mix(ground, lit, ColorModulator.z);
    }
}
