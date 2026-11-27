#version 330
#extension GL_ARB_separate_shader_objects : require

// Ported from stealer0002/horizon-realistic-tnt (shockwave.wgsl, MIT) for Minecraft 26.3 RenderPearl.

uniform sampler2D InSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform ShockwaveUniforms {
    mat4 ViewRotMat;
    mat4 InvViewRotMat;
    mat4 ProjMat;
    mat4 InvProjMat;
    vec4 CameraPosAndZMode;   // xyz = cameraPos (unused in rel coords, kept for reference), w = isZZeroToOne (1.0 or 0.0)
    vec4 ResolutionAndConfig; // xy = width, height; z = tnt_flash; w = tnt_distortion
    vec4 SunDirAndDetail;     // xyz = sunDirection; w = tnt_detail (0, 1, 2)
    vec4 LightDirAndPad;      // xyz = lightDirection, w = mushroomMinSize
    vec4 SkyColorAndPad;      // rgb = skyColor (display space), w = mushroomFullSize
    vec4 Blast0PosAge;        // xyz = origin - cameraPos, w = ageSecs
    vec4 Blast0Meta;          // x = size, y = seed, z = grounded (0/1), w = active (0/1)
    vec4 Blast1PosAge;
    vec4 Blast1Meta;
    vec4 Blast2PosAge;
    vec4 Blast2Meta;
    vec4 CloudParams;         // x = worldTimeSecs, y = cloudStrength (0/1), z = rainLevel (0..1), w = cloudBaseY
    vec4 Tsunami0PosAge;      // xyz = center - cameraPos (y = seaLevel - camY), w = ageSecs
    vec4 Tsunami0Params;      // x = peakHeight, y = speed, z = startRadius, w = travelDist
    vec4 Tsunami0Meta;        // x = thickness, y = seed, z = shaderEnabled, w = active
    vec4 Tsunami0Scale0;
    vec4 Tsunami0Scale1;
    vec4 Tsunami0Scale2;
    vec4 Tsunami0Scale3;
    vec4 Tsunami0Start0;
    vec4 Tsunami0Start1;
    vec4 Tsunami0Start2;
    vec4 Tsunami0Start3;
    vec4 Tsunami1PosAge;
    vec4 Tsunami1Params;
    vec4 Tsunami1Meta;
    vec4 Tsunami1Scale0;
    vec4 Tsunami1Scale1;
    vec4 Tsunami1Scale2;
    vec4 Tsunami1Scale3;
    vec4 Tsunami1Start0;
    vec4 Tsunami1Start1;
    vec4 Tsunami1Start2;
    vec4 Tsunami1Start3;
};

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

const float TNT_SHOCK_SPEED = 42.0;
const float TNT_BASE_SIZE = 4.8;
const float TNT_LIFE = 12.0;

struct TntBlast {
    vec3 c;
    float t;
    float age;
    float s;
    float seed;
    float grounded;
};

struct TntCloud {
    float yc;
    float rc;
    float rs;
    float grow;
    vec2 roll;
    float vortex;
    float mushroom;
};

vec3 tnt_encode(vec3 c) {
    return pow(max(c, vec3(0.0)), vec3(1.0 / 2.2));
}

vec3 tnt_decode(vec3 c) {
    return pow(max(c, vec3(0.0)), vec3(2.2));
}

float tnt_fall(float lo, float hi, float x) {
    return 1.0 - smoothstep(lo, hi, x);
}

float tnt_hash(vec3 p) {
    vec3 q = fract(p * vec3(0.1031, 0.1030, 0.0973));
    q = q + vec3(dot(q, q.yxz + vec3(33.33)));
    return fract((q.x + q.y) * q.z);
}

float tnt_noise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    vec3 u = f * f * (vec3(3.0) - 2.0 * f);
    float x00 = mix(tnt_hash(i), tnt_hash(i + vec3(1.0, 0.0, 0.0)), u.x);
    float x10 = mix(tnt_hash(i + vec3(0.0, 1.0, 0.0)), tnt_hash(i + vec3(1.0, 1.0, 0.0)), u.x);
    float x01 = mix(tnt_hash(i + vec3(0.0, 0.0, 1.0)), tnt_hash(i + vec3(1.0, 0.0, 1.0)), u.x);
    float x11 = mix(tnt_hash(i + vec3(0.0, 1.0, 1.0)), tnt_hash(i + vec3(1.0, 1.0, 1.0)), u.x);
    return mix(mix(x00, x10, u.y), mix(x01, x11, u.y), u.z);
}

float tnt_fbm(vec3 p, int octaves) {
    vec3 q = p;
    float amp = 0.5;
    float sum = 0.0;
    float total = 0.0;
    for (int i = 0; i < octaves; i++) {
        sum += amp * tnt_noise(q);
        total += amp;
        q = q * 2.03 + vec3(17.1, 3.7, 9.2);
        amp *= 0.5;
    }
    return sum / total;
}

vec3 tnt_view_position(vec2 uv, float depth) {
    float zNdc = (CameraPosAndZMode.w > 0.5) ? depth : (depth * 2.0 - 1.0);
    vec4 clip = vec4(uv * 2.0 - 1.0, zNdc, 1.0);
    vec4 viewP = InvProjMat * clip;
    if (abs(viewP.w) < 1e-6) {
        return vec3(0.0);
    }
    vec3 viewPos = viewP.xyz / viewP.w;
    return (InvViewRotMat * vec4(viewPos, 1.0)).xyz;
}

vec3 tnt_eye() {
    vec4 e = InvProjMat * vec4(0.0, 0.0, 1.0, 0.0);
    if (abs(e.w) < 1e-6) {
        return vec3(0.0);
    }
    return (InvViewRotMat * vec4(e.xyz / e.w, 0.0)).xyz;
}

float tnt_scale(float size) {
    return sqrt(max(size / TNT_BASE_SIZE, 1.0));
}

void tnt_slot(int k, out vec4 posAge, out vec4 meta) {
    if (k == 0) {
        posAge = Blast0PosAge;
        meta = Blast0Meta;
    } else if (k == 1) {
        posAge = Blast1PosAge;
        meta = Blast1Meta;
    } else {
        posAge = Blast2PosAge;
        meta = Blast2Meta;
    }
}

