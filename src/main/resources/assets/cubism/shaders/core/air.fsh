#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

layout(location = 0) in vec3 faceDirection;

layout(location = 0) out vec4 fragColor;

const float DAY = 24000.0;
const float PI = 3.14159265;
const float EDGE = 32.0;
const float TOP = 256.0;
const float SCALE_HEIGHT = 48.0;
const float DENSITY = 0.15;
const float SUN_REACH = 0.81649658;
const vec3 AXIS = vec3(0.57735027);
const float TEXEL_OFFSET = 0.5 / 96.0;
const float ANCHOR_SCALE = 4.0;
const int STEPS = 16;

const int AIR_INTERVAL = 4;

const float LOG2E = 1.4426950408889634;
const float INV_DAY = 1.0 / DAY;
const float INV_STEPS = 1.0 / float(STEPS);
const float INV_ANCHOR_SCALE = 1.0 / ANCHOR_SCALE;
const float RISE_PER_RADIAN = 12000.0 / PI;                 // acos(x) / PI * 12000.0
const float NEG_K_HEIGHT = -LOG2E / SCALE_HEIGHT;           // exp(-h / SCALE_HEIGHT) == exp2(h * NEG_K_HEIGHT)
const float NEG_DENSITY_LOG2E = -DENSITY * LOG2E;           // exp(-DENSITY * x)      == exp2(x * NEG_DENSITY_LOG2E)
const float TOP_DENSITY = exp2(TOP * NEG_K_HEIGHT);
const float INV_ONE_MINUS_TOP = 1.0 / (1.0 - TOP_DENSITY);

vec4 sampleAir(vec3 normal, vec3 direction, vec3 sun, vec3 sunMotion, vec3 fogTint, float skyEnd, float fogAlpha) {
    float sunDot = dot(sun, normal);
    float rise = acos(clamp(sunDot / SUN_REACH, -1.0, 1.0)) * RISE_PER_RADIAN;
    float ticks = dot(sunMotion, normal) >= 0.0 ? 6000.0 - rise : 6000.0 + rise;
    float u = ticks * INV_DAY + TEXEL_OFFSET;
    vec4 sky = texture(Sampler0, vec2(u, 1.0 / 6.0));
    vec3 fog = texture(Sampler0, vec2(u, 0.5)).rgb;
    vec4 glow = texture(Sampler0, vec2(u, 5.0 / 6.0));
    vec3 sunAlong = sun - normal * sunDot;
    float sunAlongSq = dot(sunAlong, sunAlong);
    float toSun = sunAlongSq > 1.0E-8 ? max(dot(direction, sunAlong * inversesqrt(sunAlongSq)), 0.0) : 0.0;
    fog = max(mix(fog, glow.rgb, toSun * glow.a) + fogTint, 0.0);
    float elevation = dot(direction, normal);
    float haze = elevation <= 0.0 ? 1.0 : clamp(16.0 / (elevation * skyEnd), 0.0, 1.0);
    vec3 air = mix(sky.rgb, fog, haze * fogAlpha);
    return vec4(air, sky.a);
}

