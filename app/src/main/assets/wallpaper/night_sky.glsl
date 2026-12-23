// Night sky: the Milky Way standing over a mountain lake far from any town, mist drifting on the water, fireflies along
// the shore, a shooting star now and then.

Land land() { return Land(vec2(12.6, 71.3), 1.5, 0.23, 3.2, 6.5, 50.0, 0.003); }

vec4 bakeRidges(float az) { return vec4(max(skyline(land(), az), 0.002), 0.0, 0.0, 0.0); }

// The Milky Way's plane rises ahead to the left, leans over you and sets behind; its core is low, ahead.
const vec3 MW_UP = vec3(0.7071, 0.5657, 0.4243);
const vec3 MW_CORE = vec3(-0.2747, 0.3462, -0.8970);

vec3 milkyWay(vec3 d, out float dust) {
  vec3 n = normalize(MW_UP - MW_CORE * dot(MW_UP, MW_CORE) / dot(MW_CORE, MW_CORE));
  vec3 bend = vec3(fbmH(d * 3.0, 4), fbmH(d * 3.0 + 20.0, 4), fbmH(d * 3.0 + 40.0, 4)) - 0.5;
  float lat = dot(d, n) + 0.05 * bend.x;
  float toCore = dot(d, normalize(MW_CORE));
  float core = exp(-(1.0 - toCore) * 4.5);
  float wide = 0.105 + 0.085 * core;
  float band = exp(-pow(abs(lat) / wide, 1.7));
  float clouds = fbmH(d * 9.0 + bend * 2.0 + 3.1, 8);
  float fine = fbmH(d * 46.0 + bend * 5.0, 6);
  float light = band * (0.62 + 0.55 * sm(0.30, 0.78, clouds)) * (0.30 + 2.2 * fine * fine) + 0.16 * exp(-pow(lat / (wide * 2.1), 2.0));
  // Dark lanes of dust: the great rift down the middle, and smaller ones branching off it like smoke.
  vec3 q = d * 7.0 + bend * 3.2;
  float veins = abs(2.0 * fbmH(q, 7) - 1.0);
  float smoke = fbmH(d * 17.0 + bend * 6.0 + 9.0, 7);
  float rift = exp(-pow((lat + 0.045 * bend.y + 0.03 * (smoke - 0.5) - 0.008) / (0.026 + 0.040 * core), 2.0)) * sm(-0.3, 0.75, toCore);
  float dark = clamp(rift * (0.40 + 0.75 * sm(0.3, 0.7, smoke)) + (1.0 - sm(0.01, 0.13, veins)) * band * 0.42 + sm(0.55, 0.74, smoke) * band * 0.20, 0.0, 1.0);
  light *= 1.0 - 0.90 * dark;
  dust = light * (0.5 + core);
  vec3 warm = vec3(1.0, 0.70, 0.46), cool = vec3(0.36, 0.52, 1.0), rose = vec3(0.86, 0.46, 0.86);
  vec3 tint = mix(mix(cool, rose, sm(0.42, 0.68, fbmH(d * 4.0 + 7.0, 4)) * 0.6), warm, clamp(core * 1.1 - 0.22, 0.0, 0.85));
  vec3 o = tint * light * (0.20 + 0.60 * core);
  o += vec3(0.16, 0.085, 0.045) * core * band * 0.35 * (1.0 - 0.7 * dark);
  // Glowing hydrogen: a few small rose clouds along the band.
  float gas = sm(0.66, 0.86, fbmH(d * 11.0 + 60.0, 5)) * band;
  return o + vec3(0.34, 0.045, 0.10) * gas * 0.55;
}

// The sky and, below the skyline, the mountains; in alpha the Milky Way's light, for its star dust.
vec4 bakeSky(vec3 d) {
  Land l = land();
  float ridge = texture(uRidges, vec2(azOf(d) / TAU + 0.5, 0.5)).r;
  if (d.y < -0.01) return vec4(0.0);
  if (d.y > sin(ridge) + 0.012) {
    float y = max(d.y, 0.0), mw;
    vec3 o = mix(vec3(0.0075, 0.016, 0.026), vec3(0.0022, 0.0042, 0.012), sm(0.0, 0.6, y));
    o += vec3(0.008, 0.017, 0.007) * exp(-pow((y - 0.13) / 0.09, 2.0)) * (0.6 + 0.8 * fbmH(vec3(d.xz * 3.0, y * 9.0), 4));
    vec3 m = milkyWay(d, mw);
    return vec4(o + m * sm(0.0, 0.25, y) * 0.46, mw * sm(0.0, 0.25, y));
  }
  d = underSkyline(vec3(d.x, max(d.y, 0.0), d.z), ridge);
  float r = landHit(l, d);
  if (r < 0.0) return vec4(0.006, 0.013, 0.020, 0.0);
  vec2 p = normalize(d.xz) * r;
  vec3 n = landNormal(l, p, r);
  float h = landAt(l, p, 7);
  float grit = fbmH(vec3(p * 30.0, h * 30.0), 5);
  float snow = sm(0.52, 0.72, n.y + (grit - 0.5) * 0.4) * sm(0.25, 0.7, h);
  vec3 albedo = mix(vec3(0.07, 0.08, 0.09) * (0.5 + grit), vec3(0.40, 0.46, 0.55), snow);
  vec3 light = vec3(0.020, 0.019, 0.022) * max(dot(n, normalize(vec3(-0.3, 0.5, 0.8))), 0.0) + vec3(0.010, 0.017, 0.030) * (0.5 + 0.5 * n.y);
  vec3 c = albedo * light;
  float haze = 1.0 - exp(-r / 34.0 - 0.5 * exp(-max(h, 0.0) / 0.12) * r / 9.0);
  return vec4(mix(c, vec3(0.0075, 0.016, 0.024), haze), 0.0);
}

