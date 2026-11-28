/**
 * StoryMotion Schema v2 manifest validator.
 * Used in local validation, Studio preflight, and GitHub Actions CI for Mina990/storymotion-cdn.
 */
import fs from "node:fs";
import path from "node:path";

const SLUG_RE = /^[a-z0-9]+(?:_[a-z0-9]+)*$/;
const SHA256_RE = /^[a-f0-9]{64}$/;
const RELATIVE_SAFE_RE = /^(?!\/)(?!.*\.\.)[a-zA-Z0-9_\-/]+\.[a-zA-Z0-9]+$/;

export function validateManifestV2(manifest, { durationToleranceMs = 1500 } = {}) {
  const errors = [];

  if (!manifest || typeof manifest !== "object" || Array.isArray(manifest)) {
    return ["Manifest must be a JSON object."];
  }
  if (manifest.schemaVersion !== 2) {
    errors.push(`schemaVersion must be 2 (got ${manifest.schemaVersion}).`);
  }
  if (typeof manifest.storyId !== "string" || !SLUG_RE.test(manifest.storyId) || manifest.storyId.length < 2 || manifest.storyId.length > 64) {
    errors.push("storyId must be a lowercase snake_case slug (2-64 chars).");
  }
  if (!Number.isInteger(manifest.version) || manifest.version < 1) {
    errors.push("version must be an integer >= 1.");
  }
  if (typeof manifest.title !== "string" || manifest.title.trim().length === 0 || manifest.title.length > 120) {
    errors.push("title must be a non-empty string up to 120 chars.");
  }
  if (!["en", "ar"].includes(manifest.language)) {
    errors.push(`language must be 'en' or 'ar' (got ${manifest.language}).`);
  }
  if (!Number.isInteger(manifest.totalDurationMs) || manifest.totalDurationMs <= 0) {
    errors.push("totalDurationMs must be a positive integer.");
  }

  // Narration
  const n = manifest.narration;
  if (!n || typeof n !== "object") {
    errors.push("narration object is required.");
  } else {
    if (typeof n.file !== "string" || !RELATIVE_SAFE_RE.test(n.file)) errors.push("narration.file must be a safe relative path.");
    if (typeof n.sha256 !== "string" || !SHA256_RE.test(n.sha256)) errors.push("narration.sha256 must be 64 lowercase hex chars.");
    if (!Number.isInteger(n.sizeBytes) || n.sizeBytes <= 0) errors.push("narration.sizeBytes must be > 0.");
  }

  // Cover
  const c = manifest.cover;
  if (!c || typeof c !== "object") {
    errors.push("cover object is required.");
  } else {
    if (typeof c.file !== "string" || !RELATIVE_SAFE_RE.test(c.file)) errors.push("cover.file must be a safe relative path.");
    if (typeof c.sha256 !== "string" || !SHA256_RE.test(c.sha256)) errors.push("cover.sha256 must be 64 lowercase hex chars.");
    if (!Number.isInteger(c.sizeBytes) || c.sizeBytes <= 0) errors.push("cover.sizeBytes must be > 0.");
    if (!Number.isInteger(c.width) || c.width < 100 || !Number.isInteger(c.height) || c.height < 100) {
      errors.push("cover width and height must be integers >= 100.");
    }
  }

  // Pages & Words
  if (!Array.isArray(manifest.pages) || manifest.pages.length === 0) {
    errors.push("pages must be a non-empty array.");
  } else {
    let prevPageEnd = 0;
    manifest.pages.forEach((page, idx) => {
      const expectedNum = idx + 1;
      if (page.pageNumber !== expectedNum) {
        errors.push(`Page ${idx} must have sequential pageNumber ${expectedNum} (got ${page.pageNumber}).`);
      }
      if (!Number.isInteger(page.startTimeMs) || page.startTimeMs < 0) {
        errors.push(`Page ${expectedNum}: startTimeMs must be >= 0.`);
      }
      if (!Number.isInteger(page.endTimeMs) || page.endTimeMs <= page.startTimeMs) {
        errors.push(`Page ${expectedNum}: endTimeMs must be > startTimeMs.`);
      }
      if (idx > 0 && page.startTimeMs < prevPageEnd) {
        errors.push(`Page ${expectedNum}: overlaps previous page (${page.startTimeMs} < ${prevPageEnd}).`);
      }
      prevPageEnd = page.endTimeMs;

      if (typeof page.primaryImage !== "string" || !RELATIVE_SAFE_RE.test(page.primaryImage) || !page.primaryImage.startsWith("images/")) {
        errors.push(`Page ${expectedNum}: primaryImage must be a safe path under images/.`);
      }
      if (page.secondaryImage !== undefined) {
        if (typeof page.secondaryImage !== "string" || !RELATIVE_SAFE_RE.test(page.secondaryImage) || !page.secondaryImage.startsWith("images/")) {
          errors.push(`Page ${expectedNum}: secondaryImage must be a safe path under images/.`);
        }
      }
      if (page.swapAtMs !== undefined) {
        if (!page.secondaryImage) {
          errors.push(`Page ${expectedNum}: swapAtMs requires secondaryImage.`);
        }
        if (!Number.isInteger(page.swapAtMs) || page.swapAtMs < page.startTimeMs || page.swapAtMs > page.endTimeMs) {
          errors.push(`Page ${expectedNum}: swapAtMs must lie within [startTimeMs, endTimeMs].`);
        }
      }

      if (!Array.isArray(page.words) || page.words.length === 0) {
        errors.push(`Page ${expectedNum}: words must be a non-empty array.`);
      } else {
        let prevWordEnd = page.startTimeMs;
        page.words.forEach((w, wIdx) => {
          if (typeof w.text !== "string" || w.text.length === 0 || w.text.length > 120) {
            errors.push(`Page ${expectedNum} word ${wIdx}: invalid text.`);
          }
          if (!Number.isInteger(w.startMs) || !Number.isInteger(w.endMs) || w.endMs <= w.startMs) {
            errors.push(`Page ${expectedNum} word ${wIdx}: endMs must be > startMs.`);
          }
          if (w.startMs < page.startTimeMs || w.endMs > page.endTimeMs) {
            errors.push(`Page ${expectedNum} word ${wIdx}: timing [${w.startMs}, ${w.endMs}] outside page range [${page.startTimeMs}, ${page.endTimeMs}].`);
          }
          if (w.startMs < prevWordEnd) {
            errors.push(`Page ${expectedNum} word ${wIdx}: overlaps previous word (${w.startMs} < ${prevWordEnd}).`);
          }
          prevWordEnd = w.endMs;
          if (w.sfx !== undefined) {
            if (!w.sfx || typeof w.sfx.id !== "string" || typeof w.sfx.file !== "string" || !w.sfx.file.startsWith("sfx/") || !RELATIVE_SAFE_RE.test(w.sfx.file) || !SHA256_RE.test(w.sfx.sha256)) {
              errors.push(`Page ${expectedNum} word ${wIdx}: invalid sfx descriptor.`);
            }
          }
        });
      }
    });

    const lastPageEnd = manifest.pages[manifest.pages.length - 1].endTimeMs;
    if (Number.isInteger(manifest.totalDurationMs) && Math.abs(manifest.totalDurationMs - lastPageEnd) > durationToleranceMs) {
      errors.push(`totalDurationMs (${manifest.totalDurationMs}) diverges from last page endTimeMs (${lastPageEnd}) beyond ${durationToleranceMs}ms tolerance.`);
    }
  }

  return errors;
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const target = process.argv[2];
  if (!target) {
    console.error("Usage: node validate-story-bundle.mjs <manifest.json>");
    process.exit(2);
  }
  const raw = fs.readFileSync(path.resolve(target), "utf8");
  const parsed = JSON.parse(raw);
  const errs = validateManifestV2(parsed);
  if (errs.length > 0) {
    console.error(`INVALID (${target}):\n - ${errs.join("\n - ")}`);
    process.exit(1);
  }
  console.log(`VALID (${target})`);
}
