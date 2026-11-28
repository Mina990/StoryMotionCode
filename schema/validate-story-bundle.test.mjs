import { test } from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { validateManifestV2 } from "./validate-story-bundle.mjs";

const FIXTURES_DIR = path.resolve("schema/fixtures");

function loadFixture(name) {
  return JSON.parse(fs.readFileSync(path.join(FIXTURES_DIR, name), "utf8"));
}

test("valid English Schema v2 fixture passes validation", () => {
  const errors = validateManifestV2(loadFixture("valid_en_story_v2.json"));
  assert.deepEqual(errors, []);
});

test("valid Arabic RTL Schema v2 fixture passes validation", () => {
  const errors = validateManifestV2(loadFixture("valid_ar_story_v2.json"));
  assert.deepEqual(errors, []);
});

test("invalid overlapping pages/words and unbounded swapAtMs fixture is rejected", () => {
  const errors = validateManifestV2(loadFixture("invalid_overlap_v2.json"));
  assert.ok(errors.length >= 3, `Expected multiple validation errors, got: ${errors.join("; ")}`);
});

test("rejects unsupported schemaVersion (v1 or missing)", () => {
  const manifest = loadFixture("valid_en_story_v2.json");
  manifest.schemaVersion = 1;
  const errors = validateManifestV2(manifest);
  assert.ok(errors.some((e) => e.includes("schemaVersion must be 2")));
});

test("rejects incomplete metadata (blank title, invalid slug, unsupported language)", () => {
  const manifest = loadFixture("valid_en_story_v2.json");
  manifest.title = "   ";
  manifest.storyId = "Invalid-Slug!";
  manifest.language = "fr";
  manifest.cover.width = 40;
  const errors = validateManifestV2(manifest);
  assert.ok(errors.some((e) => e.includes("title")));
  assert.ok(errors.some((e) => e.includes("storyId")));
  assert.ok(errors.some((e) => e.includes("language")));
  assert.ok(errors.some((e) => e.includes("cover width")));
});

test("rejects invalid asset references (path traversal, absolute path, wrong directory, bad SHA-256)", () => {
  const manifest = loadFixture("valid_en_story_v2.json");
  manifest.narration.file = "../narration.mp3";
  manifest.narration.sha256 = "not-a-sha256";
  manifest.pages[0].primaryImage = "/images/page_001_a.webp";
  manifest.pages[0].words[3].sfx.file = "audio/chime.mp3";
  const errors = validateManifestV2(manifest);
  assert.ok(errors.some((e) => e.includes("narration.file")));
  assert.ok(errors.some((e) => e.includes("narration.sha256")));
  assert.ok(errors.some((e) => e.includes("primaryImage")));
  assert.ok(errors.some((e) => e.includes("invalid sfx descriptor")));
});

test("rejects malformed page data (non-sequential pageNumber, empty words, missing secondaryImage for swapAtMs)", () => {
  const manifest = loadFixture("valid_en_story_v2.json");
  delete manifest.pages[0].secondaryImage;
  manifest.pages[1].pageNumber = 9;
  manifest.pages[1].words = [];
  const errors = validateManifestV2(manifest);
  assert.ok(errors.some((e) => e.includes("swapAtMs requires secondaryImage")));
  assert.ok(errors.some((e) => e.includes("sequential pageNumber")));
  assert.ok(errors.some((e) => e.includes("words must be a non-empty array")));
});

test("rejects invalid timing (word outside page range and totalDurationMs mismatch)", () => {
  const manifest = loadFixture("valid_en_story_v2.json");
  manifest.pages[0].words[7].endMs = 4500;
  manifest.totalDurationMs = 25000;
  const errors = validateManifestV2(manifest);
  assert.ok(errors.some((e) => e.includes("outside page range")));
  assert.ok(errors.some((e) => e.includes("totalDurationMs")));
});
