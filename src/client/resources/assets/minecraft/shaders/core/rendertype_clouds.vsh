#version 150

#moj_import <fog.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int FogShape;

uniform mat4 CloudFrustumMat;
uniform mat4 CloudLocalToCam;
uniform vec4 Wave0Pos;
uniform vec4 Wave0Meta;
uniform vec4 Wave1Pos;
uniform vec4 Wave1Meta;
uniform vec4 Wave2Pos;
uniform vec4 Wave2Meta;

out vec2 texCoord0;
out float vertexDistance;
out vec4 vertexColor;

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
    float alphaMult = 1.0;
    vec4 pos;
    if (Wave0Meta.w > 0.001 || Wave1Meta.w > 0.001 || Wave2Meta.w > 0.001) {
        vec3 camRel = (CloudLocalToCam * vec4(Position, 1.0)).xyz;
        vec3 shift = wavePush(camRel, Wave0Pos, Wave0Meta, alphaMult);
        shift += wavePush(camRel, Wave1Pos, Wave1Meta, alphaMult);
        shift += wavePush(camRel, Wave2Pos, Wave2Meta, alphaMult);
        pos = CloudFrustumMat * vec4(camRel + shift, 1.0);
    } else {
        pos = ModelViewMat * vec4(Position, 1.0);
    }
    gl_Position = ProjMat * pos;

    texCoord0 = UV0;
    vertexDistance = fog_distance(pos.xyz, FogShape);
    vertexColor = vec4(Color.rgb, Color.a * clamp(alphaMult, 0.0, 1.0));
}
