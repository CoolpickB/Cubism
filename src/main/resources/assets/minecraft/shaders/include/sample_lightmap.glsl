#ifndef MINECRAFT_SAMPLE_LIGHTMAP_GLSL
#define MINECRAFT_SAMPLE_LIGHTMAP_GLSL

// Cubism：光照贴图可以是相机的那一张，按立方体的每个面依次包含其自身以及跨其 +X、-X、+Z 和 -Z 棱的
// 相邻面，各 16 行。光照未占用的位则表示实体、方块实体或粒子所在的面、其在 x 和 z 方向上较近的棱以及
// 它们的权重（见 FaceLightmaps#tag），因此它会像地形一样向对角线混合。
vec4 cubism_row(sampler2D lightMap, vec2 coord, int slot, int maps) {
    return texture(lightMap, vec2(coord.x, (coord.y + float(min(slot, maps - 1))) / float(maps)));
}

vec4 sample_lightmap(sampler2D lightMap, ivec2 uv) {
    vec2 coord = clamp(((uv & 0xFF) / 256.0) + 0.5 / 16.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0));
    int maps = textureSize(lightMap, 0).y / 16;
    int face = (uv.y >> 8) & 7;
    if (maps <= 1 || face == 0) {
        return cubism_row(lightMap, coord, 0, max(maps, 1));
    }
    int base = 1 + (face - 1) * 5;
    float wx = float((uv.x >> 8) & 31) / 62.0;
    float wz = float(((uv.x >> 13) & 7) | (((uv.y >> 13) & 3) << 3)) / 62.0;
    // 面保留较近的棱留给它的部分，与地形着色器中相同。
    float own = 1.0 - max(wx, wz);
    vec4 light = cubism_row(lightMap, coord, base, maps) * own
        + cubism_row(lightMap, coord, base + 1 + ((uv.y >> 11) & 1), maps) * wx
        + cubism_row(lightMap, coord, base + 3 + ((uv.y >> 12) & 1), maps) * wz;
    return light / (own + wx + wz);
}

#endif
