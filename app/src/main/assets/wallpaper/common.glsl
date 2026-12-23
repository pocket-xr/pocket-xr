// Pocket XR wallpaper scenes: shared code (GLSL ES 3.00). Pocket XR's own, GPL-3.0 like the app.
//
// Each scene file gives four functions, drawn in four passes (WallpaperGl):
//   vec4 bakeRidges(float az) once, into an 8192 x 1 strip: up to four skylines, elevations in radians.
//   vec4 bakeSky(vec3 d)      once, into a picture round the sphere: what stays still (mountains, the Milky Way).
//   vec4 bakeLiving(vec3 d, float t) again and again, a few rows a frame, into the living layer: what is too heavy to work
//                             out for every pixel of every frame (clouds and aurora marched through as real volumes). Two
//                             finished pictures of it, a few seconds apart, are always on the GPU; the live pass moves
//                             each along with the wind and fades from one to the next, so it flows without a step.
//   vec3 live(vec3 d, float pix) every frame, at the glasses' own pixels: skylines cut sharp, water, stars, sparks.
// d is a unit direction: x right, y up, z back (ahead is -z). pix is a glasses pixel's size, radians.
// Colours are linear light; main_live.glsl turns them into what the panel wants (tone, below), then the brightness.
// uEye is where this eye is, metres from the middle of the scene: things that are near (water, ground, sparks) use it, so
// each eye sees them from its own place and they have real depth. Nothing is nearer than the windows usually are.

precision highp float;
precision highp int;
precision highp sampler3D;
precision highp sampler2DArray;

uniform float uTime;        // seconds, looping every LOOP (0 when Motion is off)
uniform sampler2D uSky;     // bakeSky's picture
uniform sampler2D uRidges;  // bakeRidges' strip
uniform sampler3D uNoise;   // value noise, 64 a side, wrapping (WallpaperGl.noiseTexture)
uniform sampler2DArray uLiving; // bakeLiving's pictures
uniform vec4 uLive;         // the two shown (layers), how far from the first to the second (0 to 1), seconds between them
uniform vec3 uEye;          // this eye's place, metres

const float PI = 3.14159265;
const float TAU = 6.2831853;
// Time loops so it never grows past float precision. Moving noise moves a whole number of its 64 lattice cells a loop,
// and waves a whole number of turns a loop, so nothing jumps where it starts again.
const float LOOP = 4096.0;
// A speed of n noise cells a loop, in cells a second.
float cellsPerLoop(float n) { return n / LOOP; }
float turnsPerLoop(float n) { return n * TAU / LOOP; }

// ---- hash and noise: the same lattice in the hash (bake) and the texture (live) ----

uint hash3u(ivec3 p) {
  uint h = uint(p.x) * 374761393u + uint(p.y) * 668265263u + uint(p.z) * 1274126177u;
  h = (h ^ (h >> 13u)) * 1274126177u;
  h ^= h >> 16u;
  return h;
}
float hash(vec3 p) { return float(hash3u(ivec3(floor(p))) & 0xFFFFFFu) / 16777216.0; }
float hashW(vec3 p) { return hash(mod(floor(p), 64.0)); }

// Smooth value noise from the hash: for the bakes.
float noiseH(vec3 p) {
  vec3 i = floor(p);
  vec3 f = p - i;
  vec3 u = f * f * (3.0 - 2.0 * f);
  return mix(mix(mix(hashW(i), hashW(i + vec3(1, 0, 0)), u.x), mix(hashW(i + vec3(0, 1, 0)), hashW(i + vec3(1, 1, 0)), u.x), u.y),
             mix(mix(hashW(i + vec3(0, 0, 1)), hashW(i + vec3(1, 0, 1)), u.x), mix(hashW(i + vec3(0, 1, 1)), hashW(i + vec3(1, 1, 1)), u.x), u.y), u.z);
}
// The same noise in one texture read: the lattice values in the texture, the smooth step done on the coordinate.
float noiseT(vec3 p) {
  vec3 i = floor(p);
  vec3 f = p - i;
  vec3 u = f * f * (3.0 - 2.0 * f);
  return textureLod(uNoise, (i + u + 0.5) / 64.0, 0.0).r;
}
float fbmH(vec3 p, int oct) {
  float s = 0.0, a = 0.5, n = 0.0, f = 1.0;
  for (int k = 0; k < 10; k++) { if (k >= oct) break; s += a * noiseH(p * f); n += a; a *= 0.5; f *= 2.03; }
  return s / n;
}
float fbmT(vec3 p, int oct) {
  float s = 0.0, a = 0.5, n = 0.0, f = 1.0;
  for (int k = 0; k < 6; k++) { if (k >= oct) break; s += a * noiseT(p * f); n += a; a *= 0.5; f *= 2.03; }
  return s / n;
}
// Ridged noise: sharp crests, for mountains.
float ridgedH(vec3 p, int oct) {
  float s = 0.0, a = 0.5, n = 0.0, f = 1.0;
  for (int k = 0; k < 10; k++) { if (k >= oct) break; float v = 1.0 - abs(2.0 * noiseH(p * f) - 1.0); s += a * v * v; n += a; a *= 0.5; f *= 2.07; }
  return s / n;
}

