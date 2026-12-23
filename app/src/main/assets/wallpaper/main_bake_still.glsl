// For a phone too slow to keep the scene moving (WallpaperLoad): once, a band of rows a frame, the whole scene as it is now,
// seen from its middle, as panel values before the brightness. main_still.glsl shows it. Laid out as bakeSky's picture.
uniform vec2 uSize;
out vec4 fragColor;
void main() {
  vec2 uv = gl_FragCoord.xy / uSize;
  vec3 d = dirOf((uv.x - 0.5) * TAU, elOf(uv.y));
  float pix = max(length(fwidth(d)) * 0.75, 1e-5);
  fragColor = vec4(tone(live(d, pix)), 1.0);
}
