import {createEnergyRenderer} from './ceremony-energy.js';

const WINNER_REVEAL = {
  competitive: [
    ['winner-names', 12000],
    ['victory-message', 14000],
    ['scores', 16000],
    ['decorations', 18000],
    ['closing-message', 20000]
  ],
  unity: [
    ['four-houses', 12000],
    ['one-hogwarts', 14000],
    ['one-company', 16000],
    ['scores', 17500],
    ['unity-message', 19000],
    ['friendship-wins', 21000]
  ]
};
const CEREMONY_COMPLETE = 22000;

export async function startAwakening(scene, completed = false, audio) {
  if (!CSS.supports('animation', 'none') || !HTMLImageElement.prototype.decode) return;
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
    const decoded = Promise.all([...scene.querySelectorAll('img'), ...backgroundImages].map(image => image.decode()));
    if (scene.dataset.revision) {
      const timeout = new Promise((_, reject) => {
        AbortSignal.timeout(15000).addEventListener('abort', reject, {once: true});
      });
      await Promise.race([decoded, timeout]);
    } else {
      await decoded;
    }
  } catch {
    if (scene.dataset.revision) throw new Error('Ceremony images unavailable');
    scene.removeAttribute('data-awakening-loading');
    return;
  }

  const motion = matchMedia('(prefers-reduced-motion: reduce)');
  const fullCeremony = scene.dataset.ceremonyMode === 'full';
  const revealPlan = fullCeremony ? WINNER_REVEAL[scene.dataset.winnerCount === '4' ? 'unity' : 'competitive'] : [];
  const revealGroups = revealPlan.map(([cue, at]) => ({
    cue, at, elements: scene.querySelectorAll(`[data-reveal="${cue}"]`)
  }));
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

  if (!completed) audio?.begin();
  const started = performance.now();
  let timer;
  let frame;
  let lastFrame = -Infinity;
  let skipOpening = completed || motion.matches;
  let nextReveal = 0;
  const listeners = new AbortController();

  function showReveal(elapsed) {
    const position = skipOpening ? CEREMONY_COMPLETE : elapsed;
    while (nextReveal < revealGroups.length && revealGroups[nextReveal].at <= position) {
      const {cue, at, elements} = revealGroups[nextReveal++];
      if (!skipOpening && position - at < 350) audio?.cue(cue, scene.dataset.winnerCount === '4');
      for (const element of elements) {
        element.style.setProperty('--reveal-delay', `${at - position}ms`);
        element.setAttribute('data-revealed', '');
      }
    }
    if (position >= CEREMONY_COMPLETE) {
      scene.setAttribute('data-ceremony-complete', '');
      return;
    }
    const next = revealGroups[nextReveal]?.at ?? CEREMONY_COMPLETE;
    timer = setTimeout(showPhase, Math.ceil(next - position));
  }

  function showPhase() {
    let boundary = 0;
    const elapsed = performance.now() - started;
    for (const [phase, duration] of phases) {
      boundary += duration;
      if (phase === 'settled' || (!skipOpening && elapsed < boundary)) {
        if (scene.dataset.awakeningPhase !== phase) {
          scene.style.setProperty('--phase-duration', `${duration}ms`);
          scene.dataset.awakeningPhase = phase;
          if (!skipOpening && elapsed - (boundary - duration) < 350) audio?.cue(phase);
        }
        if (duration) timer = setTimeout(showPhase, Math.ceil(boundary - elapsed));
        else if (fullCeremony) showReveal(elapsed);
        return;
      }
    }
  }

  function render(now) {
    if (now - lastFrame >= 1000 / 31) {
      draw(skipOpening ? 12 + (now - started) / 1000 : (now - started) / 1000, motion.matches);
      lastFrame = now;
    }
    if (!motion.matches && !document.hidden) frame = requestAnimationFrame(render);
  }

  function resumeRenderer() {
    cancelAnimationFrame(frame);
    lastFrame = -Infinity;
    if (!document.hidden) {
      if (fullCeremony) {
        clearTimeout(timer);
        showPhase();
      }
      frame = requestAnimationFrame(render);
    }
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
  return () => {
    clearTimeout(timer);
    cancelAnimationFrame(frame);
    listeners.abort();
  };
}

const preview = document.querySelector('.ceremony:not([data-revision])');
if (preview) startAwakening(preview);
