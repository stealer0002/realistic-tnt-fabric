#version 150
uniform sampler2D Scene;
uniform sampler2D Depth;
uniform mat4 InverseViewProjection;
uniform vec4 Weather;
uniform vec4 Origin0;
uniform vec4 Shape0;
uniform vec4 Origin1;
uniform vec4 Shape1;
uniform vec4 Origin2;
uniform vec4 Shape2;
uniform vec4 Tide0;
uniform vec4 Crest0;
uniform vec4 Scale00;
uniform vec4 Start00;
uniform vec4 Scale01;
uniform vec4 Start01;
uniform vec4 Scale02;
uniform vec4 Start02;
uniform vec4 Scale03;
uniform vec4 Start03;
uniform vec4 Tide1;
uniform vec4 Crest1;
uniform vec4 Scale10;
uniform vec4 Start10;
uniform vec4 Scale11;
uniform vec4 Start11;
uniform vec4 Scale12;
uniform vec4 Start12;
uniform vec4 Scale13;
uniform vec4 Start13;
in vec2 uv;
out vec4 fragColor;

float hash(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1137, 0.1379));
    p += dot(p, p.yzx + 31.32);
    return fract((p.x + p.y) * p.z);
}

float noise3(vec3 p) {
    vec3 i = floor(p), f = fract(p);
    f = f*f*(3.0 - 2.0*f);
    vec3 x = vec3(1,0,0), y = x.zxy, z = x.yzx;
    return mix(mix(mix(hash(i), hash(i+x), f.x), mix(hash(i+y), hash(i+y+x), f.x), f.y),
               mix(mix(hash(i+z), hash(i+z+x), f.x), mix(hash(i+z+y), hash(i+z+y+x), f.x), f.y), f.z);
}

// Rays are camera relative, in blocks. Clip the volume before evaluating its density.
vec3 eye;
vec3 ray;
float limit;
vec3 rgb;
vec2 shift;
float shiftDistance;

void puff(vec3 center, vec3 axes, float opacity, float heat, float age) {
    if (opacity <= 0.001) return;
    vec3 v = ray / axes, c = center / axes;
    // Fade if the eye enters the volume instead of tinting the entire viewport.
    opacity *= smoothstep(0.96, 1.38, length(c));
    if (opacity < 0.001) return;
    float a = dot(v,v), b = dot(v,c), d = b*b - a*(dot(c,c)-1.0);
    if (d <= 0.0) return;
    float lo = max(0.15, (b-sqrt(d))/a), hi = min(limit, (b+sqrt(d))/a);
    if (hi <= lo) return;
    vec3 p = v*mix(lo, hi, 0.28) - c;
    vec3 scroll = vec3(0.0, age*0.46, 0.0);
    float n = 0.67*noise3(3.3*p-scroll) + 0.33*noise3(8.9*p-scroll*1.8);
    float column = (hi-lo)*sqrt(a)*0.5;
    float density = smoothstep(0.08, 0.88, column + (n-0.5)*0.52);
    float light = clamp(0.48 + p.y*0.43 - p.x*0.19 + (n-0.5)*0.52, 0.0, 1.0);
    vec3 soot = mix(vec3(0.15,0.16,0.19), vec3(0.79,0.76,0.71), light);
    vec3 flame = mix(vec3(0.93,0.19,0.035), vec3(1.0,0.95,0.68), smoothstep(0.18,1.1,column*n*1.85));
    rgb = mix(rgb, mix(soot,flame,heat), density*opacity);
}

void blast(vec4 source, vec4 shape) {
    if (shape.x <= 0.0) return;
    float age = source.w, life = min(22.0, 5.0+shape.x*0.24);
    float size = max(0.5, shape.x);
    float fade = 1.0-smoothstep(life*0.6,life,age);
    vec3 base = source.xyz - eye;
    float distanceToBase = length(base);
    float nearFade = smoothstep(0.22,1.85,distanceToBase/size);
    float amount = fade * mix(0.08,1.0,nearFade);
    float front = shape.y;
    float facing = dot(base,ray);
    if (front > 0.1 && facing > 0.0 && distanceToBase > front && facing < limit) {
        vec3 radial = ray*facing-base;
        float width = max(0.28,front*0.041);
        float band = (length(radial)-front)/width;
        float pulse = (1.0-smoothstep(0.0,1.0,abs(band))) * fade *
                      (1.0-smoothstep(0.70,1.0,front/distanceToBase));
        if (pulse > 0.0) {
            vec2 grad = vec2(dot(radial,InverseViewProjection[0].xyz),dot(radial,InverseViewProjection[1].xyz));
            shift += grad/max(length(grad),0.001) * pulse * band * 0.021 * Weather.y;
            shiftDistance = max(shiftDistance, facing);
            rgb += vec3(0.085,0.088,0.093)*pulse*min(Weather.y,1.0);
        }
    }
    float t = age / clamp(sqrt(size / 5.0),1.0,3.0);
    float lift = 1.0-exp(-t*0.94);
    float cap = smoothstep(0.4,1.7,t)*smoothstep(Weather.w*0.70,Weather.w*1.25,size);
    vec3 drift = vec3(shape.z,0,shape.w);
    vec3 crown = base + drift + vec3(0, size*(0.55+lift*2.15),0);
    if (cap > 0.0) {
        puff(mix(base,crown,0.48),size*vec3(0.31,1.32,0.31),amount*cap*0.67,0.04,age);
        puff(crown,size*vec3(1.26,0.64,1.26)*(0.56+lift*0.53),amount*cap*0.86,
             0.52*(1.0-smoothstep(1.0,3.5,t)),age);
    }
    float fire = 1.0-smoothstep(0.28,1.7,t);
    vec3 core = base + vec3(0,size*(0.22+lift*0.61),0);
    puff(core,vec3(size*(0.19+0.68*smoothstep(0.0,0.5,t))),
         amount*(0.43+fire*0.47)*(1.0-smoothstep(1.4,4.5,t)),fire*min(Weather.z,1.0),age);
}