bool tnt_live(int k) {
    vec4 a;
    vec4 p;
    tnt_slot(k, a, p);
    return p.w > 0.5 && p.x > 0.0 && a.w >= 0.0 && a.w < TNT_LIFE * tnt_scale(p.x);
}

TntBlast tnt_blast(int k, vec3 eye) {
    vec4 a;
    vec4 p;
    tnt_slot(k, a, p);
    TntBlast b;
    // Uniform already stores origin - cameraPosition
    b.c = a.xyz - eye;
    b.age = a.w;
    b.t = a.w / tnt_scale(p.x);
    b.s = p.x;
    b.seed = p.y;
    b.grounded = p.z;
    return b;
}

float tnt_mushroom_strength(float size) {
    float lo = LightDirAndPad.w;
    float hi = SkyColorAndPad.w;
    if (hi <= lo) {
        return (size >= lo) ? 1.0 : 0.0;
    }
    return smoothstep(lo, hi, size);
}

TntCloud tnt_cloud(TntBlast b) {
    float rise = 1.0 - exp(-b.t / 1.6);
    float m = tnt_mushroom_strength(b.s);
    TntCloud cl;
    cl.grow = 1.0 - exp(-b.t / 0.2);
    cl.yc = b.s * (0.4 + 1.5 * rise * m);
    cl.rc = b.s * (0.3 + 0.75 * cl.grow) * (1.0 + 0.06 * b.t);
    cl.rs = b.s * (0.22 + 0.12 * cl.grow) * (1.0 + 0.05 * b.t);
    float angle = b.t * 1.5 / (1.0 + 0.08 * b.t);
    cl.roll = vec2(cos(angle), sin(angle));
    cl.vortex = smoothstep(0.25, 1.25, b.t) * m;
    cl.mushroom = m;
    return cl;
}

vec3 tnt_shape(vec3 q, TntBlast b, TntCloud cl, int octaves) {
    float rr = length(q.xz);
    float dy = q.y - cl.yc;
    float core = cl.rc * 0.59;
    vec2 tube = vec2(rr - core, dy);
    float ball = length(vec2(rr, dy * 1.25)) / cl.rc;
    float torus = length(tube * vec2(1.0, 1.08)) / (cl.rc * 0.49);
    float e = mix(ball, torus, cl.vortex);

    vec2 turned = vec2(dot(tube, vec2(cl.roll.x, -cl.roll.y)), dot(tube, cl.roll.yx));
    vec2 unit = q.xz / max(rr, 0.001 * b.s);
    float weight = 0.5 * cl.vortex * tnt_fall(1.0, 1.65, torus) * smoothstep(0.03, 0.2, rr / cl.rc);
    vec2 shift = (turned - tube) * weight;
    vec3 sample_pos = q + vec3(unit.x * shift.x, shift.y, unit.y * shift.x);
    float warp = tnt_noise(q * (0.9 / b.s) + vec3(b.seed * 4.1, -b.t * 0.2, 1.7)) - 0.5;
    sample_pos += vec3(warp, -warp * 0.5, warp) * (b.s * 0.35);
    float n = tnt_fbm(sample_pos * (2.0 / b.s) + vec3(b.seed * 7.3, -b.t * 0.55, b.seed * 3.1), octaves);
    float billow = 1.0 - abs(2.0 * n - 1.0);
    float puff = (mix(n, billow, 0.45) - 0.5) * 1.4;
    float burn = mix(b.t, b.age, 0.65);
    float cap = tnt_fall(0.55, 1.05, e + puff) * (0.6 + 0.6 * n) * cl.mushroom;
    float span = smoothstep(-0.4, 0.5, q.y) * tnt_fall(cl.yc - cl.rc * 0.4, cl.yc + cl.rc * 0.1, q.y);
    float stem = tnt_fall(cl.rs * 0.8, cl.rs * 1.4, rr + puff * cl.rs * 1.8) * span * 0.8 * cl.mushroom;
    float br = b.s * (0.5 + 0.7 * cl.grow);
    float be = length(vec3(q.x, q.y * 1.8, q.z)) / br;
    float low = tnt_fall(0.75, 1.0, be + puff) * 0.75 * exp(-b.t / 5.0);
    float fireball = tnt_fall(0.55, 1.05, ball + puff) * (0.6 + 0.6 * n) * exp(-burn / 0.85);
    float density = max(max(cap, stem), max(low, fireball));

    float heart = tnt_fall(0.1, 1.05, e + puff * 0.7);
    float patches = smoothstep(burn * 0.22 - 0.1, burn * 0.22 + 0.3, n);
    float heat = (heart * 2.4 * exp(-burn / 1.15) * patches + stem * exp(-burn / 0.9) + low * 1.4 * exp(-burn / 0.6))
        * (0.5 + n);
    return vec3(density, heat, n);
}

vec3 tnt_fire(float h) {
    float x = clamp(h, 0.0, 1.8);
    return vec3(1.0, 0.22, 0.03) * smoothstep(0.04, 0.45, x)
        + vec3(0.75, 0.5, 0.08) * smoothstep(0.3, 0.85, x)
        + vec3(0.7, 0.75, 0.65) * smoothstep(0.75, 1.5, x);
}

float tnt_daylight() {
    return clamp(SunDirAndDetail.y * 4.0 + 0.35, 0.06, 1.0);
}