// ---- small helpers ----

float sm(float a, float b, float v) { return smoothstep(a, b, v); }
float azOf(vec3 d) { return atan(d.x, -d.z); }
vec3 dirOf(float az, float el) { float c = cos(el); return vec3(sin(az) * c, sin(el), -cos(az) * c); }
// A point on the horizon circle, for noise that wraps round without a seam.
vec3 ring(float az, float scale, float z) { return vec3(cos(az) * scale, sin(az) * scale, z); }
float dotn(vec3 d, vec3 a) { return dot(d, normalize(a)); }

// Both pictures round the sphere spend their rows where you look: about three times as many a degree at the horizon as
// a plain one. Elevation (radians) to v and back.
const float V_NEAR = 0.3;
float vOf(float el) {
  float s = min(abs(el) / (PI * 0.5), 1.0);
  float x = (sqrt(V_NEAR * V_NEAR + 4.0 * (1.0 - V_NEAR) * s) - V_NEAR) / (2.0 * (1.0 - V_NEAR));
  return 0.5 + 0.5 * sign(el) * x;
}
float elOf(float v) {
  float x = abs(v * 2.0 - 1.0);
  return sign(v - 0.5) * PI * 0.5 * (V_NEAR * x + (1.0 - V_NEAR) * x * x);
}
vec2 uvOf(vec3 d) { return vec2(azOf(d) / TAU + 0.5, vOf(asin(clamp(d.y, -1.0, 1.0)))); }

// The still picture toward d, and the skylines at azimuth az.
vec4 sky(vec3 d) { return textureLod(uSky, uvOf(d), 0.0); }
// The clear sky toward d where the still picture holds the mountain a little past its edge (underSkyline): taken from just
// above that strip, so no line of another colour runs along the skyline.
vec4 skyOver(vec3 d, float az, float ridge) {
  float el = asin(clamp(d.y, -1.0, 1.0));
  return textureLod(uSky, vec2(az / TAU + 0.5, vOf(max(el, ridge + 0.021))), 0.0);
}
vec4 ridges(float az) { return textureLod(uRidges, vec2(az / TAU + 0.5, 0.5), 0.0); }

// The living layer toward d, its two pictures faded one into the other.
vec4 living(vec3 d) {
  vec2 uv = uvOf(d);
  return mix(textureLod(uLiving, vec3(uv, uLive.x), 0.0), textureLod(uLiving, vec3(uv, uLive.y), 0.0), uLive.z);
}
// The same for a sheet of cloud `height` above you moving with `wind` (heights a second): each picture is looked up where
// that piece of sheet was when it was made, so clouds glide between the pictures instead of fading from place to place.
vec4 livingWind(vec3 d, vec2 wind) {
  float up = sign(d.y) / max(abs(d.y), 0.02);
  vec2 p = d.xz * abs(up);
  vec2 a = p - wind * uLive.z * uLive.w;
  vec2 b = p + wind * (1.0 - uLive.z) * uLive.w;
  float y = d.y * abs(up);
  return mix(textureLod(uLiving, vec3(uvOf(normalize(vec3(a.x, y, a.y))), uLive.x), 0.0),
             textureLod(uLiving, vec3(uvOf(normalize(vec3(b.x, y, b.y))), uLive.y), 0.0), uLive.z);
}

