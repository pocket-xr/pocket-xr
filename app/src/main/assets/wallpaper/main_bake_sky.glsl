// Once, a band of rows a frame: bakeSky into the still picture (u: azimuth from behind, left to right; v: vOf the elevation).
uniform vec2 uSize;
out vec4 fragColor;
void main() {
  vec2 uv = gl_FragCoord.xy / uSize;
  fragColor = bakeSky(dirOf((uv.x - 0.5) * TAU, elOf(uv.y)));
}
