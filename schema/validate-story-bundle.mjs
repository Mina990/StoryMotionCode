/**
 * StoryMotion Schema v2 manifest validator.
 * Used in local validation, Studio preflight, and GitHub Actions CI for Mina990/storymotion-cdn.
 */
import fs from "node:fs";
import path from "node:path";
import crypto from "node:crypto";

const SLUG_RE = /^[a-z0-9]+(?:_[a-z0-9]+)*$/;
const SFX_ID_RE = /^[a-z0-9_\-]+$/;
const SHA256_RE = /^[a-f0-9]{64}$/;
const RELATIVE_SAFE_RE = /^(?!\/)(?!.*\.\.)[a-zA-Z0-9_\-/]+\.[a-zA-Z0-9]+$/;
const AUDIO_EXT_RE = /\.(mp3|m4a|ogg|aac)$/i;
const SFX_EXT_RE = /\.(mp3|ogg|wav|m4a)$/i;
const IMAGE_EXT_RE = /\.(webp|png|jpg|jpeg)$/i;
const SUPPORTED_ALGORITHM_VERSIONS = new Set(["sm-provenance-v1"]);
const VERIFIED_PROVENANCE_METHODS = new Set(["imported_json", "manual_word_editor", "interactive_tapper"]);

export function wordSfxEventId(pageNumber, wordIndex, sfxId) {
  return `w_p${pageNumber}_w${wordIndex}_${sfxId}`;
}

