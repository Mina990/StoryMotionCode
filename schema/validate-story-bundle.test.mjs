import { test } from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import {
  validateManifestV2,
  validateManifestV3,
  validateManifest,
  computePageTimingFingerprint,
} from "./validate-story-bundle.mjs";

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

test("accepts optional hybrid SFX fields (offsetMs, onsetTrimMs, gain, sfxEvents) and valid timingProvenance", () => {
  const manifest = loadFixture("valid_en_story_v2.json");
  manifest.pages[0].words[3].sfx.offsetMs = -150;
  manifest.pages[0].words[3].sfx.onsetTrimMs = 35;
  manifest.pages[0].words[3].sfx.gain = 0.85;
  manifest.sfxEvents = [
    {
      eventId: "evt_1_ambient",
      id: "wind",
      file: "sfx/chime.mp3",
      sha256: manifest.pages[0].words[3].sfx.sha256,
      startMs: 500,
      onsetTrimMs: 25,
      gain: 0.7,
      pageNumber: 1,
    },
  ];
  manifest.timingProvenance = {
    schemaVersion: 1,
    algorithmVersion: "sm-provenance-v1",
    narrationSha256: manifest.narration.sha256,
    pages: manifest.pages.map((p) => ({
      pageNumber: p.pageNumber,
      status: "APPROVED",
      method: "manual_word_editor",
      algorithmVersion: "sm-provenance-v1",
      sourceFingerprint: computePageTimingFingerprint({
        algorithmVersion: "sm-provenance-v1",
        narrationSha256: manifest.narration.sha256,
        pageNumber: p.pageNumber,
        pageStartMs: p.startTimeMs,
        pageEndMs: p.endTimeMs,
        words: p.words,
      }),
      approvedAt: "2026-11-29T15:00:00Z",
      approvedBy: "PHA14vbeWyQHeUWPArrnNoDTBYq1",
    })),
  };
  const errors = validateManifestV2(manifest);
  assert.deepEqual(errors, []);
});

test("rejects ESTIMATED timingProvenance, narrationSha256 mismatch, out-of-bounds offsetMs, and duplicate sfxEvents eventId", () => {
  const manifest = loadFixture("valid_en_story_v2.json");
  manifest.pages[0].words[3].sfx.offsetMs = -5000; // word starts at 1200 -> -3800ms < 0
  manifest.sfxEvents = [
    {
      eventId: "dup_evt",
      id: "wind",
      file: "sfx/chime.mp3",
      sha256: manifest.pages[0].words[3].sfx.sha256,
      startMs: 100,
    },
    {
      eventId: "dup_evt",
      id: "wind",
      file: "sfx/chime.mp3",
      sha256: manifest.pages[0].words[3].sfx.sha256,
      startMs: 300,
    },
  ];
  manifest.timingProvenance = {
    schemaVersion: 1,
    algorithmVersion: "sm-provenance-v1",
    narrationSha256: "0".repeat(64),
    pages: manifest.pages.map((p) => ({
      pageNumber: p.pageNumber,
      status: "ESTIMATED",
      method: "weighted_estimate",
      algorithmVersion: "sm-provenance-v1",
      sourceFingerprint: "e".repeat(64),
      approvedAt: "2026-11-29T15:00:00Z",
    })),
  };
  const errors = validateManifestV2(manifest);
  assert.ok(errors.some((e) => e.includes("triggerMs")));
  assert.ok(errors.some((e) => e.includes("duplicate eventId")));
  assert.ok(errors.some((e) => e.includes("narrationSha256 does not match")));
  assert.ok(errors.some((e) => e.includes("status must be IMPORTED or APPROVED")));
  assert.ok(errors.some((e) => e.includes("untrusted method")));
});

test("rejects word-anchored vs sfxEvents eventId collisions, unsupported algorithmVersion, and tampered sourceFingerprint", () => {
  const manifest = loadFixture("valid_en_story_v2.json");
  const word3Sfx = manifest.pages[0].words[3].sfx;
  manifest.sfxEvents = [
    {
      eventId: `w_p1_w3_${word3Sfx.id}`,
      id: word3Sfx.id,
      file: word3Sfx.file,
      sha256: word3Sfx.sha256,
      startMs: 500,
    },
  ];
  manifest.timingProvenance = {
    schemaVersion: 1,
    algorithmVersion: "sm-provenance-v99",
    narrationSha256: manifest.narration.sha256,
    pages: manifest.pages.map((p) => ({
      pageNumber: p.pageNumber,
      status: "APPROVED",
      method: "manual_word_editor",
      algorithmVersion: "sm-provenance-v1",
      sourceFingerprint: "a".repeat(64),
      approvedAt: "2026-11-29T15:00:00Z",
    })),
  };
  const errors = validateManifestV2(manifest);
  assert.ok(errors.some((e) => e.includes("collides with generated word-anchored SFX eventId")));
  assert.ok(errors.some((e) => e.includes("is not supported")));
  assert.ok(errors.some((e) => e.includes("unsupported or mismatched algorithmVersion")));
  assert.ok(errors.some((e) => e.includes("sourceFingerprint mismatch")));
});

test("Schema v3 fixture passes validateManifestV3 and schema-dispatching validateManifest", () => {
  const v3 = loadFixture("valid_en_story_v3.json");
  assert.deepEqual(validateManifestV3(v3), []);
  assert.deepEqual(validateManifest(v3), []);
  assert.deepEqual(validateManifest(loadFixture("valid_en_story_v2.json")), []);
});

test("Schema v3 rejects missing role, missing sizeBytes, mismatched mimeType, and conflicting repeated asset hashes", () => {
  const v3 = loadFixture("valid_en_story_v3.json");
  delete v3.narration.role;
  delete v3.pages[0].primaryImage.sizeBytes;
  v3.pages[0].primaryImage.mimeType = "image/png"; // file is .webp
  v3.pages[0].words[1].sfx.role = "narration";
  v3.sfxEvents[0].file = v3.pages[0].words[1].sfx.file;
  v3.sfxEvents[0].mimeType = "audio/wav";
  v3.sfxEvents[0].sizeBytes = 999999; // conflicts with word sfx sizeBytes

  const errors = validateManifestV3(v3);
  assert.ok(errors.some((e) => e.includes("narration.role")));
  assert.ok(errors.some((e) => e.includes("primaryImage.sizeBytes")));
  assert.ok(errors.some((e) => e.includes("primaryImage.mimeType")));
  assert.ok(errors.some((e) => e.includes("sfx.role")));
  assert.ok(errors.some((e) => e.includes("conflicting sha256/sizeBytes")));
});

test("story-manifest-v3.schema.json is completely self-contained with zero remote $ref URLs and enforces role", () => {
  const schemaText = fs.readFileSync(path.resolve("schema/story-manifest-v3.schema.json"), "utf8");
  const parsed = JSON.parse(schemaText);
  assert.equal(schemaText.includes("raw.githubusercontent.com") && schemaText.includes('"$ref": "https://'), false);
  assert.ok(parsed.definitions?.timingProvenance, "timingProvenance definition must be inlined");
  assert.equal(parsed.properties.timingProvenance.$ref, "#/definitions/timingProvenance");
  assert.ok(parsed.properties.narration.required.includes("role"));
  assert.ok(parsed.properties.cover.required.includes("role"));
  assert.ok(parsed.definitions.imageAssetDescriptor.required.includes("role"));
  assert.ok(parsed.properties.sfxEvents.items.required.includes("role"));
});