void main() {
    #ifdef SPACE
    fragColor = vec4(0.0, 0.0, 0.0, 1.0);
    #else
    vec3 view = normalize(faceDirection);
    vec3 direction = mat3(TextureMat) * view;
    vec3 camera = TextureMat[3].xyz;
    float radius = ColorModulator.x;
    float inner = radius - EDGE;
    float starMax = ColorModulator.y;
    float invStarMax = 1.0 / starMax;
    vec3 sun = ModelOffset;
    float skyEnd = mix(FogSkyEnd, ColorModulator.w, ColorModulator.z);
    float fogAlpha = mix(FogColor.a, 1.0, ColorModulator.z);
    vec3 sunMotion = cross(AXIS, sun);

    vec3 fogTint = (FogColor.rgb - texture(Sampler0, vec2(TextureMat[3].w * INV_DAY + TEXEL_OFFSET, 0.5)).rgb) * (1.0 - ColorModulator.z);

    float outer = radius + TOP;
    vec3 invDir = 1.0 / mix(direction, vec3(1.0E-6), lessThan(abs(direction), vec3(1.0E-6)));
    vec3 t0 = (-outer - camera) * invDir;
    vec3 t1 = (outer - camera) * invDir;
    vec3 tNear = min(t0, t1);
    vec3 tFar = max(t0, t1);
    float near = max(max(tNear.x, tNear.y), max(tNear.z, 0.0));
    float exit = min(min(tFar.x, tFar.y), tFar.z);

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

    if (far > 0.0) {
        bool solvedAnalytic = false;
        if (inner > 0.0) {
            vec3 pA = camera + direction * near;
            vec3 pB = camera + direction * exit;
            bvec3 over = greaterThan(max(abs(pA), abs(pB)), vec3(inner));
            if (int(over.x) + int(over.y) + int(over.z) == 1) {
                float aCoord = over.x ? pA.x : (over.y ? pA.y : pA.z);
                float bCoord = over.x ? pB.x : (over.y ? pB.y : pB.z);
                float sgn = aCoord >= 0.0 ? 1.0 : -1.0;
                if (min(sgn * aCoord, sgn * bCoord) >= inner) {
                    vec3 normal = over.x ? vec3(sgn, 0.0, 0.0) : (over.y ? vec3(0.0, sgn, 0.0) : vec3(0.0, 0.0, sgn));
                    float h0 = sgn * aCoord - radius;
                    float h1 = sgn * bCoord - radius;
                    float loH = min(h0, h1);
                    float hiH = max(h0, h1);
                    float tau = 0.0;
                    if (hiH <= 0.0) {
                        tau = DENSITY * far;
                    } else if (loH < TOP) {
                        float spanH = hiH - loH;
                        if (spanH < 1.0E-4) {
                            float hm = max(0.0, 0.5 * (loH + hiH));
                            float dens = (exp2(hm * NEG_K_HEIGHT) - TOP_DENSITY) * INV_ONE_MINUS_TOP;
                            tau = DENSITY * dens * far;
                        } else {
                            float invSpan = far / spanH;
                            if (loH < 0.0) {
                                tau += DENSITY * (min(hiH, 0.0) - loH) * invSpan;
                            }
                            float aH = max(loH, 0.0);
                            float bH = min(hiH, TOP);
                            if (bH > aH) {
                                float dt = (bH - aH) * invSpan;
                                float expInt = (exp2(aH * NEG_K_HEIGHT) - exp2(bH * NEG_K_HEIGHT)) * SCALE_HEIGHT * invSpan;
                                tau += DENSITY * (expInt - TOP_DENSITY * dt) * INV_ONE_MINUS_TOP;
                            }
                        }
                    }
                    vec4 airSample = sampleAir(normal, direction, sun, sunMotion, fogTint, skyEnd, fogAlpha);
                    float weight = 1.0 - exp2(tau * (-LOG2E));
                    color = weight * airSample.rgb;
                    starlight = weight * airSample.a * invStarMax;
                    transmittance = 1.0 - weight;
                    solvedAnalytic = true;
                }
            }
        }

        if (!solvedAnalytic) {
            float previous = 0.0;
            bool inOrbit = near > 0.0;
            // pow(x, 1/STEPS) == exp2(log2(x) / STEPS)
            float factor = inOrbit ? 1.0 : exp2(log2(far * INV_ANCHOR_SCALE + 1.0) * INV_STEPS);
            float scale = 1.0;
            vec4 airSample = vec4(0.0);
            bool haveAir = false;
            for (int i = 1; i <= STEPS; i++) {
                float distance;
                if (inOrbit) {
                    distance = far * (float(i) * INV_STEPS);
                } else {
                    scale *= factor;
                    distance = ANCHOR_SCALE * (scale - 1.0);
                }
                float step = distance - previous;
                vec3 p = camera + direction * (near + previous + 0.5 * step);
                previous = distance;

                vec3 q = p - clamp(p, -inner, inner);
                float d2 = dot(q, q);
                float rInv = inversesqrt(d2);
                float r = d2 > 0.0 ? d2 * rInv : 0.0;
                float height = r - EDGE;
                if (height >= TOP) {
                    continue;
                }
                if (!haveAir || (i - 1) % AIR_INTERVAL == 0) {
                    vec3 normal = d2 > 0.0 ? q * rInv : vec3(0.0, 1.0, 0.0);
                    airSample = sampleAir(normal, direction, sun, sunMotion, fogTint, skyEnd, fogAlpha);
                    haveAir = true;
                }
                float density = (exp2(max(height, 0.0) * NEG_K_HEIGHT) - TOP_DENSITY) * INV_ONE_MINUS_TOP;
                float opacity = 1.0 - exp2(density * step * NEG_DENSITY_LOG2E);
                float weight = transmittance * opacity;
                color += weight * airSample.rgb;
                starlight += weight * airSample.a * invStarMax;
                transmittance -= weight;
                if (transmittance < 0.004) {
                    break;
                }
            }
        }
    }

    #ifdef OFFSCREEN
    fragColor = vec4(color, 1.0 - transmittance - starlight);
    #else
    float dither = (fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) - 0.5) / 255.0 * (1.0 - transmittance);
    fragColor = vec4(max(color + dither, 0.0), 1.0 - transmittance - starlight);
    #endif
    #endif
}
