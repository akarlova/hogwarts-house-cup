const ROSE = {
  GRYFFINDOR: [[308, 352], [288, 397], [377, 439], [498, 398], [616, 308], [742, 315], [889, 330]],
  HUFFLEPUFF: [[505, 403], [485, 444], [565, 474], [663, 430], [707, 359], [824, 349], [891, 355]],
  RAVENCLAW: [[1093, 402], [1108, 451], [1036, 477], [952, 430], [905, 383], [789, 368], [710, 377]],
  SLYTHERIN: [[1292, 356], [1310, 405], [1213, 441], [1104, 406], [975, 329], [853, 327], [708, 346]]
};

const CLIMB = {
  GRYFFINDOR: [[889, 330], [880, 351], [805, 364], [734, 349], [733, 294], [770, 246], [834, 213], [849, 174], [805, 143]],
  HUFFLEPUFF: [[891, 355], [880, 386], [808, 391], [747, 365], [743, 320], [786, 275], [843, 239], [855, 189], [810, 143]],
  RAVENCLAW: [[710, 377], [731, 399], [813, 406], [880, 377], [868, 324], [824, 284], [765, 247], [746, 197], [794, 143]],
  SLYTHERIN: [[708, 346], [724, 370], [812, 380], [882, 347], [865, 296], [814, 257], [754, 214], [755, 176], [795, 143]]
};

const clamp = value => Math.max(0, Math.min(1, value));
const mix = (from, to, amount) => from + (to - from) * amount;
const smooth = value => value * value * (3 - 2 * value);
const MOUTH_Y = 127;

// Trace the upper edge of the front lip in the original cup PNG at scene scale.
const bowlOpening = new Path2D();
bowlOpening.moveTo(560, -160);
bowlOpening.lineTo(1040, -160);
bowlOpening.lineTo(871, 139);
bowlOpening.bezierCurveTo(854, 129, 825, 126, 800, 126);
bowlOpening.bezierCurveTo(775, 126, 746, 129, 729, 139);
bowlOpening.closePath();

const rimSurface = new Path2D();
rimSurface.moveTo(729, 139);
rimSurface.bezierCurveTo(746, 129, 775, 126, 800, 126);
rimSurface.bezierCurveTo(825, 126, 854, 129, 871, 139);
rimSurface.bezierCurveTo(853, 141, 825, 135, 800, 135);
rimSurface.bezierCurveTo(775, 135, 747, 141, 729, 139);
rimSurface.closePath();

function hash(x, y) {
  let value = Math.imul(x, 1597334677) ^ Math.imul(y, 3812015801);
  value = Math.imul(value ^ (value >>> 16), 2246822519);
  return ((value ^ (value >>> 13)) >>> 0) / 4294967296;
}

function noise(x, y) {
  const ix = Math.floor(x);
  const iy = Math.floor(y);
  const dx = smooth(x - ix);
  const dy = smooth(y - iy);
  return mix(mix(hash(ix, iy), hash(ix + 1, iy), dx), mix(hash(ix, iy + 1), hash(ix + 1, iy + 1), dx), dy);
}

function surface(width, height) {
  const canvas = document.createElement('canvas');
  canvas.width = width;
  canvas.height = height;
  return canvas.getContext('2d');
}

function bloom(color) {
  const ctx = surface(48, 48);
  const gradient = ctx.createRadialGradient(24, 24, 0, 24, 24, 24);
  gradient.addColorStop(0, color);
  gradient.addColorStop(.28, color + '75');
  gradient.addColorStop(.68, color + '19');
  gradient.addColorStop(1, color + '00');
  ctx.fillStyle = gradient;
  ctx.fillRect(0, 0, 48, 48);
  return ctx.canvas;
}

function curve(points) {
  const samples = 128;
  return Array.from({length: samples + 1}, (_, index) => {
    const step = Math.min(points.length - 2, Math.floor(index / samples * (points.length - 1)));
    const t = index / samples * (points.length - 1) - step;
    const p0 = points[Math.max(step - 1, 0)];
    const p1 = points[step];
    const p2 = points[step + 1];
    const p3 = points[Math.min(step + 2, points.length - 1)];
    return p1.map((start, i) => {
      const a = p0[i], b = p2[i], c = p3[i];
      return .5 * (2 * start + (b - a) * t + (2 * a - 5 * start + 4 * b - c) * t * t
        + (3 * start - a - 3 * b + c) * t * t * t);
    });
  });
}

