#version 330 core

// Ported from stealer0002/horizon-realistic-tnt (shockwave.wgsl, MIT) for Minecraft 26.3 RenderPearl.

uniform sampler2D InSampler;
uniform sampler2D DepthSampler;
uniform sampler2D OpaqueDepthSampler;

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
    vec4 Blast0Meta;          // x = size, y = seed, z = grounded (0/1), w = 1 + visible shock-front radius (0 = empty)
    vec4 Blast1PosAge;
    vec4 Blast1Meta;
    vec4 Blast2PosAge;
    vec4 Blast2Meta;
    vec4 ImpactParams;        // x = local shock impulse, y = pack cloud displacement flag, z = pack cloud layer rel camY, w = hasOpaqueDepth (1.0 or 0.0)
    vec4 Tsunami0PosAge;      // xyz = center - cameraPos (y = seaLevel - camY), w = ageSecs
    vec4 Tsunami0Params;      // x = peakHeight, y = speed, z = startRadius, w = travelDist
    vec4 Tsunami0Meta;        // x = thickness, y = seed, z = shaderEnabled, w = fade (0 = empty, 1 = full)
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
    vec4 CloudDrift;          // x = vanilla cloud height - camY, y = 1.0 when an Iris shaderpack is active (the hand is then already drawn and in depth), 0.0 otherwise, w = frame index (per-frame jitter); z unused
    vec4 Blast0Drift;         // Claude M32: xz = wind drift of the mushroom cap (blocks), w = total cloud life (secs)
    vec4 Blast1Drift;
    vec4 Blast2Drift;
    vec4 WinterParams;        // Claude M32: x = nuclear winter intensity (0..1), y = sunlight let through the soot, z = dry-lightning sky flash (0..1)
};

in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

// Reverse-Z clears the sky to 0.0 (near = 1.0); 1.21.1 OpenGL standard-Z clears sky to 1.0 (near = 0.0).
#define TNT_REV_SKY_DEPTH 1.0e-7
#define TNT_STD_SKY_DEPTH 0.999999

bool tnt_is_geometry(float d) {
    return (CameraPosAndZMode.w > 0.5) ? (d > TNT_REV_SKY_DEPTH) : (d < TNT_STD_SKY_DEPTH);
}

bool tnt_is_closer(float a, float b) {
    return (CameraPosAndZMode.w > 0.5) ? (a > b + 0.000001) : (a + 0.000001 < b);
}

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
    float flashVisibility;
    // Claude M17: radius of the shock ring, clocked on server ticks and held at the real destruction.
    float front;
    float thermobaric;
    // Claude M32: the cloud outlives the blast. drift = wind push on the cap (blocks), life = seconds the
    // cloud is drawn, late = 0 during the blast to 1 at the end of the linger, fade = opacity left.
    vec2 drift;
    float life;
    float late;
    float fade;
};

