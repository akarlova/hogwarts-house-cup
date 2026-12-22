"use strict";

const pollInterval = 2500;
const requestTimeout = 7000;
const MAX_VISUAL_POINTS = 150;
const POINTS_PER_GEM = 2;
const MAX_GEMS = Math.ceil(MAX_VISUAL_POINTS / POINTS_PER_GEM);
const pileRows = [8, 7, 8, 7, 8, 7, 8, 7, 6, 5, 4];
const rowElevations = [0, 0.044, 0.089, 0.135, 0.181, 0.227, 0.273, 0.335, 0.365, 0.394, 0.414];
const entryY = 0.292222;
const plaqueBottom = 0.515;
const maxStreamSteps = 43;
const maxAwardDelta = positiveAnimationCount(BigInt(MAX_VISUAL_POINTS));
const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)");
const displayStatus = document.querySelector("#display-mode");
const liveHouses = [...houseRow.querySelectorAll("[data-house]")].map((section, index) => {
    const code = section.dataset.house;
    const container = section.querySelector("[data-gems]");
    container.style.setProperty("--floor-contact-y", vesselInterior.floor * 100 + "%");
    return {
        code, sprites: makePileSprites(code.toLowerCase(), index + 153), container,
        vessel: section.querySelector(".house-vessel"), score: null,
        stones: new Map(), effects: new Map()
    };
});

const longFields = new Set(["competitionId", "sequence", "revision", "latestPublishedRevision", ...liveHouses.map(house => house.code)]);
let previousState = null;
let ceremony = null;
let connected = false;

function gemstoneCount(score) {
    if (score === null || score <= 0n) return 0;
    if (score >= BigInt(MAX_VISUAL_POINTS)) return MAX_GEMS;
    return Math.ceil(Number(score) / POINTS_PER_GEM);
}

function positiveAnimationCount(delta) {
    const points = Number(delta > BigInt(MAX_VISUAL_POINTS) ? BigInt(MAX_VISUAL_POINTS) : delta);
    return points <= 10 ? points : 10 + Math.ceil((points - 10) / 2);
}

function makePileSprites(slug, seed) {
    const span = vesselInterior.right - vesselInterior.left;
    const center = (vesselInterior.right + vesselInterior.left) / 2;
    const spacing = span / pileRows[0];
    function random() {
        seed = (Math.imul(1664525, seed) + 1013904223) >>> 0;
        return seed / 4294967296;
    }

    return pileRows.flatMap((columns, row) => {
        const sprites = Array.from({ length: columns }, (_, column) => {
            const shape = (row + column) % 3;
            const size = 0.121 + random() * 0.044;
            const x = center + (column - (columns - 1) / 2) * spacing + (random() - 0.5) * 0.014;
            const angle = (random() - 0.5) * 135;
            const radians = angle * Math.PI / 180;
            const floorY = vesselInterior.floor - vesselInterior.riseAtWall * ((x - center) / (span / 2)) ** 2;
            const halfHeight = size / 2 * Math.hypot(0.44 * Math.sin(radians),
                gemHalfHeights[shape] * Math.cos(radians));
            const y = floorY - halfHeight - rowElevations[row] + (row === 0 ? 0 : (random() - 0.5) * 0.014);
            const gem = document.createElement("img");
            gem.alt = "";
            gem.width = 160;
            gem.height = 160;
            gem.src = new URL("gems/gem-" + slug + "-0" + (shape + 1) + ".png", displayAssets);
            gem.dataset.gem = row + "-" + column;
            gem.style.left = x * 100 + "%";
            gem.style.top = y * 100 + "%";
            gem.style.zIndex = String(pileRows.length - row);
            gem.style.setProperty("--gem-size", size * 100 + "%");
            gem.style.setProperty("--gem-angle", angle + "deg");
            return gem;
        });
        return sprites.sort((a, b) => Math.abs(Number.parseFloat(a.style.left) - 50)
            - Math.abs(Number.parseFloat(b.style.left) - 50));
    }).slice(0, MAX_GEMS);
}

function sizeContactShadow(container) {
    const bottomCount = container.querySelectorAll('[data-gem^="0-"]').length;
    const span = vesselInterior.right - vesselInterior.left;
    container.style.setProperty("--pile-footprint", Math.min(span, (bottomCount + 0.5) * span / pileRows[0]) * 100 + "%");
}

