#version 330
#extension GL_ARB_separate_shader_objects : require
#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(std140) uniform CloudInfo {
    vec4 CloudColor;
    vec3 CloudOffset;
    vec3 CellSize;
    vec4 WaveData[6];
};
uniform isamplerBuffer CloudFaces;
layout(location = 0) out float vertexDistance;
layout(location = 1) out vec4 vertexColor;

float _rtntHash(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float _rtntNoise2(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = _rtntHash(i);
    float b = _rtntHash(i + vec2(1.0, 0.0));
    float c = _rtntHash(i + vec2(0.0, 1.0));
    float d = _rtntHash(i + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float _rtntFbm2(vec2 p) {
    return 0.65 * _rtntNoise2(p) + 0.35 * _rtntNoise2(p * 2.07 + vec2(13.7, 7.3));
}

vec3 wavePush(vec3 pos, vec4 wavePos, vec4 waveMeta, inout float alphaMult) {
    float s = waveMeta.x;
    float recovery = waveMeta.y;
    float age = max(waveMeta.z, 0.0);
    float distCfg = waveMeta.w;
    if (s <= 0.001 || recovery <= 0.001 || distCfg <= 0.001) return vec3(0.0);
    vec3 delta = pos - wavePos.xyz;
    float dist = length(delta);
    // The hole keeps its size; the sweep (push + thinning) reaches further for big blasts, so the shock
    // carries the low and mid clouds it visibly passes instead of only opening the sky overhead.
    float base = s * 6.0;
    float reach = base * max(1.0, sqrt(s / 24.0));
    float behind = wavePos.w - dist;
    if (behind <= 0.0 || dist >= reach) return vec3(0.0);
    float coast = 1.0 - exp(-age / max(4.0, sqrt(s) * 1.1));
    float holeRadius = min(wavePos.w * 0.82, base * 0.52 * (0.68 + 0.32 * coast));
    float turb = _rtntFbm2(delta.xz / max(1.0, s * 0.42));
    float edgeJitter = (turb - 0.5) * s * 0.45;
    float softEdge = max(1.0, s * 0.42);
    float holeMask = 1.0 - smoothstep(holeRadius - softEdge, holeRadius + softEdge, dist + edgeJitter);
    float outerBand = smoothstep(holeRadius * 0.65, holeRadius + softEdge, dist) * (1.0 - smoothstep(reach * 0.72, reach, dist));
    float wispyDissolve = outerBand * clamp(0.45 + 0.4 * coast, 0.0, 0.9) * smoothstep(0.15, 0.7, turb);
    float healMask = smoothstep(0.0, 0.85, recovery + (turb - 0.5) * 0.45 * (1.0 - recovery));
    float amp = clamp(min(distCfg, 1.5), 0.0, 1.0);
    float clearAmount = clamp((holeMask * 0.96 + wispyDissolve * 0.72) * healMask * amp, 0.0, 1.0);
    alphaMult *= (1.0 - clearAmount);
    float outwardProgress = 1.0 - exp(-behind / max(1.0, s * 0.85));
    float radialEnv = 1.0 - smoothstep(0.35 * reach, reach, dist);
    float pushMag = s * 1.1 * radialEnv * outwardProgress * sqrt(recovery) * min(distCfg, 2.0);
    vec3 dir = vec3(delta.x, delta.y * 0.25, delta.z);
    return (dir / max(length(dir), 1.0)) * pushMag;
}

void main() {
    // Vanilla CloudFaces packs one quad into three integers. Adjacent faces
    // deform from identical undeformed corner positions to keep the mesh closed.
    int base = 3 * (gl_VertexIndex / 4);
    int flags = texelFetch(CloudFaces, base + 2).r;
    ivec2 cell = 2 * ivec2(texelFetch(CloudFaces, base).r, texelFetch(CloudFaces, base + 1).r)
        + ivec2((flags >> 7) & 1, (flags >> 6) & 1);
    int face = flags & 7;
    int corner = gl_VertexIndex % 4;
    int bit = 4 * face + (((flags & 16) != 0) ? 3 - corner : corner);
    vec3 pos = vec3((0xF03CC3 >> bit) & 1, (0x6666F0 >> bit) & 1, (0xC3F066 >> bit) & 1);
    pos = (pos + vec3(cell.x, 0, cell.y)) * CellSize + CloudOffset;
    vec3 shift = vec3(0.0);
    float alphaMult = 1.0;
    for (int k = 0; k < 3; ++k)
        shift += wavePush(pos, WaveData[2*k], WaveData[2*k+1], alphaMult);
    pos += shift;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
    vertexDistance = fog_spherical_distance(pos);
    const float shade[6] = float[6](0.7, 1.0, 0.8, 0.8, 0.9, 0.9);
    vertexColor = vec4(CloudColor.rgb * (((flags & 32) != 0) ? 1.0 : shade[face]), CloudColor.a * clamp(alphaMult, 0.0, 1.0));
}
