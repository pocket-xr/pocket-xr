// Moonlit sea: a full moon through drifting cloud, and its path glittering on slow open water a few metres below you.

const vec3 MOON = vec3(0.3210, 0.3746, -0.8698);   // up ahead, a little to the right

vec4 bakeRidges(float az) { return vec4(0.0); }

vec3 night(vec3 d) {
  float y = max(d.y, 0.0);
  float g = max(dot(d, MOON), 0.0);
  vec3 o = mix(vec3(0.020, 0.040, 0.062), vec3(0.0030, 0.0070, 0.020), sm(0.0, 0.6, y));
  return o + vec3(0.10, 0.15, 0.20) * (pow(g, 14.0) * 0.30 + pow(g, 90.0) * 0.55);
}

vec4 bakeSky(vec3 d) { return vec4(night(d), 1.0); }

const vec2 WIND = vec2(0.010, 0.006);

vec4 bakeLiving(vec3 d, float t) {
  if (d.y < 0.015) return vec4(0.0);
  Clouds c = Clouds(1.5, 2.9, 0.44, 0.42, WIND, MOON, vec3(0.15, 0.195, 0.25), vec3(0.010, 0.016, 0.032), vec3(0.005, 0.009, 0.017), vec3(0.016, 0.032, 0.050), 26.0);
  return cloudsToward(c, d, t, 200.0) * sm(0.015, 0.07, d.y);
}

vec3 above(vec3 d, float pix, float sharp) {
  vec3 o = sky(d).rgb;
  vec4 c = livingWind(d, WIND / 2.0);
  // The cloud thins round the moon, so its face is never lost for long.
  c *= mix(0.30, 1.0, sm(0.03, 0.34, length(d - MOON)));
  vec3 st = sharp > 0.0 ? stars(d, 260.0, 0.03, 0.9, pix, 0.4) * sm(0.03, 0.25, d.y) : vec3(0.0);
  // The moon: its seas, darker toward the limb, its glare.
  float ang = 2.0 * asin(min(length(d - MOON) * 0.5, 1.0));
  const float R = 0.030;
  if (ang < R + 0.01 && sharp > 0.0) {
    vec3 off = (d - MOON) / R;
    float seas = fbmT(off * 1.6 + 20.0, 4);
    float disc = 1.0 - sm(R - pix, R + pix, ang);
    st *= 1.0 - disc;
    o = mix(o, vec3(1.9, 1.95, 1.85) * mix(0.42, 1.0, sm(0.36, 0.58, seas)) * (0.75 + 0.25 * sqrt(max(1.0 - dot(off, off), 0.0))), disc);
  }
  return (o + st) * (1.0 - c.a) + c.rgb;
}

vec3 live(vec3 d, float pix) {
  if (d.y >= 0.0) return above(d, pix, 1.0);
  // The water as a real surface: this eye's own point on it, long swells carrying shorter waves.
  float h = 4.0 + uEye.y;
  float t = h / max(-d.y, 0.0012);
  vec2 p = uEye.xz + d.xz * t;
  float foot = pix * t / max(-d.y, 0.012);
  float lost;
  vec2 lean = waves(p, 34.0, 0.074, foot * 0.8, lost);
  // Waves too small for a pixel still spread the light: a wider, dimmer glitter far off.
  float rough = 0.0011 + lost * 0.42;
  vec3 n = normalize(vec3(-lean.x, 1.0, -lean.y));
  float face = max(dot(-d, n), 0.0);
  vec3 m = reflect(d, n);
  m.y = max(m.y, 0.0) + 0.02;
  m = normalize(m);
  float fres = 0.02 + 0.98 * pow(1.0 - face, 5.0);
  // Far off, many waves share a pixel and mirror a broad patch of sky: its mean, so the water never flickers there.
  vec3 mirror = mix(above(m, pix, 0.0), night(m) * 1.6 + 0.004, sm(0.0, 0.010, lost) * 0.7);
  vec3 o = mix(vec3(0.0015, 0.0075, 0.0120), mirror, fres);
  // A little moonlight comes back up through the crests.
  o += vec3(0.002, 0.014, 0.017) * sm(-0.02, 0.22, dot(lean, normalize(MOON.xz)) * -1.0) * 0.7;
  // The glitter: how nearly each wave's mirror finds the moon, dimmed by cloud over it.
  float veil = 1.0 - livingWind(MOON, WIND / 2.0).a * 0.85;
  vec3 hv = normalize(MOON - d);
  float s = (1.0 - dot(n, hv)) / rough;
  float spark = exp(-s) * (0.0016 / rough);
  o += vec3(1.9, 2.1, 2.1) * spark * veil * (0.3 + 0.7 * fres) * 3.0;
  return mix(o, night(vec3(d.x, 0.0, d.z)), exp(d.y * 260.0) * 0.85);
}
