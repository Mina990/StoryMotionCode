import { test } from "node:test";
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { validateStoryVersionImmutability } from "./validate-story-version-immutability.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const SCRIPT_PATH = path.join(__dirname, "validate-story-version-immutability.mjs");

function git(repoRoot, args) {
  return execFileSync("git", ["-C", repoRoot, ...args], { encoding: "utf8" }).trim();
}

function writeSizedHashedFile(filePath, content) {
  fs.mkdirSync(path.dirname(filePath), { recursive: true });
  const buf = Buffer.isBuffer(content) ? content : Buffer.from(content, "utf8");
  fs.writeFileSync(filePath, buf);
  return {
    sizeBytes: buf.length,
    sha256: crypto.createHash("sha256").update(buf).digest("hex"),
  };
}

function createV3Bundle(repoRoot, storyId, versionDir, versionNum, overrides = {}) {
  const bundleDir = path.join(repoRoot, "stories", storyId, "versions", versionDir);
  const cover = writeSizedHashedFile(path.join(bundleDir, "cover.webp"), `cover-${storyId}-${versionDir}`);
  const narration = writeSizedHashedFile(path.join(bundleDir, "narration.mp3"), `nar-${storyId}-${versionDir}`);
  const img = writeSizedHashedFile(path.join(bundleDir, "images", "page_001_a.webp"), `img-${storyId}-${versionDir}`);
  const sfx = writeSizedHashedFile(path.join(bundleDir, "sfx", "chime.mp3"), `sfx-${storyId}-${versionDir}`);

  const manifest = {
    schemaVersion: 3,
    storyId: overrides.manifestStoryId ?? storyId,
    version: overrides.manifestVersion ?? versionNum,
    title: overrides.title ?? "Synthetic Story",
    language: "en",
    totalDurationMs: 2000,
    narration: {
      file: "narration.mp3",
      sha256: narration.sha256,
      sizeBytes: narration.sizeBytes,
      mimeType: "audio/mpeg",
      role: "narration",
    },
    cover: {
      file: "cover.webp",
      sha256: overrides.coverSha256 ?? cover.sha256,
      sizeBytes: cover.sizeBytes,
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
          sha256: img.sha256,
          sizeBytes: img.sizeBytes,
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
              sha256: sfx.sha256,
              sizeBytes: sfx.sizeBytes,
              mimeType: "audio/mpeg",
              role: "sfx",
            },
          },
          { text: "world", startMs: 900, endMs: 1800 },
        ],
      },
    ],
  };

  if (overrides.omitSchemaVersion) {
    delete manifest.schemaVersion;
  }

  fs.writeFileSync(path.join(bundleDir, "manifest.json"), JSON.stringify(manifest, null, 2));

  if (overrides.deleteMedia) {
    fs.unlinkSync(path.join(bundleDir, "images", "page_001_a.webp"));
  }

  return bundleDir;
}

function initSeedRepo(versions = [{ storyId: "lighthouse_signal", dir: "v001", num: 1 }, { storyId: "lighthouse_signal", dir: "v002", num: 2 }]) {
  const repoRoot = fs.mkdtempSync(path.join(os.tmpdir(), "sm-immutability-repo-"));
  git(repoRoot, ["init", "-q"]);
  git(repoRoot, ["config", "user.name", "StoryMotion Test"]);
  git(repoRoot, ["config", "user.email", "test@example.invalid"]);
  fs.writeFileSync(path.join(repoRoot, "README.md"), "# StoryMotion CDN\n", "utf8");
  for (const v of versions) {
    createV3Bundle(repoRoot, v.storyId, v.dir, v.num);
  }
  git(repoRoot, ["add", "."]);
  git(repoRoot, ["commit", "-q", "-m", "base published versions"]);
  const baseSha = git(repoRoot, ["rev-parse", "HEAD"]);
  return { repoRoot, baseSha };
}

function commitChange(repoRoot, message) {
  git(repoRoot, ["add", "-A"]);
  git(repoRoot, ["commit", "-q", "-m", message]);
  return git(repoRoot, ["rev-parse", "HEAD"]);
}