// The ground below you, seen as a real plane: the point toward d (looking down, d.y < 0) on ground h metres below the
// eye. Noise laid on it shrinks toward the horizon as real ground does, instead of a grid of patches on the sphere.
vec2 groundAt(vec3 d, float h) { return d.xz * (h / max(-d.y, 0.002)); }
// Ground texture, 0 to 1, a cell `cell` metres across: octaves turned against each other (no grid), each faded to its
// mean where one of the glasses' pixels covers more ground than its cells (no shimmer near the horizon).
float groundTex(vec3 d, float h, float cell, float pix, int oct) {
  vec2 g = groundAt(d, h) / cell;
  float foot = pix * h / max(d.y * d.y, 4e-6) / cell;   // ground under one pixel, in cells
  float s = 0.0, a = 0.5, n = 0.0, f = 1.0;
  mat2 turn = mat2(0.8, -0.6, 0.6, 0.8);
  for (int k = 0; k < 6; k++) {
    if (k >= oct) break;
    float w = 1.0 - sm(0.25, 0.9, foot * f);
    s += a * mix(0.5, noiseT(vec3(g, 3.7 * float(k))), w);
    n += a;
    g = turn * g * 2.03;
    f *= 2.03;
    a *= 0.5;
  }
  return s / n;
}

// How much of a point at height y a skyline at edge covers: 1 below, 0 above, over about a pixel.
float below(float y, float edge, float pix) { float w = max(pix * 0.6, 1e-5); return 1.0 - smoothstep(-w, w, y - edge); }

// Stars at the glasses' own pixels: one candidate star in each cell of a grid `density` cells to a radian, `fill` of
// them lit. A star is about a pixel wide; seen with bigger pixels (a phone preview) its light spreads and dims.
vec3 stars(vec3 d, float density, float fill, float gain, float pix, float twinkle) {
  vec3 c = floor(d * density);
  float h = hash(c + vec3(17.0));
  if (h >= fill) return vec3(0.0);
  vec3 sd = normalize(c + 0.25 + 0.5 * vec3(hash(c + vec3(101, 0, 0)), hash(c + vec3(0, 211, 0)), hash(c + vec3(0, 0, 307))));
  vec3 off = d - sd;
  float r = min(max(pix * 0.7, 0.00035), 0.2 / density);
  float b = pow(1.0 - h / fill, 3.0) * 0.9 + 0.1;
  b *= gain * clamp(0.0005 * 0.0005 / (r * r), 0.25, 1.0);
  float t = hash(c + vec3(9.0));
  b *= 1.0 + twinkle * sin(uTime * (1.0 + 2.0 * hash(c + vec3(5.0))) + TAU * t);
  vec3 col = t < 0.25 ? vec3(1.0, 0.8, 0.62) : (t < 0.55 ? vec3(0.72, 0.84, 1.0) : vec3(1.0, 0.97, 0.94));
  return col * b * exp(-dot(off, off) / (r * r));
}

// Sparks with real depth: glowing motes on a shell `r` metres round you (dust, snow, fireflies), one candidate in each cell,
// `fill` of them lit, `size` metres across. Worked from this eye's place, so each eye sees them at their distance.
// `drift` moves them, metres a second; `pulse` makes them breathe on and off.
vec3 sparkAt(vec3 d, float r) { return normalize(uEye + d * (r - dot(d, uEye))); }
float sparks(vec3 d, float r, float cells, float fill, float size, vec3 drift, float pulse, float pix) {
  vec3 q = sparkAt(d, r) * cells + drift * uTime * cells / r;
  vec3 c = floor(q);
  float h = hash(mod(c, 512.0) + vec3(17.0 + r));
  if (h >= fill) return 0.0;
  vec3 at = 0.3 + 0.4 * vec3(hash(c + vec3(101, 0, 0)), hash(c + vec3(0, 211, 0)), hash(c + vec3(0, 0, 307)));
  float w = max(size / r, pix * 0.8) * cells;
  vec3 o = q - c - at;
  float shell = 1.0 - sm(0.2, 0.3, abs(dot(o, sparkAt(d, r))));   // only cells the shell passes through, faded in depth
  o -= d * dot(o, d);
  float lit = 1.0 - pulse + pulse * pow(0.5 + 0.5 * sin(uTime * (0.35 + 0.5 * hash(c + vec3(5.0))) + TAU * h / fill), 3.0);
  float shrink = min(size / (r * pix * 0.8), 1.0);
  return exp(-dot(o, o) / (w * w)) * lit * shell * shrink * shrink;
}