function motionDelay(index, total, lifting = false) {
    const lanes = Math.ceil(total / maxStreamSteps);
    const interval = lifting ? 58 : total <= 15 ? 112 : total <= 34 ? 100 : 90;
    return Math.floor(index / lanes) * interval + index % lanes * 27;
}

function playGemMotion(gem, height, direction, delay, index, from) {
    const destination = Number.parseFloat(gem.style.top) / 100;
    const x = Number.parseFloat(gem.style.left) / 100;
    const translateFrom = (y, atX = x) => "calc(-50% + " + (atX - x) * height / 2
        + "px) calc(-50% + " + (y - destination) * height + "px)";
    const angle = Number.parseFloat(gem.style.getPropertyValue("--gem-angle"));
    const entryX = 0.30 + (index * 17 % 41) / 100;
    const spin = index % 2 ? 1 : -1;
    const elevated = { translate: translateFrom(entryY, entryX), opacity: 0, rotate: angle + 60 * spin + "deg", scale: "1.18" };
    const settled = { translate: "-50% -50%", opacity: 1, rotate: angle + "deg", scale: "1" };
    const options = { duration: 940 + index * 73 % 170, delay, fill: "both" };
    if (direction === "out") {
        return gem.animate([from ?? settled, elevated], { ...options, duration: 690, easing: "ease-in-out" });
    }
    if (from) return gem.animate([from, settled], { ...options, duration: 330, easing: "ease-out" });

    // For a slot behind the plaque, show the incoming stone in the exposed glass
    // before it merges into the pile and the occluded slot appears.
    const hiddenSlot = destination < plaqueBottom + 0.03;
    const merges = hiddenSlot || direction === "effect";
    const landingY = hiddenSlot ? 0.60 + index % 5 * 0.01 : destination;
    const flightZ = String(pileRows.length + 2);
    const impact = { ...settled, translate: translateFrom(landingY), zIndex: flightZ };
    const frames = [
        { ...elevated, zIndex: flightZ, easing: "ease-in" },
        { ...elevated, offset: 0.19, opacity: 0.92, translate: translateFrom(0.475, entryX * 0.6 + x * 0.4),
            zIndex: flightZ, easing: "ease-in" },
        { ...impact, offset: 0.48, scale: "1.18", rotate: angle + 20 * spin + "deg",
            translate: translateFrom(0.54, entryX * 0.25 + x * 0.75), easing: "ease-in" },
        { ...impact, offset: 0.78, filter: merges ? "brightness(1.3)" : "none", easing: "ease-out" }
    ];
    if (merges) {
        frames.push({ ...impact, offset: 0.91, opacity: 0 }, { ...settled, offset: 0.92, opacity: 0 });
        if (hiddenSlot && direction === "in") frames.push(settled);
        else frames.push({ ...settled, opacity: 0 });
    } else {
        frames.push({ ...impact, offset: 0.88, translate: translateFrom(destination - 0.009) }, settled);
    }
    return gem.animate(frames, options);
}

function stopStone(stone) {
    if (!stone.motion) return undefined;
    const style = getComputedStyle(stone.gem);
    const from = { translate: style.translate, opacity: Number(style.opacity), rotate: style.rotate, scale: style.scale };
    stone.motion.cancel();
    return from;
}

function trackStone(stone, motion, onFinish) {
    stone.motion = motion;
    motion.finished.then(() => {
        if (stone.motion === motion) {
            stone.motion = null;
            motion.cancel();
            onFinish?.();
        }
    }, () => {});
}

function clearAwardEffects(house) {
    for (const [gem, motion] of house.effects) {
        motion.cancel();
        gem.remove();
    }
    house.effects.clear();
}

