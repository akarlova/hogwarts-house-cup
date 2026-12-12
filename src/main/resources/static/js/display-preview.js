"use strict";

const displayAssets = new URL("../images/display/", document.currentScript.src);
const demonstrationHouses = [
    { code: "GRYFFINDOR", name: "Gryffindor", center: 20, score: 120, rows: [6, 6, 5, 4, 2] },
    { code: "HUFFLEPUFF", name: "Hufflepuff", center: 40, score: 95, rows: [6, 6, 4, 3] },
    { code: "RAVENCLAW", name: "Ravenclaw", center: 61, score: 110, rows: [6, 6, 5, 3, 1] },
    { code: "SLYTHERIN", name: "Slytherin", center: 81, score: 140, rows: [6, 6, 5, 4, 3, 1] }
];

// Normalized walls and the projected floor contact curve from vessels/vessel-geometry.json.
const vesselInterior = { left: 0.222222, right: 0.78, floor: 0.8, riseAtWall: 0.011 };
const gemHalfHeights = [0.44, 0.34, 0.44];

function populateGems(container, slug, rows, seed) {
    function random() {
        seed = (Math.imul(1664525, seed) + 1013904223) >>> 0;
        return seed / 4294967296;
    }

    const span = vesselInterior.right - vesselInterior.left;
    const spacing = span / 6;
    const centerX = (vesselInterior.left + vesselInterior.right) / 2;
    container.style.setProperty("--floor-contact-y", vesselInterior.floor * 100 + "%");
    container.style.setProperty("--pile-footprint", Math.min(span, (rows[0] + 0.5) * spacing) * 100 + "%");
    // Place upper stones first so nearer stones in the lower rows overlap them.
    for (let row = rows.length - 1; row >= 0; row--) {
        for (let column = 0; column < rows[row]; column++) {
            const shape = (row + column) % 3 + 1;
            const size = 0.119 + random() * 0.054;
            const offset = (column - (rows[row] - 1) / 2) * spacing;
            const x = centerX + offset + (random() - 0.5) * 0.036;
            const jitterY = (random() - 0.5) * 0.023;
            const angle = (random() - 0.5) * 125;
            const radians = angle * Math.PI / 180;
            // Sprite width uses a canvas that is twice as tall as it is wide.
            const halfHeight = size / 2 * Math.hypot(0.44 * Math.sin(radians),
                gemHalfHeights[shape - 1] * Math.cos(radians));
            const floorY = vesselInterior.floor - vesselInterior.riseAtWall * ((x - centerX) / (span / 2)) ** 2;
            const y = row === 0 ? floorY - halfHeight : vesselInterior.floor - 0.04 - row * 0.036 + jitterY;
            const gem = document.createElement("img");
            gem.alt = "";
            gem.width = 160;
            gem.height = 160;
            gem.dataset.gem = row + "-" + column;
            gem.src = new URL("gems/gem-" + slug + "-0" + shape + ".png", displayAssets);
            gem.style.left = x * 100 + "%";
            gem.style.top = y * 100 + "%";
            gem.style.setProperty("--gem-size", size * 100 + "%");
            gem.style.setProperty("--gem-angle", angle + "deg");
            container.append(gem);
        }
    }
}

const houseTemplate = document.querySelector("#display-house");
const displayScene = document.querySelector(".display-scene");
const houseRow = document.querySelector(".display-houses");
const houses = document.createDocumentFragment();

demonstrationHouses.forEach((house, index) => {
    const display = houseTemplate.content.cloneNode(true);
    const section = display.querySelector(".display-house");
    const slug = house.code.toLowerCase();
    section.dataset.house = house.code;
    section.style.setProperty("--column-center", house.center + "%");
    display.querySelector(".house-name").textContent = house.name;
    display.querySelector(".house-banner").src = new URL("banners/banner-" + slug + ".png", displayAssets);
    display.querySelector(".house-crest").src = new URL("decorations/crest-" + slug + ".png", displayAssets);

    const vessel = display.querySelector(".house-vessel");
    if (displayScene.dataset.stateUrl) {
        showScore(vessel, null);
    } else {
        showScore(vessel, house.score);
        populateGems(display.querySelector("[data-gems]"), slug, house.rows, index + 153);
    }
    houses.append(display);
});

houseRow.append(houses);

function showScore(vessel, value) {
    const score = vessel.querySelector("[data-score]");
    score.textContent = value === null ? "—" : String(value).replace("-", "−");
    score.toggleAttribute("data-compact", score.textContent.length > 3);
    score.style.fontSize = score.textContent.length > 5 ? 10 / score.textContent.length + "cqw" : "";
    vessel.dataset.scoreSign = value < 0 ? "negative" : "nonnegative";
}