// Ripples: how steeply a water surface at p (metres) leans, from `oct` octaves of moving noise, the first `cell` metres
// across, each left out where one pixel covers more water than its waves (foot, metres), so far water never shimmers.
vec2 ripple(vec2 p, float cell, float foot, float speed, int oct) {
  vec2 s = vec2(0.0);
  float f = 1.0 / cell, a = 1.0;
  mat2 turn = mat2(0.8, -0.6, 0.6, 0.8);
  vec2 q = p;
  for (int k = 0; k < 6; k++) {
    if (k >= oct) break;
    float w = 1.0 - sm(0.2, 0.8, foot * f);
    if (w <= 0.0) break;
    vec3 n = vec3(q * f, uTime * cellsPerLoop(64.0 * floor(speed * LOOP * sqrt(f) / 64.0)) + 7.3 * float(k));
    s += a * w * vec2(noiseT(n) - 0.5, noiseT(n + vec3(23.7, 11.3, 31.1)) - 0.5);
    q = turn * q;
    f *= 1.9;
    a *= 0.72;
  }
  return s;
}

// Open water: how steeply it leans at p (metres). Waves from `longest` metres down to a hand's width, fanned out about
// the wind, crests sharper than troughs, each bending the next as real ones do; each left out where one pixel covers more
// water than it is long, and what is left out returned in lost (its steepness, for a wider glitter).
vec2 waves(vec2 p, float longest, float steep, float foot, out float lost) {
  vec2 s = vec2(0.0);
  float k = TAU / longest, a = steep, turn = 0.35;
  lost = 0.0;
  p += (noiseT(vec3(p * 0.021, 3.0)) - 0.5) * longest * 0.8;    // so crests are never ruler straight
  for (int i = 0; i < 13; i++) {
    float w = 1.0 - sm(0.12, 0.5, foot * k / TAU);
    lost += a * a * (1.0 - w * w);
    if (w > 0.0) {
      vec2 dir = vec2(sin(turn), -cos(turn));
      float x = dot(dir, p) * k + uTime * turnsPerLoop(floor(sqrt(9.81 * k) * LOOP / TAU * 0.8)) + float(i) * 1.7;
      float lift = exp(sin(x) - 1.0), lean = lift * cos(x);
      s += dir * lean * a * w;
      p += dir * lean / k * 0.35;
    }
    k *= 1.42;
    a *= 0.88;
    turn += 2.4 * (hash(vec3(float(i), 4.0, 2.0)) - 0.5) + (i % 2 == 0 ? 0.5 : -0.5);
  }
  return s;
}

// ---- volumes, for bakeLiving ----

// Billowy noise: rounded lumps with creases between them, as cumulus has.
float billow(vec3 p, int oct) {
  float s = 0.0, a = 0.5, n = 0.0;
  for (int k = 0; k < 6; k++) { if (k >= oct) break; s += a * abs(2.0 * noiseT(p) - 1.0); n += a; a *= 0.5; p = p.zxy * 2.03 + 5.1; }
  return s / n;
}
// How much light a cloud scatters toward you: strongly forward (the silver lining), a little back.
float phase(float c) {
  float f = 0.2 / pow(1.64 - 1.6 * c, 1.5) , b = 0.75 / pow(1.09 + 0.6 * c, 1.5) * 0.3;
  return f + b;
}

