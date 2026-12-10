#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>

// 输入，由 CubeSky 打包进变换 uniform：
//   TextureMat：第 0-2 列将相机所在面的坐标系转换为立方体坐标系。第 3 列是相机在立方体坐标系中的位置，
//               w 分量为相机处的本地时间。
//   ColorModulator：x 为立方体半径，y 为一天中最亮的星星亮度，z 为相机进入轨道的程度（0 到 1），w 为行星的天空雾距离。
//   ModelOffset：立方体坐标系中指向太阳的方向。
// Sampler0 保存原版一天中的颜色：第 0 行是天空颜色，alpha 中为星星亮度；第 1 行是雾颜色；
// 第 2 行是日出日落的辉光，alpha 中为其强度。
uniform sampler2D Sampler0;

layout(location = 0) in vec3 faceDirection;

layout(location = 0) out vec4 fragColor;

const float DAY = 24000.0;
const float PI = 3.14159265;
// 立方体表面的圆角棱具有此半径，与 CubeTime 中相同。
const float EDGE = 32.0;
// 大气在地表上方这么高处结束，即建筑高度上限处。
const float TOP = 256.0;
const float SCALE_HEIGHT = 48.0;
const float DENSITY = 0.15;
// 太阳在一个面上方的最高位置，以正弦表示：54.7 度。
const float SUN_REACH = 0.81649658;
const vec3 AXIS = vec3(0.57735027);
const int STEPS = 48;
// 大气颜色沿射线变化缓慢，因此每 AIR_INTERVAL 步读取一次并在其间保持不变。取 1 时与以前一样每步都读取。
// 到达地面的那一步总是读取，因为它承载剩余的光。
const int AIR_INTERVAL = 4;
// 一旦大气足够厚，剩余的光就低于此值，其余步骤将不再可见。
const float OPAQUE = 0.004;

// 上述常量的变形，可用乘法代替除法或 exp。
const float LOG2E = 1.4426950408889634;
const float INV_DAY = 1.0 / DAY;
const float INV_STEPS = 1.0 / float(STEPS);
const float RISE_PER_RADIAN = 12000.0 / PI;
const float NEG_K_HEIGHT = -LOG2E / SCALE_HEIGHT;   // 等价关系：exp(-h / SCALE_HEIGHT) == exp2(h * NEG_K_HEIGHT)
const float NEG_DENSITY_LOG2E = -DENSITY * LOG2E;   // 等价关系：exp(-DENSITY * x) == exp2(x * NEG_DENSITY_LOG2E)
const float TOP_DENSITY = exp2(TOP * NEG_K_HEIGHT);
const float INV_ONE_MINUS_TOP = 1.0 / (1.0 - TOP_DENSITY);

// 一段射线上大气的平均密度，该段在地表上方的高度从 h0 线性变化到 h1。
// 密度随高度按指数下降，因此该段上的平均值是该指数函数的积分，而不是其在某一点的值。
// 一段内的每个像素得到相同的结果，因此没有需要掩盖的噪点，也没有抖动。
float meanDensity(float h0, float h1) {
    float lo = min(h0, h1);
    float hi = max(h0, h1);
    if (lo >= TOP) {
        return 0.0;
    }
    float span = hi - lo;
    if (span < 1.0E-3) {
        return (exp2(max(0.5 * (lo + hi), 0.0) * NEG_K_HEIGHT) - TOP_DENSITY) * INV_ONE_MINUS_TOP;
    }
    float invSpan = 1.0 / span;
    float mean = 0.0;
    // 地表以下的密度为地面的密度，即 1。
    if (lo < 0.0) {
        mean += (min(hi, 0.0) - lo) * invSpan;
    }
    float aH = max(lo, 0.0);
    float bH = min(hi, TOP);
    if (bH > aH) {
        // 密度在顶部降为零，因此大气的尽头没有边界。
        float expInt = (exp2(aH * NEG_K_HEIGHT) - exp2(bH * NEG_K_HEIGHT)) * SCALE_HEIGHT;
        mean += (expInt - TOP_DENSITY * (bH - aH)) * INV_ONE_MINUS_TOP * invSpan;
    }
    return mean;
}