function renderHouse(house, score, animate) {
    if (animate && score === house.score) return;
    const count = gemstoneCount(score);
    const previous = house.score;
    const { container, vessel } = house;
    showScore(vessel, score);
    house.score = score;

    if (!animate || reducedMotion.matches) {
        clearAwardEffects(house);
        for (const stone of house.stones.values()) stone.motion?.cancel();
        house.stones.clear();
        container.replaceChildren();
        for (let slot = 0; slot < count; slot++) {
            const gem = house.sprites[slot].cloneNode();
            house.stones.set(slot, { gem });
            container.append(gem);
        }
        sizeContactShadow(container);
        return;
    }

    const height = container.clientHeight;
    const removals = [...house.stones.keys()].filter(slot => slot >= count && !house.stones.get(slot).exiting)
        .sort((a, b) => b - a);
    if (score <= 0n) clearAwardEffects(house);
    let outgoing = 0;
    let outgoingEnd = 0;
    removals.forEach((slot, index) => {
        const stone = house.stones.get(slot);
        const from = stopStone(stone);
        const remove = () => {
            house.stones.delete(slot);
            stone.gem.remove();
            sizeContactShadow(container);
        };
        if (from?.opacity === 0) {
            remove();
            return;
        }
        stone.exiting = true;
        stone.gem.dataset.exiting = "";
        const motion = playGemMotion(stone.gem, height, "out", motionDelay(index, removals.length, true), index, from);
        outgoing++;
        outgoingEnd = Math.max(outgoingEnd, motion.effect.getComputedTiming().endTime);
        trackStone(stone, motion, remove);
    });

    const additions = [];
    for (let slot = 0; slot < count; slot++) {
        let stone = house.stones.get(slot);
        if (stone && !stone.exiting) continue;
        const from = stone ? stopStone(stone) : undefined;
        if (!stone) {
            stone = { gem: house.sprites[slot].cloneNode() };
            house.stones.set(slot, stone);
            container.append(stone.gem);
        }
        stone.exiting = false;
        delete stone.gem.dataset.exiting;
        additions.push({ stone, from });
    }

    const award = score > 0n && score > previous
        ? positiveAnimationCount(score - (previous > 0n ? previous : 0n)) : 0;
    const effectCount = Math.min(Math.max(0, award - additions.length), maxAwardDelta - house.effects.size);
    const streamCount = additions.length + effectCount;
    let incomingEnd = 0;
    let nextAddition = 0;
    for (let index = 0; index < streamCount; index++) {
        const delay = motionDelay(index, streamCount);
        if (nextAddition < additions.length && index === Math.floor(nextAddition * streamCount / additions.length)) {
            const { stone, from } = additions[nextAddition++];
            const motion = playGemMotion(stone.gem, height, "in", delay, index, from);
            incomingEnd = Math.max(incomingEnd, motion.effect.getComputedTiming().endTime);
            trackStone(stone, motion);
        } else {
            const surface = Math.min(count, 6);
            const gem = house.sprites[count - 1 - index % surface].cloneNode();
            delete gem.dataset.gem;
            gem.dataset.awardEffect = "";
            gem.style.zIndex = String(pileRows.length + 1);
            container.append(gem);
            const motion = playGemMotion(gem, height, "effect", delay, index);
            incomingEnd = Math.max(incomingEnd, motion.effect.getComputedTiming().endTime);
            house.effects.set(gem, motion);
            motion.finished.then(() => {
                house.effects.delete(gem);
                gem.remove();
                motion.cancel();
            }, () => {});
        }
    }
    if (streamCount || outgoing) window.displayAudio?.cascade(streamCount, incomingEnd, outgoing, outgoingEnd);
    sizeContactShadow(container);
}

function syncLeaders(scores, animate) {
    const highest = liveHouses.reduce((max, house) => scores?.[house.code] > max ? scores[house.code] : max, 0n);
    displayScene.toggleAttribute("data-leader-transition", animate && !reducedMotion.matches);
    for (const house of liveHouses) {
        const section = house.vessel.parentElement;
        const leading = highest > 0n && scores?.[house.code] === highest;
        const wasLeading = section.hasAttribute("data-leading");
        if (animate && wasLeading === leading) continue;

        const surge = section.querySelector(".leader-surge");
        surge.getAnimations().forEach(animation => animation.cancel());
        section.toggleAttribute("data-leading", leading);
        if (animate && leading && !reducedMotion.matches) {
            window.displayAudio?.leader();
            // Let the first stones enter the glass before the illumination peaks.
            surge.animate([
                { opacity: 0, scale: 0.88 },
                { opacity: 0.78, scale: 1, offset: 0.26 },
                { opacity: 0, scale: 1.12 }
            ], { duration: 2200, delay: 180, easing: "ease-out" });
        }
    }
}

function removeCeremony() {
    if (!ceremony) return;
    ceremony.stop?.();
    ceremony.scene.remove();
    ceremony = null;
    displayScene.hidden = false;
}