test("Stage C3: fails closed on missing, all-zero, or unresolvable base/head commits", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    assert.equal(validateStoryVersionImmutability({ repoRoot, baseRef: "", headRef: baseSha }).ok, false);
    assert.equal(
      validateStoryVersionImmutability({ repoRoot, baseRef: "0".repeat(40), headRef: baseSha }).ok,
      false
    );
    assert.equal(
      validateStoryVersionImmutability({ repoRoot, baseRef: "deadbeef".repeat(5), headRef: baseSha }).ok,
      false
    );
    assert.equal(
      validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: "--help" }).ok,
      false
    );

    const cliMissing = spawnSync(
      process.execPath,
      [SCRIPT_PATH, "--repo", repoRoot, "--base", "0".repeat(40), "--head", baseSha],
      { encoding: "utf8" }
    );
    assert.equal(cliMissing.status, 1);
    assert.match(cliMissing.stderr, /refusing to bypass immutability check/);
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (1/17): rejects modifying existing v001 manifest", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    const manifestPath = path.join(repoRoot, "stories/lighthouse_signal/versions/v001/manifest.json");
    const parsed = JSON.parse(fs.readFileSync(manifestPath, "utf8"));
    parsed.title = "Mutated Title";
    fs.writeFileSync(manifestPath, JSON.stringify(parsed, null, 2));
    const headSha = commitChange(repoRoot, "modify v001 manifest");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, false);
    assert.ok(res.errors.some((e) => e.includes("v001/manifest.json")));
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (2/17): rejects modifying existing v001 media", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    fs.writeFileSync(path.join(repoRoot, "stories/lighthouse_signal/versions/v001/cover.webp"), "tampered-cover");
    const headSha = commitChange(repoRoot, "modify v001 media");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, false);
    assert.ok(res.errors.some((e) => e.includes("v001/cover.webp")));
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (3/17): rejects deleting an existing v001 asset", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    fs.unlinkSync(path.join(repoRoot, "stories/lighthouse_signal/versions/v001/sfx/chime.mp3"));
    const headSha = commitChange(repoRoot, "delete v001 asset");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, false);
    assert.ok(res.errors.some((e) => e.includes("(D)") && e.includes("v001/sfx/chime.mp3")));
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (4/17): rejects deleting the entire existing v001 directory", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    fs.rmSync(path.join(repoRoot, "stories/lighthouse_signal/versions/v001"), { recursive: true, force: true });
    const headSha = commitChange(repoRoot, "delete entire v001 directory");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, false);
    assert.ok(res.errors.length >= 4);
    assert.ok(res.errors.some((e) => e.includes("v001/manifest.json")));
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (5/17): rejects renaming existing v001 asset (inside or outside version directory)", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    git(repoRoot, [
      "mv",
      "stories/lighthouse_signal/versions/v001/cover.webp",
      "stories/lighthouse_signal/cover_renamed.webp",
    ]);
    const headSha = commitChange(repoRoot, "rename v001 asset out of version dir");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, false);
    assert.ok(res.errors.some((e) => e.includes("v001/cover.webp")));
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (6/17): rejects adding a new file (even with spaces) inside existing v001", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    fs.writeFileSync(
      path.join(repoRoot, "stories/lighthouse_signal/versions/v001/extra note with spaces.txt"),
      "sneaky file\n"
    );
    const headSha = commitChange(repoRoot, "add new file inside existing v001");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, false);
    assert.ok(res.errors.some((e) => e.includes("(A)") && e.includes("extra note with spaces.txt")));
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (7/17): rejects replacing an existing asset with a symlink", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    const target = path.join(repoRoot, "stories/lighthouse_signal/versions/v001/cover.webp");
    fs.unlinkSync(target);
    fs.symlinkSync("../../../README.md", target);
    const headSha = commitChange(repoRoot, "replace v001 asset with symlink");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, false);
    assert.ok(res.errors.some((e) => e.includes("Symlink is not permitted")));
    assert.ok(res.errors.some((e) => e.includes("Immutable published version violation")));
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (8/17): allows adding a completely new v003 directory and editing it across commits inside the same unmerged PR", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    // Commit 1 inside unmerged PR creates v003
    createV3Bundle(repoRoot, "lighthouse_signal", "v003", 3);
    commitChange(repoRoot, "create v003 draft in PR");
    // Commit 2 inside same PR updates README + v003 before merge
    fs.writeFileSync(path.join(repoRoot, "README.md"), "# Updated README\n", "utf8");
    const v3Manifest = path.join(repoRoot, "stories/lighthouse_signal/versions/v003/manifest.json");
    const m = JSON.parse(fs.readFileSync(v3Manifest, "utf8"));
    m.title = "Updated Unpublished Title";
    fs.writeFileSync(v3Manifest, JSON.stringify(m, null, 2));
    const headSha = commitChange(repoRoot, "refine unpublished v003 in PR");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, true, `Expected valid new v003 to pass: ${res.errors.join("; ")}`);
    assert.equal(res.publishedRootsCount, 2);
    assert.equal(res.newVersionsChecked, 1);

    // Run CLI directly to verify exit code 0
    const cliOk = spawnSync(
      process.execPath,
      [SCRIPT_PATH, "--repo", repoRoot, "--base", baseSha, "--head", headSha],
      { encoding: "utf8" }
    );
    assert.equal(cliOk.status, 0, cliOk.stderr);
    assert.match(cliOk.stdout, /IMMUTABILITY CHECK PASSED/);
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (9/17): allows adding v001 for a brand new story", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    createV3Bundle(repoRoot, "new_horizon", "v001", 1);
    const headSha = commitChange(repoRoot, "add new story v001");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, true, res.errors.join("; "));
    assert.equal(res.newVersionsChecked, 1);
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (10/17): rejects reusing an existing v002 path even if deleted and recreated", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    fs.rmSync(path.join(repoRoot, "stories/lighthouse_signal/versions/v002"), { recursive: true, force: true });
    createV3Bundle(repoRoot, "lighthouse_signal", "v002", 2, { title: "Reused v002 Title" });
    const headSha = commitChange(repoRoot, "replace v002 contents");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, false);
    assert.ok(res.errors.some((e) => e.includes("v002/")));
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (11/17): rejects adding a lower version (v002) than highest published version (v003)", () => {
  const { repoRoot, baseSha } = initSeedRepo([
    { storyId: "lighthouse_signal", dir: "v001", num: 1 },
    { storyId: "lighthouse_signal", dir: "v003", num: 3 },
  ]);
  try {
    createV3Bundle(repoRoot, "lighthouse_signal", "v002", 2);
    const headSha = commitChange(repoRoot, "attempt rollback version v002");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, false);
    assert.ok(res.errors.some((e) => e.includes("rollback/reuse violation")));
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (12/17): allows several valid monotonic new versions in one PR and rejects invalid multi-version batch", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    createV3Bundle(repoRoot, "lighthouse_signal", "v003", 3);
    createV3Bundle(repoRoot, "lighthouse_signal", "v004", 4);
    const validBatchHead = commitChange(repoRoot, "add valid v003 and v004");

    const okRes = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: validBatchHead });
    assert.equal(okRes.ok, true, okRes.errors.join("; "));
    assert.equal(okRes.newVersionsChecked, 2);

    // Invalid second version added alongside valid v003/v004
    createV3Bundle(repoRoot, "lighthouse_signal", "v005", 99);
    const badBatchHead = commitChange(repoRoot, "add mismatched v005");
    const badRes = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: badBatchHead });
    assert.equal(badRes.ok, false);
    assert.ok(badRes.errors.some((e) => e.includes("does not match version directory 'v005'")));
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (13/17): allows modifying only documentation", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    fs.writeFileSync(path.join(repoRoot, "README.md"), "# Updated CDN README\n", "utf8");
    const headSha = commitChange(repoRoot, "docs update");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, true, res.errors.join("; "));
    assert.equal(res.newVersionsChecked, 0);
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (14/17): allows modifying only schema/scripts/workflow tooling", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    fs.mkdirSync(path.join(repoRoot, "schema"), { recursive: true });
    fs.mkdirSync(path.join(repoRoot, ".github/workflows"), { recursive: true });
    fs.writeFileSync(path.join(repoRoot, "schema/notes.txt"), "tooling\n", "utf8");
    fs.writeFileSync(path.join(repoRoot, ".github/workflows/validate-stories.yml"), "name: test\n", "utf8");
    const headSha = commitChange(repoRoot, "tooling update");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, true, res.errors.join("; "));
    assert.equal(res.newVersionsChecked, 0);
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (15/17): rejects invalid new version manifest", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    createV3Bundle(repoRoot, "lighthouse_signal", "v003", 3, { omitSchemaVersion: true });
    const headSha = commitChange(repoRoot, "invalid v003 manifest");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, false);
    assert.ok(res.errors.some((e) => e.includes("New version validation failed")));
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (16/17): rejects new version with missing media", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    createV3Bundle(repoRoot, "lighthouse_signal", "v003", 3, { deleteMedia: true });
    const headSha = commitChange(repoRoot, "v003 missing media");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, false);
    assert.ok(res.errors.some((e) => e.includes("Missing referenced asset: images/page_001_a.webp")));
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C3 (17/17): rejects new version with SHA-256 hash mismatch", () => {
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    createV3Bundle(repoRoot, "lighthouse_signal", "v003", 3, { coverSha256: "f".repeat(64) });
    const headSha = commitChange(repoRoot, "v003 hash mismatch");

    const res = validateStoryVersionImmutability({ repoRoot, baseRef: baseSha, headRef: headSha });
    assert.equal(res.ok, false);
    assert.ok(res.errors.some((e) => e.includes("SHA-256 mismatch for cover.webp")));
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }
});

