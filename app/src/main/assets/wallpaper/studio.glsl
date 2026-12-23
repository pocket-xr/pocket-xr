// Studio: a quiet round room for films, at its real size round you. Slim wooden fins line the wall, washed with warm light
// from the floor and cooler light from above; a thin ring of light floats overhead; the floor is dark and polished.

vec4 bakeRidges(float az) { return vec4(0.0); }
vec4 bakeSky(vec3 d) { return vec4(0.0); }

const float EYE = 1.6;       // your eyes above the floor, metres
const float ROOM = 8.5;      // the wall's distance
const float HIGH = 3.6;      // the ceiling above your eyes
const float RING_R = 5.2;    // the ring of light: its radius and its height above your eyes
const float RING_Y = 2.75;
const float FINS = 168.0;

// The lights breathe very slowly, never together.
float breath(float n) { return 1.0 + 0.10 * sin(uTime * turnsPerLoop(230.0) + n * 2.1) * sm(0.0, 1.0, uTime); }

// The wall at azimuth az and height h above the floor. pix_ is how many fins one pixel covers.
vec3 wall(float az, float h, float blur) {
  float front = 0.5 + 0.5 * cos(az);
  float x = az / TAU * FINS;
  float f = fract(x) - 0.5;
  // Each fin: a lit face, a shaded side, a dark gap; smoothed away where fins are finer than pixels.
  float gap = sm(0.26, 0.26 + max(blur, 0.05), abs(f));
  float side = 0.72 + 0.5 * sm(-0.26, 0.26, f * (sin(az) > 0.0 ? -1.0 : 1.0));
  float fin = mix((1.0 - 0.90 * gap) * side, 0.62, sm(0.3, 1.0, blur));
  float grain = 0.82 + 0.36 * noiseT(vec3(floor(x) * 3.7, h * 0.9, 2.0)) * (1.0 - sm(0.3, 1.0, blur));
  // Pools of warm light thrown up from the floor, brighter to the sides than dead ahead where the film is.
  float lamps = 0.0;
  float lx = az / TAU * 14.0;
  float lf = fract(lx) - 0.5;
  float spread = 0.13 + 0.050 * h;
  lamps = exp(-lf * lf / (spread * spread)) * (0.40 + 0.60 * noiseT(vec3(floor(lx) * 5.3, 3.0, 9.0)));
  vec3 warm = vec3(1.0, 0.46, 0.17) * lamps * exp(-h * 0.62) * (0.62 - 0.30 * front) * breath(floor(lx));
  vec3 cool = vec3(0.16, 0.30, 0.52) * exp(-(EYE + HIGH - h) * 0.8) * 0.34 * breath(9.0);
  vec3 wood = vec3(0.62, 0.44, 0.31);
  return wood * grain * fin * (warm + cool + vec3(0.016, 0.0135, 0.012));
}

// The ring's own light toward a ray, and its glow in the air.
vec3 halo(vec3 from, vec3 d, float pix) {
  float t = (RING_Y - from.y) / (abs(d.y) < 1e-3 ? 1e-3 : d.y);
  if (t <= 0.0) return vec3(0.0);
  float off = abs(length(from.xz + d.xz * t) - RING_R);
  float across = off * max(abs(d.y), 0.12);                 // seen edge on it is thinner
  float w = max(0.020, pix * t * 0.8);
  vec3 c = vec3(1.0, 0.74, 0.48) * breath(4.0);
  return c * (exp(-across * across / (w * w)) * 1.5 + 0.030 / (1.0 + across * across * 90.0)) * exp(-t * 0.02);
}

vec3 room(vec3 from, vec3 d, float pix, float soft) {
  // Out to the round wall.
  float a = max(dot(d.xz, d.xz), 1e-6), b = dot(from.xz, d.xz), c = dot(from.xz, from.xz) - ROOM * ROOM;
  float t = (-b + sqrt(max(b * b - a * c, 0.0))) / a;
  float y = from.y + d.y * t;
  vec3 o;
  if (y > HIGH) {
    // The ceiling: dark, holding the ring's glow.
    float tc = (HIGH - from.y) / d.y;
    float r = length(from.xz + d.xz * tc);
    float g = (r - RING_R) * (r - RING_R);
    o = vec3(0.0065, 0.0062, 0.0065) + vec3(1.0, 0.70, 0.44) * 0.030 / (1.0 + g * 2.6);
  } else {
    vec2 p = from.xz + d.xz * t;
    float az = atan(p.x, -p.y);
    o = wall(az, max(y + EYE, 0.0), pix * t / ROOM * FINS / TAU * (1.0 + soft * 30.0) / max(sqrt(a), 0.2));
  }
  return o + halo(from, d, pix * (1.0 + soft * 12.0));
}

vec4 bakeLiving(vec3 d, float t) { return vec4(0.0); }

vec3 live(vec3 d, float pix) {
  vec3 o;
  float flat_ = max(length(d.xz), 1e-4);
  float t = (EYE + uEye.y) / max(-d.y, 1e-4);
  vec2 p = uEye.xz + d.xz * t;
  if (d.y < 0.0 && dot(p, p) < ROOM * ROOM) {
    // The floor: polished dark stone, mirroring the room more the lower you look along it.
    float fres = 0.10 + 0.75 * pow(1.0 + d.y, 5.0);
    float r = length(p);
    float left = ROOM - r;
    vec3 m = room(vec3(p.x, -EYE, p.y), vec3(d.x, -d.y, d.z), pix, 0.6);
    float az = atan(p.x, -p.y);
    float lx = fract(az / TAU * 14.0) - 0.5;
    vec3 spill = vec3(1.0, 0.44, 0.16) * exp(-left * 1.3) * (0.4 + 0.6 * exp(-lx * lx * 18.0)) * 0.10;
    vec3 under = vec3(1.0, 0.72, 0.46) * 0.018 / (1.0 + (r - RING_R) * (r - RING_R) * 0.6);
    float stone = 0.75 + 0.5 * fbmT(vec3(p * 1.3, 5.0), 3);
    o = m * fres + (spill + under) * 0.35 * stone + vec3(0.0022, 0.0020, 0.0020) * stone;
  } else o = room(uEye, d, pix, 0.0);
  float f = sparks(d, 5.5, 22.0, 0.05, 0.004, vec3(0.012, 0.02, 0.0), 0.9, pix) + sparks(d, 7.5, 30.0, 0.05, 0.005, vec3(-0.012, 0.015, 0.01), 0.9, pix);
  return o + vec3(1.0, 0.72, 0.45) * f * 0.12 * sm(-0.25, 0.3, d.y);
}
