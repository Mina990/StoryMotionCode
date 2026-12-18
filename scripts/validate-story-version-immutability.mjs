/**
 * StoryMotion Immutable Published-Version Git Guard.
 * Compares a target base commit tree against a proposed head commit tree and fails closed if any
 * published `stories/<storyId>/versions/<versionDir>/` directory in the base commit is modified,
 * deleted, renamed, added to, or replaced with a symlink, or if any newly introduced version
 * directory fails canonical naming, monotonicity, or full bundle/asset/checksum validation.
 */
import { execFileSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {
  parseCanonicalVersionDirName,
  validateCdnRepository,
} from "../schema/validate-story-bundle.mjs";

const ZERO_SHA_RE = /^0+$/;

function isUnsafeGitRef(ref) {
  return typeof ref !== "string" || ref.trim().length === 0 || ref.startsWith("-") || /[\r\n\0]/.test(ref);
}

function runGitBuffer(repoRoot, args) {
  return execFileSync("git", ["-C", repoRoot, "-c", "core.quotePath=false", ...args], {
    encoding: "buffer",
    maxBuffer: 64 * 1024 * 1024,
  });
}

function resolveCommitSha(repoRoot, ref, label) {
  if (isUnsafeGitRef(ref)) {
    throw new Error(`Invalid or missing ${label} commit reference: '${String(ref || "")}'.`);
  }
  const trimmed = ref.trim();
  if (ZERO_SHA_RE.test(trimmed)) {
    throw new Error(`${label} commit reference is an all-zero Git SHA (${trimmed}); refusing to bypass immutability check.`);
  }
  try {
    const out = runGitBuffer(repoRoot, ["rev-parse", "--verify", "--quiet", "--end-of-options", `${trimmed}^{commit}`]);
    const sha = out.toString("utf8").trim();
    if (!/^[0-9a-f]{40}$/i.test(sha)) {
      throw new Error(`Resolved ${label} reference is not a 40-char commit SHA: '${sha}'.`);
    }
    return sha.toLowerCase();
  } catch (err) {
    throw new Error(`Unable to resolve ${label} commit '${trimmed}' in repository '${repoRoot}': ${err.message}`);
  }
}

function parseLsTreeZ(buf) {
  const entries = [];
  let start = 0;
  while (start < buf.length) {
    const nulIdx = buf.indexOf(0, start);
    if (nulIdx === -1) break;
    const record = buf.subarray(start, nulIdx).toString("utf8");
    start = nulIdx + 1;
    if (!record) continue;
    const tabIdx = record.indexOf("\t");
    if (tabIdx === -1) continue;
    const meta = record.slice(0, tabIdx);
    const filePath = record.slice(tabIdx + 1);
    const [mode, type, objectSha] = meta.split(" ");
    entries.push({ mode, type, objectSha, path: filePath });
  }
  return entries;
}

function parseDiffNameStatusZ(buf) {
  const tokens = [];
  let start = 0;
  while (start < buf.length) {
    const nulIdx = buf.indexOf(0, start);
    if (nulIdx === -1) break;
    tokens.push(buf.subarray(start, nulIdx).toString("utf8"));
    start = nulIdx + 1;
  }
  const changes = [];
  for (let i = 0; i < tokens.length; ) {
    const status = tokens[i++];
    if (!status) continue;
    if (status.startsWith("R") || status.startsWith("C")) {
      const oldPath = tokens[i++] ?? "";
      const newPath = tokens[i++] ?? "";
      changes.push({ status, path: oldPath, nextPath: newPath });
    } else {
      const filePath = tokens[i++] ?? "";
      changes.push({ status, path: filePath });
    }
  }
  return changes;
}

function parseVersionPath(filePath) {
  const parts = filePath.split("/");
  if (parts[0] !== "stories" || parts.length < 3 || parts[2] !== "versions") {
    return null;
  }
  const storyId = parts[1];
  if (!storyId) return null;
  if (parts.length === 4) {
    // e.g. stories/<storyId>/versions/<fileOrEntry>
    return { storyId, versionDir: parts[3], isDirectChildInVersions: true, relativeInVersion: "" };
  }
  if (parts.length >= 5) {
    return {
      storyId,
      versionDir: parts[3],
      isDirectChildInVersions: false,
      relativeInVersion: parts.slice(4).join("/"),
    };
  }
  return null;
}

function describeGitEntryType(entry) {
  if (entry.mode === "120000") return "symlink";
  if (entry.mode === "160000" || entry.type === "commit") return "unexpected gitlink/submodule entry";
  if (entry.type === "blob" && (entry.mode === "100644" || entry.mode === "100755")) return "regular file";
  return `unexpected ${entry.type || "filesystem"} entry (mode ${entry.mode || "unknown"})`;
}

export function validateStoryVersionImmutability({ repoRoot = ".", baseRef, headRef = "HEAD" } = {}) {
  const resolvedRoot = path.resolve(repoRoot);
  const errors = [];
  const diagnostics = [];

  let baseSha;
  let headSha;
  try {
    baseSha = resolveCommitSha(resolvedRoot, baseRef, "base");
    headSha = resolveCommitSha(resolvedRoot, headRef, "head");
  } catch (err) {
    return {
      ok: false,
      baseSha: null,
      headSha: null,
      publishedRootsCount: 0,
      newVersionsChecked: 0,
      changedFilesCount: 0,
      diagnostics,
      errors: [err.message],
    };
  }

  const baseEntries = parseLsTreeZ(runGitBuffer(resolvedRoot, ["ls-tree", "-r", "-z", "--full-tree", baseSha]));
  const basePublishedRoots = new Map();
  const baseInvalidDirectEntries = new Map();
  const maxVersionByStory = new Map();

  for (const entry of baseEntries) {
    const parsed = parseVersionPath(entry.path);
    if (!parsed) continue;

    // Direct entries under stories/<storyId>/versions/<name> (files, symlinks, gitlinks) must NEVER become published version roots.
    if (parsed.isDirectChildInVersions) {
      baseInvalidDirectEntries.set(entry.path, entry);
      continue;
    }

    const parsedNum = parseCanonicalVersionDirName(parsed.versionDir);
    if (parsedNum === null) {
      // Non-canonical base subdirectories (e.g., versions/v1/ or versions/drafts/) are invalid structure, not canonical published roots.
      continue;
    }

    const key = `${parsed.storyId}/${parsed.versionDir}`;
    const prefix = `stories/${parsed.storyId}/versions/${parsed.versionDir}/`;
    if (!basePublishedRoots.has(key)) {
      basePublishedRoots.set(key, {
        key,
        storyId: parsed.storyId,
        versionDir: parsed.versionDir,
        prefix,
        exactPath: `stories/${parsed.storyId}/versions/${parsed.versionDir}`,
        numericVersion: parsedNum,
      });
      const prevMax = maxVersionByStory.get(parsed.storyId) || 0;
      if (parsedNum > prevMax) {
        maxVersionByStory.set(parsed.storyId, parsedNum);
      }
    }
  }

  const changes = parseDiffNameStatusZ(
    runGitBuffer(resolvedRoot, ["diff", "-z", "--no-renames", "--name-status", baseSha, headSha])
  );
  const diffStatusByPath = new Map();

  for (const change of changes) {
    const candidatePaths = [change.path, change.nextPath].filter(Boolean);
    for (const changedPath of candidatePaths) {
      if (!diffStatusByPath.has(changedPath)) {
        diffStatusByPath.set(changedPath, change.status);
      }
      for (const root of basePublishedRoots.values()) {
        if (changedPath.startsWith(root.prefix) || changedPath === root.exactPath) {
          errors.push(
            `Immutable published version violation (${change.status}): '${changedPath}' alters existing published directory '${root.prefix}'.`
          );
        }
      }
    }
  }

  const headEntries = parseLsTreeZ(runGitBuffer(resolvedRoot, ["ls-tree", "-r", "-z", "--full-tree", headSha]));
  const headPathSet = new Set(headEntries.map((e) => e.path));
  const newVersionEntries = new Map();

  for (const [baseInvalidPath, baseEntry] of baseInvalidDirectEntries.entries()) {
    if (!headPathSet.has(baseInvalidPath)) {
      diagnostics.push(
        `Corrective cleanup observed: pre-existing invalid direct entry (${describeGitEntryType(baseEntry)}) in base at '${baseInvalidPath}' was removed in head.`
      );
    }
  }

  for (const entry of headEntries) {
    const isSymlinkUnderStories = entry.path.startsWith("stories/") && entry.mode === "120000";
    const parsed = parseVersionPath(entry.path);

    if (parsed && parsed.isDirectChildInVersions) {
      const entryKind = describeGitEntryType(entry);
      const baseOrigin = baseInvalidDirectEntries.get(entry.path);
      const diffStatus = diffStatusByPath.get(entry.path);
      const context = baseOrigin
        ? diffStatus
          ? `pre-existing in base and modified in head (${diffStatus})`
          : "pre-existing in base and still present in head"
        : `introduced in head (${diffStatus || "A"})`;
      errors.push(
        `Invalid ${entryKind} directly under versions/ (${context}): '${entry.path}'. A versions/ directory may contain only canonical vNNN version directories.`
      );
      continue;
    }

    if (isSymlinkUnderStories) {
      errors.push(`Symlink is not permitted under stories/: '${entry.path}'.`);
    }

    if (!parsed) continue;
    const key = `${parsed.storyId}/${parsed.versionDir}`;
    if (basePublishedRoots.has(key)) continue;

    if (!newVersionEntries.has(key)) {
      newVersionEntries.set(key, {
        key,
        storyId: parsed.storyId,
        versionDir: parsed.versionDir,
        entries: [],
      });
    }
    newVersionEntries.get(key).entries.push(entry);
  }

  const seenNewNumericByStory = new Map();
  const extractableNewBundles = [];

  for (const bundle of [...newVersionEntries.values()].sort((a, b) => a.key.localeCompare(b.key))) {
    const parsedNum = parseCanonicalVersionDirName(bundle.versionDir);
    if (parsedNum === null) {
      errors.push(
        `Invalid version directory 'stories/${bundle.storyId}/versions/${bundle.versionDir}/': expected canonical vNNN naming (v001..v999, v1000+).`
      );
      continue;
    }

    const seenSet = seenNewNumericByStory.get(bundle.storyId) || new Set();
    if (seenSet.has(parsedNum)) {
      errors.push(
        `Duplicate new version number (${parsedNum}) introduced for story '${bundle.storyId}' at '${bundle.versionDir}'.`
      );
      continue;
    }
    seenSet.add(parsedNum);
    seenNewNumericByStory.set(bundle.storyId, seenSet);

    const highestPublished = maxVersionByStory.get(bundle.storyId) || 0;
    if (parsedNum <= highestPublished) {
      errors.push(
        `Version rollback/reuse violation: new version '${bundle.versionDir}' (${parsedNum}) for story '${bundle.storyId}' must be > highest published version (${highestPublished}).`
      );
    }

    extractableNewBundles.push(bundle);
  }

  if (extractableNewBundles.length > 0) {
    const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-immutability-head-"));
    try {
      for (const bundle of extractableNewBundles) {
        for (const entry of bundle.entries) {
          if (entry.type !== "blob") continue;
          const destPath = path.join(tempDir, ...entry.path.split("/"));
          fs.mkdirSync(path.dirname(destPath), { recursive: true });
          const content = runGitBuffer(resolvedRoot, ["cat-file", "blob", entry.objectSha]);
          fs.writeFileSync(destPath, content);
        }
      }

      const bundleValidation = validateCdnRepository(tempDir);
      for (const result of bundleValidation.results) {
        if (!result.ok) {
          for (const err of result.errors) {
            errors.push(`New version validation failed (${result.target}): ${err}`);
          }
        }
      }
    } finally {
      fs.rmSync(tempDir, { recursive: true, force: true });
    }
  }

  return {
    ok: errors.length === 0,
    baseSha,
    headSha,
    publishedRootsCount: basePublishedRoots.size,
    newVersionsChecked: extractableNewBundles.length,
    changedFilesCount: changes.length,
    diagnostics,
    errors,
  };
}

function parseCliArgs(argv) {
  const opts = { repoRoot: ".", baseRef: "", headRef: "HEAD" };
  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    if (arg === "--repo") {
      opts.repoRoot = argv[++i] ?? "";
    } else if (arg === "--base") {
      opts.baseRef = argv[++i] ?? "";
    } else if (arg === "--head") {
      opts.headRef = argv[++i] ?? "";
    } else {
      throw new Error(`Unknown CLI argument '${arg}'. Usage: node scripts/validate-story-version-immutability.mjs --base <sha> [--head <sha>] [--repo <path>]`);
    }
  }
  return opts;
}

if (import.meta.url === `file://${process.argv[1]}`) {
  try {
    const opts = parseCliArgs(process.argv.slice(2));
    const report = validateStoryVersionImmutability(opts);
    for (const note of report.diagnostics) {
      console.log(`NOTICE: ${note}`);
    }
    if (report.ok) {
      console.log(
        `IMMUTABILITY CHECK PASSED: base=${report.baseSha} head=${report.headSha} publishedRoots=${report.publishedRootsCount} newVersionsChecked=${report.newVersionsChecked} changedFiles=${report.changedFilesCount}`
      );
      process.exit(0);
    } else {
      console.error(
        `IMMUTABILITY CHECK FAILED (${report.errors.length} violation(s)):\n - ${report.errors.join("\n - ")}`
      );
      process.exit(1);
    }
  } catch (err) {
    console.error(`IMMUTABILITY CHECK ERROR: ${err.message}`);
    process.exit(2);
  }
}
