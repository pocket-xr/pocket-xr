// Again and again, a few rows a frame: bakeLiving at the time uTime into one picture of the living layer.
uniform vec2 uSize;
out vec4 fragColor;
void main() {
  vec2 uv = gl_FragCoord.xy / uSize;
  fragColor = min(bakeLiving(dirOf((uv.x - 0.5) * TAU, elOf(uv.y)), uTime), vec4(1000.0));
}
