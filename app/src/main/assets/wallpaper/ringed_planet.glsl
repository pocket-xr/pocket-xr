// Ringed planet: on the ice of a small moon, under a giant so close that its rings sweep right across the sky. Its storms
// turn slowly, plumes of ice rise from cracks beyond the hills, and the stars are steady (no air to make them twinkle).

// The giant: where it is and how big it looks (its angular radius). The sun is low behind your left shoulder.
const vec3 GIANT = vec3(0.4794, 0.3584, -0.8011);
const float GIANT_R = 0.300;
const vec3 SUN = vec3(-0.8216, 0.3420, 0.4560);
const vec3 MOON = vec3(-0.4128, 0.3907, -0.8228);
const float MOON_R = 0.014;

Land land() { return Land(vec2(83.4, 27.9), 0.42, 0.75, 0.55, 2.2, 13.0, 0.006); }

vec4 bakeRidges(float az) { return vec4(max(skyline(land(), az), 0.002), 0.0, 0.0, 0.0); }

vec3 axis() {
  vec3 up = normalize(vec3(0.0, 1.0, 0.0) - GIANT * GIANT.y);
  vec3 side = cross(GIANT, up);
  up = up * cos(0.42) + side * sin(0.42);
  return normalize(up * cos(0.20) - GIANT * sin(0.20));
}

// The rings' thickness at r (in the giant's radii): the faint inner ring, the broad bright one, the dark gap, the outer ring
// with its thin gap, and a narrow ring outside. fw is how much r changes across one pixel.
float rings(float r, float fw) {
  float w = max(fw, 0.002);
  float d = 0.20 * sm(1.24 - w, 1.30 + w, r) * (1.0 - sm(1.52 - w, 1.52 + w, r));
  d += 0.92 * sm(1.52 - w, 1.56 + w, r) * (1.0 - sm(1.95 - w, 1.95 + w, r)) * (0.75 + 0.25 * sm(1.6, 1.85, r));
  d += 0.62 * sm(2.03 - w, 2.03 + w, r) * (1.0 - sm(2.27 - w, 2.27 + w, r)) * (1.0 - 0.85 * (1.0 - sm(0.0, 0.006 + w, abs(r - 2.2))));
  d += 0.35 * (1.0 - sm(0.0, 0.006 + w, abs(r - 2.34)));
  if (d <= 0.001) return 0.0;
  // Ringlets: fine light and dark lines, faded where a pixel spans several of them.
  float fine = 0.0, f = 26.0, a = 0.5, n = 0.0;
  for (int k = 0; k < 5; k++) {
    float keep = 1.0 - sm(0.15, 0.5, fw * f);
    if (keep <= 0.0) break;
    fine += a * keep * (noiseT(vec3(r * f, 0.5, 7.0 * float(k))) - 0.5);
    n += a;
    f *= 2.7;
    a *= 0.75;
  }
  return clamp(d * (1.0 + 1.9 * fine / max(n, 0.5)), 0.0, 1.0);
}

vec4 bakeSky(vec3 d) {
  Land l = land();
  float ridge = texture(uRidges, vec2(azOf(d) / TAU + 0.5, 0.5)).r;
  if (d.y > sin(ridge) + 0.012) {
    // Glowing gas far behind everything, folded and torn, blue where it is thin and rose where it is thick.
    vec3 w = vec3(fbmH(d * 2.1 + 5.0, 5), fbmH(d * 2.1 + 25.0, 5), fbmH(d * 2.1 + 45.0, 5)) - 0.5;
    float body = fbmH(d * 2.4 + w * 3.4, 8);
    float veil = fbmH(d * 6.0 + w * 6.0 + 11.0, 8);
    float band = exp(-pow(dot(d, normalize(vec3(0.55, 0.75, 0.30))) / 0.42, 2.0));
    float gas = sm(0.44, 0.78, body) * band;
    float fil = pow(1.0 - abs(2.0 * veil - 1.0), 5.0);
    vec3 o = mix(vec3(0.020, 0.075, 0.150), vec3(0.200, 0.040, 0.110), sm(0.48, 0.70, body)) * gas * (0.25 + 0.9 * veil) * 0.7;
    o += vec3(0.16, 0.10, 0.16) * fil * gas * 0.7;
    o += vec3(0.30, 0.16, 0.09) * pow(gas, 3.0) * 0.5;
    return vec4(o * 0.75 + vec3(0.0012, 0.0016, 0.0032), 0.0);
  }
  d = underSkyline(d, ridge);
  float r = landHit(l, d);
  if (r < 0.0) r = min(l.eye / max(-d.y, 0.0005), 13.0);
  vec2 p = d.xz / max(length(d.xz), 1e-4) * r;
  vec3 n = landNormal(l, p, r);
  float grit = fbmH(vec3(p * 60.0, 3.0), 5);
  float lit = max(dot(n, SUN), 0.0) * landLight(l, p, SUN);
  float shine = max(dot(n, normalize(GIANT + vec3(0.0, 0.3, 0.0))), 0.0);
  vec3 ice = mix(vec3(0.46, 0.60, 0.72), vec3(0.86, 0.90, 0.95), sm(0.3, 0.7, grit));
  vec3 c = ice * (vec3(0.20, 0.19, 0.18) * lit + vec3(0.036, 0.027, 0.018) * shine + vec3(0.004, 0.007, 0.013));
  return vec4(c, 1.0);
}