vec4 tnt_march(vec3 dir, float max_dist, TntBlast b, float jitter) {
    TntCloud cl = tnt_cloud(b);
    float crown = cl.yc + cl.rc * 0.85;
    float radius = max(crown * 0.5, cl.rc * 1.2) + b.s * 0.6;
    vec3 centre = b.c + vec3(0.0, crown * 0.5, 0.0);
    float along = dot(centre, dir);
    float h = along * along - dot(centre, centre) + radius * radius;
    if (h <= 0.0) {
        return vec4(0.0);
    }
    float reach = sqrt(h);
    float t0 = max(along - reach, 0.0);
    float t1 = min(along + reach, max_dist);
    if (t1 <= t0) {
        return vec4(0.0);
    }
    int detail = int(round(SunDirAndDetail.w));
    int count = 20 + 12 * detail;
    float dt = (t1 - t0) / float(count);
    float sigma = 1.5 / (1.0 + b.t * 0.3) * tnt_fall(TNT_LIFE * 0.45, TNT_LIFE, b.t);
    float day = tnt_daylight();
    vec3 soot = mix(vec3(0.17, 0.14, 0.11), vec3(0.36, 0.34, 0.31), smoothstep(1.0, 8.0, b.t));
    vec3 sun = vec3(1.0, 0.94, 0.84) * (0.95 * day);
    vec3 sky = (SkyColorAndPad.rgb * 0.22 + vec3(0.05, 0.045, 0.04)) * day + vec3(0.012);
    float backlight = smoothstep(0.35, 0.92, dot(dir, SunDirAndDetail.xyz))
        * smoothstep(-0.04, 0.15, SunDirAndDetail.y);
    vec3 embers = vec3(1.0, 0.36, 0.08) * exp(-b.t / 2.2) * mix(0.85, 0.58, day);
    vec3 toward = LightDirAndPad.xyz * (b.s * 0.3);
    float trans = 1.0;
    vec3 colour = vec3(0.0);
    for (int i = 0; i < count; i++) {
        vec3 q = dir * (t0 + (float(i) + jitter) * dt) - b.c;
        vec3 shape = tnt_shape(q, b, cl, 4);
        if (shape.x > 0.01) {
            float a = 1.0 - exp(-shape.x * sigma * dt);
            float lit = exp(-tnt_shape(q + toward, b, cl, 2).x * 2.6);
            float rim = backlight * lit * (1.0 - 0.7 * shape.x);
            float under = tnt_fall(-0.4, 0.22, (q.y - cl.yc) / cl.rc);
            float below = under / (1.0 + dot(q.xz, q.xz) / (cl.rc * cl.rc));
            vec3 c = soot * (sky + sun * lit) * (0.75 + 0.5 * shape.z)
                + vec3(1.0, 0.91, 0.71) * rim * 0.4
                + embers * below + tnt_fire(shape.y) * 2.2;
            colour += trans * a * c;
            trans *= (1.0 - a);
            if (trans < 0.03) {
                break;
            }
        }
    }
    return vec4(colour, 1.0 - trans);
}

float tnt_vapor(vec3 dir, float scene_dist, TntBlast b) {
    if (b.age >= 1.65) {
        return 0.0;
    }
    vec3 centre = b.c + vec3(0.0, b.s * 0.24, 0.0);
    float radius = b.s * (0.18 + 2.2 * (1.0 - exp(-2.3 * b.age)));
    float along = dot(centre, dir);
    vec3 radial = dir * along - centre;
    float edge = (length(radial) - radius) / (0.075 * radius + 0.025 * b.s);
    if (along <= 0.0 || along >= scene_dist || abs(edge) > 2.0) {
        return 0.0;
    }
    float n = tnt_noise(radial * (4.0 / radius) + vec3(b.seed * 9.0, -b.age, 0.0));
    float band = tnt_fall(0.1, 1.4, abs(edge + (n - 0.5) * 1.2));
    float envelope = smoothstep(0.02, 0.12, b.age) * tnt_fall(0.55, 1.65, b.age);
    return band * envelope * (0.12 + 0.18 * n);
}

float tnt_ring_strength(float size) {
    return smoothstep(17.0, 50.0, size) * tnt_mushroom_strength(size);
}

vec4 tnt_ring(vec3 dir, float max_dist, TntBlast b, float jitter, bool nearHalf) {
    float strength = tnt_ring_strength(b.s);
    if (strength <= 0.0) {
        return vec4(0.0);
    }
    float h0 = b.s * (0.55 + 0.2 * b.seed);
    float r0 = b.s * 1.1;
    float born = length(vec2(r0, h0)) / (TNT_SHOCK_SPEED * tnt_scale(b.s));
    float since = b.age - born;
    if (since <= 0.0) {
        return vec4(0.0);
    }
    float slow = tnt_scale(b.s);
    float drift = 1.0 - exp(-since / (3.0 * slow));
    float radius = r0 + b.s * 2.0 * drift;
    float width = b.s * (0.13 + 0.1 * drift);
    float fade = smoothstep(0.0, 0.4, since) * tnt_fall(0.25, 1.0, since / (7.0 * slow)) * (1.0 - 0.6 * drift) * strength;
    if (fade < 0.01) {
        return vec4(0.0);
    }
    float y = b.c.y + h0;
    float thick = width * 0.7;
    float t0 = 0.0;
    float t1 = max_dist;
    if (abs(dir.y) > 0.0001) {
        float ta = (y - thick) / dir.y;
        float tb = (y + thick) / dir.y;
        t0 = max(t0, min(ta, tb));
        t1 = min(t1, max(ta, tb));
    } else if (abs(y) > thick) {
        return vec4(0.0);
    }
    float outer = radius + width * 1.6;
    vec2 o = -b.c.xz;
    float fa = dot(dir.xz, dir.xz);
    if (fa > 0.000001) {
        float fb = dot(o, dir.xz);
        float disc = fb * fb - fa * (dot(o, o) - outer * outer);
        if (disc <= 0.0) {
            return vec4(0.0);
        }
        float root = sqrt(disc);
        t0 = max(t0, (-fb - root) / fa);
        t1 = min(t1, (-fb + root) / fa);
    } else if (dot(o, o) > outer * outer) {
        return vec4(0.0);
    }
    float middle = dot(b.c + vec3(0.0, h0, 0.0), dir);
    if (nearHalf) {
        t1 = min(t1, middle);
    } else {
        t0 = max(t0, middle);
    }
    if (t1 <= t0) {
        return vec4(0.0);
    }
    int detail = int(round(SunDirAndDetail.w));
    int count = 8 + 4 * detail;
    float dt = (t1 - t0) / float(count);
    float day = tnt_daylight();
    vec3 lit = vec3(0.93, 0.95, 0.98) * (0.3 + 0.75 * day) + SkyColorAndPad.rgb * 0.12 * day;
    vec3 shade = lit * 0.62;
    float trans = 1.0;
    vec3 colour = vec3(0.0);
    int fineOctaves = (detail > 0) ? 3 : 2;
    for (int i = 0; i < count; i++) {
        vec3 q = dir * (t0 + (float(i) + jitter) * dt) - b.c;
        float rr = length(q.xz);
        vec2 bearing = q.xz / max(rr, 0.01 * b.s);
        float lumps = tnt_fbm(vec3(bearing * 6.0, b.seed * 11.0 + since * 0.05), 3);
        float fine = tnt_fbm(q * (5.0 / b.s) + vec3(b.seed * 3.0, since * 0.1, 0.0), fineOctaves);
        float up = (q.y - h0) / width;
        float d = length(vec2((rr - radius) / width, up * 2.2)) / (0.5 + 0.9 * lumps);
        float tear = smoothstep(0.3, 0.55, lumps + 0.3 * (fine - 0.5));
        float dens = tnt_fall(0.35, 1.0, d + (fine - 0.5) * 1.1) * tear * (0.5 + fine);
        if (dens > 0.01) {
            float a = 1.0 - exp(-dens * 1.8 * fade * dt / width);
            vec3 c = mix(shade, lit, smoothstep(-0.6, 0.5, up)) * (0.85 + 0.3 * fine);
            colour += trans * a * c;
            trans *= (1.0 - a);
        }
    }
    return vec4(colour, 1.0 - trans);
}

