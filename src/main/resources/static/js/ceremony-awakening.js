import {createEnergyRenderer} from './ceremony-energy.js';

async function startAwakening() {
  if (!CSS.supports('animation', 'none') || !HTMLImageElement.prototype.decode) return;
  const scene = document.querySelector('.ceremony');
  const dust = scene.querySelector('.awakening-dust');
  const draw = createEnergyRenderer(scene);
  if (!draw) return;
  scene.setAttribute('data-awakening-loading', '');
  try {
    const backgroundImages = [scene, scene.querySelector('.ceremony-title')].map(element => {
      const url = getComputedStyle(element).backgroundImage.match(/url\("?(.*?)"?\)/)?.[1];
      const image = new Image();
      image.src = url;
      return image;
    });
    await Promise.all([...scene.querySelectorAll('img'), ...backgroundImages].map(image => image.decode()));
  } catch {
    scene.removeAttribute('data-awakening-loading');
    return;
  }

  const motion = matchMedia('(prefers-reduced-motion: reduce)');
  const phases = [
    ['final-moment', 3000],
    ['gathering', 4000],
    ['pedestal', 1000],
    ['cup', 2000],
    ['awakening', 2000],
    ['settled', 0]
  ];

  for (let index = 0; index < 32; index++) {
    const mote = document.createElement('i');
    const angle = index * 2.399963;
    const radius = 0.25 + ((index * 11) % 32) / 43;
    mote.style.setProperty('--x', `${50 + Math.cos(angle) * radius * 48}%`);
    mote.style.setProperty('--y', `${54 + Math.sin(angle) * radius * 44}%`);
    mote.style.setProperty('--drift', `${((index * 7) % 13 - 6) / 5}cqw`);
    mote.style.setProperty('--size', `${0.08 + (index % 5) * 0.025}cqw`);
    mote.style.setProperty('--period', `${4.4 + (index % 9) * 0.33}s`);
    mote.style.setProperty('--delay', `-${(index * 17) % 61 / 10}s`);
    dust.append(mote);
  }

  const started = performance.now();
  let timer;
  let frame;
  let lastFrame = -Infinity;
  let skipOpening = motion.matches;
  const listeners = new AbortController();

  function showPhase() {
    let boundary = 0;
    const elapsed = performance.now() - started;
    for (const [phase, duration] of phases) {
      boundary += duration;
      if (phase === 'settled' || (!skipOpening && elapsed < boundary)) {
        if (scene.dataset.awakeningPhase !== phase) {
          scene.style.setProperty('--phase-duration', `${duration}ms`);
          scene.dataset.awakeningPhase = phase;
        }
        if (duration) timer = setTimeout(showPhase, Math.ceil(boundary - elapsed));
        return;
      }
    }
  }

  function render(now) {
    if (now - lastFrame >= 1000 / 31) {
      draw(skipOpening ? Math.max(12, (now - started) / 1000) : (now - started) / 1000, motion.matches);
      lastFrame = now;
    }
    if (!motion.matches && !document.hidden) frame = requestAnimationFrame(render);
  }

  function resumeRenderer() {
    cancelAnimationFrame(frame);
    lastFrame = -Infinity;
    if (!document.hidden) frame = requestAnimationFrame(render);
  }

  motion.addEventListener('change', () => {
    if (motion.matches) {
      clearTimeout(timer);
      skipOpening = true;
      showPhase();
    }
    resumeRenderer();
  }, {signal: listeners.signal});
  document.addEventListener('visibilitychange', resumeRenderer, {signal: listeners.signal});
  window.addEventListener('pagehide', event => {
    cancelAnimationFrame(frame);
    if (!event.persisted) {
      clearTimeout(timer);
      listeners.abort();
    }
  }, {signal: listeners.signal});
  window.addEventListener('pageshow', event => {
    if (event.persisted) resumeRenderer();
  }, {signal: listeners.signal});
  showPhase();
  scene.removeAttribute('data-awakening-loading');
  resumeRenderer();
}

startAwakening();