test("Stage C Finding A: rejects newly added, pre-existing, modified, symlinked, or gitlink direct entries under versions/ while allowing corrective deletion of pre-existing invalid direct entries", () => {
  // Part 1: Newly added direct file, symlink, and unexpected gitlink (160000) directly under versions/
  const { repoRoot, baseSha } = initSeedRepo();
  try {
    // A1: Newly added regular file directly under versions/
    const strayPath = path.join(repoRoot, "stories/lighthouse_signal/versions/README.md");
    fs.writeFileSync(strayPath, "# Stray file directly in versions/\n", "utf8");
    const addDirectHead = commitChange(repoRoot, "add direct file under versions");
    const cliAdd = spawnSync(
      process.execPath,
      [SCRIPT_PATH, "--repo", repoRoot, "--base", baseSha, "--head", addDirectHead],
      { encoding: "utf8" }
    );
    assert.equal(cliAdd.status, 1);
    assert.match(cliAdd.stderr, /Invalid regular file directly under versions\/ \(introduced in head \(A\)\): 'stories\/lighthouse_signal\/versions\/README\.md'/);
    fs.unlinkSync(strayPath);

    // A2: Newly added symlink directly under versions/
    const directSymlink = path.join(repoRoot, "stories/lighthouse_signal/versions/v003");
    fs.symlinkSync("v002", directSymlink);
    const symHead = commitChange(repoRoot, "add direct symlink under versions");
    const cliSym = spawnSync(
      process.execPath,
      [SCRIPT_PATH, "--repo", repoRoot, "--base", baseSha, "--head", symHead],
      { encoding: "utf8" }
    );
    assert.equal(cliSym.status, 1);
    assert.match(cliSym.stderr, /Invalid symlink directly under versions\/ \(introduced in head/);
    fs.unlinkSync(directSymlink);

    // A3: Unexpected non-file, non-symlink entry type in Git (160000 gitlink directly under versions/)
    git(repoRoot, ["rm", "-q", "-f", "stories/lighthouse_signal/versions/v003"]);
    git(repoRoot, [
      "update-index",
      "--add",
      "--cacheinfo",
      `160000,${baseSha},stories/lighthouse_signal/versions/submod_entry`,
    ]);
    git(repoRoot, ["commit", "-q", "-m", "add gitlink entry directly under versions"]);
    const gitlinkHead = git(repoRoot, ["rev-parse", "HEAD"]);
    const cliGitlink = spawnSync(
      process.execPath,
      [SCRIPT_PATH, "--repo", repoRoot, "--base", baseSha, "--head", gitlinkHead],
      { encoding: "utf8" }
    );
    assert.equal(cliGitlink.status, 1);
    assert.match(cliGitlink.stderr, /Invalid unexpected gitlink\/submodule entry directly under versions\/.*submod_entry/);
  } finally {
    fs.rmSync(repoRoot, { recursive: true, force: true });
  }

  // Part 2: Pre-existing direct file in base (untouched in head, modified in head, and cleanly deleted by corrective PR)
  const { repoRoot: dirtyRoot } = initSeedRepo([{ storyId: "example_story", dir: "v001", num: 1 }]);
  try {
    const baseStray = path.join(dirtyRoot, "stories/example_story/versions/README.md");
    fs.writeFileSync(baseStray, "# Pre-existing stray file\n", "utf8");
    const dirtyBaseSha = commitChange(dirtyRoot, "seed base with pre-existing invalid direct file under versions/");

    // A4: Pre-existing direct file remains untouched while unrelated root README changes -> must FAIL and NOT count as published root
    fs.writeFileSync(path.join(dirtyRoot, "README.md"), "# Updated top README\n", "utf8");
    const untouchedHead = commitChange(dirtyRoot, "unrelated doc change leaving stray direct file");
    const untouchedReport = validateStoryVersionImmutability({
      repoRoot: dirtyRoot,
      baseRef: dirtyBaseSha,
      headRef: untouchedHead,
    });
    assert.equal(untouchedReport.ok, false);
    assert.equal(untouchedReport.publishedRootsCount, 1, "Invalid direct file must never become a published version root");
    assert.ok(
      untouchedReport.errors.some((e) => e.includes("pre-existing in base and still present in head") && e.includes("versions/README.md")),
      `Unexpected errors: ${untouchedReport.errors.join("; ")}`
    );

    // A5: Pre-existing direct file modified in head -> must FAIL as invalid direct entry, NOT published-version immutability
    fs.writeFileSync(baseStray, "# Modified stray file\n", "utf8");
    const modifiedHead = commitChange(dirtyRoot, "modify pre-existing stray direct file");
    const cliModified = spawnSync(
      process.execPath,
      [SCRIPT_PATH, "--repo", dirtyRoot, "--base", dirtyBaseSha, "--head", modifiedHead],
      { encoding: "utf8" }
    );
    assert.equal(cliModified.status, 1);
    assert.match(cliModified.stderr, /Invalid regular file directly under versions\/ \(pre-existing in base and modified in head \(M\)\)/);
    assert.doesNotMatch(cliModified.stderr, /Immutable published version violation/);

    // A6: Deleting pre-existing invalid direct file as part of a corrective change (plus optionally adding valid v002) -> MUST SUCCEED with notice
    fs.unlinkSync(baseStray);
    createV3Bundle(dirtyRoot, "example_story", "v002", 2);
    const cleanupHead = commitChange(dirtyRoot, "corrective removal of stray versions/README.md and add valid v002");
    const cliCleanup = spawnSync(
      process.execPath,
      [SCRIPT_PATH, "--repo", dirtyRoot, "--base", dirtyBaseSha, "--head", cleanupHead],
      { encoding: "utf8" }
    );
    assert.equal(cliCleanup.status, 0, cliCleanup.stderr);
    assert.match(cliCleanup.stdout, /NOTICE: Corrective cleanup observed: pre-existing invalid direct entry \(regular file\) in base at 'stories\/example_story\/versions\/README\.md' was removed in head\./);
    assert.match(cliCleanup.stdout, /IMMUTABILITY CHECK PASSED: .* publishedRoots=1 newVersionsChecked=1/);
  } finally {
    fs.rmSync(dirtyRoot, { recursive: true, force: true });
  }
});
