#version 150

#moj_import <fog.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int FogShape;

uniform mat4 CloudLocalToCam;
uniform vec4 Wave0Meta;
uniform vec4 Wave1Meta;
uniform vec4 Wave2Meta;

out vec2 texCoord0;
out float vertexDistance;
out vec4 vertexColor;
out vec3 cloudCamRel;

void main() {
    vec4 pos = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * pos;

    texCoord0 = UV0;
    vertexDistance = fog_distance(pos.xyz, FogShape);
    vertexColor = Color;
    if (Wave0Meta.w > 0.001 || Wave1Meta.w > 0.001 || Wave2Meta.w > 0.001) {
        cloudCamRel = (CloudLocalToCam * vec4(Position, 1.0)).xyz;
    } else {
        cloudCamRel = vec3(0.0);
    }
}
