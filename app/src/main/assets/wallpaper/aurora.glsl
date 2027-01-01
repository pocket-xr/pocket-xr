// Aurora: curtains of northern lights, marched as real volumes 100 to 300 km up, over snowy mountains and a frozen
// lake that mirrors them, with fine snow drifting past.

Land land() { return Land(vec2(3.1, 41.7), 1.9, 0.17, 6.0, 10.0, 60.0, 0.004); }

vec4 bakeRidges(float az) { return vec4(max(skyline(land(), az), 0.002), 0.0, 0.0, 0.0); }

const vec3 GLOW_FROM = vec3(0.25, 0.75, -0.61);   // the middle of the lights: what the snow is lit by

// The mountains: snow on what is flat enough to hold it, rock where it is steep, lit by the aurora overhead.
vec4 bakeSky(vec3 d) {
  Land l = land();
  float ridge = texture(uRidges, vec2(azOf(d) / TAU + 0.5, 0.5)).r;
  if (d.y < -0.01 || d.y > sin(ridge) + 0.012) return vec4(0.0);
  d = underSkyline(vec3(d.x, max(d.y, 0.0), d.z), ridge);
  float r = landHit(l, d);
  if (r < 0.0) return vec4(0.002, 0.005, 0.006, 1.0);
  vec2 p = normalize(d.xz) * r;
  vec3 n = landNormal(l, p, r);
  float h = landAt(l, p, 7);
  float grit = fbmH(vec3(p * 26.0, h * 30.0), 4);
  float snow = sm(0.40, 0.62, n.y + (grit - 0.5) * 0.35 + 0.12 * sm(0.2, 1.2, h));
  vec3 albedo = mix(vec3(0.05, 0.055, 0.065) * (0.6 + 0.8 * grit), vec3(0.72, 0.82, 0.92), snow);
  float key = max(dot(n, normalize(GLOW_FROM)), 0.0);
  float side = max(dot(n, normalize(vec3(-0.8, 0.45, 0.4))), 0.0);
  vec3 light = vec3(0.034, 0.092, 0.070) * key * key + vec3(0.030, 0.045, 0.085) * side + vec3(0.008, 0.014, 0.022) * (0.5 + 0.5 * n.y);
  vec3 c = albedo * light;
  float haze = 1.0 - exp(-r / 60.0);
  return vec4(mix(c, vec3(0.010, 0.030, 0.030), haze), 1.0);
}

// Where the curtains stand, seen from above (units of 100 km): long bands, folded over and over by slow swirls. Returns
// how strongly the sky glows over q, sharp on the curtain's near side, and in ray where along the curtain q is.
float curtains(vec2 q, float t) {
  float z1 = t * cellsPerLoop(192.0), z2 = t * cellsPerLoop(448.0);
  vec2 w = vec2(noiseT(vec3(q * 0.42 + 3.0, z1)), noiseT(vec3(q * 0.42 + 31.0, z1))) - 0.5;
  vec2 s = vec2(noiseT(vec3(q * 1.5 + 11.0, z2)), noiseT(vec3(q * 1.5 + 47.0, z2))) - 0.5;
  vec2 u = q + w * vec2(2.6, 4.2) + s * vec2(0.5, 0.9);
  float sum = 0.0;
  for (int i = 0; i < 4; i++) {
    float at = i == 0 ? -1.75 : (i == 1 ? -3.0 : (i == 2 ? 0.35 : -5.2));
    float off = u.y - at + 0.22 * float(i);
    float edge = off > 0.0 ? exp(-off * 9.0) : exp(off * 22.0);
    // Along the curtain: broad bright and dark stretches, then the fine rays.
    float along = u.x + s.y * 0.8 + float(i) * 13.0;
    float patches = sm(0.25, 0.72, noiseT(vec3(along * 0.55, float(i) * 5.0, z2)));
    float fine = noiseT(vec3(along * 6.5, 3.0 + float(i), t * cellsPerLoop(1536.0)));
    float finer = noiseT(vec3(along * 13.0, 9.0 + float(i), t * cellsPerLoop(2560.0)));
    sum += edge * (0.12 + patches) * (0.06 + 2.3 * fine * fine * fine + 1.6 * finer * finer * fine) * (i == 2 ? 0.45 : 1.0);
  }
  return sum;
}

