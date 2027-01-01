// Renders Pocket XR's wallpaper scenes on a PC exactly as the app draws them (the same shader files, the same bake and
// live passes), for reviewing art and for the phone's preview tiles.
//
//   node tools/wallpaper-preview/render.js <jobs.json>
//
// Each job: { scene, out, kind: "glasses" | "sphere" | "first", w, h, yaw, pitch, hfov, vfov, time, gain, lift, eye, frames, fps }
// "glasses" is a view through a camera (one eye of the Aura is about 61 by 36 degrees at 1920 by 1080); "sphere" the
// whole 360 picture. eye is the eye's place in metres, [x, y, z] (default the middle), for checking depth. lift (for the
// phone's tiles) raises dark values by that power, as a phone in daylight is far brighter than the glasses' dark-adapted
// view. An out ending .jpg is written as JPEG (quality 0.9), else PNG. With frames above 1, out has a %d for the frame's
// number and time moves on by 1/fps each, for a film. Add "ms": true to print how long a live pass takes here (software
// rendering: only good for comparing one scene with another). "still": true draws it as a phone too slow to keep it moving
// does: from the still picture of the whole scene (main_bake_still.glsl), "glasses" only. "light": true makes its living
// layer as a phone does that can't keep up with the full one (Wallpaper.Live.LIGHT: half as wide and high, fewer steps).
// Needs Playwright with Chromium (WebGL 2 in software is fine, just slow).
//
// "first": the still picture of the whole scene as the app lays it out (main_bake_still.glsl), w by h, for showing while
// the phone makes the scene itself (assets/wallpaper/first): node tools/wallpaper-preview/render.js tools/wallpaper-preview/first.json
//
// The phone's tiles (assets/wallpaper/previews): node tools/wallpaper-preview/render.js tools/wallpaper-preview/previews.json
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');

const dir = process.env.WALLPAPER_DIR || path.join(__dirname, '..', '..', 'app', 'src', 'main', 'assets', 'wallpaper');
const read = (f) => fs.readFileSync(path.join(dir, f), 'utf8');
// Wallpaper.Live's sizes. WALLPAPER_SCALE=0.5 bakes at half of them, for quick looks.
const K = Number(process.env.WALLPAPER_SCALE || 1);
const SIZES = { skyW: 6144 * K, skyH: 1344 * K, livingW: 2560 * K, livingH: 1024 * K, ridgeW: 8192 };
// Seconds between the living layer's pictures: Wallpaper.Scene.livingS.
const LIVING_S = JSON.parse(fs.readFileSync(path.join(__dirname, 'living.json'), 'utf8'));

function program(scene, main, light) {
  return '#version 300 es\n' + (light ? '#define LIGHT\n' : '') + read('common.glsl') + '\n' + read(scene + '.glsl') + '\n' + read(main);
}