// Mist on the lake: low banks drifting, thin enough to see the far shore through; from a few metres above the water.
vec4 bakeLiving(vec3 d, float t) {
  if (abs(d.y) > 0.16) return vec4(0.0);
  vec2 f = normalize(d.xz);
  float o = 0.0;
  for (int i = 0; i < 7; i++) {
    float r = 0.12 * pow(1.62, float(i));                      // kilometres
    vec2 p = f * r + vec2(t * cellsPerLoop(128.0) * 0.12, 0.0);
    float y = d.y * r;
    float n = fbmT(vec3(p * 6.0 / (1.0 + r), t * cellsPerLoop(64.0) + float(i) * 3.0), 5);
    float top = 0.004 + 0.030 * sm(0.42, 0.75, n) * (0.5 + r * 0.5);
    float bank = sm(0.40, 0.66, n) * exp(-max(y, 0.0) / top) * exp(min(y, 0.0) / 0.006);
    o += (1.0 - o) * bank * 0.34;
  }
  return vec4(vec3(0.020, 0.032, 0.046) * o, o * 0.8);
}

// A shooting star every 23 seconds or so, somewhere ahead and up, for less than a second.
vec3 meteor(vec3 d, float pix) {
  if (uTime <= 0.0) return vec3(0.0);
  float period = 23.0;
  float k = floor(uTime / period);
  float t = uTime - k * period;
  if (t > 1.1) return vec3(0.0);
  float az = (hash(vec3(k, 1.0, 7.0)) - 0.5) * 2.0;
  float el = 0.35 + 0.4 * hash(vec3(k, 2.0, 7.0));
  vec3 s = dirOf(az, el);
  vec3 v = normalize(cross(s, normalize(vec3(hash(vec3(k, 3.0, 7.0)) - 0.5, -1.0, hash(vec3(k, 4.0, 7.0)) - 0.5))));
  vec3 n = cross(s, v);
  float off = dot(d, n);
  float along = atan(dot(d, v), dot(d, s));
  float head = t * 0.38;
  float tail = 0.16;
  if (along > head || along < head - tail || dot(d, s) < 0.0) return vec3(0.0);
  float w = max(pix * 0.7, 0.0005);
  float fade = sm(0.0, 0.1, t) * (1.0 - sm(0.7, 1.1, t));
  float x = (along - head + tail) / tail;
  return mix(vec3(0.3, 0.9, 0.6), vec3(1.2, 1.1, 1.0), x) * exp(-off * off / (w * w)) * x * x * fade * 1.6;
}

vec3 above(vec3 d, float pix, bool sharp) {
  vec4 b = sky(d);
  vec3 o = b.rgb;
  float az = azOf(d), rel = ridges(az).r, ridge = sin(rel);
  float land = d.y < ridge + 0.01 ? below(d.y, ridge, pix) : 0.0;
  if (land < 1.0) {
    vec3 st = stars(d, 230.0, 0.030, 1.5, pix, 0.35);
    if (sharp) st += stars(d * vec3(1.0, -1.0, 1.0), 560.0, 0.03 + min(0.75 * b.a, 0.60), 0.95, pix, 0.1) + meteor(d, pix);
    vec3 clear = d.y < ridge + 0.022 ? skyOver(d, az, rel).rgb : o;
    o = mix(clear + st * sm(0.0, 0.14, d.y), o, land);
  }
  return o;
}

vec3 live(vec3 d, float pix) {
  vec3 o;
  if (d.y >= 0.0) o = above(d, pix, true);
  else {
    // The lake, a few metres below: nearly still, long lazy ripples bending what it mirrors.
    float h = 3.0 + uEye.y;
    float t = h / max(-d.y, 0.0015);
    vec2 p = uEye.xz + d.xz * t;
    float foot = pix * t / max(-d.y, 0.02);
    vec2 lean = ripple(p, 7.0, foot * 0.5, 0.05, 3) * 0.030;
    vec3 m = normalize(vec3(d.x + lean.x, max(-d.y + lean.y * 0.5, 0.0004), d.z + lean.y));
    float fres = 0.30 + 0.62 * pow(1.0 + d.y, 5.0);
    o = above(m, pix * 1.5, false) * fres + vec3(0.0004, 0.0016, 0.0026);
    o = mix(o, vec3(0.004, 0.009, 0.013), exp(d.y * 500.0) * 0.8);
  }
  if (abs(d.y) < 0.16) {
    vec4 m = living(d);
    o = o * (1.0 - m.a) + m.rgb;
  }
  // Fireflies low over the water and the shore, near ones and far ones, each breathing on and off.
  float low = exp(-pow((d.y + 0.10) / 0.16, 2.0));
  if (low > 0.01) {
    float f = sparks(d, 7.0, 13.0, 0.10, 0.018, vec3(0.05, 0.02, 0.03), 1.0, pix) * 1.2 + sparks(d, 12.0, 20.0, 0.12, 0.020, vec3(-0.05, 0.03, 0.02), 1.0, pix)
      + sparks(d, 22.0, 30.0, 0.12, 0.024, vec3(0.06, 0.02, -0.03), 1.0, pix) * 0.8;
    o += vec3(1.0, 0.86, 0.22) * f * low * 1.3;
  }
  return o;
}
