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

vec3 wavePush(vec3 pos, vec4 centerFront, vec2 sizeFade) {
    if (sizeFade.x <= 0.0 || sizeFade.y <= 0.0) return vec3(0.0);
    vec3 delta = pos - centerFront.xyz;
    float distanceToBlast = length(delta);
    float reach = max(sizeFade.x * 6.0, 48.0);
    float behind = centerFront.w - distanceToBlast;
    float width = max(24.0, sizeFade.x * 0.95);
    if (behind <= 0.0 || behind >= 5.5 * width || distanceToBlast >= reach) return vec3(0.0);
    float pulse = smoothstep(0.0, width, behind) * (1.0 - smoothstep(width, 5.5 * width, behind));
    float displacement = min(96.0, sizeFade.x * 0.65) * (1.0 - smoothstep(0.45 * reach, reach, distanceToBlast));
    return delta / max(distanceToBlast, 1.0) * (sizeFade.y * pulse * displacement);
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
    for (int k = 0; k < 3; ++k)
        shift += wavePush(pos, WaveData[2*k], WaveData[2*k+1].xy);
    pos += shift;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
    vertexDistance = fog_spherical_distance(pos);
    const float shade[6] = float[6](0.7, 1.0, 0.8, 0.8, 0.9, 0.9);
    vertexColor = vec4(CloudColor.rgb * (((flags & 32) != 0) ? 1.0 : shade[face]), CloudColor.a);
}
