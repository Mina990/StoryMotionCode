import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {
  validateManifestV2,
  validateManifestV3,
  validateLegacyStoryV1,
  validateManifest,
  validateCdnRepository,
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
      approvedBy: "publisher-test-uid",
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

test("FND-08: validateLegacyStoryV1 accepts valid Schema v1 (with null optional fields) and rejects malformed/unsupported v1", () => {
  const validLegacy = {
    pages: [
      {
        page_number: 1,
        start_ms: 0,
        end_ms: 2500,
        audio_clip: "page_1_audio.wav",
        primary_image: "page_1.jpg",
        secondary_image: null,
        swap_at_ms: null,
        words: [
          { text: "The", start_ms: 0, end_ms: 500, sfx: null },
          { text: "wind", start_ms: 500, end_ms: 1200, sfx: "wind" },
        ],
      },
    ],
  };
  assert.deepEqual(validateLegacyStoryV1(validLegacy), []);
  assert.deepEqual(validateLegacyStoryV1({ schemaVersion: 1, ...validLegacy }), []);

  const unsupported = { schemaVersion: 99, ...validLegacy };
  assert.match(validateLegacyStoryV1(unsupported)[0], /Unsupported schemaVersion/);

  const malformed = structuredClone(validLegacy);
  malformed.pages[0].audio_clip = "../escape.wav";
  malformed.pages[0].words[1].end_ms = 9999;
  const errs = validateLegacyStoryV1(malformed);
  assert.ok(errs.some((e) => e.includes("audio_clip")));
  assert.ok(errs.some((e) => e.includes("outside page range")));
});

function writeSizedHashedFile(filePath, content) {
  fs.mkdirSync(path.dirname(filePath), { recursive: true });
  const buf = Buffer.isBuffer(content) ? content : Buffer.from(content, "utf8");
  fs.writeFileSync(filePath, buf);
  return {
    fileSize: buf.length,
    sha256: crypto.createHash("sha256").update(buf).digest("hex"),
  };
}

function createSyntheticV3Bundle(repoRoot, storyId, versionDir) {
  const bundleDir = path.join(repoRoot, "stories", storyId, "versions", versionDir);
  const coverMeta = writeSizedHashedFile(path.join(bundleDir, "cover.webp"), "synthetic-cover-webp");
  const narMeta = writeSizedHashedFile(path.join(bundleDir, "narration.mp3"), "synthetic-narration-mp3");
  const imgMeta = writeSizedHashedFile(path.join(bundleDir, "images", "page_001_a.webp"), "synthetic-page1-webp");
  const sfxMeta = writeSizedHashedFile(path.join(bundleDir, "sfx", "chime.mp3"), "synthetic-sfx-mp3");

  const manifest = {
    schemaVersion: 3,
    storyId,
    version: 1,
    title: "Synthetic V3 Bundle",
    language: "en",
    totalDurationMs: 2000,
    narration: {
      file: "narration.mp3",
      sha256: narMeta.sha256,
      sizeBytes: narMeta.fileSize,
      mimeType: "audio/mpeg",
      role: "narration",
    },
    cover: {
      file: "cover.webp",
      sha256: coverMeta.sha256,
      sizeBytes: coverMeta.fileSize,
      mimeType: "image/webp",
      role: "cover",
      width: 512,
      height: 512,
    },
    pages: [
      {
        pageNumber: 1,
        startTimeMs: 0,
        endTimeMs: 2000,
        primaryImage: {
          file: "images/page_001_a.webp",
          sha256: imgMeta.sha256,
          sizeBytes: imgMeta.fileSize,
          mimeType: "image/webp",
          role: "page_primary_image",
        },
        words: [
          {
            text: "Hello",
            startMs: 0,
            endMs: 900,
            sfx: {
              id: "chime",
              file: "sfx/chime.mp3",
              sha256: sfxMeta.sha256,
              sizeBytes: sfxMeta.fileSize,
              mimeType: "audio/mpeg",
              role: "sfx",
            },
          },
          { text: "world", startMs: 900, endMs: 1800 },
        ],
      },
    ],
  };

  fs.writeFileSync(path.join(bundleDir, "manifest.json"), JSON.stringify(manifest, null, 2));
  return { bundleDir, manifest };
}

test("FND-08: validateCdnRepository and CLI cover valid v3, valid legacy v1, incomplete manifest, hash mismatch, and unsupported schemaVersion", () => {
  const scriptPath = path.resolve("schema/validate-story-bundle.mjs");

  // Scenario 1 + 2: Valid supported-schema (v3) story + valid legacy (v1) story in isolated temp CDN copy
  const passRoot = fs.mkdtempSync(path.join(os.tmpdir(), "sm-cdn-pass-"));
  try {
    createSyntheticV3Bundle(passRoot, "supported_story", "v001");

    const legacyDir = path.join(passRoot, "stories", "legacy_story");
    writeSizedHashedFile(path.join(legacyDir, "page_1.jpg"), "legacy-page-1-jpg");
    writeSizedHashedFile(path.join(legacyDir, "page_1_audio.wav"), "legacy-page-1-wav");
    fs.writeFileSync(
      path.join(legacyDir, "story.json"),
      JSON.stringify({
        pages: [
          {
            page_number: 1,
            start_ms: 0,
            end_ms: 1500,
            audio_clip: "page_1_audio.wav",
            primary_image: "page_1.jpg",
            secondary_image: null,
            swap_at_ms: null,
            words: [{ text: "Once", start_ms: 0, end_ms: 700, sfx: "wind" }],
          },
        ],
      })
    );

    const res = validateCdnRepository(passRoot);
    assert.equal(res.ok, true, `Expected valid bundles to pass: ${JSON.stringify(res.results)}`);
    assert.equal(res.checkedCount, 2);

    const cliPass = spawnSync(process.execPath, [scriptPath, "--validate-cdn-repo", passRoot], { encoding: "utf8" });
    assert.equal(cliPass.status, 0, cliPass.stderr);
    assert.match(cliPass.stdout, /PASSED \(legacy-v1\)/);
    assert.match(cliPass.stdout, /PASSED \(versioned-manifest\)/);
  } finally {
    fs.rmSync(passRoot, { recursive: true, force: true });
  }

  // Scenario 3: Incomplete manifest (missing required fields and missing asset file)
  const incompleteRoot = fs.mkdtempSync(path.join(os.tmpdir(), "sm-cdn-incomplete-"));
  try {
    const { bundleDir, manifest } = createSyntheticV3Bundle(incompleteRoot, "broken_incomplete", "v001");
    delete manifest.narration.role;
    fs.unlinkSync(path.join(bundleDir, "images", "page_001_a.webp"));
    fs.writeFileSync(path.join(bundleDir, "manifest.json"), JSON.stringify(manifest));

    const cliFail = spawnSync(process.execPath, [scriptPath, "--validate-cdn-repo", incompleteRoot], { encoding: "utf8" });
    assert.equal(cliFail.status, 1);
    assert.match(cliFail.stderr, /narration\.role/);
    assert.match(cliFail.stderr, /Missing referenced asset: images\/page_001_a\.webp/);
  } finally {
    fs.rmSync(incompleteRoot, { recursive: true, force: true });
  }

  // Scenario 4: Hash mismatch
  const hashRoot = fs.mkdtempSync(path.join(os.tmpdir(), "sm-cdn-hash-"));
  try {
    const { bundleDir, manifest } = createSyntheticV3Bundle(hashRoot, "tampered_hash", "v001");
    manifest.cover.sha256 = "f".repeat(64);
    fs.writeFileSync(path.join(bundleDir, "manifest.json"), JSON.stringify(manifest));

    const cliFail = spawnSync(process.execPath, [scriptPath, "--validate-cdn-repo", hashRoot], { encoding: "utf8" });
    assert.equal(cliFail.status, 1);
    assert.match(cliFail.stderr, /SHA-256 mismatch for cover\.webp/);
  } finally {
    fs.rmSync(hashRoot, { recursive: true, force: true });
  }

  // Scenario 5: Unsupported schema version
  const unsupportedRoot = fs.mkdtempSync(path.join(os.tmpdir(), "sm-cdn-unsupported-"));
  try {
    const { bundleDir, manifest } = createSyntheticV3Bundle(unsupportedRoot, "future_schema", "v001");
    manifest.schemaVersion = 99;
    fs.writeFileSync(path.join(bundleDir, "manifest.json"), JSON.stringify(manifest));

    const cliFail = spawnSync(process.execPath, [scriptPath, "--validate-cdn-repo", unsupportedRoot], { encoding: "utf8" });
    assert.equal(cliFail.status, 1);
    assert.match(cliFail.stderr, /Unsupported schemaVersion \(got 99\)/);
  } finally {
    fs.rmSync(unsupportedRoot, { recursive: true, force: true });
  }
});

test("FND-08: schema/github-validate-stories.yml enforces least-privilege permissions, triggers, Node 24 pinned actions, and canonical validator", () => {
  const workflowText = fs.readFileSync(path.resolve("schema/github-validate-stories.yml"), "utf8");
  assert.match(workflowText, /^permissions:\s*\n\s+contents:\s*read\b/m);
  assert.equal(workflowText.includes("pull_request_target"), false);
  assert.equal(/contents:\s*write|packages:\s*write|id-token:\s*write/.test(workflowText), false);
  assert.equal(/@v[1-4]\b/.test(workflowText), false, "Deprecated pre-Node24 action tags must not remain");
  assert.match(
    workflowText,
    /uses:\s*actions\/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1\b/
  );
  assert.match(
    workflowText,
    /uses:\s*actions\/setup-node@8fccf151e3ba8038c300f83b40c8fd1e94f9c5ce\b/
  );
  assert.match(workflowText, /node-version:\s*['"]?22['"]?/);
  assert.match(workflowText, /\bpush:/);
  assert.match(workflowText, /\bpull_request:/);
  assert.match(workflowText, /\bworkflow_dispatch:/);
  assert.match(workflowText, /'stories\/\*\*'/);
  assert.match(workflowText, /'schema\/\*\*'/);
  assert.match(workflowText, /'\.github\/workflows\/validate-stories\.yml'/);
  assert.match(workflowText, /node schema\/validate-story-bundle\.mjs --validate-cdn-repo \./);
  assert.equal(/\$\{\{\s*secrets\./.test(workflowText), false);
});