// The plumes: ice blown up into the sunlight through cracks beyond the hills, spreading and falling back.
vec4 bakeLiving(vec3 d, float t) {
  if (d.y < -0.01 || d.y > 0.55 || d.z > 0.3) return vec4(0.0);
  float o = 0.0;
  float az = azOf(d);
  for (int i = 0; i < 4; i++) {
    float at = i == 0 ? -0.62 : (i == 1 ? -0.50 : (i == 2 ? -0.86 : -0.36));
    float tall = i == 0 ? 0.30 : (i == 1 ? 0.19 : (i == 2 ? 0.15 : 0.11));
    float y = max(d.y, 0.0) / tall;
    float x = (az - at + 0.05 * y * y * (i % 2 == 0 ? -1.0 : 0.6)) / (0.006 + 0.055 * pow(y, 1.4)) * (0.2 / (tall + 0.05));
    float rise = t * cellsPerLoop(1024.0);
    float puff = fbmT(vec3(x * 0.9 + float(i) * 9.0, y * 5.0 - rise * 4.0, t * cellsPerLoop(256.0)), 5);
    float jet = exp(-x * x * 0.55) * exp(-y * 1.7) * (0.25 + 1.7 * puff * puff) * (0.35 + 0.65 * exp(-y * 3.0));
    o += jet * (1.0 - sm(0.9, 1.9, y));
  }
  return vec4(vec3(0.36, 0.46, 0.58) * o * 0.75, min(o * 0.8, 0.9));
}

// A sphere at direction c (its centre 1 away) of angular radius ar: its cover, soft over about a pixel, and the normal and
// distance toward d. Worked from d's offset across the sphere, which keeps its precision for a small moon.
float sphereHit(vec3 d, vec3 c, float ar, float pix, out vec3 n, out float t) {
  float rad = sin(ar);
  vec3 off = d - c * dot(d, c);
  float s2 = dot(off, off) / (rad * rad);
  float z = sqrt(max(1.0 - s2, 0.0));
  n = normalize(off / rad - c * z);
  t = dot(d, c) - rad * z;
  float ang = 2.0 * asin(min(length(d - c) * 0.5, 1.0));
  return 1.0 - sm(ar - pix * 0.7, ar + pix * 0.7, ang);
}

// The giant's clouds at s (on the unit sphere, y its pole): bands sheared into each other, curling where they meet, one
// great storm.
vec3 giantClouds(vec3 s, float pix) {
  float lat = s.y;
  float w1 = fbmT(vec3(s.x * 2.6, lat * 9.0, s.z * 2.6), 3) - 0.5;
  float w2 = fbmT(vec3(s.x * 7.0 + w1 * 3.0, lat * 26.0 + w1 * 6.0, s.z * 7.0), 4) - 0.5;
  vec2 q = vec2(atan(s.x, s.z) - 0.35, (lat + 0.33) * 2.2);
  float storm = exp(-dot(q, q) * 26.0);
  float l = lat + 0.055 * w1 + 0.030 * w2 + storm * 0.06 * sin(9.0 * length(q) * 3.0 + 4.0 * w2);
  float a = 0.5 + 0.5 * sin(l * 24.0 + 1.0), b = 0.5 + 0.5 * sin(l * 61.0 + 2.0 * w2), c = 0.5 + 0.5 * sin(l * 9.0 + 0.5);
  vec3 o = mix(vec3(0.52, 0.30, 0.15), vec3(0.88, 0.72, 0.50), sm(0.15, 0.85, a));
  o = mix(o, vec3(0.62, 0.40, 0.26), b * 0.35);
  o = mix(o, vec3(0.36, 0.30, 0.32), c * 0.28);
  o = mix(o, vec3(0.80, 0.30, 0.13), storm * 0.75);
  o = mix(o, vec3(0.30, 0.42, 0.52), sm(0.62, 0.98, abs(lat)) * 0.8);
  return o * (0.86 + 0.9 * w2);
}