void main() {
#ifdef SPACE
    fragColor = vec4(0.0, 0.0, 0.0, 1.0);
#else
    vec3 view = normalize(faceDirection);
    vec3 direction = mat3(TextureMat) * view;
    vec3 camera = TextureMat[3].xyz;
    float inner = ColorModulator.x - EDGE;
    float starMax = ColorModulator.y;
    vec3 sun = ModelOffset;
    // 原版的雾参数属于相机，会随相机下方的面而变化，因此随着相机升高，它们会过渡为整个行星
    // 统一的值。
    float skyEnd = mix(FogSkyEnd, ColorModulator.w, ColorModulator.z);
    float fogAlpha = mix(FogColor.a, 1.0, ColorModulator.z);
    vec3 sunMotion = cross(AXIS, sun);

    // 原版在相机处的雾颜色带有额外的色调，例如在较短渲染距离下向天空的混合，这些色调也会作用到其他时间的雾上。
    // 从轨道上看它会消失：此时原版的雾属于某一个面，会用它给整个行星染色。
    vec3 fogTint = (FogColor.rgb - texture(Sampler0, vec2(TextureMat[3].w * INV_DAY, 0.5)).rgb) * (1.0 - ColorModulator.z);

    vec3 q0 = camera - clamp(camera, -inner, inner);
    float ground = min(-48.0, length(q0) - EDGE - 16.0);

    // 步进只覆盖射线位于大气包围盒内的部分。以前固定覆盖立方体对角线的跨度会随立方体大小增长：在边长 65536 格的
    // 立方体上，第一步长 50 格，因此向上的射线在大气中只能取两三个样本，抖动就显现为颗粒感。
    float outer = inner + EDGE + TOP;
    vec3 invDir = 1.0 / mix(direction, vec3(1.0E-6), lessThan(abs(direction), vec3(1.0E-6)));
    vec3 t0 = (-outer - camera) * invDir;
    vec3 t1 = (outer - camera) * invDir;
    vec3 tNear = min(t0, t1);
    vec3 tFar = max(t0, t1);
    float near = max(max(tNear.x, tNear.y), max(tNear.z, 0.0));
    float exit = min(min(tFar.x, tFar.y), tFar.z);
    // 靠近地平线的射线在碰到地面前会穿过整个面，那里最后几步长达数千格。跨度也在射线进入核心包围盒处结束，
    // 核心包围盒处处位于圆角表面之下，因此地形会遮住其后的全部大气。
    vec3 g0 = (-inner - camera) * invDir;
    vec3 g1 = (inner - camera) * invDir;
    vec3 gNear = min(g0, g1);
    vec3 gFar = max(g0, g1);
    float hit = max(max(gNear.x, gNear.y), gNear.z);
    if (hit > near && hit < min(min(gFar.x, gFar.y), gFar.z)) {
        exit = min(exit, hit);
    }
    float far = max(exit - near, 0.0);
    float transmittance = 1.0;
    float starlight = 0.0;
    vec3 color = vec3(0.0);
    float previous = 0.0;
    float invStarMax = 1.0 / starMax;
    vec4 sky = vec4(0.0);
    vec3 air = vec3(0.0);
    // 第一步起点处（即跨度开始处）的高度。之后每一步都在下一步开始处结束。
    vec3 pStart = camera + direction * near;
    vec3 qStart = pStart - clamp(pStart, -inner, inner);
    float heightBefore = length(qStart) - EDGE;
    for (int i = 1; i <= STEPS; i++) {
        // 在相机附近使用短步长，那里大气较厚，颜色也在变化。
        float f = float(i) * INV_STEPS;
        float distance = far * f * f;
        float step = distance - previous;
        vec3 p = camera + direction * (near + distance);
        previous = distance;

        vec3 q = p - clamp(p, -inner, inner);
        // 一次 inversesqrt，长度和法线随后用乘法得出。
        float d2 = dot(q, q);
        float rInv = inversesqrt(d2);
        float r = d2 > 0.0 ? d2 * rInv : 0.0;
        float height = r - EDGE;
        bool underGround = height < ground;

        if (underGround || (i - 1) % AIR_INTERVAL == 0) {
            vec3 normal = d2 > 0.0 ? q * rInv : vec3(0.0, 1.0, 0.0);

            // 本地时间是太阳在这一小块大气上方高度相同时的原版时间。
            float sunDot = dot(sun, normal);
            float rise = acos(clamp(sunDot / SUN_REACH, -1.0, 1.0)) * RISE_PER_RADIAN;
            float ticks = dot(sunMotion, normal) >= 0.0 ? 6000.0 - rise : 6000.0 + rise;
            float u = ticks * INV_DAY;
            sky = textureLod(Sampler0, vec2(u, 1.0 / 6.0), 0.0);
            vec3 fog = textureLod(Sampler0, vec2(u, 0.5), 0.0).rgb;
            // 原版根据视线沿地平线朝向太阳的程度用辉光给雾染色。这里使用的是
            // 这一小块大气下方地表的地平线。
            vec4 glow = textureLod(Sampler0, vec2(u, 5.0 / 6.0), 0.0);
            vec3 sunAlong = sun - normal * sunDot;
            float sunAlongSq = dot(sunAlong, sunAlong);
            float toSun = sunAlongSq > 1.0E-8 ? max(dot(direction, sunAlong * inversesqrt(sunAlongSq)), 0.0) : 0.0;
            fog = max(mix(fog, glow.rgb, toSun * glow.a) + fogTint, 0.0);
            // 原版把天空绘制为相机上方 16 格处的圆盘，并按距离渐隐入雾中，因此天空在接近地平线处变为雾。
            // 这里的地平线是这一小块大气下方地表的地平线，因此雾霭会随大气一起
            // 在棱上弯曲。
            float elevation = dot(direction, normal);
            float haze = elevation <= 0.0 ? 1.0 : clamp(16.0 / (elevation * skyEnd), 0.0, 1.0);
            air = mix(sky.rgb, fog, haze * fogAlpha);
        }

        float opacity = 1.0;
        if (!underGround) {
            // 这一步的大气是其起点高度与终点高度之间的大气。
            float optical = DENSITY * meanDensity(heightBefore, height) * step;
            opacity = 1.0 - exp2(optical * -LOG2E);
        }
        heightBefore = height;
        float weight = transmittance * opacity;
        color += weight * air;
        starlight += weight * sky.a * invStarMax;
        transmittance -= weight;
        if (underGround || transmittance < OPAQUE) {
            break;
        }
    }
    // 大气下的星星是按一天中最亮的亮度绘制的。alpha 将它们调暗到其所穿过大气的原版亮度，
    // 在太空中则保持全亮。
    fragColor = vec4(color, 1.0 - transmittance - starlight);
#endif
}