async function showCeremony(snapshot, play) {
    const {competitionId, sequence, latestPublishedRevision: revision} = snapshot;
    const url = new URL(displayScene.dataset.resultUrl, location.href);
    url.search = new URLSearchParams({ceremony: "", competitionId, sequence, revision});
    const response = await fetch(url, {cache: "no-store", signal: AbortSignal.timeout(requestTimeout)});
    if (!response.ok) throw new Error("Publication changed");
    const template = document.createElement("template");
    template.innerHTML = await response.text();
    const scene = template.content.querySelector("main.ceremony");
    if (scene?.dataset.competitionId !== String(competitionId) || scene.dataset.revision !== String(revision)) {
        throw new Error("Unexpected ceremony");
    }

    const {startAwakening} = await import("./ceremony-awakening.js");
    // Keep the last good scene visible until the new artwork is decoded.
    scene.style.position = "absolute";
    scene.style.visibility = "hidden";
    document.body.append(scene);
    try {
        const stop = await startAwakening(scene, !play, window.displayAudio);
        removeCeremony();
        liveHouses.forEach(house => renderHouse(house, null, false));
        syncLeaders(null, false);
        displayScene.hidden = true;
        scene.style.removeProperty("position");
        scene.style.removeProperty("visibility");
        ceremony = {scene, stop};
    } catch (error) {
        scene.remove();
        throw error;
    }
}

function publicationAction(previous, snapshot, complete) {
    const {competitionId, sequence, latestPublishedRevision: revision, publishedResult, status} = snapshot;
    const sameGame = previous?.competitionId === competitionId;
    if (typeof competitionId !== "bigint" || typeof sequence !== "bigint"
        || (sameGame && sequence < previous.sequence)) {
        throw new Error("Invalid display sequence");
    }
    if (!publishedResult) {
        if (revision != null || status === "FINISHED") throw new Error("Missing publication");
        return "dashboard";
    }
    if (typeof revision !== "bigint" || publishedResult.competitionId !== competitionId
        || publishedResult.revision !== revision || (status !== "FINISHED" && status !== "FINALIZING")) {
        throw new Error("Invalid publication");
    }
    if (!sameGame) return "completed";
    const prior = previous.latestPublishedRevision;
    if (prior != null && revision < prior) throw new Error("Stale revision");
    // Reopening keeps the official revision but ends any opening still in progress.
    if (status === "FINALIZING" && !complete) return "completed";
    if (revision === prior) return "keep";
    return status === "FINISHED" ? "play" : "completed";
}

async function reconcile(snapshot) {
    const action = publicationAction(previousState, snapshot, ceremony?.scene.hasAttribute("data-ceremony-complete"));
    if (action === "dashboard") {
        const scores = snapshot.currentScores;
        if (!liveHouses.every(house => typeof scores?.[house.code] === "bigint")) {
            throw new Error("Incomplete display state");
        }
        const animate = connected && previousState?.competitionId === snapshot.competitionId && !ceremony;
        window.displayAudio?.sync(snapshot, action);
        removeCeremony();
        liveHouses.forEach(house => renderHouse(house, scores[house.code], animate));
        syncLeaders(scores, animate);
    } else {
        if (action !== "keep") await showCeremony(snapshot, action === "play");
        window.displayAudio?.sync(snapshot, action);
    }
    previousState = snapshot;
    displayStatus.textContent = "";
}

async function pollDisplay() {
    try {
        const response = await fetch(displayScene.dataset.stateUrl, {
            cache: "no-store",
            signal: AbortSignal.timeout(requestTimeout)
        });
        if (response.status === 204) {
            removeCeremony();
            liveHouses.forEach(house => renderHouse(house, null, false));
            syncLeaders(null, false);
            window.displayAudio?.reset();
            previousState = null;
            displayStatus.textContent = "No competition is available yet.";
        } else {
            if (!response.ok) throw new Error("Display state unavailable");
            const snapshot = JSON.parse(await response.text(), (key, value, context) => {
                if (!longFields.has(key) || typeof value !== "number") return value;
                if (context?.source !== undefined) return BigInt(context.source);
                if (!Number.isSafeInteger(value)) throw new Error("Score exceeds browser precision");
                return BigInt(value);
            });

            await reconcile(snapshot);
        }
        connected = true;
    } catch {
        connected = false;
        displayStatus.textContent = "Connection lost. Retrying…";
    } finally {
        window.setTimeout(pollDisplay, pollInterval);
    }
}

pollDisplay();