vec4 tnt_dust(vec3 dir, float max_dist, TntBlast b, float jitter) {
    float fade = exp(-b.t / 1.8) * smoothstep(0.0, 0.1, b.t);
    if (fade < 0.02) {
        return vec4(0.0);
    }
    float spread = 1.0 - exp(-b.t / 0.7);
    float ring = b.s * (0.5 + 2.2 * spread);
    float width = b.s * (0.25 + 0.35 * spread);
    float height = 0.4 + b.s * 0.28 * (1.0 - exp(-b.t / 0.5));
    float y0 = b.c.y - 0.4;
    float y1 = b.c.y + height * 1.8;
    float t0 = 0.0;
    float t1 = max_dist;
    if (abs(dir.y) > 0.0001) {
        float ta = y0 / dir.y;
        float tb = y1 / dir.y;
        t0 = max(t0, min(ta, tb));
        t1 = min(t1, max(ta, tb));
    } else if (y0 > 0.0 || y1 < 0.0) {
        return vec4(0.0);
    }
    float outer = ring + width * 2.0;
    vec2 o = -b.c.xz;
    float fa = dot(dir.xz, dir.xz);
    if (fa > 0.000001) {
        float fb = dot(o, dir.xz);
        float disc = fb * fb - fa * (dot(o, o) - outer * outer);
        if (disc <= 0.0) {
            return vec4(0.0);
        }
        float root = sqrt(disc);
        t0 = max(t0, (-fb - root) / fa);
        t1 = min(t1, (-fb + root) / fa);
    } else if (dot(o, o) > outer * outer) {
        return vec4(0.0);
    }
    if (t1 <= t0) {
        return vec4(0.0);
    }
    float dt = (t1 - t0) / 10.0;
    float day = tnt_daylight();
    vec3 tone = vec3(0.52, 0.47, 0.4) * (0.3 + 0.8 * day)
        + vec3(1.0, 0.45, 0.12) * exp(-b.t / 0.5) * 0.5;
    float trans = 1.0;
    vec3 colour = vec3(0.0);
    int detail = int(round(SunDirAndDetail.w));
    int dustOctaves = (detail == 0) ? 2 : 3;
    for (int i = 0; i < 10; i++) {
        vec3 q = dir * (t0 + (float(i) + jitter) * dt) - b.c;
        if (q.y > -0.5) {
            float rr = length(q.xz);
            vec2 bearing = q.xz / max(rr, 0.05 * b.s);
            float front_noise = tnt_noise(vec3(bearing * 4.5, b.seed * 8.0 + b.t * 0.45));
            float g = (rr - ring) / width - (front_noise - 0.5) * 1.5;
            float n = tnt_fbm(vec3(q.x, q.y * 2.0 - g * height * 0.35, q.z) * (3.0 / b.s)
                + vec3(b.seed * 5.0, -b.t * 0.8, b.seed * 2.0), dustOctaves);
            float ridge = exp(-2.1 * g * g);
            float wall = ridge * smoothstep(0.24, 0.66, n) * 1.8 + 0.25 * tnt_fall(0.0, ring, rr);
            float lid = tnt_fall(0.0, height * (0.32 + 0.78 * n + 0.69 * ridge * front_noise), q.y);
            float a = 1.0 - exp(-wall * lid * (0.35 + n) * 0.6 * fade * dt);
            colour += trans * a * tone * (0.7 + 0.6 * n);
            trans *= (1.0 - a);
        }
    }
    return vec4(colour, 1.0 - trans);
}

