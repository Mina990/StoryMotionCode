/**
 * StoryMotion Schema v2 & v3 manifest validator.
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
const V1_CLIP_EXT_RE = /\.(mp3|m4a|ogg|aac|wav)$/i;
const SFX_EXT_RE = /\.(mp3|ogg|wav|m4a)$/i;
const IMAGE_EXT_RE = /\.(webp|png|jpg|jpeg)$/i;
const SUPPORTED_ALGORITHM_VERSIONS = new Set(["sm-provenance-v1"]);
const VERIFIED_PROVENANCE_METHODS = new Set(["imported_json", "manual_word_editor", "interactive_tapper"]);

const IMAGE_MIME_BY_EXT = {
  webp: ["image/webp"],
  png: ["image/png"],
  jpg: ["image/jpeg"],
  jpeg: ["image/jpeg"],
};

const AUDIO_MIME_BY_EXT = {
  mp3: ["audio/mpeg"],
  m4a: ["audio/mp4"],
  aac: ["audio/aac"],
  ogg: ["audio/ogg"],
  wav: ["audio/wav", "audio/x-wav"],
};

export function wordSfxEventId(pageNumber, wordIndex, sfxId) {
  return `w_p${pageNumber}_w${wordIndex}_${sfxId}`;
}

export function inferAssetMimeType(filePath) {
  const ext = String(filePath || "").split(".").pop()?.toLowerCase() || "";
  if (IMAGE_MIME_BY_EXT[ext]) return IMAGE_MIME_BY_EXT[ext][0];
  if (AUDIO_MIME_BY_EXT[ext]) return AUDIO_MIME_BY_EXT[ext][0];
  return "";
}

export function computePageTimingFingerprint({
  algorithmVersion = "sm-provenance-v1",
  narrationSha256,
  pageNumber = 1,
  pageStartMs,
  pageEndMs,
  words = [],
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
      endMs: Math.round(Number(w.endMs) || 0),
    })),
  });
  return crypto.createHash("sha256").update(canonical, "utf8").digest("hex");
}

function validateTimingProvenanceSection(manifest, errors) {
  if (manifest.timingProvenance === undefined) return;
  const tp = manifest.timingProvenance;
  const n = manifest.narration;
  if (!tp || typeof tp !== "object" || Array.isArray(tp)) {
    errors.push("timingProvenance must be an object when provided.");
    return;
  }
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
    return;
  }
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
        words: page.words || [],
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

function validateV3AssetDescriptor(desc, { label, expectedRole, prefix, extRegex, mimeMap, errors }) {
  if (!desc || typeof desc !== "object" || Array.isArray(desc)) {
    errors.push(`${label} object is required.`);
    return false;
  }
  let ok = true;
  if (
    typeof desc.file !== "string" ||
    desc.file.length > 128 ||
    !RELATIVE_SAFE_RE.test(desc.file) ||
    !extRegex.test(desc.file) ||
    (prefix && !desc.file.startsWith(prefix))
  ) {
    errors.push(`${label}.file must be a safe relative path${prefix ? ` under ${prefix}` : ""}.`);
    ok = false;
  }
  if (typeof desc.sha256 !== "string" || !SHA256_RE.test(desc.sha256)) {
    errors.push(`${label}.sha256 must be 64 lowercase hex chars.`);
    ok = false;
  }
  if (!Number.isInteger(desc.sizeBytes) || desc.sizeBytes <= 0) {
    errors.push(`${label}.sizeBytes must be a positive integer.`);
    ok = false;
  }
  const ext = typeof desc.file === "string" ? desc.file.split(".").pop()?.toLowerCase() || "" : "";
  const allowedMimes = mimeMap[ext] || [];
  if (typeof desc.mimeType !== "string" || allowedMimes.length === 0 || !allowedMimes.includes(desc.mimeType.toLowerCase())) {
    errors.push(`${label}.mimeType '${desc.mimeType || ""}' is invalid or disagrees with file extension.`);
    ok = false;
  }
  if (desc.role !== expectedRole) {
    errors.push(`${label}.role must be '${expectedRole}' (got '${desc.role || ""}').`);
    ok = false;
  }
  return ok;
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

  validateTimingProvenanceSection(manifest, errors);
  return errors;
}

export function validateManifestV3(manifest, { durationToleranceMs = 1500 } = {}) {
  const errors = [];

  if (!manifest || typeof manifest !== "object" || Array.isArray(manifest)) {
    return ["Manifest must be a JSON object."];
  }
  if (manifest.schemaVersion !== 3) {
    errors.push(`schemaVersion must be 3 (got ${manifest.schemaVersion}).`);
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

  validateV3AssetDescriptor(manifest.narration, {
    label: "narration",
    expectedRole: "narration",
    prefix: "",
    extRegex: AUDIO_EXT_RE,
    mimeMap: AUDIO_MIME_BY_EXT,
    errors,
  });

  if (
    validateV3AssetDescriptor(manifest.cover, {
      label: "cover",
      expectedRole: "cover",
      prefix: "",
      extRegex: IMAGE_EXT_RE,
      mimeMap: IMAGE_MIME_BY_EXT,
      errors,
    })
  ) {
    const c = manifest.cover;
    if (!Number.isInteger(c.width) || c.width < 100 || !Number.isInteger(c.height) || c.height < 100) {
      errors.push("cover width and height must be integers >= 100.");
    }
  }

  const seenAssets = new Map();
  const trackAssetMeta = (desc, label) => {
    if (!desc || typeof desc.file !== "string" || !SHA256_RE.test(desc.sha256 || "") || !Number.isInteger(desc.sizeBytes)) return;
    const prev = seenAssets.get(desc.file);
    if (prev && (prev.sha256 !== desc.sha256 || prev.sizeBytes !== desc.sizeBytes)) {
      errors.push(`${label}: conflicting sha256/sizeBytes for repeated asset '${desc.file}'.`);
    } else if (!prev) {
      seenAssets.set(desc.file, { sha256: desc.sha256, sizeBytes: desc.sizeBytes });
    }
  };
  trackAssetMeta(manifest.narration, "narration");
  trackAssetMeta(manifest.cover, "cover");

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
      if (Number.isInteger(page.endTimeMs)) prevPageEnd = page.endTimeMs;

      if (
        validateV3AssetDescriptor(page.primaryImage, {
          label: `Page ${expectedNum} primaryImage`,
          expectedRole: "page_primary_image",
          prefix: "images/",
          extRegex: IMAGE_EXT_RE,
          mimeMap: IMAGE_MIME_BY_EXT,
          errors,
        })
      ) {
        trackAssetMeta(page.primaryImage, `Page ${expectedNum} primaryImage`);
      }

      if (page.secondaryImage !== undefined) {
        if (
          validateV3AssetDescriptor(page.secondaryImage, {
            label: `Page ${expectedNum} secondaryImage`,
            expectedRole: "page_secondary_image",
            prefix: "images/",
            extRegex: IMAGE_EXT_RE,
            mimeMap: IMAGE_MIME_BY_EXT,
            errors,
          })
        ) {
          trackAssetMeta(page.secondaryImage, `Page ${expectedNum} secondaryImage`);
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
          if (Number.isInteger(w.endMs)) prevWordEnd = w.endMs;

          if (w.sfx !== undefined) {
            const validId = typeof w.sfx?.id === "string" && w.sfx.id.length > 0 && w.sfx.id.length <= 64 && SFX_ID_RE.test(w.sfx.id);
            if (!validId) errors.push(`Page ${expectedNum} word ${wIdx}: invalid sfx id.`);
            const okSfxAsset = validateV3AssetDescriptor(w.sfx, {
              label: `Page ${expectedNum} word ${wIdx} sfx`,
              expectedRole: "sfx",
              prefix: "sfx/",
              extRegex: SFX_EXT_RE,
              mimeMap: AUDIO_MIME_BY_EXT,
              errors,
            });
            if (validId && okSfxAsset) {
              wordEventIds.add(wordSfxEventId(expectedNum, wIdx, w.sfx.id));
            }
            trackAssetMeta(w.sfx, `Page ${expectedNum} word ${wIdx} sfx`);
            if (w.sfx?.offsetMs !== undefined) {
              if (!Number.isInteger(w.sfx.offsetMs) || w.sfx.offsetMs < -60000 || w.sfx.offsetMs > 60000) {
                errors.push(`Page ${expectedNum} word ${wIdx}: sfx.offsetMs must be an integer in [-60000, 60000].`);
              } else if (Number.isInteger(w.startMs) && Number.isInteger(manifest.totalDurationMs)) {
                const triggerMs = w.startMs + w.sfx.offsetMs;
                if (triggerMs < 0 || triggerMs > manifest.totalDurationMs) {
                  errors.push(`Page ${expectedNum} word ${wIdx}: sfx triggerMs (${triggerMs}) outside [0, ${manifest.totalDurationMs}].`);
                }
              }
            }
            if (w.sfx?.onsetTrimMs !== undefined && (!Number.isInteger(w.sfx.onsetTrimMs) || w.sfx.onsetTrimMs < 0 || w.sfx.onsetTrimMs > 30000)) {
              errors.push(`Page ${expectedNum} word ${wIdx}: sfx.onsetTrimMs must be an integer in [0, 30000].`);
            }
            if (w.sfx?.gain !== undefined && (typeof w.sfx.gain !== "number" || !Number.isFinite(w.sfx.gain) || w.sfx.gain < 0 || w.sfx.gain > 2)) {
              errors.push(`Page ${expectedNum} word ${wIdx}: sfx.gain must be a number in [0, 2].`);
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
        if (typeof evt.id !== "string" || evt.id.length === 0 || evt.id.length > 64 || !SFX_ID_RE.test(evt.id)) {
          errors.push(`sfxEvents[${eIdx}]: invalid sfx id.`);
        }
        validateV3AssetDescriptor(evt, {
          label: `sfxEvents[${eIdx}]`,
          expectedRole: "sfx",
          prefix: "sfx/",
          extRegex: SFX_EXT_RE,
          mimeMap: AUDIO_MIME_BY_EXT,
          errors,
        });
        trackAssetMeta(evt, `sfxEvents[${eIdx}]`);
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

  validateTimingProvenanceSection(manifest, errors);
  return errors;
}

export function validateLegacyStoryV1(manifest) {
  const errors = [];
  if (!manifest || typeof manifest !== "object" || Array.isArray(manifest)) {
    return ["Legacy story.json must be a JSON object."];
  }
  if (
    manifest.schemaVersion !== undefined &&
    manifest.schemaVersion !== null &&
    manifest.schemaVersion !== 1
  ) {
    return [
      `Unsupported schemaVersion for legacy story.json (got ${manifest.schemaVersion}). Expected 1 or omitted.`,
    ];
  }
  if (!Array.isArray(manifest.pages) || manifest.pages.length === 0) {
    return ["Legacy story.json pages must be a non-empty array."];
  }

  let prevPageEnd = 0;
  manifest.pages.forEach((page, idx) => {
    if (!page || typeof page !== "object" || Array.isArray(page)) {
      errors.push(`Legacy v1 page ${idx + 1} must be an object.`);
      return;
    }
    const expectedNum = idx + 1;
    if (page.page_number !== expectedNum) {
      errors.push(`Legacy v1 page ${idx} must have sequential page_number ${expectedNum} (got ${page.page_number}).`);
    }
    if (!Number.isInteger(page.start_ms) || page.start_ms < 0) {
      errors.push(`Legacy v1 page ${expectedNum}: start_ms must be >= 0.`);
    }
    if (!Number.isInteger(page.end_ms) || page.end_ms <= page.start_ms) {
      errors.push(`Legacy v1 page ${expectedNum}: end_ms must be > start_ms.`);
    }
    if (idx > 0 && Number.isInteger(page.start_ms) && page.start_ms < prevPageEnd) {
      errors.push(`Legacy v1 page ${expectedNum}: overlaps previous page (${page.start_ms} < ${prevPageEnd}).`);
    }
    if (Number.isInteger(page.end_ms)) {
      prevPageEnd = page.end_ms;
    }

    if (
      typeof page.primary_image !== "string" ||
      page.primary_image.length > 128 ||
      !RELATIVE_SAFE_RE.test(page.primary_image) ||
      !IMAGE_EXT_RE.test(page.primary_image)
    ) {
      errors.push(`Legacy v1 page ${expectedNum}: primary_image must be a safe relative image path.`);
    }

    if (page.secondary_image !== undefined && page.secondary_image !== null) {
      if (
        typeof page.secondary_image !== "string" ||
        page.secondary_image.length > 128 ||
        !RELATIVE_SAFE_RE.test(page.secondary_image) ||
        !IMAGE_EXT_RE.test(page.secondary_image)
      ) {
        errors.push(`Legacy v1 page ${expectedNum}: secondary_image must be a safe relative image path.`);
      }
    }

    if (page.swap_at_ms !== undefined && page.swap_at_ms !== null) {
      if (!page.secondary_image) {
        errors.push(`Legacy v1 page ${expectedNum}: swap_at_ms requires secondary_image.`);
      }
      if (!Number.isInteger(page.swap_at_ms) || page.swap_at_ms < page.start_ms || page.swap_at_ms > page.end_ms) {
        errors.push(`Legacy v1 page ${expectedNum}: swap_at_ms must lie within [start_ms, end_ms].`);
      }
    }

    const clip = typeof page.audio_clip === "string" ? page.audio_clip.trim() : "";
    if (!clip || clip.length > 128 || !RELATIVE_SAFE_RE.test(clip) || !V1_CLIP_EXT_RE.test(clip)) {
      errors.push(`Legacy v1 page ${expectedNum}: audio_clip must be a safe relative audio path.`);
    }

    if (!Array.isArray(page.words) || page.words.length === 0) {
      errors.push(`Legacy v1 page ${expectedNum}: words must be a non-empty array.`);
    } else {
      let prevWordEnd = Number.isInteger(page.start_ms) ? page.start_ms : 0;
      page.words.forEach((w, wIdx) => {
        if (!w || typeof w !== "object" || Array.isArray(w)) {
          errors.push(`Legacy v1 page ${expectedNum} word ${wIdx}: must be an object.`);
          return;
        }
        if (typeof w.text !== "string" || w.text.trim().length === 0 || w.text.length > 120) {
          errors.push(`Legacy v1 page ${expectedNum} word ${wIdx}: invalid text.`);
        }
        if (!Number.isInteger(w.start_ms) || w.start_ms < 0 || !Number.isInteger(w.end_ms) || w.end_ms <= w.start_ms) {
          errors.push(`Legacy v1 page ${expectedNum} word ${wIdx}: end_ms must be > start_ms and start_ms >= 0.`);
        }
        if (
          Number.isInteger(page.start_ms) &&
          Number.isInteger(page.end_ms) &&
          (w.start_ms < page.start_ms || w.end_ms > page.end_ms)
        ) {
          errors.push(
            `Legacy v1 page ${expectedNum} word ${wIdx}: timing [${w.start_ms}, ${w.end_ms}] outside page range [${page.start_ms}, ${page.end_ms}].`
          );
        }
        if (Number.isInteger(w.start_ms) && w.start_ms < prevWordEnd) {
          errors.push(`Legacy v1 page ${expectedNum} word ${wIdx}: overlaps previous word (${w.start_ms} < ${prevWordEnd}).`);
        }
        if (Number.isInteger(w.end_ms)) {
          prevWordEnd = w.end_ms;
        }

        if (w.sfx !== undefined && w.sfx !== null) {
          if (typeof w.sfx !== "string") {
            errors.push(`Legacy v1 page ${expectedNum} word ${wIdx}: sfx must be a string or null.`);
          } else {
            const rawSfx = w.sfx.trim();
            const isValidId = rawSfx.length > 0 && rawSfx.length <= 64 && SFX_ID_RE.test(rawSfx);
            const isValidPath =
              rawSfx.length > 0 && rawSfx.length <= 128 && RELATIVE_SAFE_RE.test(rawSfx) && SFX_EXT_RE.test(rawSfx);
            if (rawSfx.length > 0 && !isValidId && !isValidPath) {
              errors.push(`Legacy v1 page ${expectedNum} word ${wIdx}: invalid sfx reference '${rawSfx}'.`);
            }
          }
        }
      });
    }
  });

  return errors;
}

export function validateManifest(manifest, opts = {}) {
  if (!manifest || typeof manifest !== "object" || Array.isArray(manifest)) {
    return ["Manifest must be a JSON object."];
  }
  if (manifest.schemaVersion === 3) {
    return validateManifestV3(manifest, opts);
  }
  if (manifest.schemaVersion === 2) {
    return validateManifestV2(manifest, opts);
  }
  return [`Unsupported schemaVersion (got ${manifest.schemaVersion}). Supported manifest validator versions: 2, 3.`];
}

function sha256File(filePath) {
  const hash = crypto.createHash("sha256");
  hash.update(fs.readFileSync(filePath));
  return hash.digest("hex");
}

function toAssetEntry(field) {
  if (!field) return null;
  if (typeof field === "string") return { path: field };
  return { path: field.file, sha256: field.sha256, sizeBytes: field.sizeBytes };
}

function resolveContainedAsset(baseDir, relPath) {
  if (typeof relPath !== "string" || !RELATIVE_SAFE_RE.test(relPath)) {
    return { ok: false, reason: `Unsafe asset path: ${relPath}` };
  }
  const realBase = fs.realpathSync(baseDir);
  const candidate = path.resolve(realBase, relPath);
  if (!candidate.startsWith(realBase + path.sep)) {
    return { ok: false, reason: `Path escapes bundle root: ${relPath}` };
  }
  if (!fs.existsSync(candidate)) {
    return { ok: false, reason: `Missing referenced asset: ${relPath}` };
  }
  const realCandidate = fs.realpathSync(candidate);
  if (!realCandidate.startsWith(realBase + path.sep)) {
    return { ok: false, reason: `Symlink escapes bundle root: ${relPath}` };
  }
  const stat = fs.statSync(realCandidate);
  if (!stat.isFile()) {
    return { ok: false, reason: `Referenced asset is not a regular file: ${relPath}` };
  }
  return { ok: true, resolved: realCandidate, sizeBytes: stat.size };
}

function verifyVersionedBundleAssets(bundleDir, manifest, errors) {
  const assets = [toAssetEntry(manifest.narration), toAssetEntry(manifest.cover)].filter(Boolean);
  for (const page of manifest.pages || []) {
    if (page?.primaryImage) assets.push(toAssetEntry(page.primaryImage));
    if (page?.secondaryImage) assets.push(toAssetEntry(page.secondaryImage));
    for (const word of page?.words || []) {
      if (word?.sfx?.file) assets.push(toAssetEntry(word.sfx));
    }
  }
  for (const evt of manifest.sfxEvents || []) {
    if (evt?.file) assets.push(toAssetEntry(evt));
  }

  for (const asset of assets) {
    if (!asset?.path) continue;
    const check = resolveContainedAsset(bundleDir, asset.path);
    if (!check.ok) {
      errors.push(check.reason);
      continue;
    }
    if (Number.isInteger(asset.sizeBytes) && check.sizeBytes !== asset.sizeBytes) {
      errors.push(`Size mismatch for ${asset.path}: expected ${asset.sizeBytes}, actual ${check.sizeBytes}`);
    }
    if (typeof asset.sha256 === "string" && SHA256_RE.test(asset.sha256)) {
      const actualHash = sha256File(check.resolved);
      if (actualHash !== asset.sha256) {
        errors.push(`SHA-256 mismatch for ${asset.path}: expected ${asset.sha256}, actual ${actualHash}`);
      }
    }
  }
}

function verifyLegacyStoryAssets(storyDir, manifest, errors) {
  const relPaths = [];
  for (const page of manifest.pages || []) {
    if (typeof page?.primary_image === "string") relPaths.push(page.primary_image);
    if (typeof page?.secondary_image === "string") relPaths.push(page.secondary_image);
    if (typeof page?.audio_clip === "string") relPaths.push(page.audio_clip.trim());
    for (const word of page?.words || []) {
      if (typeof word?.sfx === "string") {
        const s = word.sfx.trim();
        if (s && RELATIVE_SAFE_RE.test(s) && SFX_EXT_RE.test(s)) {
          relPaths.push(s);
        }
      }
    }
  }
  const seen = new Set();
  for (const relPath of relPaths) {
    if (!relPath || seen.has(relPath)) continue;
    seen.add(relPath);
    const check = resolveContainedAsset(storyDir, relPath);
    if (!check.ok) {
      errors.push(check.reason);
    }
  }
}

export function canonicalVersionDirName(versionNumber) {
  if (!Number.isSafeInteger(versionNumber) || versionNumber < 1) {
    return null;
  }
  return versionNumber < 1000
    ? `v${String(versionNumber).padStart(3, "0")}`
    : `v${String(versionNumber)}`;
}

export function parseCanonicalVersionDirName(dirName) {
  if (typeof dirName !== "string") return null;
  const match = /^v(\d+)$/.exec(dirName);
  if (!match) return null;
  const num = Number(match[1]);
  if (!Number.isSafeInteger(num) || num < 1) return null;
  if (canonicalVersionDirName(num) !== dirName) return null;
  return num;
}

export function validateCdnRepository(repoRoot, { allowEmpty = false } = {}) {
  const resolvedRoot = path.resolve(repoRoot || ".");
  const storiesRoot = path.join(resolvedRoot, "stories");
  const results = [];

  if (!fs.existsSync(storiesRoot)) {
    if (allowEmpty) {
      return { ok: true, checkedCount: 0, passedCount: 0, failedCount: 0, results };
    }
    return {
      ok: false,
      checkedCount: 1,
      passedCount: 0,
      failedCount: 1,
      results: [
        {
          target: "stories",
          kind: "cdn-root",
          ok: false,
          errors: [
            "Missing required 'stories/' directory (pass --allow-empty only for intentionally empty bootstrap repositories).",
          ],
        },
      ],
    };
  }

  const storiesLstat = fs.lstatSync(storiesRoot);
  if (storiesLstat.isSymbolicLink() || !storiesLstat.isDirectory()) {
    return {
      ok: false,
      checkedCount: 1,
      passedCount: 0,
      failedCount: 1,
      results: [
        {
          target: "stories",
          kind: "cdn-root",
          ok: false,
          errors: ["'stories/' must be a regular directory (not a symlink or file)."],
        },
      ],
    };
  }

  const storyEntries = fs
    .readdirSync(storiesRoot, { withFileTypes: true })
    .sort((a, b) => a.name.localeCompare(b.name));

  for (const storyEntry of storyEntries) {
    if (storyEntry.isSymbolicLink()) {
      results.push({
        target: path.join("stories", storyEntry.name),
        kind: "story-dir",
        ok: false,
        errors: [`Symlinked story directory is not permitted: stories/${storyEntry.name}`],
      });
      continue;
    }
    if (!storyEntry.isDirectory()) continue;

    const storyId = storyEntry.name;
    const storyDir = path.join(storiesRoot, storyId);
    let foundAnyBundle = false;

    const legacyPath = path.join(storyDir, "story.json");
    if (fs.existsSync(legacyPath) || fs.lstatSync(legacyPath, { throwIfNoEntry: false })) {
      foundAnyBundle = true;
      const errs = [];
      const legacyLstat = fs.lstatSync(legacyPath);
      if (legacyLstat.isSymbolicLink() || !legacyLstat.isFile()) {
        errs.push(`Legacy manifest must be a regular file (not a symlink): ${path.relative(resolvedRoot, legacyPath)}`);
      } else {
        let parsed = null;
        try {
          parsed = JSON.parse(fs.readFileSync(legacyPath, "utf8"));
        } catch (e) {
          errs.push(`Invalid JSON in ${path.relative(resolvedRoot, legacyPath)}: ${e.message}`);
        }
        if (parsed !== null) {
          errs.push(...validateLegacyStoryV1(parsed));
          verifyLegacyStoryAssets(storyDir, parsed, errs);
        }
      }
      results.push({
        target: path.relative(resolvedRoot, legacyPath),
        kind: "legacy-v1",
        ok: errs.length === 0,
        errors: errs,
      });
    }

    const versionsDir = path.join(storyDir, "versions");
    const versionsLstat = fs.lstatSync(versionsDir, { throwIfNoEntry: false });
    if (versionsLstat) {
      if (versionsLstat.isSymbolicLink() || !versionsLstat.isDirectory()) {
        foundAnyBundle = true;
        results.push({
          target: path.relative(resolvedRoot, versionsDir),
          kind: "versions-dir",
          ok: false,
          errors: [`Versions container must be a regular directory: ${path.relative(resolvedRoot, versionsDir)}`],
        });
      } else {
        const versionEntries = fs
          .readdirSync(versionsDir, { withFileTypes: true })
          .sort((a, b) => a.name.localeCompare(b.name));

        for (const versionEntry of versionEntries) {
          const bundleDir = path.join(versionsDir, versionEntry.name);
          const manifestPath = path.join(bundleDir, "manifest.json");
          const entryLstat = fs.lstatSync(bundleDir);
          const relEntry = path.relative(resolvedRoot, bundleDir);

          if (entryLstat.isSymbolicLink()) {
            foundAnyBundle = true;
            results.push({
              target: relEntry,
              kind: "versions-entry",
              ok: false,
              errors: [`Symlink directly inside versions/ is not permitted: ${relEntry}`],
            });
            continue;
          }
          if (!entryLstat.isDirectory()) {
            foundAnyBundle = true;
            const entryType = entryLstat.isFile() ? "regular file" : "unexpected non-directory entry";
            results.push({
              target: relEntry,
              kind: "versions-entry",
              ok: false,
              errors: [
                `Invalid ${entryType} directly inside versions/: '${relEntry}'. A versions/ directory may contain only canonical vNNN version directories.`,
              ],
            });
            continue;
          }

          const parsedVersionNum = parseCanonicalVersionDirName(versionEntry.name);
          if (parsedVersionNum === null) {
            foundAnyBundle = true;
            results.push({
              target: relEntry,
              kind: "versions-entry",
              ok: false,
              errors: [
                `Invalid version directory name '${versionEntry.name}' under ${path.relative(resolvedRoot, versionsDir)}; expected canonical vNNN naming (v001..v999, v1000+).`,
              ],
            });
            continue;
          }

          foundAnyBundle = true;
          const errs = [];
          const manifestLstat = fs.lstatSync(manifestPath, { throwIfNoEntry: false });
          if (!manifestLstat) {
            errs.push(`Missing manifest.json in ${path.relative(resolvedRoot, bundleDir)}`);
          } else if (manifestLstat.isSymbolicLink() || !manifestLstat.isFile()) {
            errs.push(`Manifest must be a regular file (not a symlink): ${path.relative(resolvedRoot, manifestPath)}`);
          } else {
            let parsed = null;
            try {
              parsed = JSON.parse(fs.readFileSync(manifestPath, "utf8"));
            } catch (e) {
              errs.push(`Invalid JSON in ${path.relative(resolvedRoot, manifestPath)}: ${e.message}`);
            }
            if (parsed !== null) {
              errs.push(...validateManifest(parsed));
              if (typeof parsed.storyId === "string" && parsed.storyId !== storyId) {
                errs.push(
                  `Versioned manifest storyId '${parsed.storyId}' does not match parent story directory '${storyId}'.`
                );
              }
              if (Number.isInteger(parsed.version) && parsed.version !== parsedVersionNum) {
                errs.push(
                  `Versioned manifest version (${parsed.version}) does not match version directory '${versionEntry.name}' (expected ${parsedVersionNum}).`
                );
              }
              verifyVersionedBundleAssets(bundleDir, parsed, errs);
            }
          }
          results.push({
            target: path.relative(resolvedRoot, manifestPath),
            kind: "versioned-manifest",
            ok: errs.length === 0,
            errors: errs,
          });
        }
      }
    }

    if (!foundAnyBundle) {
      results.push({
        target: path.relative(resolvedRoot, storyDir),
        kind: "story-dir",
        ok: false,
        errors: [`Story directory ${path.relative(resolvedRoot, storyDir)} contains neither story.json nor any versioned manifest.json.`],
      });
    }
  }

  if (results.length === 0) {
    if (allowEmpty) {
      return { ok: true, checkedCount: 0, passedCount: 0, failedCount: 0, results };
    }
    return {
      ok: false,
      checkedCount: 1,
      passedCount: 0,
      failedCount: 1,
      results: [
        {
          target: "stories",
          kind: "cdn-root",
          ok: false,
          errors: [
            "Directory 'stories/' contains no story bundles (pass --allow-empty only for intentionally empty bootstrap repositories).",
          ],
        },
      ],
    };
  }

  const passedCount = results.filter((r) => r.ok).length;
  const failedCount = results.length - passedCount;
  return {
    ok: failedCount === 0,
    checkedCount: results.length,
    passedCount,
    failedCount,
    results,
  };
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const args = process.argv.slice(2);
  if (args.includes("--validate-cdn-repo")) {
    let allowEmpty = false;
    const positional = [];
    for (const arg of args) {
      if (arg === "--validate-cdn-repo") continue;
      if (arg === "--allow-empty") {
        allowEmpty = true;
      } else if (arg.startsWith("-")) {
        console.error(`Unknown option: ${arg}`);
        console.error("Usage: node validate-story-bundle.mjs <manifest.json> | --validate-cdn-repo [repo-root] [--allow-empty]");
        process.exit(2);
      } else {
        positional.push(arg);
      }
    }
    if (positional.length > 1) {
      console.error(`Unexpected extra arguments: ${positional.slice(1).join(" ")}`);
      console.error("Usage: node validate-story-bundle.mjs <manifest.json> | --validate-cdn-repo [repo-root] [--allow-empty]");
      process.exit(2);
    }
    const rootArg = positional[0] || ".";
    const summary = validateCdnRepository(rootArg, { allowEmpty });
    for (const item of summary.results) {
      if (item.ok) {
        console.log(`PASSED (${item.kind}) ${item.target}`);
      } else {
        console.error(`FAILED (${item.kind}) ${item.target}:\n - ${item.errors.join("\n - ")}`);
      }
    }
    console.log(
      `CDN validation summary: checked=${summary.checkedCount}, passed=${summary.passedCount}, failed=${summary.failedCount}`
    );
    process.exit(summary.ok ? 0 : 1);
  }

  const target = args[0];
  if (!target) {
    console.error("Usage: node validate-story-bundle.mjs <manifest.json> | --validate-cdn-repo [repo-root] [--allow-empty]");
    process.exit(2);
  }
  const raw = fs.readFileSync(path.resolve(target), "utf8");
  const parsed = JSON.parse(raw);
  const errs = validateManifest(parsed);
  if (errs.length > 0) {
    console.error(`INVALID (${target}):\n - ${errs.join("\n - ")}`);
    process.exit(1);
  }
  console.log(`VALID (${target})`);
}
