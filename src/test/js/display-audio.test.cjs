const {test} = require("node:test");
const assert = require("node:assert/strict");
const {readFileSync} = require("node:fs");
const {join} = require("node:path");
const {runInNewContext} = require("node:vm");

function display() {
    const events = [], clicks = {}, players = [];
    let time = 0;
    const panel = {
        dataset: {base: "/display/audio/"},
        querySelector: selector => ({addEventListener: (_, fn) => clicks[selector] = fn})
    };
    class Audio {
        constructor() { players.push(this); }
        hasAttribute() { return !!this.src; }
        removeAttribute() { this.src = ""; }
        pause() { this.paused = true; }
        load() {}
        async play() { this.paused = false; events.push(this.src); }
    }
    class AudioContext {
        get currentTime() { return time; }
        resume() { this.state = "running"; }
        createGain() {
            return {connect() {}, disconnect() {}, gain: {cancelScheduledValues() {}, setValueAtTime() {},
                linearRampToValueAtTime: (level, end) => events.push(["fade", level, end - time])}};
        }
        createMediaElementSource() { return {connect() {}}; }
        decodeAudioData(name) { return name; }
        createBufferSource() {
            return {connect() {}, disconnect() {}, stop(end) { if (end !== undefined) events.push(["end", end - time]); this.onended(); }, start() { events.push(this.buffer); }};
        }
    }
    const window = {addEventListener() {}};
    const doc = {querySelector: () => panel, addEventListener() {}};
    runInNewContext(readFileSync(join(__dirname, "../../main/resources/static/js/display-audio.js"), "utf8"),
        {window, document: doc, Audio, AudioContext, AbortSignal, queueMicrotask, clearTimeout, setTimeout: () => 1,
            fetch: async name => ({ok: true, arrayBuffer: () => name})});
    return {api: window.displayAudio, events, players, enable: clicks["#audio-enable"], advance: () => time++};
}

function state(id, command, options = {}) {
    return {competitionId: 1n, presentation: {soundEnabled: true, ceremonyMusicEnabled: true},
        audio: {commandId: id, command, music: 40, effects: 65, negative: true, ...options}};
}

test("no autoplay on load or unlock, one play per fresh command, fade on reveal", async () => {
    const {api, events, enable} = display();
    api.sync(state(1, "OPENING"), "dashboard");
    api.sync(state(2, "CLOSING"), "dashboard");
    await enable();
    api.sync(state(2, "CLOSING"), "dashboard");
    assert.deepEqual(events, []);
    api.sync(state(3, "OPENING"), "dashboard");
    api.sync(state(3, "OPENING", {music: 15}), "dashboard");
    api.sync(state(4, "CLOSING"), "dashboard");
    api.begin();
    assert.deepEqual(events, ["/display/audio/theme_01_Main.mp3", "/display/audio/theme_02_final.m4a",
        ["fade", 0, 1.75], ["fade", 1, 1.75], "/display/audio/theme_03_ceremony.mp3"]);
});

test("cascade batches follow actual duration, suppress repeats and respect mute", async () => {
    const {api, events, enable, advance} = display();
    await enable();
    api.sync(state(null, "STOP"), "dashboard");
    for (const count of [1, 4, 20, 50, 100]) {
        api.cascade(count, count <= 4 ? 1100 : 3600, 0, 0);
        await Promise.resolve();
        for (let i = 0; i < 4; i++) advance();
    }
    api.cascade(4, 1450, 0, 0);
    api.cascade(4, 1900, 0, 0);
    await Promise.resolve();
    advance(); advance();
    api.cascade(0, 0, 5, 920);
    await Promise.resolve();
    advance();
    api.sync(state(null, "STOP", {negative: false, leader: true}), "dashboard");
    api.cascade(0, 0, 3, 800);
    api.leader();
    api.leader();
    await Promise.resolve();
    api.sync(state(null, "STOP", {muted: true}), "dashboard");
    api.cascade(1, 1100, 0, 0);
    await Promise.resolve();
    assert.deepEqual(events.filter(x => typeof x === "string").map(url => url.split("/").pop()), [
        "marbles-bounce.mp3", "marbles-bounce.mp3", ...Array(4).fill("coins-dropping-in-glass.mp3"),
        "negative.mp3", "twinklesparkle.mp3"]);
    assert.deepEqual(events.filter(x => x[0] === "end").map(x => Math.round(x[1] * 1000)),
        [1100, 1100, 3600, 3600, 3600, 1900, 920]);
});

test("music follows new ceremony starts only, survives completion and stops on command or game switch", async () => {
    const {api, events, players, enable} = display();
    await enable();
    api.sync(state(1, "OPENING"), "completed");
    api.sync(state(2, "CLOSING"), "keep");
    assert.deepEqual(events, []);
    api.begin();
    api.sync(state(2, "CLOSING"), "play");
    api.cue("gathering");
    api.sync(state(2, "CLOSING"), "keep");
    assert.equal(players[1].paused, false);
    api.begin();
    api.sync(state(3, "STOP"), "keep");
    assert.equal(players[1].paused, true);
    api.begin();
    api.sync({...state(4, "STOP"), competitionId: 2n}, "dashboard");
    assert.equal(players[1].paused, true);
    assert.equal(events.filter(x => x === "/display/audio/theme_03_ceremony.mp3").length, 3);
});