vec3 tnt_shock(vec2 uv, vec3 dir, float scene_dist, bool ground, TntBlast b, vec3 eye) {
    float distortion = ResolutionAndConfig.w;
    if (distortion <= 0.0) {
        return vec3(0.0);
    }
    float front = b.age * TNT_SHOCK_SPEED * tnt_scale(b.s);
    float range = max(b.s * 16.0, 40.0);
    if (front >= range) {
        return vec3(0.0);
    }
    vec3 centre = b.c + vec3(0.0, 0.5, 0.0);
    float camDist = length(centre);
    float ahead = camDist - front;
    float life = 1.0 - front / range;
    float aspect = ResolutionAndConfig.x / max(ResolutionAndConfig.y, 1.0);

    vec2 screenAway = (uv - vec2(0.5)) * vec2(aspect, 1.0);
    float screenR = length(screenAway);
    vec2 screenOut = screenAway / max(screenR, 0.0001);
    float passSigma = max(2.5, b.s * 0.45);
    float passWave = exp(-(ahead * ahead) / (passSigma * passSigma))
        * life
        * smoothstep(0.05, 0.65, screenR);

    vec4 clip = ProjMat * (ViewRotMat * vec4(centre + eye, 1.0));
    if (clip.w <= 0.001) {
        float passPull = passWave * 0.025 * distortion;
        return vec3(screenOut * vec2(1.0 / aspect, 1.0) * passPull, passWave);
    }
    vec2 ndc = clip.xy / clip.w;
    // OpenGL screenquad UVs: (0,0) is bottom-left, matching NDC (-1,-1) without Y flip.
    vec2 origin = ndc * 0.5 + 0.5;
    vec2 away = (uv - origin) * vec2(aspect, 1.0);
    vec2 outward = away / max(length(away), 0.0001);

    float airBand = 0.0;
    float along = dot(centre, dir);
    if (along > 0.0 && along < scene_dist + 1.0 && camDist > front) {
        float g = (length(centre - dir * along) - front) / max(0.9, front * 0.065);
        airBand = exp(-g * g) * smoothstep(0.5, 5.0, ahead);
    }

    float groundBand = 0.0;
    if (ground) {
        float g = (length(dir * scene_dist - centre) - front) / max(1.5, front * 0.10);
        groundBand = 0.9 * exp(-g * g);
    }

    float band = max(airBand, groundBand) * pow(life, 1.4);
    float pull = band * clamp(b.s / 4.5, 0.75, 2.0) * 0.04 * distortion;
    float passPull = passWave * 0.025 * distortion;
    vec2 totalOffset = outward * vec2(1.0 / aspect, 1.0) * pull
        + screenOut * vec2(1.0 / aspect, 1.0) * passPull;
    return vec3(totalOffset, max(band, passWave));
}

vec2 tnt_heat_haze(vec3 dir, float scene_dist, TntBlast b) {
    float distortion = ResolutionAndConfig.w;
    if (distortion <= 0.0 || b.age >= 1.6) {
        return vec2(0.0);
    }
    TntCloud cl = tnt_cloud(b);
    vec3 centre = b.c + vec3(0.0, cl.yc + cl.rc * 0.6, 0.0);
    float along = dot(dir, centre);
    vec3 q = (dir * along - centre) / cl.rc;
    float r = length(q);
    if (along <= 0.0 || scene_dist <= along || r >= 1.4) {
        return vec2(0.0);
    }
    float envelope = smoothstep(0.35, 0.8, r) * tnt_fall(0.9, 1.4, r) * smoothstep(-0.2, 0.3, q.y)
        * smoothstep(0.02, 0.15, b.age) * tnt_fall(0.4, 1.6, b.age);
    vec3 p = q * 2.5 + vec3(b.seed * 6.0, -b.age * 3.0, 0.0);
    vec2 wobble = vec2(tnt_noise(p), tnt_noise(p + vec3(5.2, 1.3, 7.7))) * 2.0 - vec2(1.0);
    float aspect = ResolutionAndConfig.y / max(ResolutionAndConfig.x, 1.0);
    return wobble * vec2(aspect, 1.0) * (0.011 * min(cl.rc / along, 0.7) * envelope * distortion);
}

bool tnt_tsunami_live(int slot) {
    vec4 m = (slot == 0) ? Tsunami0Meta : Tsunami1Meta;
    vec4 p = (slot == 0) ? Tsunami0PosAge : Tsunami1PosAge;
    vec4 pr = (slot == 0) ? Tsunami0Params : Tsunami1Params;
    return m.w > 0.5 && m.z > 0.5 && p.w >= 0.0 && pr.x > 0.5 && pr.w > 1.0;
}

float tnt_vec4_comp(vec4 v, int idx) {
    if (idx == 0) return v.x;
    if (idx == 1) return v.y;
    if (idx == 2) return v.z;
    return v.w;
}

float tnt_sample16(vec4 c0, vec4 c1, vec4 c2, vec4 c3, float theta) {
    float u = fract((theta + 3.14159265) / 6.2831853) * 16.0 - 0.5;
    float fu = floor(u);
    int i0 = int(mod(fu, 16.0));
    int i1 = (i0 + 1) & 15;
    float f = u - fu;
    vec4 a = (i0 < 4) ? c0 : ((i0 < 8) ? c1 : ((i0 < 12) ? c2 : c3));
    vec4 b = (i1 < 4) ? c0 : ((i1 < 8) ? c1 : ((i1 < 12) ? c2 : c3));
    float va = tnt_vec4_comp(a, i0 & 3);
    float vb = tnt_vec4_comp(b, i1 & 3);
    return mix(va, vb, f);
}

float tnt_cloud_density(vec3 worldPos, float rain, float cloudBaseY, float timeSecs, int octaves) {
    float h = worldPos.y - cloudBaseY;
    float yn = h / 48.0;
    if (yn <= 0.0 || yn >= 1.0) {
        return 0.0;
    }
    float vShape = smoothstep(0.0, 0.22, yn) * (1.0 - smoothstep(0.42, 1.0, yn));
    vec3 drift = worldPos * vec3(0.0042, 0.0085, 0.0042)
        + vec3(timeSecs * 0.0085, 0.0, timeSecs * 0.0022);
    float baseN = tnt_fbm(drift, octaves);
    float billow = tnt_noise(drift * 2.3 + vec3(3.1, -0.4 * yn, 7.4));
    float coverage = mix(0.51, 0.36, rain);
    float raw = (baseN * 0.78 + billow * 0.22) - coverage;
    return max(0.0, raw * vShape * 3.1);
}

