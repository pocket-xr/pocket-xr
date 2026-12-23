// Every frame, in place of the live pass: main_bake_still's picture, one read a pixel.
uniform float uGain;
in vec3 vTop;
in vec3 vBottom;
in float vRow;
out vec4 fragColor;
void main() {
  vec3 c = sky(normalize(mix(vTop, vBottom, vRow))).rgb;
  float n = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
  fragColor = vec4(max(c * uGain + (n - 0.5) / 255.0, 0.0), 1.0);
}
