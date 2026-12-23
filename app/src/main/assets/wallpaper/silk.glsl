// Silk: great sheets of light folding slowly round you in the dark, each as thin as cloth, brightest where you look along
// a fold. No place and no horizon: colour and movement only, black between, so it also suits lenses that stay clear.

vec4 bakeRidges(float az) { return vec4(0.0); }

vec4 bakeSky(vec3 d) { return vec4(0.0); }

// The height of sheet i over q: long smooth waves pushing each other about, so it folds like cloth and never repeats.
float sheet(vec2 q, float i, float t) {
  float a = t * turnsPerLoop(41.0), b = t * turnsPerLoop(67.0), c = t * turnsPerLoop(29.0);
  q += 0.9 * vec2(sin(q.y * 0.55 + a + i * 2.1), sin(q.x * 0.62 - c + i * 1.3));
  q += 0.42 * vec2(sin(q.y * 1.25 - b + i), sin(q.x * 1.15 + a + i * 4.0));
  return 0.95 * sin(q.x * 0.52 + b + i * 1.7) + 0.55 * sin(q.y * 0.83 - a + i * 0.9) + 0.24 * sin(q.x * 1.45 + q.y * 0.9 + c * 2.0 + i * 3.0);
}

// Colour through the sheet: one smooth run from deep blue through violet and rose to gold, no harsh rainbow.
vec3 dye(float x) {
  x = fract(x) * 5.0;
  vec3 a = vec3(0.03, 0.10, 0.75), b = vec3(0.26, 0.06, 0.95), c = vec3(0.95, 0.09, 0.50), e = vec3(1.0, 0.36, 0.10), f = vec3(0.02, 0.55, 0.62);
  vec3 o = mix(a, b, sm(0.0, 1.0, x));
  o = mix(o, c, sm(1.0, 2.0, x));
  o = mix(o, e, sm(2.0, 3.0, x));
  o = mix(o, f, sm(3.0, 4.0, x));
  return mix(o, a, sm(4.0, 5.0, x));
}

vec3 silk(vec3 d, float t) {
  vec3 o = vec3(0.0);
  const int N = 88;
  for (int j = 0; j < 3; j++) {
    float i = float(j);
    float lift = j == 0 ? -1.15 : (j == 1 ? 1.75 : 0.45);
    float last = 0.0;
    float r = 1.6 + 1.0 * i;
    float grow = pow((13.0 + i) / r, 1.0 / float(N));
    for (int k = 0; k < N; k++) {
      vec3 p = d * r;
      float s = p.y - lift - sheet(p.xz + i * 9.0, i, t) * (0.62 + 0.05 * r);
      if (k > 0 && s * last < 0.0) {
        // Through the sheet here: find the place, then how nearly we look along it.
        float lo = r / grow, hi = r, slo = last;
        for (int m = 0; m < 5; m++) {
          float mid = 0.5 * (lo + hi);
          vec3 u = d * mid;
          float sm_ = u.y - lift - sheet(u.xz + i * 9.0, i, t) * (0.62 + 0.05 * mid);
          if (sm_ * slo < 0.0) hi = mid; else { lo = mid; slo = sm_; }
        }
        float at = 0.5 * (lo + hi);
        vec3 u = d * at;
        float k_ = 0.62 + 0.05 * at, e = 0.02;
        float h0 = sheet(u.xz + i * 9.0, i, t);
        vec3 n = normalize(vec3(-(sheet(u.xz + i * 9.0 + vec2(e, 0.0), i, t) - h0) / e * k_, 1.0, -(sheet(u.xz + i * 9.0 + vec2(0.0, e), i, t) - h0) / e * k_));
        float along = abs(dot(n, d));
        float edge = 0.055 / (along + 0.045);
        float gloss = pow(max(dot(reflect(d, n), normalize(vec3(-0.3, 0.8, -0.4))), 0.0), 18.0);
        vec3 c = dye(0.10 + i * 0.23 + h0 * 0.13 + u.x * 0.035 + (1.0 - along) * 0.30 + t * cellsPerLoop(24.0));
        // Woven: fine threads running with the folds.
        float thread = 0.86 + 0.28 * noiseT(vec3(u.x * 1.2 + h0 * 26.0, u.z * 1.2, 3.0 + i));
        o += c * (edge * thread + gloss * 0.30) * exp(-at * 0.16) * 1.15;
      }
      last = s;
      r *= grow;
    }
  }
  return o;
}

// Four looks a pixel, so the hems and folds are smooth when the glasses magnify the picture.
vec4 bakeLiving(vec3 d, float t) {
  vec3 dx = dFdx(d) * 0.25, dy = dFdy(d) * 0.25, o = vec3(0.0);
  for (int i = 0; i < 4; i++) {
    vec3 c = silk(normalize(d + (i < 2 ? dx : -dx) * (i % 2 == 0 ? 1.0 : 0.5) + (i % 2 == 0 ? dy : -dy)), t);
    o += c / (1.0 + dot(c, vec3(0.33)));                  // a very bright thread must not win over the three beside it
  }
  o *= 0.25;
  return vec4(o / max(1.0 - dot(o, vec3(0.33)), 0.05), 1.0);
}

vec3 live(vec3 d, float pix) {
  vec3 o = living(d).rgb;
  float lum = dot(o, vec3(0.3, 0.5, 0.2));
  float f = sparks(d, 7.0, 26.0, 0.05, 0.005, vec3(0.03, 0.04, 0.0), 1.0, pix) + sparks(d, 13.0, 40.0, 0.06, 0.007, vec3(-0.03, 0.05, 0.02), 1.0, pix);
  return o + (vec3(0.5, 0.6, 1.0) * 0.25 + o * 3.0) * f * (0.4 + lum);
}