vec4 tnt_volumetric_clouds(vec3 dir, float scene_dist, vec3 eye, float jitter) {
    if (CloudParams.y <= 0.5) {
        return vec4(0.0);
    }
    if (abs(dir.y) < 0.0025) {
        return vec4(0.0);
    }
    float baseY = CloudParams.w;
    float yLo = baseY - CameraPosAndZMode.y - eye.y;
    float yHi = yLo + 48.0;
    float ta = yLo / dir.y;
    float tb = yHi / dir.y;
    float t0 = max(min(ta, tb), 0.0);
    float t1 = min(max(ta, tb), min(scene_dist, 1650.0));
    if (t1 <= t0 + 0.5) {
        return vec4(0.0);
    }

    int detail = int(round(SunDirAndDetail.w));
    int count = 12 + 6 * detail;
    int octaves = (detail > 0) ? 4 : 3;
    float dt = (t1 - t0) / float(count);
    float timeSecs = CloudParams.x;
    float rain = CloudParams.z;
    float day = tnt_daylight();
    vec3 sunDir = normalize(SunDirAndDetail.xyz + vec3(0.0, 0.001, 0.0));
    float cosTheta = dot(dir, sunDir);
    float hg = 0.22 / pow(max(1.0 + 0.3025 - 1.1 * cosTheta, 0.15), 1.5);

    float trans = 1.0;
    vec3 colour = vec3(0.0);
    vec3 sunTint = mix(vec3(1.0, 0.52, 0.28), vec3(1.0, 0.96, 0.88), smoothstep(-0.02, 0.25, sunDir.y));
    vec3 cloudLit = sunTint * (0.85 * day + 0.06) + SkyColorAndPad.rgb * (0.28 + 0.12 * day);
    vec3 cloudShadow = mix(vec3(0.24, 0.29, 0.38), vec3(0.11, 0.13, 0.18), rain) * (0.35 + 0.65 * day)
        + SkyColorAndPad.rgb * 0.18;

    for (int i = 0; i < count; i++) {
        float t = t0 + (float(i) + jitter) * dt;
        vec3 pRel = dir * t;
        vec3 pushOffset = vec3(0.0);
        float compBoost = 0.0;
        float clearHole = 0.0;
        vec3 blastGlow = vec3(0.0);

        for (int k = 0; k < 3; k++) {
            if (tnt_live(k)) {
                TntBlast b = tnt_blast(k, eye);
                vec3 q = pRel - b.c;
                float r = length(q);
                float front = b.age * TNT_SHOCK_SPEED * tnt_scale(b.s);
                float reach = max(b.s * 24.0, 220.0);
                if (front > 0.5 && r < reach) {
                    float bandW = max(14.0, front * 0.22);
                    float g = (r - front) / bandW;
                    float ring = exp(-g * g);
                    float wake = smoothstep(front + 6.0, max(0.0, front - bandW * 1.6), r)
                        * smoothstep(0.0, 0.12, b.age);
                    float att = (1.0 - smoothstep(reach * 0.45, reach, r)) * exp(-b.age * 0.14);
                    vec3 away = q / max(r, 0.1);
                    pushOffset -= away * ((ring * 26.0 + wake * 38.0) * att);
                    compBoost += ring * 1.25 * att;
                    clearHole = max(clearHole, wake * (1.0 - ring * 0.85) * 0.88 * att);
                }
                float glow = exp(-b.t / 0.85);
                if (glow > 0.01) {
                    float fall = (b.s * b.s * 2.6) / (b.s * b.s + dot(q, q));
                    blastGlow += vec3(1.0, 0.50, 0.15) * (glow * fall);
                }
            }
        }

        vec3 sampleWorld = vec3(
            CameraPosAndZMode.x + eye.x + pRel.x + pushOffset.x,
            CameraPosAndZMode.y + eye.y + pRel.y + pushOffset.y * 0.45,
            CameraPosAndZMode.z + eye.z + pRel.z + pushOffset.z
        );
        float d = tnt_cloud_density(sampleWorld, rain, baseY, timeSecs, octaves);
        d = max(0.0, (d + compBoost * 0.42 * smoothstep(0.0, 0.15, d + compBoost * 0.15)) * (1.0 - clearHole));
        if (d > 0.008) {
            float shadowD = tnt_cloud_density(sampleWorld + sunDir * 16.0, rain, baseY, timeSecs, 2);
            float lightT = exp(-shadowD * 1.9);
            float yn = clamp((sampleWorld.y - baseY) / 48.0, 0.0, 1.0);
            float selfShade = mix(0.45, 1.0, lightT) * (0.65 + 0.35 * smoothstep(0.0, 0.55, yn));
            vec3 c = mix(cloudShadow, cloudLit, selfShade)
                + sunTint * (hg * lightT * 0.45 * day)
                + blastGlow * (0.75 + 0.5 * (1.0 - yn));
            float haze = 1.0 - exp(-t / 1150.0);
            c = mix(c, SkyColorAndPad.rgb, haze * 0.72);
            float a = 1.0 - exp(-d * 0.075 * dt);
            colour += trans * a * c;
            trans *= (1.0 - a);
            if (trans < 0.03) {
                break;
            }
        }
    }
    return vec4(colour, 1.0 - trans);
}