// A layer of cloud, set by each scene (kilometres; heights from your eyes, so below you is negative).
struct Clouds {
  float base, top;  // the layer
  float cover;      // 0 clear to 1 overcast; over 1, a sea of cloud seen from above, heaped into towers and hollows
  float size;       // how many big clouds a kilometre
  vec2 wind;        // kilometres a second
  vec3 sun;         // where its light comes from
  vec3 light;       // that light
  vec3 above;       // the sky's light on its tops
  vec3 under;       // the light on its undersides
  vec3 haze;        // what far cloud fades into
  float clear;      // how far you can see before it has
};
// How thick the cloud is at p: big shapes from slow noise, flat below and heaped above, their edges eaten into billows.
float cloudAt(Clouds c, vec3 p, float t, bool fine) {
  float h = (p.y - c.base) / (c.top - c.base);
  if (h <= 0.0 || h >= 1.0) return 0.0;
  vec3 q = vec3(p.x + c.wind.x * t, p.y, p.z + c.wind.y * t) * c.size;
  float grow = t * cellsPerLoop(128.0);
  if (c.cover > 1.0) {
    // Three sizes of heap, and never as high as the layer: cut off there they would be flat slabs.
    float swell = noiseT(vec3(q.xz * 0.42, 15.0 + grow)) * 0.44 + noiseT(vec3(q.xz * 1.15 + 9.0, 19.0 + grow)) * 0.34 + noiseT(vec3(q.xz * 2.6 + 4.0, 25.0 + grow)) * 0.22;
    float top = 0.14 + 0.78 * sm(0.28, 0.80, swell);
    if (h > top + 0.02) return 0.0;
    float lumps = billow(vec3(q.x, q.y * 0.8, q.z) * 1.9 + vec3(0.0, grow * 2.0, 0.0), fine ? 5 : 2);
    return clamp((top - h - (0.55 - 1.1 * lumps) * 0.55 * sm(0.05, 0.4, top)) * 7.0, 0.0, 1.0);
  }
  float big = noiseT(vec3(q.xz * 0.5, 5.0 + grow)) * 0.6 + noiseT(vec3(q.xz * 1.27 + 9.0, 9.0 + grow)) * 0.4;
  float heap = sm(0.0, 0.12, h) * (1.0 - sm(0.25, 1.0, h) * 0.9);
  float s = big - (1.0 - c.cover) + (heap - 0.85) * 0.42;
  if (s <= -0.02) return 0.0;
  s -= billow(q * 2.3 + vec3(0.0, grow * 2.0, 0.0), fine ? 4 : 2) * 0.24;
  if (fine) s -= (noiseT(q * 27.0) - 0.5) * 0.03;
  return clamp(s * 5.0, 0.0, 1.0);
}
// The cloud toward d as far as `limit` kilometres: its light (already dimmed by its own cover) and, in alpha, the cover.
vec4 cloudsToward(Clouds c, vec3 d, float t, float limit) {
  float inv = 1.0 / (abs(d.y) < 1e-4 ? 1e-4 : d.y);
  float a = c.base * inv, b = c.top * inv;
  float t0 = max(min(a, b), 0.0), t1 = min(max(a, b), min(limit, c.clear * 3.0));
  if (t1 <= t0) return vec4(0.0);
  const int N = 72;
  float jump = (t1 - t0) / float(N);
  float at = t0 + jump * hash(vec3(gl_FragCoord.xy, 7.0));
  float through = 1.0, ph = phase(dot(d, c.sun));
  vec3 o = vec3(0.0);
  float thick = 14.0 * c.size;
  for (int i = 0; i < N; i++) {
    vec3 p = d * at;
    float dens = cloudAt(c, p, t, true);
    if (dens > 0.0) {
      // The sun's light through the cloud between: a few steps toward it, wider and wider.
      float deep = 0.0, s = 0.10 / c.size;
      for (int k = 0; k < 5; k++) { deep += cloudAt(c, p + c.sun * s, t, false) * s; s *= 1.7; }
      deep *= thick;
      // Light bounced about inside reaches deeper than light straight through.
      float sun = exp(-deep) * ph + exp(-deep * 0.25) * 0.22 * (0.4 + 0.6 * ph);
      float h = clamp((p.y - c.base) / (c.top - c.base), 0.0, 1.0);
      vec3 col = c.light * sun * (1.0 - 0.6 * exp(-dens * 5.0)) + mix(c.under, c.above, h);
      col = mix(col, c.haze, 1.0 - exp(-at / c.clear));
      float hold = exp(-dens * thick * jump);
      o += through * (1.0 - hold) * col;
      through *= hold;
      if (through < 0.01) break;
    }
    at += jump;
  }
  return vec4(o, 1.0 - through);
}

// ---- mountains, for bakeRidges and bakeSky: a real height field, marched ----

