// Above the clouds: sunrise over a sea of cloud, a few high peaks standing out of it like islands.

const vec3 SUN = vec3(0.4676, 0.0872, -0.8796);   // a few degrees up, ahead and to the right

Land land() { return Land(vec2(51.2, 12.4), 4.9, 0.055, 9.0, 20.0, 85.0, 2.9); }

vec4 bakeRidges(float az) { return vec4(max(skyline(land(), az), -0.02), 0.0, 0.0, 0.0); }

vec3 dawn(vec3 d) {
  float y = max(d.y, 0.0);
  vec2 flat_ = normalize(d.xz + vec2(1e-5, 0.0));
  float near = 0.5 + 0.5 * dot(flat_, normalize(SUN.xz));
  vec3 low = mix(vec3(0.30, 0.24, 0.40), vec3(1.05, 0.52, 0.24), near * near);
  vec3 mid = mix(vec3(0.17, 0.22, 0.46), vec3(0.62, 0.42, 0.44), near * near);
  vec3 o = mix(low, mid, sm(0.0, 0.16, y));
  o = mix(o, vec3(0.095, 0.19, 0.46), sm(0.08, 0.42, y));
  o = mix(o, vec3(0.022, 0.060, 0.20), sm(0.35, 1.0, y));
  float g = max(dot(d, SUN), 0.0);
  o += vec3(1.6, 0.85, 0.38) * (pow(g, 220.0) * 1.2 + pow(g, 24.0) * 0.35 + pow(g, 5.0) * 0.12);
  return o * 0.36;
}

vec4 bakeSky(vec3 d) {
  Land l = land();
  float ridge = texture(uRidges, vec2(azOf(d) / TAU + 0.5, 0.5)).r;
  if (d.y > sin(ridge) + 0.012) {
    // High thin cloud, combed out by the wind.
    vec3 o = dawn(d);
    vec2 p = d.xz / max(d.y, 0.05);
    vec2 w = p * 0.9 + 1.4 * vec2(fbmH(vec3(p * 0.7, 3.0), 4), fbmH(vec3(p * 0.7, 9.0), 4));
    float fibre = fbmH(vec3(w.x * 1.2 + w.y * 0.5, w.y * 7.0 - w.x * 2.0, 21.0), 7);
    float cirrus = sm(0.50, 0.82, fibre) * sm(0.42, 0.62, fbmH(vec3(p * 0.55, 33.0), 4)) * sm(0.05, 0.25, d.y);
    float g = max(dot(d, SUN), 0.0);
    o = mix(o, vec3(0.55, 0.36, 0.32) * (0.42 + 0.9 * pow(g, 6.0)), cirrus * 0.6);
    return vec4(o, 9.0);
  }
  d = underSkyline(d, ridge);
  float r = landHit(l, d);
  if (r < 0.0) return vec4(dawn(vec3(d.x, 0.0, d.z)) * 0.7, 9.0);
  vec2 p = normalize(d.xz) * r;
  vec3 n = landNormal(l, p, r);
  float h = landAt(l, p, 7);
  float grit = fbmH(vec3(p * 14.0, h * 22.0), 5);
  float snow = sm(0.42, 0.60, n.y + (grit - 0.5) * 0.4);
  vec3 albedo = mix(vec3(0.10, 0.085, 0.08) * (0.6 + 0.8 * grit), vec3(0.80, 0.82, 0.88), snow);
  float lit = max(dot(n, SUN), 0.0) * landLight(l, p, SUN);
  vec3 c = albedo * (vec3(1.3, 0.58, 0.28) * lit + vec3(0.055, 0.075, 0.16) * (0.6 + 0.4 * n.y));
  return vec4(mix(c, dawn(normalize(vec3(d.x, 0.0, d.z))) * 0.9, 1.0 - exp(-r / 70.0)), r / 100.0);
}

const vec2 WIND = vec2(0.008, 0.003);

vec4 bakeLiving(vec3 d, float t) {
  if (d.y > 0.02) return vec4(0.0);
  vec3 air = dawn(normalize(vec3(d.x, 0.01, d.z)));
  Clouds c = Clouds(-2.9, -0.30, 1.5, 0.42, WIND, SUN, vec3(0.80, 0.34, 0.17), vec3(0.085, 0.105, 0.225), vec3(0.028, 0.038, 0.095), air, 60.0);
  vec4 o = cloudsToward(c, vec3(d.x, min(d.y, -0.004), d.z), t, texture(uSky, uvOf(d)).a * 100.0);
  // Past the last cloud there is only bright haze.
  float far_ = sm(-0.05, -0.008, d.y);
  vec3 deep = mix(vec3(0.022, 0.034, 0.085), air * 0.85, sm(-0.5, -0.02, d.y));
  o.rgb += deep * (1.0 - o.a) * (texture(uSky, uvOf(d)).a > 5.0 ? 1.0 : 0.25);
  o.a = mix(o.a, 1.0, texture(uSky, uvOf(d)).a > 5.0 ? 1.0 : 0.25);
  return o * (1.0 - sm(-0.004, 0.004, d.y));
}

vec3 live(vec3 d, float pix) {
  float ridge = ridges(azOf(d)).r;
  vec3 o = sky(d).rgb;
  if (d.y < sin(ridge) + 0.022) o = mix(skyOver(d, azOf(d), ridge).rgb, o, below(d.y, sin(ridge), pix));
  // The sun itself, small and soft.
  float ang = 2.0 * asin(min(length(d - SUN) * 0.5, 1.0));
  o += vec3(2.6, 1.9, 1.2) * (1.0 - sm(0.011 - pix, 0.013 + pix, ang)) * (1.0 - below(d.y, sin(ridge), pix));
  if (d.y < 0.01) {
    vec4 c = livingWind(d, WIND / 1.2);
    o = o * (1.0 - c.a) + c.rgb;
  }
  // Ice crystals glinting in the thin air.
  float g = max(dot(d, SUN), 0.0);
  float f = sparks(d, 7.0, 30.0, 0.06, 0.004, vec3(0.10, 0.03, 0.0), 0.9, pix) + sparks(d, 12.0, 44.0, 0.06, 0.005, vec3(0.12, 0.03, 0.02), 0.9, pix);
  return o + vec3(1.4, 1.0, 0.7) * f * (0.1 + g * g);
}
