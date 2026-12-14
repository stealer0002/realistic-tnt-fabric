#version 150

#moj_import <fog.glsl>

uniform sampler2D Sampler0;

uniform vec4 ColorModulator;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;

uniform vec4 Wave0Pos;
uniform vec4 Wave0Meta;
uniform vec4 Wave1Pos;
uniform vec4 Wave1Meta;
uniform vec4 Wave2Pos;
uniform vec4 Wave2Meta;

in vec2 texCoord0;
in float vertexDistance;
in vec4 vertexColor;
in vec3 cloudCamRel;

out vec4 fragColor;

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

// Per-fragment shockwave cloud clearing and radial UV advection for 1.21.1's 96x96-block cloud quads.
// Discarding cleared fragments here cuts clean holes in both RenderType.cloudsDepthOnly() and RenderType.clouds().
vec2 _rtntWavePush(vec3 pos, vec4 wavePos, vec4 waveMeta, inout float alphaMult) {
    float s = waveMeta.x;
    float recovery = waveMeta.y;
    float age = max(waveMeta.z, 0.0);
    float distCfg = waveMeta.w;
    if (s <= 0.001 || recovery <= 0.001 || distCfg <= 0.001) return vec2(0.0);
    vec3 delta = pos - wavePos.xyz;
    float dist = length(delta);
    float base = s * 6.0;
    float reach = base * max(1.0, sqrt(s / 24.0));
    float behind = wavePos.w - dist;
    if (behind <= 0.0 || dist >= reach) return vec2(0.0);
    float coast = 1.0 - exp(-age / max(4.0, sqrt(s) * 1.1));
    float holeRadius = min(wavePos.w * 0.85, base * 0.56 * (0.68 + 0.32 * coast));
    float turb = _rtntFbm2(delta.xz / max(1.0, s * 0.42));
    float edgeJitter = (turb - 0.5) * s * 0.45;
    float softEdge = max(1.0, s * 0.42);
    float holeMask = 1.0 - smoothstep(holeRadius - softEdge, holeRadius + softEdge, dist + edgeJitter);
    float outerBand = smoothstep(holeRadius * 0.65, holeRadius + softEdge, dist) * (1.0 - smoothstep(reach * 0.72, reach, dist));
    float wispyDissolve = outerBand * clamp(0.45 + 0.4 * coast, 0.0, 0.9) * smoothstep(0.15, 0.7, turb);
    float healMask = smoothstep(0.0, 0.85, recovery + (turb - 0.5) * 0.45 * (1.0 - recovery));
    float amp = clamp(min(distCfg, 1.5), 0.0, 1.0);
    float clearAmount = clamp((holeMask * 0.98 + wispyDissolve * 0.72) * healMask * amp, 0.0, 1.0);
    alphaMult *= (1.0 - clearAmount);
    float outwardProgress = 1.0 - exp(-behind / max(1.0, s * 0.85));
    float radialEnv = 1.0 - smoothstep(0.35 * reach, reach, dist);
    float pushMag = s * 1.1 * radialEnv * outwardProgress * sqrt(recovery) * min(distCfg, 2.0);
    return (delta.xz / max(length(delta.xz), 1.0)) * pushMag;
}

void main() {
    vec2 uv = texCoord0;
    float alphaMult = 1.0;
    if (Wave0Meta.w > 0.001 || Wave1Meta.w > 0.001 || Wave2Meta.w > 0.001) {
        vec2 push = _rtntWavePush(cloudCamRel, Wave0Pos, Wave0Meta, alphaMult);
        push += _rtntWavePush(cloudCamRel, Wave1Pos, Wave1Meta, alphaMult);
        push += _rtntWavePush(cloudCamRel, Wave2Pos, Wave2Meta, alphaMult);
        // LevelRenderer.buildClouds maps 12 world blocks to 1/256 UV -> 1 world block = 1/3072 UV.
        uv -= push * (1.0 / 3072.0);
    }
    vec4 color = texture(Sampler0, uv) * vec4(vertexColor.rgb, vertexColor.a * clamp(alphaMult, 0.0, 1.0)) * ColorModulator;
    if (color.a < 0.1) {
        discard;
    }
    fragColor = linear_fog(color, vertexDistance, FogStart, FogEnd, FogColor);
}