vec4 tnt_tsunami_march(vec3 dir, float scene_dist, vec3 eye, float jitter) {
    vec3 totalCol = vec3(0.0);
    float totalTrans = 1.0;
    int detail = int(round(SunDirAndDetail.w));
    int count = 12 + 6 * detail;
    float day = tnt_daylight();
    vec3 sunDir = normalize(SunDirAndDetail.xyz + vec3(0.0, 0.001, 0.0));
    float sunAlign = max(dot(dir, sunDir), 0.0);

    for (int slot = 0; slot < 2; slot++) {
        if (!tnt_tsunami_live(slot)) {
            continue;
        }
        vec4 posAge = (slot == 0) ? Tsunami0PosAge : Tsunami1PosAge;
        vec4 pr = (slot == 0) ? Tsunami0Params : Tsunami1Params;
        vec4 mt = (slot == 0) ? Tsunami0Meta : Tsunami1Meta;
        vec4 sc0 = (slot == 0) ? Tsunami0Scale0 : Tsunami1Scale0;
        vec4 sc1 = (slot == 0) ? Tsunami0Scale1 : Tsunami1Scale1;
        vec4 sc2 = (slot == 0) ? Tsunami0Scale2 : Tsunami1Scale2;
        vec4 sc3 = (slot == 0) ? Tsunami0Scale3 : Tsunami1Scale3;
        vec4 st0 = (slot == 0) ? Tsunami0Start0 : Tsunami1Start0;
        vec4 st1 = (slot == 0) ? Tsunami0Start1 : Tsunami1Start1;
        vec4 st2 = (slot == 0) ? Tsunami0Start2 : Tsunami1Start2;
        vec4 st3 = (slot == 0) ? Tsunami0Start3 : Tsunami1Start3;

        vec3 wc = posAge.xyz - eye;
        float age = posAge.w;
        float peakH = pr.x;
        float speed = pr.y;
        float startR = pr.z;
        float travel = pr.w;
        float thick = max(mt.x, 4.0);
        float seed = mt.y;

        float crestR = startR + max(0.0, age - 0.2) * speed;
        float progress = clamp((crestR - startR) / max(travel, 1.0), 0.0, 1.0);
        float env = (0.35 + 0.65 * smoothstep(0.0, 0.18, progress)) * (1.0 - smoothstep(0.72, 1.0, progress));
        if (env < 0.02 || crestR > startR + travel + thick * 0.85) {
            continue;
        }

        float yLo = wc.y - 1.5;
        float yHi = wc.y + peakH * 1.45 + 3.5;
        float t0 = 0.0;
        float t1 = min(scene_dist + 0.9, 650.0);
        if (abs(dir.y) > 0.0002) {
            float ta = yLo / dir.y;
            float tb = yHi / dir.y;
            t0 = max(t0, min(ta, tb));
            t1 = min(t1, max(ta, tb));
        } else if (0.0 < yLo || 0.0 > yHi) {
            continue;
        }

        float outerR = crestR + thick * 0.72;
        vec2 o = -wc.xz;
        float fa = dot(dir.xz, dir.xz);
        if (fa > 1e-6) {
            float fb = dot(o, dir.xz);
            float disc = fb * fb - fa * (dot(o, o) - outerR * outerR);
            if (disc <= 0.0) {
                continue;
            }
            float root = sqrt(disc);
            t0 = max(t0, (-fb - root) / fa);
            t1 = min(t1, (-fb + root) / fa);
        } else if (dot(o, o) > outerR * outerR) {
            continue;
        }
        if (t1 <= t0 + 0.1) {
            continue;
        }

        float dt = (t1 - t0) / float(count);
        float slotTrans = 1.0;
        vec3 slotCol = vec3(0.0);

        for (int i = 0; i < count; i++) {
            float t = t0 + (float(i) + jitter) * dt;
            vec3 q = dir * t - wc;
            float r = length(q.xz);
            float theta = atan(q.z, q.x);
            float secScale = tnt_sample16(sc0, sc1, sc2, sc3, theta);
            if (secScale <= 0.05) {
                continue;
            }
            float secStart = tnt_sample16(st0, st1, st2, st3, theta);
            float startMask = smoothstep(secStart - 1.5, secStart + 1.5, r);
            if (startMask <= 0.01) {
                continue;
            }

            float localPeak = max(0.8, peakH * secScale * env * startMask);
            float hy = q.y / localPeak;
            if (hy < -0.15 || hy > 1.38) {
                continue;
            }

            float angWobble = sin(theta * 3.0 + seed * 6.0) * 0.9 + sin(theta * 7.0 - seed * 3.0) * 0.55;
            float curlShift = localPeak * 0.28 * smoothstep(0.35, 1.02, hy) * sin(clamp(hy, 0.0, 1.0) * 1.85);
            float off = (r - curlShift) - crestR + angWobble;
            float prof = 0.0;
            if (off >= 0.0) {
                float leadW = thick * 0.34;
                if (off < leadW) {
                    float u = off / leadW;
                    prof = clamp(1.0 - u * u, 0.0, 1.0);
                }
            } else {
                float trailW = thick * 0.72;
                float b = -off;
                if (b < trailW) {
                    prof = pow(clamp(1.0 - b / trailW, 0.0, 1.0), 1.4);
                }
            }
            if (prof <= 0.01) {
                continue;
            }

            float ripple = tnt_fbm(q * 0.24 + vec3(0.0, -age * 1.4, seed * 4.0), (detail > 0) ? 3 : 2);
            float surf = prof + (ripple - 0.5) * 0.14;
            float inWater = smoothstep(surf + 0.08, surf - 0.14, clamp(hy, 0.0, 1.3));
            float foamCore = smoothstep(0.58, 0.96, hy) * smoothstep(thick * 0.30, 0.02, abs(off))
                * smoothstep(0.32, 0.68, ripple + 0.2);
            float mistBand = exp(-abs(q.y - localPeak * surf) * 0.55) * smoothstep(thick * 0.34, 0.0, abs(off)) * 0.55;
            float nearMask = smoothstep(0.0, 1.4, scene_dist - t + 0.8);

            float dens = max(inWater * 1.35, max(foamCore * 1.15, mistBand * 0.45)) * nearMask;
            if (dens > 0.01) {
                vec3 deepOcean = vec3(0.04, 0.18, 0.26) * (0.28 + 0.72 * day);
                vec3 subTurq = vec3(0.09, 0.54, 0.62) * (0.35 + 0.65 * day + 0.35 * sunAlign * pow(sunAlign, 2.0));
                vec3 waterCol = mix(deepOcean, subTurq, smoothstep(0.15, 0.88, hy) * (0.55 + 0.45 * ripple));
                float fresnel = pow(1.0 - abs(dir.y), 2.5);
                waterCol = mix(waterCol, SkyColorAndPad.rgb * 0.85, fresnel * 0.36);
                vec3 whiteFoam = mix(vec3(0.76, 0.84, 0.90), vec3(0.97, 0.99, 1.0), day)
                    + SkyColorAndPad.rgb * 0.08;
                float foamMix = clamp(foamCore * 1.15 + mistBand * 0.65 * (1.0 - inWater * 0.5), 0.0, 1.0);
                vec3 c = mix(waterCol, whiteFoam, foamMix);
                float alpha = 1.0 - exp(-dens * 0.52 * dt);
                slotCol += slotTrans * alpha * c;
                slotTrans *= (1.0 - alpha);
                if (slotTrans < 0.04) {
                    break;
                }
            }
        }
        float slotAlpha = 1.0 - slotTrans;
        totalCol += totalTrans * slotCol;
        totalTrans *= (1.0 - slotAlpha);
        if (totalTrans < 0.03) {
            break;
        }
    }
    return vec4(totalCol, 1.0 - totalTrans);
}