float sampleSector(mat4 table, float angle) {
    float s = fract(angle*0.159154943+0.5)*16.0-0.5;
    int i = int(mod(floor(s),16.0)), j = (i+1)%16;
    return mix(table[i/4][i%4],table[j/4][j%4],fract(s));
}

void surf(vec4 tide, vec4 crest, mat4 scales, mat4 starts) {
    if (crest.z <= 0.0 || tide.w <= 0.0) return;
    tide.xyz -= eye;
    float a = dot(ray.xz,ray.xz), b = dot(ray.xz,tide.xz);
    float d = b*b-a*(dot(tide.xz,tide.xz)-tide.w*tide.w);
    if (a < 0.00001 || d <= 0.0) return;
    for (int side=1; side>=-1; side-=2) {
        float hit = (b+float(side)*sqrt(d))/a;
        if (hit <= 0.0 || hit >= limit) continue;
        vec3 p = ray*hit-tide.xyz;
        float angle = atan(p.z,p.x);
        float height = crest.x*sampleSector(scales,angle)*
            smoothstep(-1.5,1.5,tide.w-sampleSector(starts,angle));
        if (height < 0.1) continue;
        float foam = noise3(p*0.31+vec3(crest.w,tide.w*0.17,0));
        float y = p.y/height + (foam-0.5)*0.14;
        float mask = smoothstep(-0.05,0.09,y)*(1.0-smoothstep(0.87,1.0,y));
        vec3 water = mix(vec3(0.06,0.38,0.49), vec3(0.79,0.95,0.98),smoothstep(0.60,0.98,y+foam*0.13));
        rgb = mix(rgb, water, mask*crest.z*0.72*smoothstep(0.3,max(1.0,crest.y),hit));
    }
}

vec3 unproject(vec2 st, float depth) {
    vec4 p = InverseViewProjection*vec4(st*2.0-1.0,depth*2.0-1.0,1.0);
    return p.xyz/max(0.000001,p.w) - eye;
}

void main() {
    vec4 scene = texture(Scene,uv);
    float depth = texture(Depth,uv).r;
    // View bob translates the projection in 1.21.1. The inverse image
    // of (0,0,1,0) is the perspective eye, not necessarily the origin.
    vec4 pinhole = InverseViewProjection[2];
    eye = abs(pinhole.w) > 0.000001 ? pinhole.xyz / pinhole.w : vec3(0.0);
    ray = normalize(unproject(uv,0.5));
    limit = depth >= 1.0 ? 65536.0 : max(0.0,length(unproject(uv,depth))-0.035);
    float winter = Weather.x*smoothstep(5.0,110.0,limit);
    rgb = mix(scene.rgb,scene.rgb*vec3(0.69,0.76,0.84)+vec3(0.055,0.069,0.092),winter);
    shift = vec2(0);
    shiftDistance = 0.0;
    surf(Tide0,Crest0,mat4(Scale00,Scale01,Scale02,Scale03),mat4(Start00,Start01,Start02,Start03));
    surf(Tide1,Crest1,mat4(Scale10,Scale11,Scale12,Scale13),mat4(Start10,Start11,Start12,Start13));
    blast(Origin0,Shape0);
    blast(Origin1,Shape1);
    blast(Origin2,Shape2);
    if (dot(shift,shift)>0.000000001) {
        vec2 st = clamp(uv+clamp(shift,vec2(-0.012),vec2(0.012)),vec2(0.001),vec2(0.999));
        float z = texture(Depth,st).r;
        if (z >= 1.0 || length(unproject(st,z)) > shiftDistance)
            rgb += (texture(Scene,st).rgb-scene.rgb)*0.65;
    }
    fragColor = vec4(clamp(rgb,0.0,1.0),scene.a);
}