// Height of eroded mountains at p (kilometres): ridges whose finer detail is held back on steep slopes, so faces stay
// broad and crests stay sharp, as water leaves them. oct as fine as the pass needs.
float mountains(vec2 p, int oct) {
  float a = 0.5, s = 0.0, damp = 1.0;
  mat2 turn = mat2(0.8, -0.6, 0.6, 0.8);
  for (int k = 0; k < 11; k++) {
    if (k >= oct) break;
    float n = 1.0 - abs(2.0 * noiseH(vec3(p, 1.7 * float(k) + 0.5)) - 1.0);
    n *= n;
    s += a * n * damp;
    damp = clamp(n * 1.6, 0.0, 1.0) * mix(1.0, damp, 0.4);
    p = turn * p * 2.03 + 17.3;
    a *= 0.48;
  }
  return s;
}

// ---- light to panel ----

// Linear light to the panel: highlights roll off instead of clipping, then the sRGB curve. The least light a covered area
// has keeps the real room from showing through dark parts (black is see-through).
vec3 tone(vec3 x) {
  x = max(x, 0.0) + 0.0016;
  x = (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14);
  return pow(clamp(x, 0.0, 1.0), vec3(1.0 / 2.2));
}

// A range of mountains round you: set by each scene before use (kilometres).
struct Land {
  vec2 seed;      // which part of the endless range
  float amp;      // how high
  float freq;     // how many a kilometre
  float near;     // flat to here
  float full;     // full height from here
  float far;      // gone past here
  float eye;      // your height above the flat
};
float landAt(Land l, vec2 p, int oct) {
  float r = length(p);
  return l.amp * mountains(p * l.freq + l.seed, oct) * sm(l.near, l.full, r) - r * r / 12800.0;   // and the Earth curves away
}
// The skyline at azimuth az: the highest elevation any of it reaches.
float skyline(Land l, float az) {
  vec2 dir = vec2(sin(az), -cos(az));
  float best = -1.0, r = l.near, k = pow(l.far / l.near, 1.0 / 260.0);
  for (int i = 0; i < 260; i++) {
    best = max(best, (landAt(l, dir * r, 9) - l.eye) / r);
    r *= k;
  }
  return atan(best);
}
// Where a ray toward d meets it, in kilometres along the flat; negative where it does not.
float landHit(Land l, vec3 d) {
  float flat_ = max(length(d.xz), 1e-4);
  vec2 dir = d.xz / flat_;
  float slope = d.y / flat_;
  float r = l.near, k = pow(l.far / l.near, 1.0 / 200.0), last = r;
  for (int i = 0; i < 200; i++) {
    if (landAt(l, dir * r, 7) > l.eye + slope * r) {
      float a = last, b = r;
      for (int j = 0; j < 7; j++) { float m = 0.5 * (a + b); if (landAt(l, dir * m, 9) > l.eye + slope * m) b = m; else a = m; }
      return b;
    }
    last = r;
    r *= k;
  }
  return -1.0;
}
vec3 landNormal(Land l, vec2 p, float r) {
  float e = max(r * 0.0012, 0.004);
  float h = landAt(l, p, 10);
  return normalize(vec3(h - landAt(l, p + vec2(e, 0.0), 10), e, h - landAt(l, p + vec2(0.0, e), 10)));
}
// How much of the light from `sun` reaches p past the mountains between (1 all, 0 none).
float landLight(Land l, vec2 p, vec3 sun) {
  float h = landAt(l, p, 7) + 0.01, lit = 1.0, s = 0.06;
  for (int i = 0; i < 36; i++) {
    vec3 q = vec3(p.x, h, p.y) + sun * s;
    lit = min(lit, 1.0 + (q.y - landAt(l, q.xz, 5)) / s * 14.0);
    if (lit <= 0.0 || q.y > l.amp * 1.2) break;
    s *= 1.16;
  }
  return clamp(lit, 0.0, 1.0);
}
// d brought just under the skyline when it is a little over it, so the picture runs on past the edge the live pass cuts.
vec3 underSkyline(vec3 d, float ridge) {
  float el = asin(clamp(d.y, -1.0, 1.0));
  return el > ridge - 0.0006 && el < ridge + 0.013 ? dirOf(azOf(d), ridge - 0.0006) : d;
}
