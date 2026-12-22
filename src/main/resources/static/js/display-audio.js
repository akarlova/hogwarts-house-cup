"use strict";

// One browser gesture unlocks the same audio graph for the dashboard and the final scene.
window.displayAudio = (() => {
    const panel = document.querySelector("#audio-panel");
    const status = panel.querySelector("[role=status]");
    const base = panel.dataset.base;
    const cues = {
        gathering: ["magical-sparkle-whoosh", .65],
        pedestal: ["dark-boom", .25],
        cup: ["whoosh-magic", .45],
        awakening: ["fireball-whoosh", .55],
        "winner-names": ["magic-spell-02", .95],
        "four-houses": ["magic-spell-02", .95],
        "one-company": ["twinklesparkle", .58],
        "closing-message": ["twinklesparkle", .33],
        "friendship-wins": ["twinklesparkle", .33]
    };
    const tracks = {OPENING: "theme_01_Main.mp3", CLOSING: "theme_02_final.m4a"};
    const clips = new Map();
    const active = new Set();
    let context, master, music, effects, track, ceremonyTrack, manualGain, ceremonyGain, fadeTimer;
    let game, settings, flags, command, enabled = false;
    let pending, cascadeUntil = 0, lastLeader = -Infinity;

    function report() {
        status.textContent = "Some audio is unavailable. Check the local files and browser permissions, then enable sound again.";
    }

    function available() {
        return enabled && flags?.soundEnabled && !settings?.muted && context?.state === "running";
    }

    function bus(parent) {
        const node = context.createGain();
        node.connect(parent);
        return node;
    }

    function player(output) {
        const media = new Audio();
        media.preload = "none";
        media.onerror = report;
        context.createMediaElementSource(media).connect(output);
        return media;
    }

    function play(media, file) {
        media.src = base + file;
        media.play().catch(error => {
            if (error.name !== "AbortError") report();
        });
    }

    function unload(media) {
        if (!media?.hasAttribute("src")) return;
        media.pause();
        media.removeAttribute("src");
        media.load();
    }

    function stopMusic() {
        if (!track) return;
        clearTimeout(fadeTimer);
        const now = context.currentTime;
        for (const gain of [manualGain.gain, ceremonyGain.gain]) {
            gain.cancelScheduledValues(now);
            gain.value = 1;
        }
        unload(track);
        unload(ceremonyTrack);
    }

    function stopEffects() {
        for (const source of active) source.stop();
        active.clear();
    }

    function updateLevels() {
        if (!context) return;
        master.gain.value = available() ? 1 : 0;
        music.gain.value = (settings?.music ?? 40) / 100;
        effects.gain.value = (settings?.effects ?? 65) / 100;
        if (!available()) stopEffects();
    }

    async function enable() {
        try {
            if (!context) {
                context = new AudioContext();
                master = bus(context.destination);
                music = bus(master);
                effects = bus(master);
                manualGain = bus(music);
                ceremonyGain = bus(music);
                track = player(manualGain);
                ceremonyTrack = player(ceremonyGain);
                context.onstatechange = updateLevels;
            }
            await context.resume();
            enabled = true;
            updateLevels();
            status.textContent = "Loading sound effects…";
            const names = new Set(["marbles-bounce", "coins-dropping-in-glass", "negative",
                ...Object.values(cues).map(([name]) => name)]);
            await Promise.all([...names].map(async name => {
                if (clips.has(name)) return;
                const response = await fetch(base + name + ".mp3", {signal: AbortSignal.timeout(12000)});
                if (!response.ok) throw new Error("Missing clip");
                clips.set(name, await context.decodeAudioData(await response.arrayBuffer()));
            }));
            status.textContent = "Audio unlocked. The Headmaster controls competition sound and levels.";
        } catch {
            report();
        }
    }

    function effect(name, level, duration, at = context?.currentTime) {
        if (!available() || document.hidden || !clips.has(name) || active.size >= 3) return;
        const source = context.createBufferSource();
        const gain = bus(effects);
        gain.gain.value = level;
        source.buffer = clips.get(name);
        source.connect(gain);
        source.onended = () => {
            active.delete(source);
            source.disconnect();
            gain.disconnect();
        };
        active.add(source);
        if (duration) {
            const attack = Math.min(.09, duration / 4);
            const release = Math.min(.22, duration / 3);
            gain.gain.setValueAtTime(0, at);
            gain.gain.linearRampToValueAtTime(level, at + attack);
            gain.gain.setValueAtTime(level, at + duration - release);
            gain.gain.linearRampToValueAtTime(0, at + duration);
            source.loop = true;
            source.start(at);
            source.stop(at + duration);
        } else {
            source.start();
        }
    }

    function reset() {
        stopMusic();
        stopEffects();
        game = settings = flags = command = undefined;
        pending = undefined;
        cascadeUntil = 0;
        lastLeader = -Infinity;
    }

    function sync(snapshot, action) {
        const same = game === snapshot.competitionId;
        if (!same) reset();
        game = snapshot.competitionId;
        flags = snapshot.presentation;
        settings = snapshot.audio;
        if (!settings) return;
        const changed = same && command !== settings.commandId;
        command = settings.commandId;
        updateLevels();
        if (!changed) return;
        if (settings.command === "STOP") stopMusic();
        else if (action === "dashboard" && available() && flags.ceremonyMusicEnabled && tracks[settings.command]) {
            stopMusic();
            updateLevels();
            play(track, tracks[settings.command]);
        }
    }

    function begin() {
        stopEffects();
        pending = undefined;
        cascadeUntil = 0;
        if (!context) return;
        const now = context.currentTime;
        clearTimeout(fadeTimer);
        unload(ceremonyTrack);
        manualGain.gain.cancelScheduledValues(now);
        ceremonyGain.gain.cancelScheduledValues(now);
        const fading = track.hasAttribute("src") && !track.paused;
        if (fading) {
            manualGain.gain.setValueAtTime(manualGain.gain.value, now);
            manualGain.gain.linearRampToValueAtTime(0, now + 1.75);
            fadeTimer = setTimeout(() => unload(track), 1800);
        }
        if (!available() || !flags.ceremonyMusicEnabled) return;
        ceremonyGain.gain.setValueAtTime(0, now);
        ceremonyGain.gain.linearRampToValueAtTime(1, now + (fading ? 1.75 : .25));
        play(ceremonyTrack, "theme_03_ceremony.mp3");
    }

    function cue(name, unity) {
        if (name === "scores" && !unity) effect("twinklesparkle", .52);
        if (cues[name]) effect(...cues[name]);
    }

    function cascade(incoming, incomingEnd, outgoing, outgoingEnd) {
        if (!available() || document.hidden) return;
        if (!pending) {
            pending = {incoming: 0, incomingEnd: 0, outgoing: 0, outgoingEnd: 0};
            queueMicrotask(() => {
                try { flushCascade(); } catch { report(); }
            });
        }
        pending.incoming += incoming;
        pending.outgoing += outgoing;
        pending.incomingEnd = Math.max(pending.incomingEnd, incomingEnd);
        pending.outgoingEnd = Math.max(pending.outgoingEnd, outgoingEnd);
    }

    function flushCascade() {
        const batch = pending;
        pending = undefined;
        if (!batch || !available()) return;
        const now = context.currentTime;
        const positive = batch.incoming > 0;
        if (!positive && (!batch.outgoing || !settings.negative)) return;
        const duration = (positive ? batch.incomingEnd : batch.outgoingEnd) / 1000;
        const at = Math.max(now, cascadeUntil);
        const remaining = now + duration - at;
        if (remaining < .12) return;
        const name = positive
            ? (batch.incoming > 10 || duration > 1.7 ? "coins-dropping-in-glass" : "marbles-bounce")
            : "negative";
        effect(name, positive ? .58 : .40, remaining, at);
        cascadeUntil = now + duration;
    }

    function leader() {
        if (!available() || !settings.leader || context.currentTime - lastLeader < 1) return;
        lastLeader = context.currentTime;
        effect("twinklesparkle", .3);
    }

    panel.querySelector("#audio-enable").addEventListener("click", enable);
    panel.querySelector("#audio-mute").addEventListener("click", () => {
        enabled = false;
        updateLevels();
        status.textContent = "Muted locally. Click Enable Sound to resume.";
    });
    document.addEventListener("keydown", event => {
        if (event.code !== "KeyA" || event.repeat || event.ctrlKey || event.altKey || event.metaKey) return;
        if (panel.open) panel.close();
        else panel.showModal();
    });
    window.addEventListener("pagehide", event => {
        reset();
        if (!event.persisted) context?.close();
    });

    // Media failures must never interrupt polling, scoring or visual cues.
    const api = {sync, begin, reset, cue, cascade, leader};
    for (const [key, fn] of Object.entries(api)) {
        api[key] = (...args) => {
            try { fn(...args); } catch { report(); }
        };
    }
    return api;
})();