export function computePageTimingFingerprint({
  algorithmVersion = "sm-provenance-v1",
  narrationSha256,
  pageNumber = 1,
  pageStartMs,
  pageEndMs,
  words = []
}) {
  const canonical = JSON.stringify({
    algorithmVersion: String(algorithmVersion || "sm-provenance-v1"),
    narrationSha256: String(narrationSha256 || "").toLowerCase(),
    pageNumber: Math.round(Number(pageNumber) || 1),
    pageStartMs: Math.round(Number(pageStartMs) || 0),
    pageEndMs: Math.round(Number(pageEndMs) || 0),
    words: (words || []).map((w) => ({
      text: String(w.text || "").trim(),
      startMs: Math.round(Number(w.startMs) || 0),
      endMs: Math.round(Number(w.endMs) || 0)
    }))
  });
  return crypto.createHash("sha256").update(canonical, "utf8").digest("hex");
}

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
  if (!n || typeof n !== "object" || Array.isArray(n)) {
    errors.push("narration object is required.");
  } else {
    if (typeof n.file !== "string" || n.file.length > 128 || !RELATIVE_SAFE_RE.test(n.file) || !AUDIO_EXT_RE.test(n.file)) {
      errors.push("narration.file must be a safe relative audio path (.mp3, .m4a, .ogg, .aac).");
    }
    if (typeof n.sha256 !== "string" || !SHA256_RE.test(n.sha256)) {
      errors.push("narration.sha256 must be 64 lowercase hex chars.");
    }
    if (!Number.isInteger(n.sizeBytes) || n.sizeBytes <= 0) {
      errors.push("narration.sizeBytes must be > 0.");
    }
  }

  // Cover
  const c = manifest.cover;
  if (!c || typeof c !== "object" || Array.isArray(c)) {
    errors.push("cover object is required.");
  } else {
    if (typeof c.file !== "string" || c.file.length > 128 || !RELATIVE_SAFE_RE.test(c.file) || !IMAGE_EXT_RE.test(c.file)) {
      errors.push("cover.file must be a safe relative image path (.webp, .png, .jpg, .jpeg).");
    }
    if (typeof c.sha256 !== "string" || !SHA256_RE.test(c.sha256)) {
      errors.push("cover.sha256 must be 64 lowercase hex chars.");
    }
    if (!Number.isInteger(c.sizeBytes) || c.sizeBytes <= 0) {
      errors.push("cover.sizeBytes must be > 0.");
    }
    if (!Number.isInteger(c.width) || c.width < 100 || !Number.isInteger(c.height) || c.height < 100) {
      errors.push("cover width and height must be integers >= 100.");
    }
  }

  // Pages & Words
  const wordEventIds = new Set();
  if (!Array.isArray(manifest.pages) || manifest.pages.length === 0) {
    errors.push("pages must be a non-empty array.");
  } else {
    let prevPageEnd = 0;
    manifest.pages.forEach((page, idx) => {
      if (!page || typeof page !== "object" || Array.isArray(page)) {
        errors.push(`Page ${idx + 1} must be an object.`);
        return;
      }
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
      if (idx > 0 && Number.isInteger(page.startTimeMs) && page.startTimeMs < prevPageEnd) {
        errors.push(`Page ${expectedNum}: overlaps previous page (${page.startTimeMs} < ${prevPageEnd}).`);
      }
      if (Number.isInteger(page.endTimeMs)) {
        prevPageEnd = page.endTimeMs;
      }

      if (
        typeof page.primaryImage !== "string" ||
        page.primaryImage.length > 128 ||
        !RELATIVE_SAFE_RE.test(page.primaryImage) ||
        !page.primaryImage.startsWith("images/") ||
        !IMAGE_EXT_RE.test(page.primaryImage)
      ) {
        errors.push(`Page ${expectedNum}: primaryImage must be a safe image path under images/.`);
      }
      if (page.secondaryImage !== undefined) {
        if (
          typeof page.secondaryImage !== "string" ||
          page.secondaryImage.length > 128 ||
          !RELATIVE_SAFE_RE.test(page.secondaryImage) ||
          !page.secondaryImage.startsWith("images/") ||
          !IMAGE_EXT_RE.test(page.secondaryImage)
        ) {
          errors.push(`Page ${expectedNum}: secondaryImage must be a safe image path under images/.`);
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
        let prevWordEnd = Number.isInteger(page.startTimeMs) ? page.startTimeMs : 0;
        page.words.forEach((w, wIdx) => {
          if (!w || typeof w !== "object" || Array.isArray(w)) {
            errors.push(`Page ${expectedNum} word ${wIdx}: must be an object.`);
            return;
          }
          if (typeof w.text !== "string" || w.text.trim().length === 0 || w.text.length > 120) {
            errors.push(`Page ${expectedNum} word ${wIdx}: invalid text.`);
          }
          if (!Number.isInteger(w.startMs) || w.startMs < 0 || !Number.isInteger(w.endMs) || w.endMs <= w.startMs) {
            errors.push(`Page ${expectedNum} word ${wIdx}: endMs must be > startMs and startMs >= 0.`);
          }
          if (
            Number.isInteger(page.startTimeMs) &&
            Number.isInteger(page.endTimeMs) &&
            (w.startMs < page.startTimeMs || w.endMs > page.endTimeMs)
          ) {
            errors.push(`Page ${expectedNum} word ${wIdx}: timing [${w.startMs}, ${w.endMs}] outside page range [${page.startTimeMs}, ${page.endTimeMs}].`);
          }
          if (Number.isInteger(w.startMs) && w.startMs < prevWordEnd) {
            errors.push(`Page ${expectedNum} word ${wIdx}: overlaps previous word (${w.startMs} < ${prevWordEnd}).`);
          }
          if (Number.isInteger(w.endMs)) {
            prevWordEnd = w.endMs;
          }
          if (w.sfx !== undefined) {
            if (
              !w.sfx ||
              typeof w.sfx !== "object" ||
              typeof w.sfx.id !== "string" ||
              w.sfx.id.length === 0 ||
              w.sfx.id.length > 64 ||
              !SFX_ID_RE.test(w.sfx.id) ||
              typeof w.sfx.file !== "string" ||
              w.sfx.file.length > 128 ||
              !w.sfx.file.startsWith("sfx/") ||
              !RELATIVE_SAFE_RE.test(w.sfx.file) ||
              !SFX_EXT_RE.test(w.sfx.file) ||
              typeof w.sfx.sha256 !== "string" ||
              !SHA256_RE.test(w.sfx.sha256)
            ) {
              errors.push(`Page ${expectedNum} word ${wIdx}: invalid sfx descriptor.`);
            } else {
              wordEventIds.add(wordSfxEventId(expectedNum, wIdx, w.sfx.id));
              if (w.sfx.offsetMs !== undefined) {
                if (!Number.isInteger(w.sfx.offsetMs) || w.sfx.offsetMs < -60000 || w.sfx.offsetMs > 60000) {
                  errors.push(`Page ${expectedNum} word ${wIdx}: sfx.offsetMs must be an integer in [-60000, 60000].`);
                } else if (Number.isInteger(w.startMs) && Number.isInteger(manifest.totalDurationMs)) {
                  const triggerMs = w.startMs + w.sfx.offsetMs;
                  if (triggerMs < 0 || triggerMs > manifest.totalDurationMs) {
                    errors.push(`Page ${expectedNum} word ${wIdx}: sfx triggerMs (${triggerMs}) outside [0, ${manifest.totalDurationMs}].`);
                  }
                }
              }
              if (w.sfx.onsetTrimMs !== undefined && (!Number.isInteger(w.sfx.onsetTrimMs) || w.sfx.onsetTrimMs < 0 || w.sfx.onsetTrimMs > 30000)) {
                errors.push(`Page ${expectedNum} word ${wIdx}: sfx.onsetTrimMs must be an integer in [0, 30000].`);
              }
              if (w.sfx.gain !== undefined && (typeof w.sfx.gain !== "number" || !Number.isFinite(w.sfx.gain) || w.sfx.gain < 0 || w.sfx.gain > 2)) {
                errors.push(`Page ${expectedNum} word ${wIdx}: sfx.gain must be a number in [0, 2].`);
              }
            }
          }
        });
      }
    });

    const lastPageEnd = manifest.pages[manifest.pages.length - 1]?.endTimeMs;
    if (
      Number.isInteger(manifest.totalDurationMs) &&
      Number.isInteger(lastPageEnd) &&
      Math.abs(manifest.totalDurationMs - lastPageEnd) > durationToleranceMs
    ) {
      errors.push(`totalDurationMs (${manifest.totalDurationMs}) diverges from last page endTimeMs (${lastPageEnd}) beyond ${durationToleranceMs}ms tolerance.`);
    }
  }

  if (manifest.sfxEvents !== undefined) {
    if (!Array.isArray(manifest.sfxEvents)) {
      errors.push("sfxEvents must be an array when provided.");
    } else {
      const seenEventIds = new Set(wordEventIds);
      manifest.sfxEvents.forEach((evt, eIdx) => {
        if (!evt || typeof evt !== "object" || Array.isArray(evt)) {
          errors.push(`sfxEvents[${eIdx}] must be an object.`);
          return;
        }
        if (typeof evt.eventId !== "string" || evt.eventId.length === 0 || evt.eventId.length > 96 || !/^[a-zA-Z0-9_\-]+$/.test(evt.eventId)) {
          errors.push(`sfxEvents[${eIdx}]: invalid eventId.`);
        } else if (wordEventIds.has(evt.eventId)) {
          errors.push(`sfxEvents[${eIdx}]: eventId '${evt.eventId}' collides with generated word-anchored SFX eventId.`);
        } else if (seenEventIds.has(evt.eventId)) {
          errors.push(`sfxEvents[${eIdx}]: duplicate eventId '${evt.eventId}'.`);
        } else {
          seenEventIds.add(evt.eventId);
        }
        if (
          typeof evt.id !== "string" || evt.id.length === 0 || evt.id.length > 64 || !SFX_ID_RE.test(evt.id) ||
          typeof evt.file !== "string" || evt.file.length > 128 || !evt.file.startsWith("sfx/") || !RELATIVE_SAFE_RE.test(evt.file) || !SFX_EXT_RE.test(evt.file) ||
          typeof evt.sha256 !== "string" || !SHA256_RE.test(evt.sha256)
        ) {
          errors.push(`sfxEvents[${eIdx}]: invalid sfx descriptor.`);
        }
        if (!Number.isInteger(evt.startMs) || evt.startMs < 0 || (Number.isInteger(manifest.totalDurationMs) && evt.startMs > manifest.totalDurationMs)) {
          errors.push(`sfxEvents[${eIdx}]: startMs must be within [0, totalDurationMs].`);
        }
        if (evt.onsetTrimMs !== undefined && (!Number.isInteger(evt.onsetTrimMs) || evt.onsetTrimMs < 0 || evt.onsetTrimMs > 30000)) {
          errors.push(`sfxEvents[${eIdx}]: onsetTrimMs must be in [0, 30000].`);
        }
        if (evt.gain !== undefined && (typeof evt.gain !== "number" || !Number.isFinite(evt.gain) || evt.gain < 0 || evt.gain > 2)) {
          errors.push(`sfxEvents[${eIdx}]: gain must be in [0, 2].`);
        }
        if (evt.pageNumber !== undefined && (!Number.isInteger(evt.pageNumber) || evt.pageNumber < 1 || (Array.isArray(manifest.pages) && evt.pageNumber > manifest.pages.length))) {
          errors.push(`sfxEvents[${eIdx}]: invalid pageNumber.`);
        }
      });
    }
  }

  if (manifest.timingProvenance !== undefined) {
    const tp = manifest.timingProvenance;
    if (!tp || typeof tp !== "object" || Array.isArray(tp)) {
      errors.push("timingProvenance must be an object when provided.");
    } else {
      if (tp.schemaVersion !== 1) errors.push("timingProvenance.schemaVersion must be 1.");
      if (!SUPPORTED_ALGORITHM_VERSIONS.has(tp.algorithmVersion)) {
        errors.push(`timingProvenance.algorithmVersion '${tp.algorithmVersion || ""}' is not supported.`);
      }
      if (typeof tp.narrationSha256 !== "string" || !SHA256_RE.test(tp.narrationSha256)) {
        errors.push("timingProvenance.narrationSha256 must be 64 lowercase hex chars.");
      } else if (n && typeof n.sha256 === "string" && tp.narrationSha256 !== n.sha256) {
        errors.push("timingProvenance.narrationSha256 does not match narration.sha256.");
      }
      if (!Array.isArray(tp.pages) || (Array.isArray(manifest.pages) && tp.pages.length !== manifest.pages.length)) {
        errors.push("timingProvenance.pages must match manifest.pages length.");
      } else {
        tp.pages.forEach((pp, idx) => {
          const expectedNum = idx + 1;
          if (!pp || typeof pp !== "object") {
            errors.push(`timingProvenance.pages[${idx}] must be an object.`);
            return;
          }
          if (pp.pageNumber !== expectedNum) errors.push(`timingProvenance.pages[${idx}]: expected pageNumber ${expectedNum}.`);
          if (!["IMPORTED", "APPROVED"].includes(pp.status)) {
            errors.push(`timingProvenance.pages[${idx}]: status must be IMPORTED or APPROVED (got ${pp.status}).`);
          }
          if (!VERIFIED_PROVENANCE_METHODS.has(pp.method)) {
            errors.push(`timingProvenance.pages[${idx}]: untrusted method '${pp.method || ""}'.`);
          }
          if (!SUPPORTED_ALGORITHM_VERSIONS.has(pp.algorithmVersion) || pp.algorithmVersion !== tp.algorithmVersion) {
            errors.push(`timingProvenance.pages[${idx}]: unsupported or mismatched algorithmVersion '${pp.algorithmVersion || ""}'.`);
          }
          if (typeof pp.sourceFingerprint !== "string" || !SHA256_RE.test(pp.sourceFingerprint)) {
            errors.push(`timingProvenance.pages[${idx}]: sourceFingerprint must be 64 lowercase hex chars.`);
          } else if (Array.isArray(manifest.pages) && manifest.pages[idx] && SHA256_RE.test(tp.narrationSha256 || "")) {
            const page = manifest.pages[idx];
            const expectedFp = computePageTimingFingerprint({
              algorithmVersion: pp.algorithmVersion,
              narrationSha256: tp.narrationSha256,
              pageNumber: expectedNum,
              pageStartMs: page.startTimeMs,
              pageEndMs: page.endTimeMs,
              words: page.words || []
            });
            if (pp.sourceFingerprint !== expectedFp) {
              errors.push(`timingProvenance.pages[${idx}]: sourceFingerprint mismatch (timing or page identity tampered).`);
            }
          }
          if (typeof pp.approvedAt !== "string" || pp.approvedAt.length < 10) {
            errors.push(`timingProvenance.pages[${idx}]: approvedAt ISO timestamp is required.`);
          }
        });
      }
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
