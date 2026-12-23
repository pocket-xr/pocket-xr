// Dusk: the last light after sunset, from high on a mountainside. Real banks of cloud lit from below drift over range
// after range fading into haze, and mist fills the valleys.

const vec3 SUN = vec3(-0.5012, 0.0149, -0.8652);   // just on the horizon, ahead and to the left

Land land() { return Land(vec2(27.3, 8.9), 1.35, 0.13, 0.9, 5.0, 95.0, 1.15); }

vec4 bakeRidges(float az) { return vec4(skyline(land(), az), 0.0, 0.0, 0.0); }

// The clear sky: amber where the sun went, through rose and violet to deep blue; opposite, the Earth's own shadow rising.
vec3 duskSky(vec3 d) {
  float y = max(d.y, 0.0);
  float c = dot(normalize(vec3(d.x, 0.0, d.z)), normalize(vec3(SUN.x, 0.0, SUN.z)));
  float near = 0.5 + 0.5 * c;
  vec3 warm = mix(vec3(1.25, 0.44, 0.10), vec3(0.78, 0.20, 0.14), sm(0.0, 0.10, y));
  warm = mix(warm, vec3(0.30, 0.10, 0.20), sm(0.06, 0.30, y));
  warm = mix(warm, vec3(0.045, 0.045, 0.15), sm(0.22, 0.62, y));
  vec3 cool = mix(vec3(0.075, 0.075, 0.15), vec3(0.24, 0.10, 0.15), sm(0.01, 0.13, y) * (1.0 - sm(0.13, 0.34, y)));
  cool = mix(cool, vec3(0.030, 0.034, 0.12), sm(0.2, 0.6, y));
  vec3 o = mix(cool, warm, pow(near, 1.6));
  o = mix(o, vec3(0.010, 0.013, 0.050), sm(0.5, 1.0, y));
  float g = max(dot(d, SUN), 0.0);
  o += vec3(1.5, 0.60, 0.16) * pow(g, 60.0) * 0.8 + vec3(0.9, 0.28, 0.10) * pow(g, 9.0) * 0.30;
  return o * vec3(0.33, 0.31, 0.44);
}

// The ranges, each fainter and warmer than the one before it; in alpha, how far off the ground is (100 km a unit).
vec4 bakeSky(vec3 d) {
  Land l = land();
  float ridge = texture(uRidges, vec2(azOf(d) / TAU + 0.5, 0.5)).r;
  vec3 air = duskSky(vec3(d.x, 0.0, d.z) / max(length(d.xz), 1e-3));
  // Straight down there is no direction left to take the air's colour from: one colour there, not a star of them.
  air = mix(air, vec3(0.10, 0.045, 0.075), sm(0.45, 0.92, -d.y));
  if (d.y > sin(ridge) + 0.012) return vec4(duskSky(d), 9.0);
  d = underSkyline(d, ridge);
  float r = landHit(l, d);
  if (r < 0.0) r = d.y < 0.0 ? min(l.eye / max(-d.y, 0.01), 95.0) : 95.0;
  vec2 p = d.xz / max(length(d.xz), 1e-4) * r;
  vec3 n = landNormal(l, p, r);
  float h = landAt(l, p, 7);
  float wood = fbmH(vec3(p * 38.0, h * 20.0), 4);
  vec3 albedo = mix(vec3(0.030, 0.040, 0.035) * (0.5 + wood), vec3(0.13, 0.11, 0.10) * (0.6 + 0.8 * wood), sm(0.75, 0.55, n.y));
  float lit = max(dot(n, normalize(SUN + vec3(0.0, 0.16, 0.0))), 0.0);
  vec3 c = albedo * (vec3(0.9, 0.28, 0.10) * lit * 1.4 + vec3(0.05, 0.05, 0.13) * (0.5 + 0.5 * n.y));
  // The air between, thicker down in the valleys.
  float dist = length(vec2(r, l.eye - h));
  float low = exp(-max(h, 0.0) / 0.28);
  float haze = 1.0 - exp(-dist * (0.020 + 0.075 * low));
  return vec4(mix(c, air * 0.50 + vec3(0.005, 0.006, 0.018), haze), dist / 100.0);
}

const vec2 WIND = vec2(0.011, 0.004);

vec4 bakeLiving(vec3 d, float t) {
  vec3 air = duskSky(vec3(d.x, 0.03, d.z) / max(length(d.xz), 1e-3));
  if (d.y > 0.012) {
    vec3 sun = normalize(SUN + vec3(0.0, -0.035, 0.0));
    float near = 0.5 + 0.5 * dot(normalize(d.xz), normalize(SUN.xz));
    Clouds c = Clouds(3.0, 4.3, 0.47, 0.34, WIND, sun, vec3(1.35, 0.34, 0.14), vec3(0.016, 0.014, 0.046),
      mix(vec3(0.036, 0.018, 0.042), vec3(0.17, 0.042, 0.045), near * near), air * 0.9, 48.0);
    vec4 o = cloudsToward(c, d, t, 200.0);
    return o * sm(0.012, 0.06, d.y);
  }
  air = mix(air, vec3(0.10, 0.045, 0.075), sm(0.45, 0.92, -d.y));
  // Mist lying in the valleys, up to where the ground is.
  float ground = texture(uSky, uvOf(d)).a * 100.0;
  Clouds m = Clouds(-1.12, -0.72, 0.60, 0.42, WIND * 0.5, normalize(SUN + vec3(0.0, 0.05, 0.0)), vec3(0.24, 0.08, 0.05), air * 0.40 + vec3(0.008, 0.008, 0.024),
    air * 0.24 + vec3(0.006, 0.006, 0.018), air * 0.55, 30.0);
  return cloudsToward(m, d, t, ground) * 0.8;
}

vec3 live(vec3 d, float pix) {
  vec4 s = sky(d);
  vec3 o = s.rgb;
  float ridge = ridges(azOf(d)).r;
  float land = d.y < sin(ridge) + 0.01 ? below(d.y, sin(ridge), pix) : 0.0;
  if (land < 1.0) {
    // Over the edge the picture still holds the mountain, so the sky there comes from its own colours.
    vec3 clear = d.y < sin(ridge) + 0.022 ? skyOver(d, azOf(d), ridge).rgb : o;
    clear += stars(d, 260.0, 0.02, 0.9, pix, 0.3) * sm(0.25, 0.7, d.y);
    vec4 c = d.y > 0.0 ? livingWind(d, WIND / 3.6) : vec4(0.0);
    clear = clear * (1.0 - c.a) + c.rgb;
    o = mix(clear, o, land);
  }
  if (d.y < 0.0) {
    vec4 m = living(d);
    o = o * (1.0 - m.a) + m.rgb;
  }
  // Seeds and dust floating by, lit by the last of the sun.
  float g = max(dot(d, SUN), 0.0);
  float f = sparks(d, 6.0, 20.0, 0.05, 0.006, vec3(0.05, -0.02, 0.0), 0.7, pix) + sparks(d, 11.0, 34.0, 0.05, 0.008, vec3(0.06, -0.02, 0.02), 0.7, pix);
  return o + vec3(1.0, 0.5, 0.22) * f * (0.10 + 0.6 * g * g);
}