async function main() {
  const jobs = JSON.parse(fs.readFileSync(process.argv[2], 'utf8'));
  const browser = await chromium.launch({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
  const page = await browser.newPage();
  page.on('console', (m) => { if (!/GPU stall|Driver Message/.test(m.text())) console.log('page:', m.text()); });
  await page.setContent('<canvas id=c></canvas>');
  await page.evaluate(setup, SIZES);
  for (const job of jobs) {
    const src = {
      liveVs: read('live.vert'), bakeVs: read('bake.vert'),
      live: program(job.scene, 'main_live.glsl'), sky: program(job.scene, 'main_bake_sky.glsl'),
      ridges: program(job.scene, 'main_bake_ridges.glsl'), living: program(job.scene, 'main_bake_living.glsl', job.light),
      bakeStill: program(job.scene, 'main_bake_still.glsl'), still: '#version 300 es\n' + read('common.glsl') + '\n' + read('main_still.glsl'),
    };
    const livingS = LIVING_S[job.scene] || 0;
    for (let i = 0; i < (job.frames || 1); i++) {
      const t0 = Date.now();
      const url = await page.evaluate((a) => window.drawScene(a), { src, job, livingS, time: (job.time || 0) + i / (job.fps || 30) });
      const out = job.out.replace(/%0?(\d*)d/, (_, n) => String(i).padStart(Number(n || 1), '0'));
      fs.mkdirSync(path.dirname(out), { recursive: true });
      fs.writeFileSync(out, Buffer.from(url.split(',')[1], 'base64'));
      if (!job.frames || i % 30 === 0) console.log('wrote', out, `${Date.now() - t0} ms`);
    }
  }
  await browser.close();
}

// In the page, once: the context, the noise texture and window.drawScene, which does the same passes as WallpaperGl.
function setup(S) {
  const c = document.getElementById('c');
  const gl = c.getContext('webgl2', { preserveDrawingBuffer: true, antialias: false });
  gl.getExtension('EXT_color_buffer_float');
  const compile = (type, s) => { const o = gl.createShader(type); gl.shaderSource(o, s); gl.compileShader(o); if (!gl.getShaderParameter(o, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(o)); return o; };
  const link = (vs, fs) => { const p = gl.createProgram(); gl.attachShader(p, compile(gl.VERTEX_SHADER, vs)); gl.attachShader(p, compile(gl.FRAGMENT_SHADER, fs)); gl.bindAttribLocation(p, 0, 'aPos'); gl.linkProgram(p); if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p)); return p; };
  const quad = gl.createBuffer();
  gl.bindBuffer(gl.ARRAY_BUFFER, quad);
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-0.5, -0.5, 0.5, -0.5, -0.5, 0.5, 0.5, 0.5]), gl.STATIC_DRAW);
  gl.enableVertexAttribArray(0);
  gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);

  // The noise texture: the hash's lattice, 64 a side, as WallpaperGl.makeNoise has it.
  const N = 64;
  const vals = new Float32Array(N * N * N);
  for (let z = 0; z < N; z++) for (let y = 0; y < N; y++) for (let x = 0; x < N; x++) {
    let h = (Math.imul(x, 374761393) + Math.imul(y, 668265263) + Math.imul(z, 1274126177)) >>> 0;
    h = Math.imul((h ^ (h >>> 13)) >>> 0, 1274126177) >>> 0;
    h = (h ^ (h >>> 16)) >>> 0;
    vals[(z * N + y) * N + x] = (h & 0xFFFFFF) / 16777216;
  }
  const wrap = (target, wrapT) => {
    for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.REPEAT], [gl.TEXTURE_WRAP_T, wrapT], [gl.TEXTURE_WRAP_R, gl.REPEAT]]) gl.texParameteri(target, k, v);
  };
  const noise = gl.createTexture();
  gl.bindTexture(gl.TEXTURE_3D, noise);
  gl.texImage3D(gl.TEXTURE_3D, 0, gl.R16F, N, N, N, 0, gl.RED, gl.FLOAT, vals);
  wrap(gl.TEXTURE_3D, gl.REPEAT);

  let cur = null;
  const uni = (p, n) => gl.getUniformLocation(p, n);
  const units = (p) => { gl.useProgram(p); gl.uniform1i(uni(p, 'uSky'), 0); gl.uniform1i(uni(p, 'uRidges'), 1); gl.uniform1i(uni(p, 'uNoise'), 2); gl.uniform1i(uni(p, 'uLiving'), 3); return p; };
  const bind = (unit, target, t) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(target, t); };
  const picture = (w, h) => {
    const t = gl.createTexture();
    bind(7, gl.TEXTURE_2D, t);
    gl.texStorage2D(gl.TEXTURE_2D, 1, gl.RGBA16F, w, h);
    wrap(gl.TEXTURE_2D, gl.CLAMP_TO_EDGE);
    return t;
  };
  // In bands, as the app does: one draw of the whole picture can outlast the browser's GPU watchdog.
  const bake = (p, w, h, attach, time) => {
    gl.bindFramebuffer(gl.FRAMEBUFFER, cur.fb);
    attach();
    gl.useProgram(p);
    gl.uniform2f(uni(p, 'uSize'), w, h);
    gl.uniform1f(uni(p, 'uTime'), time);
    gl.enable(gl.SCISSOR_TEST);
    gl.viewport(0, 0, w, h);
    for (let y = 0; y < h; y += 64) { gl.scissor(0, y, w, Math.min(64, h - y)); gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4); gl.finish(); }
    gl.disable(gl.SCISSOR_TEST);
    gl.bindFramebuffer(gl.FRAMEBUFFER, null);
  };
  function load(src, light) {
    if (cur && cur.key === src.live + !!light) return;
    if (cur) { for (const t of [cur.sky, cur.ridges, cur.living]) gl.deleteTexture(t); gl.deleteFramebuffer(cur.fb); }
    cur = { key: src.live + !!light, livingW: light ? S.livingW / 2 : S.livingW, livingH: light ? S.livingH / 2 : S.livingH, fb: gl.createFramebuffer(), layer: [null, null, null] };
    const none = () => { bind(0, gl.TEXTURE_2D, null); bind(3, gl.TEXTURE_2D_ARRAY, null); };
    bind(2, gl.TEXTURE_3D, noise);
    cur.ridges = picture(S.ridgeW, 1);
    none(); bind(1, gl.TEXTURE_2D, null); bind(7, gl.TEXTURE_2D, null);
    bake(units(link(src.bakeVs, src.ridges)), S.ridgeW, 1, () => gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, cur.ridges, 0), 0);
    bind(1, gl.TEXTURE_2D, cur.ridges);
    cur.sky = picture(S.skyW, S.skyH);
    none(); bind(7, gl.TEXTURE_2D, null);
    bake(units(link(src.bakeVs, src.sky)), S.skyW, S.skyH, () => gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, cur.sky, 0), 0);
    cur.living = gl.createTexture();
    bind(3, gl.TEXTURE_2D_ARRAY, cur.living);
    gl.texStorage3D(gl.TEXTURE_2D_ARRAY, 1, gl.RGBA16F, cur.livingW, cur.livingH, 3);
    wrap(gl.TEXTURE_2D_ARRAY, gl.CLAMP_TO_EDGE);
    cur.livingProg = units(link(src.bakeVs, src.living));
    cur.live = {};
    cur.src = src;
  }
  // The living layer's picture for key k, made unless it is there; returns its layer.
  function key(k, livingS) {
    const have = cur.layer.indexOf(k);
    if (have >= 0) return have;
    const l = ((k % 3) + 3) % 3;
    bind(0, gl.TEXTURE_2D, cur.sky); bind(1, gl.TEXTURE_2D, cur.ridges); bind(3, gl.TEXTURE_2D_ARRAY, null);
    bake(cur.livingProg, cur.livingW, cur.livingH, () => gl.framebufferTextureLayer(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, cur.living, 0, l), k * livingS);
    cur.layer[l] = k;
    return l;
  }

  window.drawScene = ({ src, job, livingS, time }) => {
    c.width = job.w; c.height = job.h;
    load(src, job.light);
    let live = [0, 0, 0, 1];
    if (livingS) {
      const k = Math.floor(time / livingS);
      const a = key(k, livingS), b = time > 0 ? key(k + 1, livingS) : a;
      live = [a, b, time / livingS - k, livingS];
    }
    // The eye: a projection and the head's turn, inverted, as SpaceRenderer gives WallpaperGl.
    const rad = Math.PI / 180;
    const kind = job.kind === 'sphere' ? 'sphere' : job.still ? 'still' : 'glasses';
    let whole = null;
    if (kind === 'still') {
      whole = gl.createTexture();
      bind(7, gl.TEXTURE_2D, whole);
      gl.texStorage2D(gl.TEXTURE_2D, 1, gl.RGB10_A2, S.skyW, S.skyH);
      wrap(gl.TEXTURE_2D, gl.CLAMP_TO_EDGE);
      const q = units(link(src.bakeVs, src.bakeStill));
      gl.uniform4f(uni(q, 'uLive'), ...live);
      gl.uniform3f(uni(q, 'uEye'), 0, 0, 0);
      bind(0, gl.TEXTURE_2D, cur.sky); bind(1, gl.TEXTURE_2D, cur.ridges); bind(2, gl.TEXTURE_3D, noise); bind(3, gl.TEXTURE_2D_ARRAY, cur.living); bind(7, gl.TEXTURE_2D, null);
      bake(q, S.skyW, S.skyH, () => gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, whole, 0), time);
    }
    if (job.kind === 'first') {
      const q = units(link(src.bakeVs, src.bakeStill));
      gl.uniform2f(uni(q, 'uSize'), job.w, job.h);
      gl.uniform1f(uni(q, 'uTime'), time);
      gl.uniform4f(uni(q, 'uLive'), ...live);
      gl.uniform3f(uni(q, 'uEye'), 0, 0, 0);
      bind(0, gl.TEXTURE_2D, cur.sky); bind(1, gl.TEXTURE_2D, cur.ridges); bind(2, gl.TEXTURE_3D, noise); bind(3, gl.TEXTURE_2D_ARRAY, cur.living); bind(7, gl.TEXTURE_2D, null);
      gl.viewport(0, 0, job.w, job.h);
      gl.enable(gl.SCISSOR_TEST);
      for (let y = 0; y < job.h; y += 64) { gl.scissor(0, y, job.w, Math.min(64, job.h - y)); gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4); gl.finish(); }
      gl.disable(gl.SCISSOR_TEST);
      return c.toDataURL('image/jpeg', 0.9);
    }
    let p = cur.live[kind];
    if (!p) {
      if (kind !== 'sphere') p = link(src.liveVs, kind === 'still' ? src.still : src.live);
      else {
        // The whole sphere: the live pass with a direction from each pixel's place in the picture.
        const vs = '#version 300 es\nlayout(location = 0) in vec2 aPos; out vec3 vTop; out vec3 vBottom; out float vRow; out vec2 vUv;\nvoid main(){ vUv = aPos + 0.5; vTop = vec3(0); vBottom = vec3(0); vRow = 0.0; gl_Position = vec4(aPos * 2.0, 0.0, 1.0); }';
        const fs = src.live.replace('vec3 d = normalize(mix(vTop, vBottom, vRow));', 'vec3 d = dirOf((vUv.x - 0.5) * TAU, (vUv.y - 0.5) * PI);').replace('in float vRow;', 'in float vRow;\nin vec2 vUv;');
        p = link(vs, fs);
      }
      cur.live[kind] = units(p);
    }
    gl.useProgram(p);
    if (kind !== 'sphere') {
      const tx = Math.tan(job.hfov * rad / 2), ty = Math.tan(job.vfov * rad / 2);
      const yaw = (job.yaw || 0) * rad, pitch = (job.pitch || 0) * rad;
      // Camera to world: pitch about x, then yaw about y (positive yaw looks right).
      const cy = Math.cos(yaw), sy = Math.sin(yaw), cp = Math.cos(pitch), sp = Math.sin(pitch);
      const R = (v) => { const y1 = v[1] * cp - v[2] * sp, z1 = v[1] * sp + v[2] * cp; return [v[0] * cy - z1 * sy, y1, v[0] * sy + z1 * cy]; };
      // inverse(P * V) maps ndc (x, y, 1, 1) to a point on the ray: build it directly, column major.
      const ex = R([tx, 0, 0]), ey = R([0, ty, 0]), ez = R([0, 0, -1]);
      const m = [ex[0], ex[1], ex[2], 0, ey[0], ey[1], ey[2], 0, 0, 0, 0, 0, ez[0], ez[1], ez[2], 1];
      gl.uniformMatrix4fv(uni(p, 'uInvTop'), false, m);
      gl.uniformMatrix4fv(uni(p, 'uInvBottom'), false, m);
      gl.uniform1f(uni(p, 'uRowBlend'), 0);
    }
    bind(0, gl.TEXTURE_2D, whole || cur.sky); bind(1, gl.TEXTURE_2D, cur.ridges); bind(2, gl.TEXTURE_3D, noise); bind(3, gl.TEXTURE_2D_ARRAY, cur.living);
    gl.uniform1f(uni(p, 'uTime'), time);
    gl.uniform4f(uni(p, 'uLive'), ...live);
    gl.uniform3f(uni(p, 'uEye'), ...(job.eye || [0, 0, 0]));
    gl.uniform1f(uni(p, 'uGain'), job.gain == null ? 1 : job.gain);
    gl.viewport(0, 0, job.w, job.h);
    const px = new Uint8Array(job.w * job.h * 4);
    const draw = () => { gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4); gl.readPixels(0, 0, job.w, job.h, gl.RGBA, gl.UNSIGNED_BYTE, px); };
    draw();
    if (job.ms) {
      const s = performance.now();
      for (let i = 0; i < 5; i++) draw();
      console.log(`${job.scene} yaw ${job.yaw || 0} pitch ${job.pitch || 0}: live pass ${((performance.now() - s) / 5).toFixed(0)} ms at ${job.w}x${job.h}`);
    }
    if (whole) gl.deleteTexture(whole);
    const jpeg = /\.jpe?g$/i.test(job.out);
    if (!job.lift) return c.toDataURL(jpeg ? 'image/jpeg' : 'image/png', 0.9);
    // Lifted, into a 2D canvas the right way up (it was read back bottom row first).
    const out = document.createElement('canvas');
    out.width = job.w; out.height = job.h;
    const g = out.getContext('2d');
    const img = g.createImageData(job.w, job.h);
    const lut = Uint8Array.from({ length: 256 }, (_, v) => Math.round(255 * Math.pow(v / 255, job.lift)));
    for (let y = 0; y < job.h; y++) for (let x = 0; x < job.w; x++) {
      const i = ((job.h - 1 - y) * job.w + x) * 4, o = (y * job.w + x) * 4;
      for (let ch = 0; ch < 3; ch++) img.data[o + ch] = lut[px[i + ch]];
      img.data[o + 3] = 255;
    }
    g.putImageData(img, 0, 0);
    return out.toDataURL(jpeg ? 'image/jpeg' : 'image/png', 0.9);
  };
}

main().catch((e) => { console.error(e.message); process.exit(1); });