function paintFlow(ctx, path, house, time, progress, tail, strength, rising) {
  if (progress <= tail) return;
  const last = path.length - 1;
  const spread = rising ? .66 : 1;
  const start = Math.floor(last * tail);
  const limit = Math.max(1, Math.floor(last * progress));
  const trailFade = p => tail > 0 ? smooth(clamp((p - tail) * 11)) : 1;
  for (let i = start; i < limit; i += 2) {
    const p = i / last;
    const [x, y] = path[i];
    const head = clamp((progress - p) * 9);
    const wave = .5 + .5 * Math.sin(p * 17 - time * 3.8 + house.seed);
    const width = (64 + 31 * wave) * spread * (.60 + .40 * Math.sin(Math.PI * p));
    const envelope = head * trailFade(p) * (.42 + .58 * Math.sin(Math.PI * p));
    ctx.globalAlpha = strength * (.13 + wave * .15) * envelope;
    ctx.drawImage(house.mist, x - width / 2, y - width * .32 + 6 * Math.sin(p * 39 - time * 3),
      width, width * .64);
    ctx.globalAlpha *= .34 + wave * .24;
    ctx.drawImage(house.light, x - width * .28, y - width * .12, width * .56, width * .24);
  }

  if (limit - start > 3) {
    const [startX, startY] = path[start];
    const [endX, endY] = path[limit];
    const gradient = ctx.createLinearGradient(startX, startY, endX, endY);
    const crest = .5 + .5 * Math.sin(time * 2.8 + house.seed);
    gradient.addColorStop(0, house.spark + '00');
    gradient.addColorStop(.18, house.spark + '65');
    gradient.addColorStop(.37 + crest * .27, house.spark + 'ac');
    gradient.addColorStop(1, house.spark + '00');
    ctx.strokeStyle = gradient;
    for (const offset of [-1, 1]) {
      ctx.globalAlpha = strength * (offset === 1 ? .66 : .44);
      ctx.lineWidth = (offset === 1 ? 1.75 : 1.17) * spread;
      ctx.beginPath();
      ctx.moveTo(startX, startY);
      for (let i = start + 1; i <= limit; i++) {
        const [x, y] = path[i];
        const p = i / last;
        const ripple = Math.sin(p * 28 - time * 4 + offset * 1.1) * 4;
        ctx.lineTo(x, y + (offset * 8 + ripple) * spread * smooth(clamp((p - tail) * 12)));
      }
      ctx.stroke();
    }
  }

  for (let n = 0; n < (rising ? 5 : 9); n++) {
    const seed = hash(n, house.seed);
    const p = (seed + time * (.38 + hash(n, 43) * .28)) % 1;
    if (p >= progress || p < tail) continue;
    const [x, y] = path[Math.floor(p * last)];
    const drift = (hash(n, 67) - .5) * 29 * spread;
    const size = 2 + hash(n, 97) * 4;
    ctx.globalAlpha = strength * (.14 + .36 * Math.pow(Math.sin((p + seed) * 14), 6))
      * clamp((progress - p) * 8) * trailFade(p);
    ctx.drawImage(house.light, x - size / 2 + drift * .5,
      y - size / 2 + drift * Math.sin(p * 9 + time + seed * 8), size, size);
  }
}

function paintFire(ctx, fire, houses, gold, time, intensity, burst, trophyDrop) {
  if (intensity <= 0) return;
  const grand = houses.length === 4;
  const {width, height, data} = fire.pixels;
  const lift = (grand ? 187 : 174) * (.79 + .29 * intensity + .34 * burst);
  const span = (grand ? 168 : 151) * (1 + .23 * burst);
  const base = MOUTH_Y + 12;

  // The mouth pins the base. Turbulence advects upwards and widens towards the tip.
  for (let y = 0; y < height; y++) {
    const rise = 1 - y / (height - 1);
    const sway = (noise(time * 2.6, rise * 5.5) - .5) * rise * .53
      + Math.sin(time * 4.5 - rise * 9) * rise * .13;
    const edge = Math.pow(1 - rise, .60) * (.86 + .20 * noise(time * 3 + 40, rise * 8));
    const baseFade = clamp((1 - rise) * 5) * clamp(.40 + rise * 13);
    const taper = clamp((1 - rise) * 4) * smooth(clamp((base + trophyDrop - lift * rise) / 23));
    for (let x = 0; x < width; x++) {
      const index = (y * width + x) * 4;
      const nx = x / (width - 1) * 2 - 1;
      const body = clamp(1 - Math.abs(nx - sway) / Math.max(.05, edge));
      if (!body) {
        data[index + 3] = 0;
        continue;
      }
      const drift = rise * 5.6 - time * 5;
      const turbulence = noise(nx * 4.7 + sway * 3, drift)
        * .63 + noise(nx * 10.6 - time * .8, drift * 2.2) * .37;
      const layer = clamp(body * 1.65 + turbulence * 1.13 - .67 - rise * .21);
      const heat = Math.pow(layer, 2.6) * (.70 + .30 * (1 - rise));
      const palette = clamp((nx - sway) / Math.max(.30, edge) * .68 + .5
        + (turbulence - .5) * (.30 + rise * .39));
      const colorIndex = palette * (houses.length - 1);
      const left = Math.floor(colorIndex);
      const a = houses[left].rgb;
      const b = houses[Math.min(left + 1, houses.length - 1)].rgb;
      const tinted = colorIndex - left;
      const luminous = clamp(heat * (grand ? .79 : .69) + burst * .13);
      data[index] = mix(mix(a[0], b[0], tinted), 255, luminous);
      data[index + 1] = mix(mix(a[1], b[1], tinted), grand ? 219 : 245, luminous);
      data[index + 2] = mix(mix(a[2], b[2], tinted), grand ? 137 : 208, luminous);
      data[index + 3] = 255 * clamp(layer * taper * (1.02 + .18 * burst)) * baseFade;
    }
  }
  fire.ctx.putImageData(fire.pixels, 0, 0);

  ctx.globalAlpha = intensity * (.25 + .24 * burst);
  ctx.drawImage(gold, 727, MOUTH_Y - lift * .62, 146, lift * .76);
  ctx.globalAlpha = intensity;
  ctx.drawImage(fire.ctx.canvas, 800 - span / 2, base - lift, span, lift);

  for (let n = 0; n < 30; n++) {
    const house = houses[n % houses.length];
    const seed = hash(n, 117);
    const rise = (seed + time * (.78 + hash(n, 21) * .58)) % 1;
    const x = 800 + (hash(n, 43) - .5) * (56 + rise * 93) + Math.sin(time * 4 - rise * 9 + seed * 8) * rise * 12;
    const size = 1.5 + hash(n, 34) * 3;
    const y = MOUTH_Y - rise * lift;
    ctx.globalAlpha = intensity * Math.sin(Math.PI * rise) * (.32 + .35 * burst)
      * smooth(clamp((y + trophyDrop) / 23));
    ctx.drawImage(n % 5 === 0 ? gold : house.light, x, y, size, size * 1.35);
  }
}