void main() {
    vec4 baseColor = texture(InSampler, texCoord);
    bool busy = false;
    for (int k = 0; k < 3; k++) {
        if (tnt_live(k)) {
            busy = true;
        }
    }
    bool anyTsunami = tnt_tsunami_live(0) || tnt_tsunami_live(1);
    bool anyClouds = CloudParams.y > 0.5;
    if (!busy && !anyTsunami && !anyClouds) {
        fragColor = baseColor;
        return;
    }

    vec3 eye = tnt_eye();
    float safeRayDepth = (CameraPosAndZMode.w > 0.5) ? 0.5 : 0.75;
    vec3 dir = normalize(tnt_view_position(texCoord, safeRayDepth) - eye);
    float rawDepth = texture(DepthSampler, texCoord).r;
    // Minecraft 26.3 clears depth buffer to 0.0 (Reverse-Z: 1.0 = near, 0.0 = far/sky).
    bool ground = rawDepth > 0.0001;
    float scene_dist = 1.0e6;
    if (ground) {
        scene_dist = length(tnt_view_position(texCoord, rawDepth) - eye);
    }

    vec2 offset = vec2(0.0);
    float crest = 0.0;
    vec2 haze = vec2(0.0);
    for (int k = 0; k < 3; k++) {
        if (tnt_live(k)) {
            TntBlast b = tnt_blast(k, eye);
            vec3 bend = tnt_shock(texCoord, dir, scene_dist, ground, b, eye);
            haze += tnt_heat_haze(dir, scene_dist, b);
            offset += bend.xy;
            crest += bend.z;
        }
    }

    vec3 colour = baseColor.rgb;
    vec2 heated_uv = texCoord - haze;
    if (crest > 0.001) {
        vec2 lo = vec2(0.001);
        vec2 hi = vec2(0.999);
        float red = texture(InSampler, clamp(heated_uv - offset * 0.82, lo, hi)).r;
        float green = texture(InSampler, clamp(heated_uv - offset, lo, hi)).g;
        float blue = texture(InSampler, clamp(heated_uv - offset * 1.18, lo, hi)).b;
        colour = vec3(red, green, blue) + vec3(0.92, 0.96, 1.0) * (crest * 0.08);
    } else if (dot(haze, haze) > 1e-12) {
        colour = texture(InSampler, clamp(heated_uv, vec2(0.0), vec2(1.0))).rgb;
    }

    float flash = 0.0;
    float afterimage = 0.0;
    float flashCfg = ResolutionAndConfig.z;
    float jitter = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));

    if (anyClouds) {
        vec4 clouds = tnt_volumetric_clouds(dir, scene_dist, eye, jitter);
        colour = colour * (1.0 - clouds.a) + clouds.rgb;
    }

    for (int k = 0; k < 3; k++) {
        if (tnt_live(k)) {
            TntBlast b = tnt_blast(k, eye);
            TntCloud cl = tnt_cloud(b);
            vec3 fire = b.c + vec3(0.0, cl.yc, 0.0);
            float glow = exp(-b.t / 0.78);

            if (ground) {
                vec3 to_fire = dir * scene_dist - fire;
                float l = glow * 1.75 * b.s * b.s / (b.s * b.s + dot(to_fire, to_fire));
                colour = colour * (vec3(1.0) + vec3(1.6, 0.9, 0.35) * l)
                    + vec3(1.0, 0.5, 0.15) * (l * 0.06);
            }
            if (flashCfg > 0.0001) {
                float far = length(b.c) / (b.s * 15.0);
                float intensity = flashCfg / (1.0 + far * far);
                flash = max(flash, intensity * (0.95 * exp(-b.t / 0.11) + 0.18 * exp(-b.t / 0.28)));
                afterimage = max(afterimage, intensity * smoothstep(0.04, 0.36, b.age) * exp(-b.age / 1.30));
            }

            float vapor = tnt_vapor(dir, scene_dist, b);
            colour = mix(colour, vec3(0.92, 0.96, 1.0), vapor);
            if (b.grounded > 0.5) {
                vec4 dust = tnt_dust(dir, scene_dist, b, jitter);
                colour = colour * (1.0 - dust.a) + dust.rgb;
            }
            vec4 ring_far = tnt_ring(dir, scene_dist, b, jitter, false);
            colour = colour * (1.0 - ring_far.a) + ring_far.rgb;
            vec4 cloud = tnt_march(dir, scene_dist, b, jitter);
            colour = colour * (1.0 - cloud.a) + cloud.rgb;
            vec4 ring_near = tnt_ring(dir, scene_dist, b, jitter, true);
            colour = colour * (1.0 - ring_near.a) + ring_near.rgb;

            float along = dot(fire, dir);
            if (along > 0.0) {
                float nearD = length(fire - dir * min(along, scene_dist));
                float r = cl.rc * 1.1;
                float halo = glow * (1.0 - exp(-b.t / 0.03)) * 0.5 / (1.0 + nearD * nearD / (r * r));
                colour += vec3(1.0, 0.55, 0.18) * (halo * halo * 1.6 + halo * 0.1);
            }
        }
    }

    if (anyTsunami) {
        vec4 tsunami = tnt_tsunami_march(dir, scene_dist, eye, jitter);
        colour = colour * (1.0 - tsunami.a) + tsunami.rgb;
    }

    if (flashCfg > 0.0001 && (flash > 0.0001 || afterimage > 0.0001)) {
        float gain = exp2(2.55 * flash - min(afterimage, 1.0) * 1.30);
        vec3 exposedLinear = tnt_decode(colour) * gain + vec3(1.0, 0.94, 0.84) * (flash * 0.95);
        colour = clamp(tnt_encode(exposedLinear), vec3(0.0), vec3(1.0));
    }
    fragColor = vec4(colour, 1.0);
}
