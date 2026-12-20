const {test} = require("node:test");
const assert = require("node:assert/strict");
const {readFileSync} = require("node:fs");
const {join} = require("node:path");
const {runInNewContext} = require("node:vm");

// Load the classic dashboard script with its first poll suspended.
const context = {
    window: {matchMedia: () => ({matches: false})},
    document: {querySelector: () => ({})},
    houseRow: {querySelectorAll: () => []},
    displayScene: {dataset: {}},
    AbortSignal,
    fetch: () => new Promise(() => {})
};
runInNewContext(readFileSync(join(__dirname, "../../main/resources/static/js/display-live.js"), "utf8"), context);
const decide = context.publicationAction;

function state(sequence, revision = null, status = "FINISHED", competitionId = 1n) {
    return {competitionId, sequence, status, latestPublishedRevision: revision,
        publishedResult: revision === null ? null : {competitionId, revision}};
}

const scoring = state(2n, null, "IN_PROGRESS");
const finalized = state(3n, null, "FINALIZING");
const first = state(4n, 1n);
const correction = state(5n, 1n, "FINALIZING");
const second = state(6n, 2n);

test("only a publication observed during the same competition starts the opening", () => {
    assert.equal(decide(scoring, finalized), "dashboard");
    assert.equal(decide(finalized, first), "play");
    assert.equal(decide(first, first, false), "keep");
    assert.equal(decide(first, first, true), "keep");
    assert.equal(decide(null, first), "completed");
    assert.equal(decide(first, state(1n, 1n, "FINISHED", 2n)), "completed");
    assert.equal(decide(first, state(1n, null, "IN_PROGRESS", 2n)), "dashboard");
});

test("correction retains the official frame and a new revision plays even across a polling gap", () => {
    assert.equal(decide(first, correction, false), "completed");
    assert.equal(decide(first, correction, true), "keep");
    assert.equal(decide(correction, second, true), "play");
    assert.equal(decide(first, second, true), "play");
    assert.equal(decide(second, second, false), "keep");
});

test("stale cursors, older revisions and incomplete publications are rejected", () => {
    assert.throws(() => decide(second, finalized));
    assert.throws(() => decide(second, state(7n, 1n)));
    assert.throws(() => decide(second, state(7n)));
    assert.throws(() => decide(first, {...second, publishedResult: first.publishedResult}));
});

test("transport errors leave the last valid state available for recovery", async () => {
    context.fetch = async () => { throw new Error("offline"); };
    let retry;
    context.window.setTimeout = (callback, delay) => { retry = {callback, delay}; };
    context.initial = scoring;
    runInNewContext("previousState = initial", context);
    await context.pollDisplay();
    assert.equal(retry.delay, 2500);
    assert.equal(retry.callback, context.pollDisplay);
    assert.equal(runInNewContext("previousState", context), scoring);
    assert.equal(decide(scoring, first), "play");
});
