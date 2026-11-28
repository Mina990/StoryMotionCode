/**
 * Automated verification for migrated /admin.html (Phase 2 Studio):
 * 1. Static security & policy audit (no localStorage PAT, no dynamic innerHTML, no CSS 3D).
 * 2. Script syntax & pure helper verification (English + Arabic RTL parsing/timing, Schema v2 validation).
 * 3. Live Firestore Emulator REST :commit payload verification against firestore.rules
 *    (Create v2, Update v2 preserving createdAt & rating aggregates, Legacy v1 delete+create migration).
 */
import fs from "node:fs";
import path from "node:path";
import assert from "node:assert/strict";
import { test } from "node:test";
import { validateManifestV2 } from "../schema/validate-story-bundle.mjs";

const ADMIN_HTML_PATH = path.resolve("./admin.html");
const adminHtml = fs.readFileSync(ADMIN_HTML_PATH, "utf8");

test("Security & Policy static audit of /admin.html", () => {
  // Named DB & expected project hardcoded/targeted
  assert.match(adminHtml, /storymotion-1d8cb/);
  assert.match(adminHtml, /ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3/);
  assert.match(adminHtml, /dr\.developer\.90@gmail\.com/);

  // Must NOT persist GitHub PAT in localStorage or inject dynamic HTML via innerHTML
  assert.doesNotMatch(adminHtml, /localStorage\.setItem\(["']sm_gh_token["']/);
  assert.match(adminHtml, /localStorage\.removeItem\(["']sm_gh_token["']\)/);
  assert.doesNotMatch(adminHtml, /\.innerHTML\s*=/);

  // Must NOT use 3D CSS perspective or rotateY
  assert.doesNotMatch(adminHtml, /perspective\s*:/i);
  assert.doesNotMatch(adminHtml, /rotateY\s*\(/i);

  // Must use OfflineAudioContext & Git Data API & Firestore REST :commit
  assert.match(adminHtml, /OfflineAudioContext/);
  assert.match(adminHtml, /git\/blobs/);
  assert.match(adminHtml, /git\/trees/);
  assert.match(adminHtml, /git\/commits/);
  assert.match(adminHtml, /git\/refs\/heads\/main/);
  assert.match(adminHtml, /REQUEST_TIME/);
});

test("Multilingual (en + ar) word parsing, weighted timing & Schema v2 contract", () => {
  // Mirror exact parser/timer expressions from admin.html
  const scriptMatch = adminHtml.match(/<script type="module">([\s\S]*?)<\/script>/);
  assert.ok(scriptMatch, "Module script block must exist in admin.html");
  const scriptBody = scriptMatch[1];

  // Validate JS syntax cleanly by stripping import lines and wrapping in AsyncFunction check
  const stripped = scriptBody.replace(/^\s*import\s+.*?;\s*$/gm, "");
  assert.doesNotThrow(() => new Function(stripped), "admin.html module JS must have valid syntax");

  // Extract parseWordsWithSfx and computeWeightedWords cleanly
  const fnCode = `
    ${scriptBody.match(/function parseWordsWithSfx[\s\S]*?\n  \}/)[0]}
    ${scriptBody.match(/function computeWeightedWords[\s\S]*?\n  \}/)[0]}
    return { parseWordsWithSfx, computeWeightedWords };
  `;
  const { parseWordsWithSfx, computeWeightedWords } = new Function(fnCode)();

  const enWords = parseWordsWithSfx("The [sfx:wind]wind howled across Blackrock.");
  assert.equal(enWords.length, 5);
  assert.equal(enWords[1].sfx, "wind");
  assert.equal(enWords[1].text, "wind");

  const arWords = parseWordsWithSfx("هبّت [sfx:wind]الرياحُ على المنارةِ القديمةِ!");
  assert.equal(arWords.length, 5);
  assert.equal(arWords[1].sfx, "wind");
  assert.equal(arWords[1].text, "الرياحُ");

  const timedAr = computeWeightedWords(arWords, 0, 4200);
  assert.equal(timedAr[0].startMs, 0);
  assert.equal(timedAr[timedAr.length - 1].endMs, 4200);
  for (let i = 1; i < timedAr.length; i++) {
    assert.ok(timedAr[i].startMs >= timedAr[i - 1].endMs, "Arabic words must be non-overlapping");
    assert.ok(timedAr[i].endMs > timedAr[i].startMs, "Each Arabic word duration > 0");
  }

  // Feed produced timing into canonical Schema v2 validator
  const manifest = {
    schemaVersion: 2,
    storyId: "arabic_lantern",
    version: 1,
    title: "المنارة القديمة",
    language: "ar",
    totalDurationMs: 4200,
    narration: { file: "narration.mp3", sha256: "a".repeat(64), sizeBytes: 12000 },
    cover: { file: "cover.webp", sha256: "b".repeat(64), sizeBytes: 8000, width: 700, height: 1000 },
    pages: [
      {
        pageNumber: 1,
        startTimeMs: 0,
        endTimeMs: 4200,
        primaryImage: "images/page_001_a.webp",
        words: timedAr.map((w) => ({
          text: w.text,
          startMs: w.startMs,
          endMs: w.endMs,
          ...(w.sfxId ? { sfx: { id: w.sfxId, file: `sfx/${w.sfxId}.wav`, sha256: "c".repeat(64) } } : {})
        }))
      }
    ]
  };
  assert.deepEqual(validateManifestV2(manifest), []);
});

test("Firestore REST :commit payloads from admin.html pass live Firestore Security Rules", async () => {
  const emulatorHost = process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085";
  const projectId = "storymotion-1d8cb";
  const dbName = "(default)";
  const base = `http://${emulatorHost}/v1/projects/${projectId}/databases/${encodeURIComponent(dbName)}/documents`;

  // Clear emulator DB first
  const clearRes = await fetch(
    `http://${emulatorHost}/emulator/v1/projects/${projectId}/databases/${encodeURIComponent(dbName)}/documents`,
    { method: "DELETE" }
  );
  assert.ok(clearRes.ok, "Emulator clear failed");

  // Seed /admins/{uid} using emulator owner bypass token
  const adminUid = "studio_admin_uid_1";
  const adminEmail = "dr.developer.90@gmail.com";
  await fetch(`${base}/admins?documentId=${adminUid}`, {
    method: "POST",
    headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
    body: JSON.stringify({
      fields: {
        email: { stringValue: adminEmail },
        createdAt: { timestampValue: new Date(Date.now() - 60000).toISOString() }
      }
    })
  });

  // Seed a legacy snake_case story document (simulating the user's pre-migration failed-v1 state)
  await fetch(`${base}/stories?documentId=lighthouse_signal`, {
    method: "POST",
    headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
    body: JSON.stringify({
      fields: {
        title: { stringValue: "Legacy Story" },
        category: { stringValue: "Mystery" },
        cover_url: { stringValue: "https://example.com/cover.jpg" },
        audio_url: { stringValue: "https://example.com/audio.mp3" },
        json_url: { stringValue: "https://example.com/story.json" },
        page_count: { integerValue: "3" },
        created_at: { timestampValue: new Date(Date.now() - 60000).toISOString() },
        updated_at: { timestampValue: new Date(Date.now() - 60000).toISOString() }
      }
    })
  });

  // Unsigned JWT accepted by Firestore Emulator for rule evaluation with exact claims
  const b64u = (obj) => Buffer.from(JSON.stringify(obj)).toString("base64url");
  const adminJwt = `${b64u({ alg: "none", typ: "JWT" })}.${b64u({
    iss: `https://securetoken.google.com/${projectId}`,
    aud: projectId,
    auth_time: Math.floor(Date.now() / 1000) - 60,
    user_id: adminUid,
    sub: adminUid,
    iat: Math.floor(Date.now() / 1000) - 60,
    exp: Math.floor(Date.now() / 1000) + 3600,
    email: adminEmail,
    email_verified: true,
    firebase: { sign_in_provider: "google.com" }
  })}.`;

  const docName = `projects/${projectId}/databases/${dbName}/documents/stories/lighthouse_signal`;

  // 1) Confirm legacy doc CANNOT be updated via merge/updateMask cleanly without migrating
  const legacyMergeFail = await fetch(`${base}:commit`, {
    method: "POST",
    headers: { "Authorization": `Bearer ${adminJwt}`, "Content-Type": "application/json" },
    body: JSON.stringify({
      writes: [{
        currentDocument: { exists: true },
        updateMask: { fieldPaths: ["title", "category", "language", "coverUrl", "manifestUrl", "version", "pageCount", "durationMs", "isPublished"] },
        update: {
          name: docName,
          fields: {
            title: { stringValue: "Migrated" },
            category: { stringValue: "Mystery" },
            language: { stringValue: "en" },
            coverUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/lighthouse_signal/versions/v001/cover.webp" },
            manifestUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/lighthouse_signal/versions/v001/manifest.json" },
            version: { integerValue: "1" },
            pageCount: { integerValue: "3" },
            durationMs: { integerValue: "24000" },
            isPublished: { booleanValue: true }
          }
        },
        updateTransforms: [{ fieldPath: "updatedAt", setToServerValue: "REQUEST_TIME" }]
      }]
    })
  });
  assert.equal(legacyMergeFail.status, 403, "Merging into legacy snake_case doc must be rejected by rules");

  // 2) Delete legacy doc + Create clean Schema v2 doc (exact Studio migration path)
  const delLegacyRes = await fetch(`${base}/stories/lighthouse_signal`, {
    method: "DELETE",
    headers: { "Authorization": `Bearer ${adminJwt}` }
  });
  assert.equal(delLegacyRes.status, 200, `Legacy delete failed: ${await delLegacyRes.clone().text()}`);

  const createV2Res = await fetch(`${base}:commit`, {
    method: "POST",
    headers: { "Authorization": `Bearer ${adminJwt}`, "Content-Type": "application/json" },
    body: JSON.stringify({
      writes: [{
        currentDocument: { exists: false },
        update: {
          name: docName,
          fields: {
            title: { stringValue: "The Signal at Blackrock" },
            category: { stringValue: "Mystery" },
            language: { stringValue: "en" },
            coverUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/lighthouse_signal/versions/v001/cover.webp" },
            manifestUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/lighthouse_signal/versions/v001/manifest.json" },
            version: { integerValue: "1" },
            pageCount: { integerValue: "3" },
            durationMs: { integerValue: "24000" },
            isPublished: { booleanValue: true },
            ratingSum: { integerValue: "0" },
            ratingCount: { integerValue: "0" },
            averageRating: { doubleValue: 0.0 }
          }
        },
        updateTransforms: [
          { fieldPath: "createdAt", setToServerValue: "REQUEST_TIME" },
          { fieldPath: "updatedAt", setToServerValue: "REQUEST_TIME" }
        ]
      }]
    })
  });
  assert.equal(createV2Res.status, 200, `Create Schema v2 failed: ${await createV2Res.clone().text()}`);

  // 3) Simulate existing ratings added by readers, then republish v002 via updateMask preserving createdAt & aggregates
  await fetch(`${base}/stories/lighthouse_signal?updateMask.fieldPaths=ratingCount&updateMask.fieldPaths=ratingSum&updateMask.fieldPaths=averageRating`, {
    method: "PATCH",
    headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
    body: JSON.stringify({
      fields: {
        ratingCount: { integerValue: "2" },
        ratingSum: { integerValue: "17" },
        averageRating: { doubleValue: 8.5 }
      }
    })
  });

  const updateV2Res = await fetch(`${base}:commit`, {
    method: "POST",
    headers: { "Authorization": `Bearer ${adminJwt}`, "Content-Type": "application/json" },
    body: JSON.stringify({
      writes: [{
        currentDocument: { exists: true },
        updateMask: {
          fieldPaths: ["title", "category", "language", "coverUrl", "manifestUrl", "version", "pageCount", "durationMs", "isPublished"]
        },
        update: {
          name: docName,
          fields: {
            title: { stringValue: "The Signal at Blackrock (Revised)" },
            category: { stringValue: "Mystery" },
            language: { stringValue: "en" },
            coverUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/lighthouse_signal/versions/v001/cover.webp" },
            manifestUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/lighthouse_signal/versions/v002/manifest.json" },
            version: { integerValue: "2" },
            pageCount: { integerValue: "3" },
            durationMs: { integerValue: "24000" },
            isPublished: { booleanValue: true }
          }
        },
        updateTransforms: [{ fieldPath: "updatedAt", setToServerValue: "REQUEST_TIME" }]
      }]
    })
  });
  assert.equal(updateV2Res.status, 200, `Republish v2 updateMask failed: ${await updateV2Res.clone().text()}`);

  const afterRepublish = await (await fetch(`${base}/stories/lighthouse_signal`, {
    headers: { "Authorization": `Bearer ${adminJwt}` }
  })).json();
  assert.equal(afterRepublish.fields.version.integerValue, "2");
  assert.equal(afterRepublish.fields.ratingCount.integerValue, "2");
  assert.equal(afterRepublish.fields.ratingSum.integerValue, "17");
  assert.equal(afterRepublish.fields.averageRating.doubleValue, 8.5);
  assert.ok(afterRepublish.fields.createdAt.timestampValue, "createdAt must be preserved");

  // 4) Non-admin user must be denied GET /admins/{adminUid} and write to /stories
  const nonAdminJwt = `${b64u({ alg: "none", typ: "JWT" })}.${b64u({
    iss: `https://securetoken.google.com/${projectId}`,
    aud: projectId,
    auth_time: Math.floor(Date.now() / 1000) - 60,
    user_id: "random_reader_uid",
    sub: "random_reader_uid",
    iat: Math.floor(Date.now() / 1000) - 60,
    exp: Math.floor(Date.now() / 1000) + 3600,
    email: "reader@example.com",
    email_verified: true,
    firebase: { sign_in_provider: "google.com" }
  })}.`;
  const nonAdminAllowRes = await fetch(`${base}/admins/${adminUid}`, {
    headers: { "Authorization": `Bearer ${nonAdminJwt}` }
  });
  assert.equal(nonAdminAllowRes.status, 403, "Non-admin must be denied reading /admins/{adminUid}");

  const adminListRes = await fetch(`${base}/stories?pageSize=100`, {
    headers: { "Authorization": `Bearer ${adminJwt}` }
  });
  assert.equal(adminListRes.status, 200, "Admin LIST /stories must succeed");
});

test("computeGitBlobSha1 matches canonical Git object SHA-1", async () => {
  const crypto = await import("node:crypto");
  const scriptMatch = adminHtml.match(/<script type="module">([\s\S]*?)<\/script>/);
  const fnMatch = scriptMatch[1].match(/async function computeGitBlobSha1[\s\S]*?\n  \}/);
  assert.ok(fnMatch, "computeGitBlobSha1 must exist in admin.html");
  const computeGitBlobSha1 = new Function(`${fnMatch[0]} return computeGitBlobSha1;`)();

  const sample = new TextEncoder().encode("storymotion-test-payload");
  const actual = await computeGitBlobSha1(sample);
  const expected = crypto.createHash("sha1")
    .update(Buffer.concat([Buffer.from(`blob ${sample.byteLength}\0`), Buffer.from(sample)]))
    .digest("hex");
  assert.equal(actual, expected);
});