export function createEnergyRenderer(scene) {
  const back = scene.querySelector('.awakening-energy-back').getContext('2d');
  const front = scene.querySelector('.awakening-energy-front').getContext('2d');
  if (!back || !front) return null;
  const trophyDrop = 9 * parseFloat(getComputedStyle(scene).getPropertyValue('--awakening-trophy-drop'));
  for (const ctx of [back, front]) {
    ctx.canvas.width = 1120;
    ctx.canvas.height = 630;
    ctx.setTransform(.7, 0, 0, .7, 0, 0);
  }

  const houses = [...scene.querySelectorAll('.ceremony-banners [data-winner="true"]')].map((banner, seed) => {
    const style = getComputedStyle(banner);
    const glow = style.getPropertyValue('--glow').trim();
    const spark = style.getPropertyValue('--spark').trim();
    const code = banner.dataset.house;
    return {
      spark, seed: seed + 8, rgb: glow.slice(1).match(/../g).map(part => parseInt(part, 16)),
      mist: bloom(glow), light: bloom(spark),
      path: curve(ROSE[code]).map(([x, y], index, path) => [
        x, y + trophyDrop * smooth(clamp(2 * index / (path.length - 1) - 1))
      ]),
      climb: curve(CLIMB[code])
    };
  });
  const gold = bloom('#ffd182');
  const fireCtx = surface(88, 76);
  const fire = {ctx: fireCtx, pixels: fireCtx.createImageData(88, 76)};

  return (elapsed, reduced) => {
    for (const ctx of [back, front]) {
      ctx.clearRect(0, 0, 1600, 900);
      ctx.globalCompositeOperation = 'lighter';
    }
    if (elapsed < 3) return;
    const time = reduced ? 16 : elapsed;
    const inbound = smooth(clamp((elapsed - 3) / 3.1));
    const climb = smooth(clamp((elapsed - 8.2) / 1.8));
    const inboundTail = smooth(clamp((elapsed - 10.36) / 1.28));
    const climbTail = smooth(clamp((elapsed - 10.92) / 1.08));
    for (const house of houses) {
      paintFlow(back, house.path, house, time, inbound, inboundTail, 1, false);
    }
    front.save();
    front.translate(0, trophyDrop);
    for (const house of houses) paintFlow(front, house.climb, house, time, climb, climbTail, .83, true);

    const ignition = elapsed - 10;
    const burst = reduced || ignition < 0 ? 0 : Math.pow(Math.sin(Math.PI * clamp(ignition / 1.16)), 2);
    const flame = ignition < 0 ? 0 : smooth(clamp(ignition / .27)) * (.88 + .12 * burst);
    const rim = climb * (.24 + .22 * burst + .12 * flame);
    front.save();
    front.clip(bowlOpening);
    for (const [index, house] of houses.entries()) {
      const x = 800 + (index - (houses.length - 1) / 2) * 17;
      front.globalAlpha = rim * .75;
      front.drawImage(house.mist, x - 42, MOUTH_Y - 12, 84, 34);
    }
    front.globalAlpha = rim * .69;
    front.drawImage(gold, 752, MOUTH_Y - 13, 96, 25);
    paintFire(front, fire, houses, gold, time, flame, burst, trophyDrop);
    front.restore();
    front.save();
    front.clip(rimSurface);
    front.globalAlpha = rim * .62;
    front.drawImage(gold, 735, MOUTH_Y - 6, 130, 17);
    front.restore();
    front.restore();
    back.globalAlpha = 1;
  };
}