struct TntCloud {
    float yc;
    float rc;
    float rs;
    float grow;
    vec2 roll;
    float vortex;
    float mushroom;
    // Claude M32: squash = vertical squash of the cap as it stabilises into a pancake, stem = 1 while the stem
    // stands and 0 once it has dissolved, skirt = strength of the condensation collar around the stem.
    float squash;
    float stem;
    float skirt;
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

// Four lattice corners at the same Z. Share the fractional coordinates
// across corners and both Z planes of the trilinear interpolation.
vec4 tnt_hash_plane(vec4 x, vec4 y, float z) {
    vec4 d = x * (y + 33.33) + y * (x + 33.33) + z * (z + 33.33);
    return fract(((x + d) + (y + d)) * (z + d));
}

float tnt_noise(vec3 p) {
    vec3 i = floor(p);
    const vec3 scale = vec3(0.1031, 0.1030, 0.0973);
    vec3 lo = fract(i * scale);
    vec3 hi = fract((i + 1.0) * scale);
    vec4 x = vec4(lo.x, hi.x, lo.x, hi.x);
    vec4 y = vec4(lo.yy, hi.yy);
    vec4 a = tnt_hash_plane(x, y, lo.z);
    vec4 b = tnt_hash_plane(x, y, hi.z);
    vec3 f = fract(p);
    vec3 u = f * f * (3.0 - 2.0 * f);
    vec2 nearRow = mix(a.xz, a.yw, u.x);
    vec2 farRow = mix(b.xz, b.yw, u.x);
    return mix(mix(nearRow.x, nearRow.y, u.y), mix(farRow.x, farRow.y, u.y), u.z);
}

// Dual-lobe Henyey-Greenstein phase (forward silver lining + a little back-scatter), normalised to ~1.
float tnt_phase(float cosTheta) {
    float g1 = 0.6;
    float g2 = -0.25;
    float h1 = (1.0 - g1 * g1) / pow(max(1.0 + g1 * g1 - 2.0 * g1 * cosTheta, 1e-3), 1.5);
    float h2 = (1.0 - g2 * g2) / pow(max(1.0 + g2 * g2 - 2.0 * g2 * cosTheta, 1e-3), 1.5);
    return mix(h1, h2, 0.3) * 0.5;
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
    // Shaderpack fix (Iris): with a pack active Iris moves view bobbing (and nausea wobble) out of the
    // projection and into CameraRenderState.viewRotationMatrix, so that matrix gains a translation. The
    // eye must go through it as a point (w = 1), or the bob offset is lost while every depth point keeps
    // it; the ray anchor sits ~0.1 block in front of the eye, so the mushroom cloud, fireball and rings
    // swung around with every step. In vanilla the matrix is a pure rotation and w = 1 changes nothing.
    return (InvViewRotMat * vec4(e.xyz / e.w, 1.0)).xyz;
}

// Validate only the bilinear sky-warp footprint. OpaqueDepthSampler falls back
// to raw depth when no pre-translucency copy is available; equality is valid.
bool skyFootprint(vec2 uv) {
    vec2 size = max(ResolutionAndConfig.xy, vec2(1.0));
    vec2 texelPos = uv * size - 0.5;
    ivec2 base = ivec2(floor(texelPos));
    ivec2 limit = ivec2(size) - ivec2(1);
    if (any(lessThan(base, ivec2(0))) || any(greaterThan(base + ivec2(1), limit))) return false;
    for (int y = 0; y <= 1; y++) {
        for (int x = 0; x <= 1; x++) {
            ivec2 p = base + ivec2(x, y);
            float raw = texelFetch(DepthSampler, p, 0).r;
            float opaque = texelFetch(OpaqueDepthSampler, p, 0).r;
            if (abs(raw - opaque) > 0.00002 || tnt_is_geometry(raw) || tnt_is_geometry(opaque)) return false;
        }
    }
    return true;
}

float tnt_scale(float size) {
    return sqrt(max(size / TNT_BASE_SIZE, 1.0));
}

void tnt_slot(int k, out vec4 posAge, out vec4 meta, out vec4 drift) {
    if (k == 0) {
        posAge = Blast0PosAge;
        meta = Blast0Meta;
        drift = Blast0Drift;
    } else if (k == 1) {
        posAge = Blast1PosAge;
        meta = Blast1Meta;
        drift = Blast1Drift;
    } else {
        posAge = Blast2PosAge;
        meta = Blast2Meta;
        drift = Blast2Drift;
    }
}

bool tnt_live(int k) {
    vec4 a;
    vec4 p;
    vec4 d;
    tnt_slot(k, a, p, d);
    float life = max(TNT_LIFE * tnt_scale(p.x), d.w);
    return p.w > 0.5 && p.x > 0.0 && a.w >= 0.0 && a.w < life;
}

TntBlast tnt_blast(int k, vec3 eye) {
    vec4 a;
    vec4 p;
    vec4 d;
    tnt_slot(k, a, p, d);
    TntBlast b;
    // Uniform already stores origin - cameraPosition
    b.c = a.xyz - eye;
    b.age = a.w;
    b.t = a.w / tnt_scale(p.x);
    b.s = p.x;
    b.seed = p.y;
    float flags = floor(p.z + 0.5);
    b.grounded = mod(flags, 2.0);
    b.flashVisibility = (mod(floor(flags / 2.0), 2.0) > 0.5) ? 0.04 : 1.0;
    b.thermobaric = mod(floor(flags / 4.0), 2.0);
    b.front = max(p.w - 1.0, 0.0);
    float own = TNT_LIFE * tnt_scale(p.x);
    b.life = max(own, d.w);
    b.drift = d.xz;
    bool lingers = b.life > own + 0.5;
    float lateStart = own * 0.6;
    b.late = lingers ? clamp((b.age - lateStart) / (b.life - lateStart), 0.0, 1.0) : 0.0;
    b.fade = lingers ? tnt_fall(0.7, 1.0, b.late) : tnt_fall(TNT_LIFE * 0.45, TNT_LIFE, b.t);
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
    // Growth runs on the blast's own clock; past it the cloud only stabilises, spreads and drifts.
    float tg = min(b.t, TNT_LIFE);
    float rise = 1.0 - exp(-tg / 1.6);
    float m = tnt_mushroom_strength(b.s);
    float late = b.late * m;
    TntCloud cl;
    cl.grow = 1.0 - exp(-tg / 0.2);
    cl.yc = b.s * (0.4 + 1.5 * rise * m) * (1.0 + 0.3 * late);
    cl.rc = b.s * (0.3 + 0.75 * cl.grow) * (1.0 + 0.06 * tg) * (1.0 + 1.1 * late);
    cl.rs = b.s * (0.22 + 0.12 * cl.grow) * (1.0 + 0.05 * tg) * (1.0 - 0.35 * late);
    // Claude M32: poloidal roll of the vortex ring (up through the middle, out over the top, down the
    // outside). It keeps turning after the blast, slowing down as the ring loses its heat.
    float after = max(b.t - TNT_LIFE, 0.0);
    float angle = tg * 1.5 / (1.0 + 0.08 * tg) + 5.4 * (1.0 - exp(-after / 30.0));
    cl.roll = vec2(cos(angle), sin(angle));
    cl.vortex = smoothstep(0.25, 1.25, b.t) * m * (1.0 - 0.55 * smoothstep(0.35, 0.95, b.late));
    cl.mushroom = m;
    cl.squash = 1.0 + 1.3 * late * late;
    cl.stem = 1.0 - smoothstep(0.2, 0.7, b.late);
    cl.skirt = m * smoothstep(1.0, 2.0, b.t) * tnt_fall(4.0, 9.0, b.t);
    return cl;
}

vec3 tnt_shape(vec3 q, TntBlast b, TntCloud cl, int octaves) {
    float rr = length(q.xz);
    float dy = (q.y - cl.yc) * cl.squash;
    float core = cl.rc * 0.59;
    vec2 tube = vec2(rr - core, dy);
    float ball = length(vec2(rr, dy * 1.25)) / cl.rc;
    float torus = length(tube * vec2(1.0, 1.08)) / (cl.rc * 0.49);
    float e = mix(ball, torus, cl.vortex);

    float fireScale = mix(1.0, 1.5, b.thermobaric);
    float fireDur = mix(1.0, 1.5, b.thermobaric);
    float br = b.s * (0.5 + 0.7 * cl.grow) * fireScale;
    float be = length(vec3(q.x, q.y * 1.8, q.z)) / br;
    float fireBall = ball / fireScale;
    // Noise can lower puff by at most 0.7. Outside all four envelopes
    // density is zero even at maximum displacement, so skip warp and fBm.
    float stemReach = (cl.skirt > 0.001) ? 3.4 : 2.661;
    if (fireBall > 1.751 && be > 1.701 &&
        (cl.mushroom == 0.0 || (e > 1.751 &&
         (cl.stem < 0.01 || rr > cl.rs * stemReach || q.y < -0.401 || q.y > cl.yc + cl.rc * 0.1)))) {
        return vec3(0.0);
    }
    vec2 turned = vec2(dot(tube, vec2(cl.roll.x, -cl.roll.y)), dot(tube, cl.roll.yx));
    vec2 unit = q.xz / max(rr, 0.001 * b.s);
    // The whole tube turns with the roll, so its billows visibly climb the inside and pour down the outside.
    float weight = cl.vortex * tnt_fall(1.0, 1.65, torus) * smoothstep(0.03, 0.2, rr / cl.rc);
    vec2 shift = (turned - tube) * weight;
    vec3 sample_pos = q + vec3(unit.x * shift.x, shift.y, unit.y * shift.x);
    float warp = tnt_noise(q * (0.9 / b.s) + vec3(b.seed * 4.1, -b.t * 0.2, 1.7)) - 0.5;
    sample_pos += vec3(warp, -warp * 0.5, warp) * (b.s * 0.35);
    float n = tnt_fbm(sample_pos * (2.0 / b.s) + vec3(b.seed * 7.3, -b.t * 0.55, b.seed * 3.1), octaves);
    float billow = 1.0 - abs(2.0 * n - 1.0);
    float puff = (mix(n, billow, 0.45) - 0.5) * 1.4;
    float burn = mix(b.t, b.age, 0.65) / fireDur;
    float cap = tnt_fall(0.55, 1.05, e + puff) * (0.6 + 0.6 * n) * cl.mushroom;
    float span = smoothstep(-0.4, 0.5, q.y) * tnt_fall(cl.yc - cl.rc * 0.35, cl.yc + cl.rc * 0.25, q.y);
    float stem = tnt_fall(cl.rs * 0.8, cl.rs * 1.4, rr + puff * cl.rs * 1.8) * span * 0.8 * cl.mushroom;
    // Claude M32: an old stem tears into patches before it is gone.
    stem *= cl.stem * smoothstep(1.0 - cl.stem, 1.25 - cl.stem, n + 0.25);
    float low = tnt_fall(0.75, 1.0, be + puff) * 0.75 * exp(-b.t / (5.0 * fireDur));
    float fireball = tnt_fall(0.55, 1.05, fireBall + puff) * (0.6 + 0.6 * n) * exp(-burn / 0.85);
    float skirt = 0.0;
    if (cl.skirt > 0.001) {
        // Condensation collar: a thin wet ring that clings to the stem halfway up, then evaporates.
        vec2 sk = vec2((rr - cl.rs * 2.1) / (cl.rs * 0.85), (q.y - cl.yc * 0.5) / (b.s * 0.13));
        skirt = tnt_fall(0.45, 1.0, length(sk) + puff * 0.55) * cl.skirt * 0.45;
    }
    float density = max(max(cap, stem), max(low, max(fireball, skirt)));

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

float tnt_density_fast(vec3 q, TntBlast b, TntCloud cl, bool withNoise) {
    float rr = length(q.xz);
    float dy = (q.y - cl.yc) * cl.squash;
    float core = cl.rc * 0.59;
    float ball = length(vec2(rr, dy * 1.25)) / cl.rc;
    float torus = length(vec2(rr - core, dy) * vec2(1.0, 1.08)) / (cl.rc * 0.49);
    float e = mix(ball, torus, cl.vortex);
    float puff = withNoise
        ? (tnt_noise(q * (2.0 / b.s) + vec3(b.seed * 7.3, -b.t * 0.55, b.seed * 3.1)) - 0.5) * 0.9
        : 0.0;
    float cap = tnt_fall(0.55, 1.05, e + puff) * cl.mushroom;
    float span = smoothstep(-0.4, 0.5, q.y) * tnt_fall(cl.yc - cl.rc * 0.4, cl.yc + cl.rc * 0.1, q.y);
    float stem = tnt_fall(cl.rs * 0.8, cl.rs * 1.4, rr + puff * cl.rs * 1.4) * span * 0.8 * cl.mushroom * cl.stem;
    float fireScale = mix(1.0, 1.5, b.thermobaric);
    float fireDur = mix(1.0, 1.5, b.thermobaric);
    float br = b.s * (0.5 + 0.7 * cl.grow) * fireScale;
    float be = length(vec3(q.x, q.y * 1.8, q.z)) / br;
    float low = tnt_fall(0.75, 1.0, be + puff) * 0.75 * exp(-b.t / (5.0 * fireDur));
    float fireball = tnt_fall(0.55, 1.05, ball / fireScale + puff) * exp(-mix(b.t, b.age, 0.65) / (0.85 * fireDur));
    return max(max(cap, stem), max(low, fireball));
}

// Ray interval [t0, t1] through the cloud's bounding sphere; false when the ray misses it.
bool tnt_cloud_span(vec3 dir, float max_dist, TntBlast b, TntCloud cl, out float t0, out float t1, out float radius) {
    float fireScale = mix(1.0, 1.5, b.thermobaric);
    float crown = cl.yc + cl.rc * 0.85 * fireScale;
    radius = max(crown * 0.5, cl.rc * 1.2 * fireScale) + b.s * 0.6 * fireScale;
    vec3 centre = b.c + vec3(0.0, crown * 0.5, 0.0);
    // Claude M32: the wind (integrated on the client, see ClientBlastManager.driftWithWind) pushes the cap.
    // The shear ranges from zero at the base to the full drift at the cap.
    // Center the bounding sphere halfway along that displacement.
    vec2 drift = b.drift * cl.mushroom;
    centre.xz += 0.5 * drift;
    radius += 0.5 * length(drift);
    if (cl.stem < 0.02) {
        // With the stem gone only the cap is left: bound just the cap, however far it has drifted.
        centre = b.c + vec3(drift.x, cl.yc, drift.y);
        radius = cl.rc * 1.8 * fireScale + b.s * 0.2;
    }
    t0 = 0.0;
    t1 = 0.0;
    float along = dot(centre, dir);
    float h = along * along - dot(centre, centre) + radius * radius;
    if (h <= 0.0) {
        return false;
    }
    float reach = sqrt(h);
    t0 = max(along - reach, 0.0);
    t1 = min(along + reach, max_dist);
    float yLo = b.c.y + ((cl.stem < 0.02) ? cl.yc - cl.rc * 1.5 : -b.s * 0.6);
    float yHi = b.c.y + cl.yc + cl.rc * 1.35 * fireScale;
    if (abs(dir.y) > 1e-4) {
        float ta = yLo / dir.y;
        float tb = yHi / dir.y;
        t0 = max(t0, min(ta, tb));
        t1 = min(t1, max(ta, tb));
    } else if (yLo > 0.0 || yHi < 0.0) {
        return false;
    }
    return t1 > t0 && b.fade > 0.0001;
}

// One sample of a blast's cloud at distance tt along the ray: rgb = lit colour, a = extinction per block.
vec4 tnt_cloud_point(vec3 dir, float tt, TntBlast b, TntCloud cl, int octaves) {
    float fireScale = mix(1.0, 1.5, b.thermobaric);
    vec2 drift = b.drift * cl.mushroom;
    float minY = (cl.stem < 0.02) ? cl.yc - cl.rc * 1.5 : -b.s * 0.6;
    float maxY = cl.yc + cl.rc * 1.35 * fireScale;
    float maxR2 = max(cl.rc * 1.45 * fireScale, b.s * 1.55 * fireScale);
    maxR2 *= maxR2;
    vec3 q = dir * tt - b.c;
    q.xz -= drift * mix(smoothstep(0.0, cl.yc + cl.rc, q.y), 1.0, 1.0 - cl.stem);
    if (q.y < minY || q.y > maxY || dot(q.xz, q.xz) > maxR2) {
        return vec4(0.0);
    }
    vec3 shape = tnt_shape(q, b, cl, octaves);
    if (shape.x <= 0.01) {
        return vec4(0.0);
    }
    // Scale extinction inversely with cloud size above medium blasts so huge nukes stay smoothly volumetric
    // over multiple raymarch steps instead of saturating to 100% opaque on a single jittered sample.
    float sizeNorm = pow(min(1.0, 24.0 / max(b.s, 1.0)), 0.88);
    float sigma = (1.5 / (1.0 + min(b.t, TNT_LIFE) * 0.3)) * sizeNorm * b.fade;
    float day = tnt_daylight();
    vec3 soot = mix(vec3(0.17, 0.14, 0.11), vec3(0.36, 0.34, 0.31), smoothstep(1.0, 8.0, b.t));
    // An old cloud is a dirty brown-grey sheet of dust and soot.
    soot = mix(soot, vec3(0.43, 0.39, 0.35), b.late);
    // Claude M17: the top of an aging cap turns into lighter condensate; the stem and base stay dusty.
    vec3 condensate = vec3(0.66, 0.64, 0.61);
    float whiten = smoothstep(1.5, 7.0, b.t) * cl.mushroom;
    vec3 sunDir = normalize(SunDirAndDetail.xyz + vec3(0.0, 0.001, 0.0));
    vec3 sunTint = mix(vec3(1.0, 0.55, 0.30), vec3(1.0, 0.94, 0.84), smoothstep(-0.02, 0.25, sunDir.y));
    // Claude M32: under a nuclear winter less sun reaches the cloud.
    vec3 sun = sunTint * (0.95 * day) * WinterParams.y;
    vec3 sky = ((SkyColorAndPad.rgb * 0.22 + vec3(0.05, 0.045, 0.04)) * day + vec3(0.012)) * mix(1.0, WinterParams.y, 0.6);
    float phase = tnt_phase(dot(dir, sunDir)) * smoothstep(-0.04, 0.15, SunDirAndDetail.y);
    vec3 embers = vec3(1.0, 0.36, 0.08) * exp(-b.t / 2.2) * mix(0.85, 0.58, day);
    vec3 lightDir = LightDirAndPad.xyz;
    float tap = max(cl.rc, b.s * 0.3);
    float od = tnt_density_fast(q + lightDir * (tap * 0.12), b, cl, true) * 0.12
        + tnt_density_fast(q + lightDir * (tap * 0.35), b, cl, false) * 0.23
        + tnt_density_fast(q + lightDir * (tap * 0.85), b, cl, false) * 0.5;
    float lit = exp(-od * 3.2);
    float powder = 1.0 - exp(-shape.x * 2.0);
    float under = tnt_fall(-0.4, 0.22, (q.y - cl.yc) / cl.rc);
    float below = under / (1.0 + dot(q.xz, q.xz) / (cl.rc * cl.rc));
    float topness = smoothstep(cl.yc - cl.rc * 0.2, cl.yc + cl.rc * 0.6, q.y);
    vec3 albedo = mix(soot, condensate, whiten * topness);
    vec3 c = albedo * (sky + sun * lit * (0.7 + 0.6 * powder)) * (0.75 + 0.5 * shape.z)
        + sunTint * (phase * lit * 0.55 * day) * (1.0 - 0.6 * shape.x) * smoothstep(0.0, 0.22, shape.x)
        + embers * below + tnt_fire(shape.y) * 2.2;
    c = mix(c, SkyColorAndPad.rgb, (1.0 - exp(-tt / 1150.0)) * 0.72);
    return vec4(c, shape.x * sigma);
}

int tnt_march_steps(float span, float radius) {
    int maxSteps = 28 + 12 * int(round(SunDirAndDetail.w));
    // Short chords (silhouette or terrain occlusion) need fewer samples
    // to maintain the same spatial resolution as rays across the cloud.
    return int(clamp(ceil(float(maxSteps) * span / (radius * 1.05)), 14.0, float(maxSteps)));
}

vec4 tnt_march(vec3 dir, float max_dist, TntBlast b, float jitter, out float hitT) {
    hitT = 1.0e9;
    TntCloud cl = tnt_cloud(b);
    float t0;
    float t1;
    float radius;
    if (!tnt_cloud_span(dir, max_dist, b, cl, t0, t1, radius)) {
        return vec4(0.0);
    }
    int count = tnt_march_steps(t1 - t0, radius);
    int primaryOct = (int(round(SunDirAndDetail.w)) >= 2) ? 4 : 3;
    float dt = (t1 - t0) / float(count);
    float trans = 1.0;
    vec3 colour = vec3(0.0);
    for (int i = 0; i < count; i++) {
        float tt = t0 + (float(i) + jitter) * dt;
        vec4 p = tnt_cloud_point(dir, tt, b, cl, primaryOct);
        if (p.a > 0.0) {
            hitT = min(hitT, tt);
            float a = 1.0 - exp(-p.a * dt);
            colour += trans * a * p.rgb;
            trans *= (1.0 - a);
            if (trans < 0.03) {
                break;
            }
        }
    }
    return vec4(colour, 1.0 - trans);
}

// Clouds whose spans overlap on this ray are marched together: their densities add up at each sample, so
// where two mushrooms meet they merge into one mass instead of one being pasted over the other.
vec4 tnt_march_joint(vec3 dir, float max_dist, vec3 eye, bvec3 members, float jitter, out float hitT) {
    hitT = 1.0e9;
    float t0 = 1.0e9;
    float t1 = 0.0;
    float radius = 0.0;
    for (int k = 0; k < 3; k++) {
        if (!members[k]) continue;
        TntBlast b = tnt_blast(k, eye);
        float a0;
        float a1;
        float r;
        if (tnt_cloud_span(dir, max_dist, b, tnt_cloud(b), a0, a1, r)) {
            t0 = min(t0, a0);
            t1 = max(t1, a1);
            radius = max(radius, r);
        }
    }
    if (t1 <= t0) {
        return vec4(0.0);
    }
    int count = tnt_march_steps(t1 - t0, radius);
    int primaryOct = (int(round(SunDirAndDetail.w)) >= 2) ? 4 : 3;
    float dt = (t1 - t0) / float(count);
    float trans = 1.0;
    vec3 colour = vec3(0.0);
    TntBlast bs[3];
    TntCloud cs[3];
    for (int k = 0; k < 3; k++) {
        bs[k] = tnt_blast(k, eye);
        cs[k] = tnt_cloud(bs[k]);
    }
    for (int i = 0; i < count; i++) {
        float tt = t0 + (float(i) + jitter) * dt;
        vec3 c = vec3(0.0);
        float ext = 0.0;
        for (int k = 0; k < 3; k++) {
            if (!members[k]) continue;
            vec4 p = tnt_cloud_point(dir, tt, bs[k], cs[k], primaryOct);
            c += p.rgb * p.a;
            ext += p.a;
        }
        if (ext > 0.0) {
            hitT = min(hitT, tt);
            float a = 1.0 - exp(-ext * dt);
            colour += trans * a * (c / ext);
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
    float since = (b.front - length(vec2(r0, h0))) / (TNT_SHOCK_SPEED * tnt_scale(b.s));
    if (since <= 0.0) {
        return vec4(0.0);
    }
    float slow = tnt_scale(b.s);
    float drift = 1.0 - exp(-since / (3.0 * slow));
    float radius = r0 + b.s * 2.0 * drift;
    float width = b.s * (0.13 + 0.1 * drift);
    float fade = smoothstep(0.0, 0.4, since) * tnt_fall(0.25, 1.0, since / (7.0 * slow)) * (1.0 - 0.6 * drift) * strength;
    // Claude M32: the front stops moving once the server is done (and a lingering cloud keeps it frozen past
    // the range), so "since" alone would hold the ring forever. The ring also evaporates on the blast's age.
    fade *= tnt_fall(7.0 * slow, 10.0 * slow, b.age);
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
    float outer = radius + width * 2.2;
    float inner = max(radius - width * 2.2, 0.0);
    vec2 o = -b.c.xz;
    float fa = dot(dir.xz, dir.xz);
    float middle = dot(b.c + vec3(0.0, h0, 0.0), dir);
    if (fa > 0.000001) {
        float fb = dot(o, dir.xz);
        float discO = fb * fb - fa * (dot(o, o) - outer * outer);
        if (discO <= 0.0) {
            return vec4(0.0);
        }
        float rootO = sqrt(discO);
        float o0 = (-fb - rootO) / fa;
        float o1 = (-fb + rootO) / fa;
        float discI = fb * fb - fa * (dot(o, o) - inner * inner);
        if (inner > 0.0 && discI > 0.0) {
            float rootI = sqrt(discI);
            float i0 = (-fb - rootI) / fa;
            float i1 = (-fb + rootI) / fa;
            // Near half is [o0, i0], far half is [i1, o1] so every step lands inside the ring wall.
            if (nearHalf) {
                t0 = max(t0, o0);
                t1 = min(t1, min(i0, middle));
            } else {
                t0 = max(t0, max(i1, middle));
                t1 = min(t1, o1);
            }
        } else {
            t0 = max(t0, o0);
            t1 = min(t1, o1);
            if (nearHalf) {
                t1 = min(t1, middle);
            } else {
                t0 = max(t0, middle);
            }
        }
    } else {
        float r2 = dot(o, o);
        if (r2 > outer * outer || r2 < inner * inner) {
            return vec4(0.0);
        }
        if (nearHalf) {
            t1 = min(t1, middle);
        } else {
            t0 = max(t0, middle);
        }
    }
    if (t1 <= t0) {
        return vec4(0.0);
    }
    int detail = int(round(SunDirAndDetail.w));
    int count = 12 + 6 * detail;
    float dt = (t1 - t0) / float(count);
    float day = tnt_daylight();
    vec3 lit = vec3(0.93, 0.95, 0.98) * (0.3 + 0.75 * day) + SkyColorAndPad.rgb * 0.12 * day;
    vec3 shade = lit * 0.62;
    float trans = 1.0;
    vec3 colour = vec3(0.0);
    int fineOctaves = (detail > 0) ? 3 : 2;
    for (int i = 0; i < count; i++) {
        vec3 q = dir * (t0 + (float(i) + jitter) * dt) - b.c;
        if (abs(q.y - h0) > width * 1.5) {
            continue;
        }
        float rr = length(q.xz);
        if (abs(rr - radius) > width * 2.2) {
            continue;
        }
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
            if (trans < 0.04) {
                break;
            }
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
    int detail = int(round(SunDirAndDetail.w));
    int dustSteps = 14 + 4 * detail;
    float dt = (t1 - t0) / float(dustSteps);
    float dustSizeNorm = pow(min(1.0, 24.0 / max(b.s, 1.0)), 0.88);
    float day = tnt_daylight();
    vec3 tone = vec3(0.52, 0.47, 0.4) * (0.3 + 0.8 * day)
        + vec3(1.0, 0.45, 0.12) * exp(-b.t / 0.5) * 0.5;
    float trans = 1.0;
    vec3 colour = vec3(0.0);
    int dustOctaves = (detail == 0) ? 2 : 3;
    for (int i = 0; i < dustSteps; i++) {
        vec3 q = dir * (t0 + (float(i) + jitter) * dt) - b.c;
        if (q.y > -0.5 && q.y <= height * 1.95) {
            float rr = length(q.xz);
            if (rr > ring + width * 2.5) {
                continue;
            }
            vec2 bearing = q.xz / max(rr, 0.05 * b.s);
            float front_noise = tnt_noise(vec3(bearing * 4.5, b.seed * 8.0 + b.t * 0.45));
            float g = (rr - ring) / width - (front_noise - 0.5) * 1.5;
            float n = tnt_fbm(vec3(q.x, q.y * 2.0 - g * height * 0.35, q.z) * (3.0 / b.s)
                + vec3(b.seed * 5.0, -b.t * 0.8, b.seed * 2.0), dustOctaves);
            float ridge = exp(-2.1 * g * g);
            float wall = ridge * smoothstep(0.24, 0.66, n) * 1.8 + 0.25 * tnt_fall(0.0, ring, rr);
            float lid = tnt_fall(0.0, height * (0.32 + 0.78 * n + 0.69 * ridge * front_noise), q.y);
            float a = 1.0 - exp(-wall * lid * (0.35 + n) * 0.6 * dustSizeNorm * fade * dt);
            colour += trans * a * tone * (0.7 + 0.6 * n);
            trans *= (1.0 - a);
            if (trans < 0.04) {
                break;
            }
        }
    }
    return vec4(colour, 1.0 - trans);
}

vec3 tnt_shock(vec2 uv, vec3 dir, float scene_dist, bool ground, TntBlast b, vec3 eye) {
    float distortion = ResolutionAndConfig.w;
    if (distortion <= 0.0) {
        return vec3(0.0);
    }
    // Claude M17: the front comes from the server (Meta.w) instead of age * speed on the client's wall clock,
    // so the ring passes over the terrain together with the destruction. It keeps full strength out to
    // the shock range (where entities are still hit) and fades out soon after, instead of sweeping on
    // to 16x the blast size over ground that never changes.
    float front = b.front;
    float hitRange = max(b.s * 3.75, 18.0);
    float range = max(b.s * 6.0, 40.0);
    if (front >= range) {
        return vec3(0.0);
    }
    vec3 centre = b.grounded > 0.5 ? (b.c + vec3(0.0, 0.5, 0.0)) : (b.c + vec3(0.0, b.s * 0.45, 0.0));
    float camDist = length(centre);
    float ahead = camDist - front;
    float life = 1.0 - smoothstep(hitRange * 0.55, range, front);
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

    float band = max(airBand, groundBand) * pow(max(life, 0.0), 1.4);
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
    return m.w > 0.01 && m.z > 0.5 && p.w >= 0.0 && pr.x > 0.5 && pr.w > 1.0;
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

// ---- Tsunami (Claude M17 rewrite) -------------------------------------------------------------------------
// The wall used to be a translucent density volume, which read as a giant glass bowl (the far side
// showed through the near side) and hung one block under the real water. It is now an opaque water
// *surface*: a height field over the sea, sharing the server's crest radius, wobble and asymmetric
// profile (TsunamiMath.waveProfile / crestWobble). It is shaded with a real normal: sky reflection by
// Fresnel, sun glint, turquoise light through the thin crest, foam on the crest and the steep face.

struct TntWave {
    vec3 c;        // centre at sea-surface height, relative to the eye
    float crest;
    float peak;
    float thick;
    float seed;
    float env;
    float fade;
    float age;
    vec4 sc0; vec4 sc1; vec4 sc2; vec4 sc3;
    vec4 st0; vec4 st1; vec4 st2; vec4 st3;
};

TntWave tnt_wave(int slot, vec3 eye) {
    vec4 posAge = (slot == 0) ? Tsunami0PosAge : Tsunami1PosAge;
    vec4 pr = (slot == 0) ? Tsunami0Params : Tsunami1Params;
    vec4 mt = (slot == 0) ? Tsunami0Meta : Tsunami1Meta;
    TntWave w;
    // Sea-level uniform is the y of the top water block; its surface sits ~0.9 above.
    w.c = posAge.xyz - eye + vec3(0.0, 0.9, 0.0);
    w.age = posAge.w;
    w.peak = pr.x;
    w.thick = max(mt.x, 4.0);
    w.seed = mt.y;
    w.fade = clamp(mt.w, 0.0, 1.0);
    float startR = pr.z;
    float travel = max(pr.w, 1.0);
    w.crest = startR + max(0.0, w.age - 0.2) * pr.y;
    float progress = clamp((w.crest - startR) / travel, 0.0, 1.0);
    // Same ramp-in / fade-out over the run as the server's localWaveHeight.
    w.env = (0.35 + 0.65 * smoothstep(0.0, 0.18, progress)) * (1.0 - smoothstep(0.72, 1.0, progress));
    w.sc0 = (slot == 0) ? Tsunami0Scale0 : Tsunami1Scale0;
    w.sc1 = (slot == 0) ? Tsunami0Scale1 : Tsunami1Scale1;
    w.sc2 = (slot == 0) ? Tsunami0Scale2 : Tsunami1Scale2;
    w.sc3 = (slot == 0) ? Tsunami0Scale3 : Tsunami1Scale3;
    w.st0 = (slot == 0) ? Tsunami0Start0 : Tsunami1Start0;
    w.st1 = (slot == 0) ? Tsunami0Start1 : Tsunami1Start1;
    w.st2 = (slot == 0) ? Tsunami0Start2 : Tsunami1Start2;
    w.st3 = (slot == 0) ? Tsunami0Start3 : Tsunami1Start3;
    return w;
}

float tnt_wave_profile(float off, float thick) {
    float frontW = thick * 0.36 + 1.0;
    float backW = thick * 0.72 + 1.0;
    if (off >= 0.0) {
        float u = off / frontW;
        return (u < 1.0) ? pow(clamp(1.0 - u * u, 0.0, 1.0), 1.15) : 0.0;
    }
    float b = -off / backW;
    return (b < 1.0) ? pow(clamp(1.0 - b * b, 0.0, 1.0), 1.65) : 0.0;
}

// Height of the wave surface above the sea at q (relative to w.c); x = height, y = profile.
vec2 tnt_wave_height(vec3 q, TntWave w, bool withChop) {
    float r = length(q.xz);
    float theta = (r > 1e-4) ? atan(q.z, q.x) : 0.0;
    float secScale = tnt_sample16(w.sc0, w.sc1, w.sc2, w.sc3, theta);
    if (secScale <= 0.05) {
        return vec2(0.0);
    }
    float secStart = tnt_sample16(w.st0, w.st1, w.st2, w.st3, theta);
    float startMask = smoothstep(secStart - 1.5, secStart + 1.5, r);
    float localPeak = w.peak * secScale * w.env * startMask;
    if (localPeak < 0.25) {
        return vec2(0.0);
    }
    // Same wobble as the server's water (TsunamiMath.crestWobble).
    float wobble = sin(theta * 3.0 + w.seed * 6.0) * 0.9 + sin(theta * 7.0 - w.seed * 3.0) * 0.55;
    float prof = tnt_wave_profile(r - w.crest + wobble, w.thick);
    float chop = 0.0;
    if (withChop) {
        float chopVal = tnt_noise(vec3(q.x * 0.35, w.age * 1.3, q.z * 0.35) + vec3(w.seed * 7.0)) - 0.5;
        int detail = int(round(SunDirAndDetail.w));
        if (detail >= 1) {
            float ripple = sin((r - w.crest + wobble) * 2.4 - w.age * 4.5 + theta * 5.0) * 0.18;
            chopVal += ripple * (detail >= 2 ? 1.0 : 0.6);
        }
        chop = clamp(chopVal * 0.28, -0.14, 0.18) * smoothstep(0.05, 0.4, prof);
    }
    float baseH = localPeak * prof + 0.25 * smoothstep(0.0, 0.12, prof);
    return vec2(baseH + chop, prof);
}

// Ray segment [t0, t1] inside the annulus inner..outer (2D, xz) starting from o (= -centre).
// Returns up to two segments (near side, far side) packed as vec4(a0, a1, b0, b1); empty = (1, 0).
vec4 tnt_annulus(vec3 dir, vec3 o, float inner, float outer) {
    vec2 d = dir.xz;
    vec2 p = o.xz;
    float fa = dot(d, d);
    vec4 none = vec4(1.0, 0.0, 1.0, 0.0);
    if (fa < 1e-6) {
        float rr = length(p);
        return (rr >= inner && rr <= outer) ? vec4(0.0, 1.0e6, 1.0, 0.0) : none;
    }
    float fb = dot(p, d);
    float discO = fb * fb - fa * (dot(p, p) - outer * outer);
    if (discO <= 0.0) {
        return none;
    }
    float rO = sqrt(discO);
    float o0 = (-fb - rO) / fa;
    float o1 = (-fb + rO) / fa;
    float discI = fb * fb - fa * (dot(p, p) - inner * inner);
    if (inner <= 0.0 || discI <= 0.0) {
        return vec4(o0, o1, 1.0, 0.0);
    }
    float rI = sqrt(discI);
    float i0 = (-fb - rI) / fa;
    float i1 = (-fb + rI) / fa;
    return vec4(o0, i0, i1, o1);
}

// First hit of the ray with the wave surface between t0 and t1 (height-field march + bisection).
float tnt_wave_hit(vec3 dir, TntWave w, float t0, float t1, int maxSteps, float jitter) {
    if (t1 <= t0) {
        return -1.0;
    }
    int steps = int(clamp((t1 - t0) / 1.8, 8.0, float(maxSteps)));
    float dt = (t1 - t0) / float(steps);
    float prevT = t0;
    bool wasInside = false;
    for (int i = 0; i <= steps; i++) {
        float t = t0 + (float(i) + ((i == 0) ? 0.0 : jitter - 0.5)) * dt;
        t = clamp(t, t0, t1);
        vec3 q = dir * t - w.c;
        float h = tnt_wave_height(q, w, false).x;
        float d = q.y - h;
        if (d < 0.0 && h > 0.001 && q.y > -0.6) {
            if (i == 0) {
                if (t0 <= 0.05) {
                    // Camera is inside the wave volume; skip so we don't draw a solid wall over the eye.
                    wasInside = true;
                    prevT = t;
                    continue;
                }
                return t;
            }
            if (wasInside) {
                prevT = t;
                continue;
            }
            float a = prevT;
            float b = t;
            for (int k = 0; k < 5; k++) {
                float m = 0.5 * (a + b);
                vec3 qm = dir * m - w.c;
                if (qm.y - tnt_wave_height(qm, w, true).x < 0.0) {
                    b = m;
                } else {
                    a = m;
                }
            }
            return b;
        }
        wasInside = false;
        prevT = t;
    }
    return -1.0;
}

vec4 tnt_tsunami_march(vec3 dir, float sceneLimit, vec3 eye, float jitter, out float hitT) {
    int detail = int(round(SunDirAndDetail.w));
    int steps = 28 + 14 * detail;
    float day = tnt_daylight();
    vec3 sunDir = normalize(SunDirAndDetail.xyz + vec3(0.0, 0.001, 0.0));
    vec3 sunTint = mix(vec3(1.0, 0.55, 0.30), vec3(1.0, 0.96, 0.88), smoothstep(-0.02, 0.25, sunDir.y));

    float bestT = 1.0e9;
    vec4 best = vec4(0.0);

    for (int slot = 0; slot < 2; slot++) {
        if (!tnt_tsunami_live(slot)) {
            continue;
        }
        TntWave w = tnt_wave(slot, eye);
        if (w.env < 0.02 || w.fade <= 0.0) {
            continue;
        }
        // Vertical slab of the wave.
        float yLo = w.c.y - 0.6;
        float yHi = w.c.y + w.peak * 1.15 + 1.0;
        float s0 = 0.0;
        float s1 = sceneLimit;
        if (abs(dir.y) > 1e-4) {
            float ta = yLo / dir.y;
            float tb = yHi / dir.y;
            s0 = max(s0, min(ta, tb));
            s1 = min(s1, max(ta, tb));
        } else if (yLo > 0.0 || yHi < 0.0) {
            continue;
        }
        if (s1 <= s0) {
            continue;
        }
        float inner = max(w.crest - (w.thick * 0.72 + 1.0) - 2.2, 0.0);
        float outer = w.crest + (w.thick * 0.36 + 1.0) + 2.2;
        vec4 seg = tnt_annulus(dir, -w.c, inner, outer);
        float hit = -1.0;
        float a0 = max(seg.x, s0);
        float a1 = min(seg.y, s1);
        if (a1 > a0) {
            hit = tnt_wave_hit(dir, w, a0, a1, steps, jitter);
        }
        if (hit < 0.0) {
            float b0 = max(seg.z, s0);
            float b1 = min(seg.w, s1);
            if (b1 > b0) {
                hit = tnt_wave_hit(dir, w, b0, b1, steps, jitter);
            }
        }
        if (hit < 0.0 || hit >= bestT) {
            continue;
        }

        vec3 q = dir * hit - w.c;
        vec2 hp = tnt_wave_height(q, w, true);
        float prof = hp.y;
        float height = max(hp.x, 0.0);
        float rel = clamp(height / max(w.peak * w.env, 1.0), 0.0, 1.0);
        float rHit = length(q.xz);
        vec2 radialUnit = q.xz / max(rHit, 1e-4);

        float e = 0.45;
        float hx = tnt_wave_height(q + vec3(e, 0.0, 0.0), w, true).x - tnt_wave_height(q - vec3(e, 0.0, 0.0), w, true).x;
        float hz = tnt_wave_height(q + vec3(0.0, 0.0, e), w, true).x - tnt_wave_height(q - vec3(0.0, 0.0, e), w, true).x;
        vec3 n = normalize(vec3(-hx, 2.0 * e, -hz));

        // High-frequency animated water-ripple normal perturbation (breaks up smooth plastic gloss).
        vec3 p1 = vec3(q.x * 0.95 - radialUnit.x * w.age * 2.4, w.age * 1.1, q.z * 0.95 - radialUnit.y * w.age * 2.4) + vec3(w.seed * 13.0);
        vec3 p2 = vec3(q.x * 2.3 + radialUnit.x * w.age * 1.5, w.age * 1.9, q.z * 2.3 + radialUnit.y * w.age * 1.5) + vec3(w.seed * 19.0);
        float re = 0.12;
        float rC = tnt_noise(p1) * 0.65 + tnt_noise(p2) * 0.35;
        float rX = tnt_noise(p1 + vec3(re * 0.95, 0.0, 0.0)) * 0.65 + tnt_noise(p2 + vec3(re * 2.3, 0.0, 0.0)) * 0.35;
        float rZ = tnt_noise(p1 + vec3(0.0, 0.0, re * 0.95)) * 0.65 + tnt_noise(p2 + vec3(0.0, 0.0, re * 2.3)) * 0.35;
        float rippleScale = 0.24 * smoothstep(0.05, 0.5, prof);
        float nx = ((rC - rX) / re) * rippleScale;
        float nz = ((rC - rZ) / re) * rippleScale;
        n = normalize(n + vec3(nx, 0.0, nz));

        // Natural ocean-blue + translucent emerald color balance matching Vanilla & Iris oceans.
        vec3 deep = mix(vec3(0.06, 0.17, 0.32), SkyColorAndPad.rgb * vec3(0.28, 0.42, 0.58), 0.32);
        vec3 emerald = vec3(0.12, 0.48, 0.54);
        float facing = clamp(1.0 - n.y, 0.0, 1.0);
        float crestThin = smoothstep(0.35, 0.95, rel) * smoothstep(0.4, 0.95, prof);
        float backlit = pow(max(dot(dir, sunDir), 0.0), 3.0) * smoothstep(0.38, 0.95, rel);
        float sss = clamp(crestThin * 0.65 + backlit * 0.75 + smoothstep(0.2, 0.85, facing) * 0.25 * rel, 0.0, 1.0);
        vec3 body = mix(deep, emerald, sss)
            * (0.38 + 0.62 * day) * (0.70 + 0.30 * max(dot(n, sunDir), 0.0))
            + vec3(0.08, 0.36, 0.34) * backlit * day * 0.55;
        // Sky reflection (Schlick Fresnel) and crisp sun glint.
        float cosV = clamp(dot(-dir, n), 0.0, 1.0);
        float fresnel = 0.02 + 0.98 * pow(1.0 - cosV, 5.0);
        vec3 skyRef = mix(SkyColorAndPad.rgb * 1.05, vec3(0.84, 0.90, 0.96) * day, 0.25);
        vec3 refl = reflect(dir, n);
        float glint = pow(max(dot(refl, sunDir), 0.0), 180.0) * 7.0 * day;
        vec3 c = mix(body, skyRef, fresnel * 0.82) + sunTint * glint;

        // Crisp multi-scale world-space seafoam: breaking whitecap, front-face streaks, toe surf, trailing lace, shore surf.
        float thetaHit = (rHit > 1e-4) ? atan(q.z, q.x) : 0.0;
        float wobbleHit = sin(thetaHit * 3.0 + w.seed * 6.0) * 0.9 + sin(thetaHit * 7.0 - w.seed * 3.0) * 0.55;
        float signedOff = rHit - w.crest + wobbleHit;
        int foamOct = (detail > 0) ? 3 : 2;
        float foamCoarse = tnt_fbm(vec3(q.x * 0.38 - radialUnit.x * w.age * 0.45, w.age * 0.55, q.z * 0.38 - radialUnit.y * w.age * 0.45) + vec3(w.seed * 11.0), foamOct);
        float foamFine = (detail > 0)
            ? tnt_fbm(vec3(q.x * 1.75 - radialUnit.x * w.age * 1.6, w.age * 0.95, q.z * 1.75 - radialUnit.y * w.age * 1.6) + vec3(w.seed * 17.0), 2)
            : tnt_noise(vec3(q.x * 1.75 - radialUnit.x * w.age * 1.6, w.age * 0.95, q.z * 1.75 - radialUnit.y * w.age * 1.6) + vec3(w.seed * 17.0));
        float foamMicro = tnt_noise(vec3(q.x * 4.2 - radialUnit.x * w.age * 2.2, w.age * 1.4, q.z * 4.2 - radialUnit.y * w.age * 2.2) + vec3(w.seed * 23.0));
        float froth = foamCoarse * 0.45 + foamFine * 0.35 + foamMicro * 0.20;

        float crestFoam = smoothstep(0.78, 0.98, prof) * smoothstep(0.46, 0.66, froth);
        float frontMask = smoothstep(-0.2, 1.0, signedOff);
        float faceFoam = frontMask * smoothstep(0.34, 0.78, facing) * smoothstep(0.50, 0.72, froth) * smoothstep(0.25, 0.75, rel);
        float toeMask = smoothstep(0.2, 1.5, signedOff) * smoothstep(0.01, 0.14, prof) * (1.0 - smoothstep(0.18, 0.42, prof));
        float toeFoam = toeMask * smoothstep(0.42, 0.66, froth);
        float backMask = smoothstep(0.3, -1.5, signedOff);
        float trailFoam = backMask * smoothstep(0.10, 0.46, prof) * (1.0 - smoothstep(0.54, 0.84, prof))
            * smoothstep(0.54, 0.74, froth) * 0.72;
        float contactGap = max(sceneLimit - hit, 0.0);
        float shoreFoam = (1.0 - smoothstep(0.0, 2.0, contactGap)) * smoothstep(0.15, 0.9, height)
            * mix(0.45, 1.0, smoothstep(0.38, 0.65, froth));
        float foam = clamp(crestFoam + faceFoam * 0.85 + toeFoam * 0.9 + trailFoam + shoreFoam * 0.95, 0.0, 1.0);
        vec3 foamCol = mix(vec3(0.76, 0.83, 0.89), vec3(0.97, 0.99, 1.0), day) * (0.58 + 0.42 * max(n.y, 0.0))
            + sunTint * 0.08 * day;
        c = mix(c, foamCol, foam);

        // Softer sea-level foot blending, distance haze, and near-camera fade.
        float foot = smoothstep(0.0, 1.35, height);
        c = mix(c, SkyColorAndPad.rgb, (1.0 - exp(-hit / 1150.0)) * 0.72);
        float alpha = clamp(foot + toeFoam * 0.35, 0.0, 1.0) * w.fade * 0.94 * smoothstep(0.6, 2.4, hit);
        bestT = hit;
        best = vec4(c * alpha, alpha);
    }
    hitT = bestT;
    return best;
}

// Shaderpacks composite their weather into the sky before this pass. Backtrack
// the displaced cloud sample on a world-anchored plane. A depth check at both
// ends prevents sweeping roofs, terrain or the player's surroundings into the sky.
vec2 packCloudOffset(vec3 dir, vec3 eye, TntBlast b) {
    if (dir.y <= 0.03) return vec2(0.0);
    float t = (ImpactParams.z - eye.y) / dir.y;
    if (t <= 1.0) return vec2(0.0);
    vec3 point = dir * t;
    vec3 center = b.c + vec3(0.0, b.grounded > 0.5 ? 0.5 : 0.45 * b.s, 0.0);
    // Same deck gap as the native patches: react as if the clouds sat at the vanilla cloud height.
    vec3 delta = vec3(point.x - center.x, CloudDrift.x - center.y, point.z - center.z);
    float dist = length(delta);
    float reach = 6.0 * b.s * max(1.0, sqrt(b.s / 24.0));
    float behind = b.front - dist;
    if (dist >= reach || behind <= 0.0) return vec2(0.0);
    float outwardProgress = 1.0 - exp(-behind / max(1.0, b.s * 0.85));
    float life = TNT_LIFE * tnt_scale(b.s);
    float fade = 1.0 - smoothstep(life * 0.65, life, b.age);
    float radialEnv = 1.0 - smoothstep(0.35 * reach, reach, dist);
    float strength = b.s * 1.1 * radialEnv * outwardProgress * sqrt(max(fade, 0.0));
    float horizon = smoothstep(0.03, 0.14, dir.y);
    vec3 horiz = vec3(delta.x, 0.0, delta.z);
    vec3 source = point + eye - horiz * (strength * horizon / max(length(horiz), 1.0));
    vec4 projected = ProjMat * (ViewRotMat * vec4(source, 1.0));
    if (projected.w <= 0.001) return vec2(0.0);
    return clamp(0.5 + 0.5 * projected.xy / projected.w - texCoord, vec2(-0.14), vec2(0.14));
}

float tnt_order_key(int k, vec3 eye, vec2 hdir) {
    if (!tnt_live(k)) return -1.0e9;
    TntBlast b = tnt_blast(k, eye);
    return dot(b.c.xz + 0.5 * b.drift, hdir);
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
    float hit = clamp(ImpactParams.x * ResolutionAndConfig.w, 0.0, 1.0);
    float winter = WinterParams.x;
    if (!busy && !anyTsunami && hit <= 0.001 && winter <= 0.001) {
        fragColor = baseColor;
        return;
    }

    vec3 eye = tnt_eye();
    float safeRayDepth = (CameraPosAndZMode.w > 0.5) ? 0.5 : 0.75;
    vec3 dir = normalize(tnt_view_position(texCoord, safeRayDepth) - eye);
    float rawDepth = texture(DepthSampler, texCoord).r;
    // Standard-Z (1.21.1 OpenGL: 0.0 = near, 1.0 = far/sky) or Reverse-Z (CameraPosAndZMode.w > 0.5).
    bool ground = tnt_is_geometry(rawDepth);
    float scene_dist = 1.0e6;
    if (ground) {
        scene_dist = length(tnt_view_position(texCoord, rawDepth) - eye);
    }

    float opaqueDepth = (busy || anyTsunami) ? texture(OpaqueDepthSampler, texCoord).r : rawDepth;
    bool hasOpaqueDepth = ImpactParams.w > 0.5;
    bool translucent = tnt_is_closer(rawDepth, opaqueDepth);
    float blastDist = translucent ? (tnt_is_geometry(opaqueDepth)
        ? length(tnt_view_position(texCoord, opaqueDepth) - eye) : 1.0e6) : scene_dist;
    float opaqueDist = tnt_is_geometry(opaqueDepth) ? length(tnt_view_position(texCoord, opaqueDepth) - eye) : 1.0e6;
    float tsunamiLimit = hasOpaqueDepth ? min(opaqueDist, 900.0) : min(scene_dist + 0.25, 900.0);
    // Iris draws the first-person hand inside its own pipeline, before this pass: the hand is already in
    // the colour and in DepthSampler, but not in the opaque depth copy. Anything this close to the eye is
    // the hand, so neither the blast nor the tsunami may be drawn over it.
    bool handPixel = CloudDrift.y > 0.5 && ground && scene_dist < 0.9;
    if (handPixel) {
        tsunamiLimit = min(tsunamiLimit, scene_dist);
        blastDist = min(blastDist, scene_dist);
    }

    vec2 offset = vec2(0.0);
    float crest = 0.0;
    vec2 haze = vec2(0.0);
    vec2 cloudOffset = vec2(0.0);
    for (int k = 0; k < 3; k++) {
        if (tnt_live(k)) {
            TntBlast b = tnt_blast(k, eye);
            vec3 bend = tnt_shock(texCoord, dir, scene_dist, ground, b, eye);
            haze += tnt_heat_haze(dir, scene_dist, b);
            if (ImpactParams.y > 0.5 && ResolutionAndConfig.w > 0.0001 && !ground) {
                cloudOffset += packCloudOffset(dir, eye, b) * ResolutionAndConfig.w;
            }
            offset += bend.xy;
            crest += bend.z;
        }
    }

    // Some drivers clamp a NaN UV to an edge texel, which turns the whole frame one dark colour.
    if (any(isnan(offset)) || any(isinf(offset))) offset = vec2(0.0);
    if (any(isnan(haze)) || any(isinf(haze))) haze = vec2(0.0);
    if (any(isnan(cloudOffset)) || any(isinf(cloudOffset))) cloudOffset = vec2(0.0);
    if (isnan(crest) || isinf(crest)) crest = 0.0;

    vec3 colour = baseColor.rgb;
    vec2 heated_uv = texCoord - haze - (texCoord - 0.5) * (0.024 * hit);
    if (dot(cloudOffset, cloudOffset) > 1e-12) {
        vec2 sampleUV = heated_uv + cloudOffset;
        if (skyFootprint(texCoord) && skyFootprint(sampleUV)) heated_uv = sampleUV;
    }
    if (crest > 0.001) {
        vec2 lo = vec2(0.001);
        vec2 hi = vec2(0.999);
        float red = texture(InSampler, clamp(heated_uv - offset * 0.82, lo, hi)).r;
        float green = texture(InSampler, clamp(heated_uv - offset, lo, hi)).g;
        float blue = texture(InSampler, clamp(heated_uv - offset * 1.18, lo, hi)).b;
        colour = vec3(red, green, blue) + vec3(0.92, 0.96, 1.0) * (crest * 0.18);
    } else if (hit > 0.001 || dot(haze, haze) > 1e-12 || dot(cloudOffset, cloudOffset) > 1e-12) {
        colour = texture(InSampler, clamp(heated_uv, vec2(0.0), vec2(1.0))).rgb;
    }

    if (winter > 0.001) {
        // Nuclear winter, "Metro surface" look. Soot hangs as a low layered ceiling, near-black overhead with a
        // sickly rust glow along the horizon where the last light leaks in. The land is drained of colour and
        // split-toned: cold blue-grey shadows, dirty sepia lights. A brown murk in the horizon's colour swallows
        // the distance and pools in low ground, the frame darkens at the edges and a fine grain sits over it.
        // Inputs: WinterParams.x = intensity, .y = sunlight let through, .z = sky flash 0..1. The look ramps in fast (sqrt).
        float w = sqrt(winter);
        float wday = tnt_daylight();
        float lit = (0.12 + 0.88 * wday) * mix(1.0, 0.55 + 0.45 * WinterParams.y, w);
        vec3 zenith = vec3(0.040, 0.038, 0.037) * lit;
        vec3 horizonGlow = vec3(0.30, 0.215, 0.15) * lit;
        vec3 murk = vec3(0.155, 0.135, 0.115) * lit;
        float luma = dot(colour, vec3(0.2126, 0.7152, 0.0722));
        if (!ground) {
            float up = clamp(dir.y, 0.0, 1.0);
            float band = exp(-up * 5.0);
            // Layered soot: two octaves of noise on the view direction, stretched flat so it reads as decks.
            vec3 q = vec3(dir.x, dir.y * 3.0, dir.z) * 6.0;
            float layers = 0.65 * tnt_noise(q) + 0.35 * tnt_noise(q * 2.7 + 11.0);
            vec3 ceiling = mix(zenith, horizonGlow, band) * (0.72 + 0.56 * layers * (1.0 - 0.5 * band));
            vec3 sunDirW = normalize(SunDirAndDetail.xyz + vec3(0.0, 0.001, 0.0));
            float sunGlow = pow(max(dot(dir, sunDirW), 0.0), 24.0) * wday;
            colour = mix(colour, ceiling, 0.98 * w) + vec3(0.42, 0.26, 0.14) * (sunGlow * 0.10 * w * WinterParams.y);
            // WinterParams.z: dry lightning behind the soot (0..1, fed with the distant rumble). Lights the
            // underside of the decks, strongest where the noise is thin, never a bolt.
            colour += vec3(0.55, 0.50, 0.46) * (WinterParams.z * w * (0.35 + 0.65 * layers) * (0.4 + 0.6 * band));
        } else {
            vec3 desat = mix(colour, vec3(luma), 0.82 * w);
            float tt = smoothstep(0.05, 0.60, luma);
            vec3 tint = mix(vec3(0.80, 0.90, 1.06), vec3(1.07, 1.00, 0.84), tt);
            vec3 g = desat * mix(vec3(1.0), tint, w) * (1.0 - 0.55 * w);
            g = max(g - 0.012 * w, 0.0) * (1.0 + 0.012 * w);
            float fogAmt = (1.0 - exp(-scene_dist / mix(700.0, 26.0, w))) * w;
            // Ground-hugging layer: points below eye height gather extra murk, deepest a dozen blocks down.
            float below = clamp((-dir.y * scene_dist - 2.0) / 12.0, 0.0, 1.0);
            fogAmt = clamp(fogAmt + 0.25 * w * below * (1.0 - fogAmt), 0.0, 1.0);
            colour = mix(g, murk, fogAmt * 0.95);
        }
        vec2 vig = (texCoord - 0.5) * 2.0;
        colour *= 1.0 - 0.35 * w * clamp(dot(vig, vig) * 0.5, 0.0, 1.0);
        float grain = fract(sin(dot(gl_FragCoord.xy + CloudDrift.w * 17.0, vec2(12.9898, 78.233))) * 43758.5453);
        colour = max(colour + (grain - 0.5) * 0.035 * w, 0.0);
    }

    float flash = 0.0;
    float afterimage = 0.0;
    float flashCfg = ResolutionAndConfig.z;
    // Claude M17: interleaved gradient noise shifted by a golden-ratio step every frame, so the remaining
    // banding of the marches dissolves into fine grain instead of a fixed dither pattern.
    float jitter = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))
        + CloudDrift.w * 0.61803398875);

    // The tsunami is marched first so the blast can be clipped against it: whatever part of the mushroom,
    // dust or ring is nearer than the water surface is drawn over the wave, the rest stays hidden behind it.
    vec4 tsunami = vec4(0.0);
    float tsunamiT = 1.0e9;
    if (anyTsunami) {
        tsunami = tnt_tsunami_march(dir, tsunamiLimit, eye, jitter, tsunamiT);
        colour = colour * (1.0 - tsunami.a) + tsunami.rgb;
    }
    float blastLimit = (tsunami.a > 0.5) ? min(blastDist, tsunamiT) : blastDist;

    // Each blast is composited "over" the ones before it, so draw them back to front for this pixel: the
    // key is how far along the view ray (horizontally) the blast's column sits. In slot order a cloud behind
    // could paint over the smoke of a nearer one.
    vec2 hdir = dir.xz / max(length(dir.xz), 1.0e-4);
    float key0 = tnt_order_key(0, eye, hdir);
    float key1 = tnt_order_key(1, eye, hdir);
    float key2 = tnt_order_key(2, eye, hdir);
    int s0 = 0;
    int s1 = 1;
    int s2 = 2;
    if (key1 > key0) { int t = s0; s0 = s1; s1 = t; float f = key0; key0 = key1; key1 = f; }
    if (key2 > key1) { int t = s1; s1 = s2; s2 = t; float f = key1; key1 = key2; key2 = f; }
    if (key1 > key0) { int t = s0; s0 = s1; s1 = t; }

    // Which clouds overlap another one on this ray: those are marched together, once, at the nearest of them.
    vec2 span[3];
    bool hit3[3];
    for (int k = 0; k < 3; k++) {
        hit3[k] = false;
        span[k] = vec2(0.0);
        if (tnt_live(k)) {
            TntBlast b = tnt_blast(k, eye);
            float a0;
            float a1;
            float r;
            hit3[k] = tnt_cloud_span(dir, blastLimit, b, tnt_cloud(b), a0, a1, r);
            span[k] = vec2(a0, a1);
        }
    }
    // Blasts close enough for their dust, rings or clouds to meet form one group: drawn together, once, at the
    // nearest of them, with no order between them (an order flips where both are equally far: a hard seam).
    bvec3 joint = bvec3(false);
    bool cloudsMeet = false;
    for (int k = 0; k < 3; k++) {
        for (int j = 0; j < 3; j++) {
            if (j == k || !tnt_live(k) || !tnt_live(j)) continue;
            TntBlast bk = tnt_blast(k, eye);
            TntBlast bj = tnt_blast(j, eye);
            if (length(bk.c.xz - bj.c.xz) < 4.5 * (bk.s + bj.s)) {
                joint[k] = true;
            }
            if (hit3[k] && hit3[j] && span[k].x < span[j].y && span[j].x < span[k].y) {
                cloudsMeet = true;
            }
        }
    }
    int jointLeft = int(joint.x) + int(joint.y) + int(joint.z);
    vec3 backRgb = vec3(0.0);
    float backSum = 0.0;
    float backKeep = 1.0;
    vec3 frontRgb = vec3(0.0);
    float frontSum = 0.0;
    float frontKeep = 1.0;

    for (int i = 0; i < 3; i++) {
        int k = (i == 0) ? s0 : ((i == 1) ? s1 : s2);
        if (tnt_live(k)) {
            TntBlast b = tnt_blast(k, eye);
            TntCloud cl = tnt_cloud(b);
            vec3 fire = b.c + vec3(0.0, cl.yc, 0.0);
            float fireScale = mix(1.0, 1.5, b.thermobaric);
            float fireDur = mix(1.0, 1.5, b.thermobaric);
            float glow = exp(-b.t / (0.78 * fireDur));

            if (ground) {
                vec3 to_fire = dir * scene_dist - fire;
                float d2 = dot(to_fire, to_fire);
                // Near term lights the crater; the wide term washes the landscape a few blast sizes out.
                float l = glow * (1.75 * b.s * b.s / (b.s * b.s + d2) + 0.35 * 9.0 * b.s * b.s / (9.0 * b.s * b.s + d2));
                colour = colour * (vec3(1.0) + vec3(1.6, 0.9, 0.35) * l)
                    + vec3(1.0, 0.5, 0.15) * (l * 0.06);
            }
            if (flashCfg > 0.0001) {
                float far = length(b.c) / (b.s * 15.0);
                float intensity = b.flashVisibility * flashCfg / (1.0 + far * far);
                flash = max(flash, intensity * (0.95 * exp(-b.t / 0.11) + 0.18 * exp(-b.t / 0.28)));
                afterimage = max(afterimage, intensity * smoothstep(0.04, 0.36, b.age) * exp(-b.age / 1.30));
            }

            vec3 beforeBlast = colour;
            float vapor = tnt_vapor(dir, blastLimit, b);
            colour = mix(colour, vec3(0.92, 0.96, 1.0), vapor);
            vec4 dust = (b.grounded > 0.5) ? tnt_dust(dir, blastLimit, b, jitter) : vec4(0.0);
            vec4 ring_far = tnt_ring(dir, blastLimit, b, jitter, false);
            vec4 ring_near = tnt_ring(dir, blastLimit, b, jitter, true);
            float cloudHitT = 1.0e9;
            if (!joint[k]) {
                colour = colour * (1.0 - dust.a) + dust.rgb;
                colour = colour * (1.0 - ring_far.a) + ring_far.rgb;
                vec4 cloud = tnt_march(dir, blastLimit, b, jitter, cloudHitT);
                colour = colour * (1.0 - cloud.a) + cloud.rgb;
                colour = colour * (1.0 - ring_near.a) + ring_near.rgb;
            } else {
                // Blasts that overlap on this ray share their dust and rings too, blended without an order
                // (average colour, combined coverage), so nothing flips where the two are equally far.
                backRgb += dust.rgb + ring_far.rgb;
                backSum += dust.a + ring_far.a;
                backKeep *= (1.0 - dust.a) * (1.0 - ring_far.a);
                frontRgb += ring_near.rgb;
                frontSum += ring_near.a;
                frontKeep *= 1.0 - ring_near.a;
                if (--jointLeft == 0) {
                    colour = colour * backKeep + backRgb * ((1.0 - backKeep) / max(backSum, 1.0e-4));
                    if (cloudsMeet) {
                        vec4 cloud = tnt_march_joint(dir, blastLimit, eye, joint, jitter, cloudHitT);
                        colour = colour * (1.0 - cloud.a) + cloud.rgb;
                    } else {
                        for (int n = 0; n < 3; n++) {
                            int m = (n == 0) ? s0 : ((n == 1) ? s1 : s2);
                            if (joint[m] && hit3[m]) {
                                float mHitT;
                                vec4 cloud = tnt_march(dir, blastLimit, tnt_blast(m, eye), jitter, mHitT);
                                cloudHitT = min(cloudHitT, mHitT);
                                colour = colour * (1.0 - cloud.a) + cloud.rgb;
                            }
                        }
                    }
                    colour = colour * frontKeep + frontRgb * ((1.0 - frontKeep) / max(frontSum, 1.0e-4));
                }
            }

            float along = dot(fire, dir);
            if (along > 0.0) {
                float nearD = length(fire - dir * min(along, blastLimit));
                float r = cl.rc * 1.1 * fireScale;
                float halo = glow * (1.0 - exp(-b.t / 0.03)) * 0.5 / (1.0 + nearD * nearD / (r * r));
                colour += vec3(1.0, 0.55, 0.18) * (halo * halo * 1.6 + halo * 0.1);
            }
            // Lens glare around the fireball direction, dimmed when the blast is out of sight.
            float off = 1.0 - dot(fire, dir) / max(length(fire), 0.001);
            colour += vec3(1.0, 0.6, 0.25) * (glow * b.flashVisibility * 0.22 / (1.0 + off * 600.0));
            float blastFrontDist = min(length(b.c), cloudHitT);
            if (translucent && blastFrontDist > scene_dist) {
                // Retain the window colour already composited by the world renderer, without letting
                // vanilla clouds behind the near face of a tall mushroom cap bleed in front of it.
                vec3 transmission = mix(vec3(0.55), clamp(baseColor.rgb, 0.0, 1.0), 0.45);
                colour = beforeBlast + (colour - beforeBlast) * transmission;
            }
        }
    }

    if (flashCfg > 0.0001 && (flash > 0.0001 || afterimage > 0.0001)) {
        float gain = exp2(2.55 * flash - min(afterimage, 1.0) * 1.30);
        vec3 exposedLinear = tnt_decode(colour) * gain + vec3(1.0, 0.94, 0.84) * (flash * 0.95);
        colour = clamp(tnt_encode(exposedLinear), vec3(0.0), vec3(1.0));
    }
    if (hit > 0.001) {
        float edge = smoothstep(0.18, 0.68, length(texCoord - 0.5));
        float luminance = dot(colour, vec3(0.2126, 0.7152, 0.0722));
        colour = mix(colour, vec3(luminance), hit * 0.48) * (1.0 - 0.38 * edge * hit);
    }
    // Last line of defence: a NaN here shows as black on many GPUs, so fall back to the untouched frame.
    if (any(isnan(colour)) || any(isinf(colour))) colour = baseColor.rgb;
    fragColor = vec4(colour, 1.0);
}