vec3 space(vec3 d, float pix, bool sharp) {
  float az = azOf(d), rel_ = ridges(az).r, ridge = sin(rel_);
  float ground = d.y < ridge + 0.01 ? below(d.y, ridge, pix) : 0.0;
  vec3 A = axis();
  float rad = sin(GIANT_R);
  // Where the ring plane is along d, worked out for every pixel (fwidth needs it outside any branch).
  float denom = dot(d, A);
  float tr = dot(GIANT, A) / (abs(denom) < 1e-5 ? 1e-5 : denom);
  vec3 q = d * tr;
  float rr = length(q - GIANT) / rad;
  float fw = min(fwidth(rr), 1.0);
  vec3 o = sky(d).rgb;
  if (ground < 1.0) {
    if (d.y < ridge + 0.022) o = skyOver(d, az, rel_).rgb;
    o += stars(d, 280.0, 0.05, 1.1, pix, 0.0);
    if (sharp) o += stars(d * vec3(1.0, -1.0, 1.0), 640.0, 0.05, 0.35, pix, 0.0);
    vec3 n;
    float tp;
    float cover = sphereHit(d, GIANT, GIANT_R, pix, n, tp);
    if (cover > 0.0) {
      vec3 B = normalize(cross(A, GIANT)), C = cross(B, A);
      float lat = dot(n, A), lon = atan(dot(n, B), dot(n, C)) + uTime * turnsPerLoop(5.0);
      float ring_ = sqrt(max(1.0 - lat * lat, 0.0));
      vec3 c = giantClouds(vec3(sin(lon) * ring_, lat, cos(lon) * ring_), pix);
      float mu = dot(n, SUN), see = max(-dot(n, d), 0.0);
      // The rings' shadow across the clouds.
      float ts = -dot(n, A) / (abs(dot(SUN, A)) < 1e-4 ? 1e-4 : dot(SUN, A));
      float shade = ts > 0.0 ? 1.0 - 0.75 * rings(length(n + SUN * ts), 0.02) : 1.0;
      vec3 light = mix(vec3(0.9, 0.35, 0.15), vec3(1.0, 0.95, 0.88), sm(0.0, 0.35, mu)) * sm(-0.06, 0.55, mu) * shade;
      vec3 planet = c * light * (0.35 + 0.65 * see) * 0.85 + c * vec3(0.004, 0.006, 0.010);
      planet += vec3(0.20, 0.42, 0.75) * pow(1.0 - see, 4.0) * sm(-0.15, 0.4, mu) * 0.55;   // sunlight in the haze at its edge
      o = mix(o, planet, cover);
    } else {
      float ang = 2.0 * asin(min(length(d - GIANT) * 0.5, 1.0)) - GIANT_R;
      vec3 out_ = normalize(d - GIANT * dot(d, GIANT));
      o += vec3(0.10, 0.22, 0.42) * exp(-ang * 70.0) * sm(-0.3, 0.7, dot(out_, SUN)) * 0.45;
    }
    // The rings, in front of the giant or behind it, with its shadow lying across them.
    if (tr > 0.0 && rr > 1.2 && rr < 2.4 && !(cover > 0.5 && tr > tp)) {
      float dens = rings(rr, fw);
      vec3 rel = (q - GIANT) / rad;
      float back = dot(rel, SUN);
      float shadow = back < 0.0 ? sm(0.97, 1.05, length(rel - SUN * back)) : 1.0;
      vec3 rc = mix(vec3(0.50, 0.38, 0.27), vec3(0.88, 0.79, 0.66), sm(1.5, 1.9, rr)) * (0.55 + 0.6 * dens) * 0.62;
      o = mix(o, rc * (0.02 + 0.98 * shadow), min(dens * 1.05, 0.96));
    }
    vec3 mn;
    float tm;
    float mc = sphereHit(d, MOON, MOON_R, pix, mn, tm);
    if (mc > 0.0) o = mix(o, vec3(0.55, 0.53, 0.50) * (0.6 + 0.8 * noiseT(mn * 7.0)) * sm(-0.02, 0.5, dot(mn, SUN)) * 0.8, mc);
    if (d.z < 0.3) { vec4 pl = living(d); o = o * (1.0 - pl.a) + pl.rgb; }
  }
  return mix(o, sky(d).rgb, ground);
}