vec4 bakeLiving(vec3 d, float t) {
  if (d.y < 0.03) return vec4(0.0);
  vec3 o = vec3(0.0);
#ifdef LIGHT
  // Half the steps, so their starts are spread evenly over neighbouring pixels: by chance alone they would show as grain.
  const int N = 64;
  float start = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
#else
  const int N = 128;
  float start = hash(vec3(gl_FragCoord.xy, 3.0));
#endif
  float before = 0.0;
  for (int i = 0; i < N; i++) {
    // Steps close together at the bottom, where the curtain's hem is sharp.
    float f = (float(i) + start) / float(N);
    float h = 1.0 + 2.6 * f * f;
    float dh = 5.2 * f / float(N) + 0.0006;
    float up = h - 1.0;
    float dens = curtains(d.xz / d.y * h, t);
    // What glows at each height: a thin crimson hem, oxygen's green, then its red mixed with violet, thinning out.
    vec3 c = vec3(1.0, 0.16, 0.42) * exp(-pow((up - 0.015) / 0.030, 2.0)) * 0.55
      + vec3(0.10, 1.0, 0.42) * sm(0.0, 0.07, up) * exp(-up * 3.4) * 1.25
      + vec3(0.42, 0.16, 0.95) * sm(0.15, 0.8, up) * exp(-up * 1.35) * 0.62
      + vec3(0.9, 0.10, 0.30) * sm(0.7, 1.6, up) * exp(-up * 1.1) * 0.25;
    o += c * dens * dh / max(d.y, 0.12);
  }
  float low = sm(0.03, 0.16, d.y);
  return vec4(o * 4.6 * low, 1.0);
}

vec3 above(vec3 d, float pix, float starGain) {
  float y = max(d.y, 0.0);
  vec3 o = mix(vec3(0.010, 0.026, 0.034), vec3(0.0022, 0.0045, 0.013), sm(0.0, 0.55, y));
  vec3 a = living(d).rgb;
  o += a + vec3(0.004, 0.022, 0.013) * exp(-y * 5.0);
  float lum = dot(a, vec3(0.3, 0.6, 0.1));
  vec3 st = stars(d, 260.0, 0.022, 1.0, pix, 0.35) + stars(d.zxy, 620.0, 0.03, 0.22, pix, 0.0);
  o += st * starGain * sm(0.02, 0.2, y) / (1.0 + lum * 14.0);
  float ridge = ridges(azOf(d)).r;
  if (d.y < sin(ridge) + 0.01) o = mix(o, sky(d).rgb, below(d.y, sin(ridge), pix));
  return o;
}

vec3 live(vec3 d, float pix) {
  vec3 o;
  if (d.y >= 0.0) o = above(d, pix, 1.0);
  else {
    // The lake: black ice you could walk on, a few metres below you, swept clear in places and dusted with snow in others.
    float h = 3.2 + uEye.y;
    float t = h / max(-d.y, 0.0015);
    vec2 p = uEye.xz + d.xz * t;
    float foot = pix * t / max(-d.y, 0.02);
    vec2 lean = ripple(p, 5.0, foot, 0.0, 3) * 0.020;
    vec3 m = normalize(vec3(d.x + lean.x, -d.y, d.z + lean.y));
    float fres = 0.34 + 0.60 * pow(1.0 + d.y, 5.0);
    o = above(m, pix, 0.5) * fres * vec3(0.85, 0.95, 1.0) + vec3(0.0006, 0.0022, 0.0032);
    // Snow blown across the ice in long soft drifts, catching the light of the sky.
    float drift = mix(fbmT(vec3(p * vec2(0.045, 0.11), 7.0), 4), 0.45, sm(0.1, 1.2, foot * 0.4));
    float snow = sm(0.52, 0.66, drift + 0.05 * (noiseT(vec3(p * 1.7, 2.0)) - 0.5) * (1.0 - sm(0.2, 0.8, foot * 1.7)));
    vec3 lit = vec3(0.006, 0.030, 0.021) + living(vec3(0.25, 0.75, -0.61)).rgb * 0.05;
    o = mix(o, lit, snow * 0.55 * (1.0 - 0.6 * sm(60.0, 500.0, t)));
    // Fine cracks, deep in the ice, only near enough to be seen.
    float crack = abs(noiseT(vec3(p * 0.21, 40.0)) + 0.5 * noiseT(vec3(p * 0.9, 44.0)) + 0.2 * noiseT(vec3(p * 4.1, 48.0)) - 0.85);
    o += vec3(0.006, 0.022, 0.020) * (1.0 - sm(0.0, 0.004 + foot * 0.4, crack)) * (1.0 - snow) * (1.0 - sm(15.0, 60.0, t));
    // Far off the ice runs into the foot of the mountains without an edge.
    o = mix(o, sky(vec3(d.x, 0.003, d.z)).rgb * 0.9, exp(d.y * 160.0));
  }
  // Snow in the air, near and far.
  float f = sparks(d, 7.0, 34.0, 0.10, 0.007, vec3(0.05, 0.16, 0.03), 0.3, pix) + sparks(d, 13.0, 52.0, 0.12, 0.009, vec3(0.08, 0.2, 0.02), 0.3, pix) * 0.7;
  return o + vec3(0.30, 0.55, 0.50) * f * 0.5;
}