vec3 live(vec3 d, float pix) {
  // A frozen lake a few metres below you, clear as glass: the giant and its rings hang in it upside down, under cracks and
  // drifts of frost. The sky is worked out once for each pixel, for whichever way it looks: straight up, or off the ice.
  vec3 look = d;
  float frost = 0.0, crack = 0.0, rim = 0.0, shine = 1.0, foot = 0.0;
  vec2 p = vec2(0.0);
  if (d.y < 0.0) {
    float h = 5.0 + uEye.y;
    float t = h / max(-d.y, 0.001);
    p = uEye.xz + d.xz * t;
    foot = pix * t / max(-d.y, 0.02);
    vec2 lean = ripple(p, 6.0, foot, 0.0, 3) * 0.010;
    look = normalize(vec3(d.x + lean.x, max(-d.y + lean.y, 0.0004), d.z + lean.y));
    float broad = mix(noiseT(vec3(p * 0.11, 1.0)) * 0.6 + noiseT(vec3(p * 0.37, 3.0)) * 0.4, 0.5, sm(0.6, 3.0, foot));
    float fine = mix(fbmT(vec3(p * 2.3, 6.0), 3), 0.5, sm(0.1, 0.6, foot));
    frost = sm(0.44, 0.70, broad * 0.72 + fine * 0.30);
    // Long cracks and the finer ones between them, each a dark line with a pale edge where the ice has whitened.
    float a = abs(noiseT(vec3(p * 0.085, 12.0)) + 0.30 * noiseT(vec3(p * 0.41, 15.0)) - 0.65) / 0.085;
    float b = abs(noiseT(vec3(p * 0.33, 32.0)) + 0.25 * noiseT(vec3(p * 1.7, 35.0)) - 0.62) / 0.33;
    float w = foot * 1.2;
    crack = max((1.0 - sm(0.02, 0.05 + w, a)) * min(0.05 / (w + 0.01), 1.0), (1.0 - sm(0.008, 0.02 + w, b)) * min(0.02 / (w + 0.01), 0.7));
    rim = max(1.0 - sm(0.0, 0.5 + w, a), (1.0 - sm(0.0, 0.16 + w, b)) * 0.6) * (0.3 + 0.7 * fine);
    shine = 0.16 + 0.80 * pow(1.0 + d.y, 4.0);
  }
  vec3 o = space(look, pix * (d.y < 0.0 ? 1.4 : 1.0), d.y >= 0.0);
  if (d.y < 0.0) {
    o = o * shine + vec3(0.0010, 0.0075, 0.0120);
    o = mix(o, vec3(0.105, 0.120, 0.135), min(frost * 0.55 + rim * 0.30, 0.8));
    o = mix(o, vec3(0.002, 0.012, 0.018), crack * 0.75);
    // Far off the ice runs into the foot of the hills without an edge.
    o = mix(o, sky(vec3(d.x, 0.004, d.z)).rgb, exp(d.y * 45.0));
    // Frost crystals catching the sun, each only from where it faces you.
    o += vec3(0.9, 0.95, 1.0) * sm(0.82, 0.92, noiseT(vec3(p * 17.0, 3.0 + dot(d, SUN) * 9.0))) * frost * (1.0 - sm(0.01, 0.05, foot)) * 0.4;
  }
  // Ice dust hanging in the sunlight.
  float f = sparks(d, 8.0, 26.0, 0.06, 0.005, vec3(0.02, -0.01, 0.0), 0.9, pix) + sparks(d, 16.0, 44.0, 0.06, 0.008, vec3(0.02, -0.01, 0.01), 0.9, pix);
  return o + vec3(0.8, 0.9, 1.0) * f * 0.35;
}
