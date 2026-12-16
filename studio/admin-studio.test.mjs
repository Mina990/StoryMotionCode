/**
 * Phase 2 Studio Integration & Regression Test Suite
 * Exercises the ACTUAL core functions from /admin.html against:
 *   - Live Firestore Emulator (127.0.0.1:8085) targeting the APPROVED NAMED DATABASE:
 *       ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3
 *     enforcing real firestore.rules
 *   - Real local HTTP GitHub Git Data API + Raw CDN test double server
 *   - Canonical Schema v2 validator (schema/validate-story-bundle.mjs)
 */
import fs from "node:fs";
import path from "node:path";
import http from "node:http";
import crypto from "node:crypto";
import assert from "node:assert/strict";
import { test, beforeEach, afterEach, after } from "node:test";
import hostValidator from "../scripts/emulator-host.cjs";
import { validateManifestV2 as canonicalValidateManifestV2, validateManifestV3 as canonicalValidateManifestV3, validateManifest as canonicalValidateManifest } from "../schema/validate-story-bundle.mjs";

const { validateEmulatorHost, assertLoopbackHttpUrl, emulatorFetch } = hostValidator;

// Fail-closed emulator host validation before any network request can be issued.
const validatedFirestoreHost = validateEmulatorHost(process.env.FIRESTORE_EMULATOR_HOST, {
  name: "FIRESTORE_EMULATOR_HOST",
  defaultHost: "127.0.0.1:8085"
});
const validatedAuthHost = validateEmulatorHost(process.env.FIREBASE_AUTH_EMULATOR_HOST, {
  name: "FIREBASE_AUTH_EMULATOR_HOST",
  defaultHost: "127.0.0.1:9099"
});

const VALIDATED_FIRESTORE_HOST = validatedFirestoreHost.hostPort;
const VALIDATED_FIRESTORE_ORIGIN = validatedFirestoreHost.origin;
const VALIDATED_AUTH_ORIGIN = validatedAuthHost.origin;
const STUDIO_DEFAULT_DB_PATTERN = /\/databases\/(?:\(default\)|%28default%29)(?:\/|$)/i;

function assertStudioNamedDbUrl(url, namedDb = "ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3") {
  const validated = assertLoopbackHttpUrl(url, {
    expectedOrigin: VALIDATED_FIRESTORE_ORIGIN,
    label: "Studio Firestore Emulator request"
  });
  if (STUDIO_DEFAULT_DB_PATTERN.test(validated)) {
    throw new Error(`SECURITY GUARD: Refusing (default) database request in Studio test: ${validated}`);
  }
  const expectedSegment = `/databases/${encodeURIComponent(namedDb)}/`;
  if (!validated.includes(expectedSegment)) {
    throw new Error(`SECURITY GUARD: Studio Firestore request missing exact named database '${namedDb}': ${validated}`);
  }
  return validated;
}

async function studioDocFetch(url, options = {}, fetchImpl = fetch) {
  const validated = assertStudioNamedDbUrl(url);
  return emulatorFetch(validated, options, {
    fetchImpl,
    label: "Studio Firestore Emulator request"
  });
}

const ADMIN_HTML_PATH = path.resolve("./admin.html");
const adminHtml = fs.readFileSync(ADMIN_HTML_PATH, "utf8");

function sha256Hex(buf) {
  return crypto.createHash("sha256").update(buf).digest("hex");
}

function gitBlobSha1(buf) {
  const header = Buffer.from(`blob ${buf.byteLength}\0`, "utf8");
  return crypto.createHash("sha1").update(Buffer.concat([header, Buffer.from(buf)])).digest("hex");
}

async function loadStudioCoreFromAdminHtml() {
  const startMarker = "// === STUDIO_CORE_START ===";
  const endMarker = "// === STUDIO_CORE_END ===";
  const startIdx = adminHtml.indexOf(startMarker);
  const endIdx = adminHtml.indexOf(endMarker);
  assert.ok(startIdx !== -1 && endIdx !== -1 && endIdx > startIdx, "STUDIO_CORE delimiters must exist in /admin.html");

  const coreSource = adminHtml.slice(startIdx + startMarker.length, endIdx);
  const moduleCode = `
    ${coreSource}
    export {
      EXPECTED_PROJECT_ID,
      NAMED_DATABASE_ID,
      AUTHORIZED_PUBLISHER_EMAIL,
      AUTHORIZED_PUBLISHER_UID,
      TIMING_STATUS,
      TIMING_ALGORITHM_VERSION,
      SUPPORTED_TIMING_ALGORITHM_VERSIONS,
      PROVENANCE_METHODS,
      VERIFIED_PROVENANCE_METHODS,
      PREVIEW_STATES,
      STORY_CLASSIFICATION,
      sanitizeLogText,
      safeUrlOrEmpty,
      decodeJwtClaimsSafe,
      firestoreBaseUrl,
      decodeFirestoreValue,
      decodeFirestoreDoc,
      encodeFirestoreValue,
      isLegacySnakeCaseStory,
      classifyStoryCatalogDoc,
      sha256HexBytes,
      computeGitBlobSha1,
      uint8ToBase64,
      base64ToUint8,
      parseWordsWithSfx,
      computeWeightedWords,
      wordSfxEventId,
      computePageTimingFingerprint,
      evaluateLoadedPageProvenance,
      verifyManifestTimingProvenance,
      fetchAndVerifyRemoteAudioBytes,
      normalizeManifestSfxEvents,
      estimateAudioOnsetMs,
      createPreviewScheduler,
      applyImportedWordTimings,
      validatePublicationTimingGate,
      validateManifestV2,
      validateManifestV3,
      validateManifest,
      inferAssetMimeType,
      assetFilePath,
      resolveSfxAssetsForBuild,
      firestoreRestRequest,
      verifyAdminAccessCore,
      runStoriesStructuredQueryPage,
      loadCatalogStoriesCore,
      deleteIncompleteRecordCore,
      ghApi,
      areManifestsEquivalentIgnoringVersion,
      hasAllManifestAssetsInTree,
      resolveGitHubVersionPlan,
      commitVersionBundleAtomically,
      commitFirestoreCatalogMetadata,
      publishStoryCore,
      retryFirestoreOnlyCore
    };
  `;
  const b64 = Buffer.from(moduleCode, "utf8").toString("base64");
  return import(`data:text/javascript;base64,${b64}`);
}

const STUDIO_RUN_ID = `studio_${process.pid}_${Date.now()}_${crypto.randomUUID()}`;
let studioAuthQueue = Promise.resolve();
const studioTokenCache = new Map();
const studioCreatedAccounts = new Map();

function parseStudioAuthAttrs(raw) {
  if (!raw || typeof raw !== "string") return {};
  try {
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === "object" ? parsed : {};
  } catch {
    return {};
  }
}

function isStudioOwnedAuthUser(user, record) {
  if (!user || !record) return false;
  if (user.localId !== record.uid) return false;
  if ((user.email || "") !== (record.email || "")) return false;
  if (record.displayName && user.displayName !== record.displayName) return false;
  if (typeof user.createdAt !== "string" || user.createdAt.length === 0) return false;
  if (user.createdAt !== record.createdAt) return false;
  return parseStudioAuthAttrs(user.customAttributes).__smTestRunId === record.runId;
}

function verifyStudioRollbackOwnership(user, { uid, email, password, attemptDisplayName, runId }) {
  if (!user || user.localId !== uid) {
    return { owned: false, reason: "localId mismatch" };
  }
  if ((user.email || "") !== (email || "")) {
    return { owned: false, reason: "email mismatch" };
  }
  if (typeof user.displayName !== "string" || user.displayName !== attemptDisplayName) {
    return { owned: false, reason: "attempt displayName ownership marker mismatch" };
  }
  if (typeof user.passwordHash !== "string" || !user.passwordHash.endsWith(`:password=${password}`)) {
    return { owned: false, reason: "attempt password ownership proof mismatch" };
  }
  if (user.customAttributes !== undefined && user.customAttributes !== null && String(user.customAttributes).trim() !== "") {
    const attrs = parseStudioAuthAttrs(user.customAttributes);
    if (attrs.__smTestRunId !== runId) {
      return { owned: false, reason: "customAttributes.__smTestRunId mismatch" };
    }
  }
  return { owned: true };
}

async function rollbackStudioFailedAuthSetup({
  projectId,
  uid,
  email,
  password,
  attemptDisplayName,
  setupErr,
  fetchImpl = fetch
}) {
  const setupMsg = setupErr instanceof Error ? setupErr.message : String(setupErr);
  let lookup;
  try {
    lookup = await studioAuthAdminCall(projectId, "accounts:lookup", { localId: [uid] }, { fetchImpl });
  } catch (lookupErr) {
    const lookupMsg = lookupErr instanceof Error ? lookupErr.message : String(lookupErr);
    throw new Error(
      `AUTH ROLLBACK GUARD: Aborted rollback deletion of uid='${uid}' without deleting potential orphan because ownership lookup failed (${lookupMsg}); original setup error: ${setupMsg}`,
      { cause: setupErr }
    );
  }

  const users = lookup?.users || [];
  if (users.length === 0) {
    throw setupErr;
  }

  const ownership = verifyStudioRollbackOwnership(users[0], {
    uid,
    email,
    password,
    attemptDisplayName,
    runId: STUDIO_RUN_ID
  });
  if (!ownership.owned) {
    throw new Error(
      `AUTH ROLLBACK GUARD: Preserved unowned/orphaned Auth account uid='${uid}' without deletion (${ownership.reason}); original setup error: ${setupMsg}`,
      { cause: setupErr }
    );
  }

  try {
    await studioAuthAdminCall(projectId, "accounts:delete", { localId: uid }, { allowNotFound: true, fetchImpl });
  } catch (deleteErr) {
    const deleteMsg = deleteErr instanceof Error ? deleteErr.message : String(deleteErr);
    throw new Error(
      `AUTH ROLLBACK GUARD: Verified ownership of uid='${uid}' during rollback cleanup, but accounts:delete failed (${deleteMsg}); orphaned account remains; original setup error: ${setupMsg}`,
      { cause: setupErr }
    );
  }
  throw setupErr;
}

async function studioAuthAdminCall(
  projectId,
  endpoint,
  body,
  { allowNotFound = false, targetOrigin = VALIDATED_AUTH_ORIGIN, fetchImpl = fetch } = {}
) {
  const url = assertLoopbackHttpUrl(
    `${targetOrigin}/identitytoolkit.googleapis.com/v1/projects/${projectId}/${endpoint}`,
    { expectedOrigin: VALIDATED_AUTH_ORIGIN, label: "Studio Auth Emulator admin call" }
  );
  const res = await emulatorFetch(
    url,
    {
      method: "POST",
      headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
      body: JSON.stringify(body)
    },
    { fetchImpl, label: `Studio Auth Emulator admin '${endpoint}'` }
  );
  const text = await res.text();
  if (!res.ok) {
    if (allowNotFound && (text.includes("USER_NOT_FOUND") || text.includes("EMAIL_NOT_FOUND"))) {
      return {};
    }
    throw new Error(`Studio Auth Emulator '${endpoint}' failed (${res.status}): ${text}`);
  }
  return text ? JSON.parse(text) : {};
}

async function cleanupStudioAuthAccounts(projectId = "storymotion-1d8cb") {
  const entries = [...studioCreatedAccounts.entries()];
  const failures = [];
  for (const [uid, record] of entries) {
    try {
      const lookup = await studioAuthAdminCall(projectId, "accounts:lookup", { localId: [uid] });
      const users = lookup.users || [];
      if (users.length === 0) {
        studioCreatedAccounts.delete(uid);
        for (const key of [...studioTokenCache.keys()]) {
          if (key.split("|")[1] === uid) {
            studioTokenCache.delete(key);
          }
        }
        continue;
      }
      const liveUser = users[0];
      if (!isStudioOwnedAuthUser(liveUser, record)) {
        studioCreatedAccounts.delete(uid);
        failures.push(
          `AUTH TEST GUARD: Refusing cleanup deletion of uid='${uid}' — live Auth Emulator identity/createdAt/ownership marker no longer matches Studio run '${record.runId}'.`
        );
        continue;
      }
      await studioAuthAdminCall(projectId, "accounts:delete", { localId: uid }, { allowNotFound: true });
      studioCreatedAccounts.delete(uid);
      for (const key of [...studioTokenCache.keys()]) {
        if (key.split("|")[1] === uid) {
          studioTokenCache.delete(key);
        }
      }
    } catch (err) {
      failures.push(`${uid}: ${err instanceof Error ? err.message : String(err)}`);
    }
  }
  if (failures.length > 0) {
    throw new Error(`Failed to clean up Studio Auth Emulator accounts: ${failures.join("; ")}`);
  }
}

beforeEach(async () => {
  await cleanupStudioAuthAccounts();
});

afterEach(async () => {
  await cleanupStudioAuthAccounts();
});

after(async () => {
  await cleanupStudioAuthAccounts();
});

async function fetchAuthEmulatorIdToken({ projectId, uid, email, emailVerified = true, fetchImpl = fetch }) {
  const cacheKey = `${projectId}|${uid}|${email}|${Boolean(emailVerified)}`;
  if (studioTokenCache.has(cacheKey)) {
    return studioTokenCache.get(cacheKey);
  }

  const run = async () => {
    if (studioTokenCache.has(cacheKey)) {
      return studioTokenCache.get(cacheKey);
    }

    const byUid = await studioAuthAdminCall(projectId, "accounts:lookup", { localId: [uid] }, { fetchImpl });
    for (const existingUser of byUid.users || []) {
      const tracked = studioCreatedAccounts.get(existingUser.localId);
      if (!isStudioOwnedAuthUser(existingUser, tracked)) {
        throw new Error(
          `AUTH TEST GUARD: Refusing to delete or overwrite pre-existing Auth Emulator account uid='${existingUser.localId}' not owned by this suite.`
        );
      }
      await studioAuthAdminCall(projectId, "accounts:delete", { localId: existingUser.localId }, { fetchImpl });
      studioCreatedAccounts.delete(existingUser.localId);
    }

    if (email) {
      const lookup = await studioAuthAdminCall(projectId, "accounts:lookup", { email: [email] }, { fetchImpl });
      for (const u of lookup.users || []) {
        const tracked = studioCreatedAccounts.get(u.localId);
        if (!isStudioOwnedAuthUser(u, tracked)) {
          throw new Error(
            `AUTH TEST GUARD: Refusing to delete pre-existing Auth Emulator account uid='${u.localId}' holding email '${email}' not owned by this suite.`
          );
        }
        await studioAuthAdminCall(projectId, "accounts:delete", { localId: u.localId }, { fetchImpl });
        studioCreatedAccounts.delete(u.localId);
      }
    }

    // Invalidate cached tokens for any colliding uid or email
    for (const key of [...studioTokenCache.keys()]) {
      const [kProj, kUid, kEmail] = key.split("|");
      if (kProj === projectId && (kUid === uid || (email && kEmail === email))) {
        studioTokenCache.delete(key);
      }
    }

    const attemptNonce = `${STUDIO_RUN_ID}:${crypto.randomUUID()}`;
    const attemptDisplayName = `__sm_attempt:${attemptNonce}`;
    const password = `StudioEmulatorPass!_${attemptNonce}_${uid}`;
    let createdInEmulator = false;
    try {
      const createRes = await studioAuthAdminCall(
        projectId,
        "accounts",
        { localId: uid, email, password, displayName: attemptDisplayName, emailVerified },
        { fetchImpl }
      );
      if (createRes?.localId !== uid) {
        throw new Error(`Studio Auth Emulator 'accounts' returned unexpected localId '${createRes?.localId}' for '${uid}'.`);
      }
      createdInEmulator = true;

      await studioAuthAdminCall(
        projectId,
        "accounts:update",
        {
          localId: uid,
          customAttributes: JSON.stringify({ __smTestRunId: STUDIO_RUN_ID })
        },
        { fetchImpl }
      );

      const verifyLookup = await studioAuthAdminCall(projectId, "accounts:lookup", { localId: [uid] }, { fetchImpl });
      const liveCreated = (verifyLookup.users || [])[0];
      assert.ok(liveCreated && liveCreated.localId === uid, `Studio Auth Emulator failed to return created account '${uid}'`);
      assert.ok(typeof liveCreated.createdAt === "string" && liveCreated.createdAt.length > 0, "Expected createdAt on Studio Auth account");
      assert.equal(liveCreated.displayName, attemptDisplayName);
      assert.equal(parseStudioAuthAttrs(liveCreated.customAttributes).__smTestRunId, STUDIO_RUN_ID);

      studioCreatedAccounts.set(uid, {
        uid,
        email: liveCreated.email || email || "",
        displayName: liveCreated.displayName,
        createdAt: liveCreated.createdAt,
        runId: STUDIO_RUN_ID
      });
    } catch (setupErr) {
      if (createdInEmulator) {
        await rollbackStudioFailedAuthSetup({
          projectId,
          uid,
          email,
          password,
          attemptDisplayName,
          setupErr,
          fetchImpl
        });
      }
      throw setupErr;
    }

    const signInUrl = assertLoopbackHttpUrl(
      `${VALIDATED_AUTH_ORIGIN}/identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=fake-emulator-api-key`,
      { expectedOrigin: VALIDATED_AUTH_ORIGIN, label: "Studio Auth Emulator signIn" }
    );
    const signRes = await emulatorFetch(
      signInUrl,
      {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ email, password, returnSecureToken: true })
      },
      { fetchImpl, label: "Studio Auth Emulator signInWithPassword" }
    );
    const signJson = await signRes.json();
    assert.equal(signRes.status, 200, `Auth Emulator signIn failed for ${uid}: ${JSON.stringify(signJson)}`);
    assert.ok(signJson.idToken, "Expected Firebase Auth Emulator ID token");
    studioTokenCache.set(cacheKey, signJson.idToken);
    return signJson.idToken;
  };

  const next = studioAuthQueue.then(run, run);
  studioAuthQueue = next.catch(() => {});
  return next;
}

function makeAuthObj({ projectId, uid, email, emailVerified = true }) {
  return {
    currentUser: {
      uid,
      email,
      emailVerified,
      getIdToken: async () => fetchAuthEmulatorIdToken({ projectId, uid, email, emailVerified })
    }
  };
}

/**
 * Stateful HTTP server implementing GitHub Git Data API + raw.githubusercontent asset serving
 */
async function createMockGitHubServer(owner = "Mina990", repo = "storymotion-cdn") {
  const blobs = new Map(); // sha1 -> Buffer
  const trees = new Map(); // sha1 -> [{ path, mode, type, sha }]
  const commits = new Map(); // sha1 -> { sha, message, tree, parents }
  const rawOverrides = new Map(); // `${branch}/${path}` -> Buffer | 404 (for corruption/404 tests)
  const requestLog = [];

  const initCommitSha = crypto.createHash("sha1").update("init-commit").digest("hex");
  const initTreeSha = crypto.createHash("sha1").update("init-tree").digest("hex");
  trees.set(initTreeSha, []);
  commits.set(initCommitSha, { sha: initCommitSha, message: "init", tree: initTreeSha, parents: [] });

  let headSha = initCommitSha;

  function applyTreeEntries(baseTreeSha, entries) {
    const merged = new Map();
    for (const e of trees.get(baseTreeSha) || []) merged.set(e.path, { ...e });
    for (const e of entries) merged.set(e.path, { ...e });
    return [...merged.values()].sort((a, b) => a.path.localeCompare(b.path));
  }

  function findBlobOnHead(relPath) {
    const headCommit = commits.get(headSha);
    const treeEntries = trees.get(headCommit.tree) || [];
    const entry = treeEntries.find((e) => e.path === relPath);
    return entry ? blobs.get(entry.sha) || null : null;
  }

  function seedFilesOnHead(fileMap, message = "seed") {
    const baseCommit = commits.get(headSha);
    const staged = [];
    for (const [repoPath, content] of Object.entries(fileMap)) {
      const buf = Buffer.isBuffer(content) ? content : Buffer.from(content, "utf8");
      const sha = gitBlobSha1(buf);
      blobs.set(sha, buf);
      staged.push({ path: repoPath, mode: "100644", type: "blob", sha });
    }
    const nextTreeEntries = applyTreeEntries(baseCommit.tree, staged);
    const nextTreeSha = crypto.createHash("sha1").update(JSON.stringify(nextTreeEntries)).digest("hex");
    trees.set(nextTreeSha, nextTreeEntries);
    const nextCommitSha = crypto.createHash("sha1").update(`${message}:${nextTreeSha}:${Date.now()}:${Math.random()}`).digest("hex");
    commits.set(nextCommitSha, { sha: nextCommitSha, message, tree: nextTreeSha, parents: [headSha] });
    headSha = nextCommitSha;
    return { commitSha: nextCommitSha, treeSha: nextTreeSha };
  }

  const server = http.createServer(async (req, res) => {
    const url = new URL(req.url, "http://127.0.0.1");
    requestLog.push(`${req.method} ${url.pathname}${url.search}`);

    const readJson = () => new Promise((resolve, reject) => {
      const chunks = [];
      req.on("data", (c) => chunks.push(c));
      req.on("end", () => {
        try { resolve(chunks.length ? JSON.parse(Buffer.concat(chunks).toString("utf8")) : {}); }
        catch (e) { reject(e); }
      });
    });

    const sendJson = (code, obj) => {
      res.writeHead(code, { "Content-Type": "application/json" });
      res.end(JSON.stringify(obj));
    };

    const apiPrefix = `/repos/${owner}/${repo}/`;
    const rawPrefix = `/${owner}/${repo}/main/`;

    if (url.pathname.startsWith(rawPrefix) && req.method === "GET") {
      const relPath = url.pathname.slice(rawPrefix.length);
      if (rawOverrides.has(relPath)) {
        const val = rawOverrides.get(relPath);
        if (val === 404) {
          res.writeHead(404);
          return res.end("Not Found");
        }
        res.writeHead(200, { "Content-Type": "application/octet-stream" });
        return res.end(val);
      }
      const buf = findBlobOnHead(relPath);
      if (!buf) {
        res.writeHead(404);
        return res.end("Not Found");
      }
      res.writeHead(200, { "Content-Type": "application/octet-stream" });
      return res.end(buf);
    }

    if (!url.pathname.startsWith(apiPrefix)) return sendJson(404, { message: "Unknown route" });
    const ep = url.pathname.slice(apiPrefix.length);

    if (ep === "git/ref/heads/main" && req.method === "GET") {
      return sendJson(200, { ref: "refs/heads/main", object: { sha: headSha } });
    }
    if (ep === "git/refs/heads/main" && req.method === "PATCH") {
      const body = await readJson();
      if (!commits.has(body.sha)) return sendJson(422, { message: "Commit does not exist" });
      headSha = body.sha;
      return sendJson(200, { ref: "refs/heads/main", object: { sha: headSha } });
    }
    if (ep.startsWith("git/commits/") && req.method === "GET") {
      const cSha = ep.slice("git/commits/".length);
      const c = commits.get(cSha);
      return c ? sendJson(200, { sha: c.sha, tree: { sha: c.tree }, message: c.message }) : sendJson(404, { message: "Commit not found" });
    }
    if (ep.startsWith("git/trees/") && req.method === "GET") {
      const tSha = ep.slice("git/trees/".length);
      const t = trees.get(tSha);
      return t ? sendJson(200, { sha: tSha, tree: t.map((e) => ({ ...e, size: blobs.get(e.sha)?.byteLength || 0 })) }) : sendJson(404, { message: "Tree not found" });
    }
    if (ep.startsWith("git/blobs/") && req.method === "GET") {
      const bSha = ep.slice("git/blobs/".length);
      const buf = blobs.get(bSha);
      return buf ? sendJson(200, { sha: bSha, content: buf.toString("base64"), encoding: "base64" }) : sendJson(404, { message: "Blob not found" });
    }
    if (ep === "git/blobs" && req.method === "POST") {
      const body = await readJson();
      const buf = Buffer.from(body.content, "base64");
      const sha = gitBlobSha1(buf);
      blobs.set(sha, buf);
      return sendJson(201, { sha });
    }
    if (ep === "git/trees" && req.method === "POST") {
      const body = await readJson();
      const nextEntries = applyTreeEntries(body.base_tree, body.tree || []);
      const sha = crypto.createHash("sha1").update(JSON.stringify(nextEntries)).digest("hex");
      trees.set(sha, nextEntries);
      return sendJson(201, { sha });
    }
    if (ep === "git/commits" && req.method === "POST") {
      const body = await readJson();
      const sha = crypto.createHash("sha1").update(`${body.message}:${body.tree}:${Date.now()}:${Math.random()}`).digest("hex");
      commits.set(sha, { sha, message: body.message, tree: body.tree, parents: body.parents || [] });
      return sendJson(201, { sha, tree: { sha: body.tree }, message: body.message });
    }
    return sendJson(404, { message: `Unhandled endpoint ${ep}` });
  });

  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const addr = server.address();
  const origin = `http://127.0.0.1:${addr.port}`;

  return {
    origin,
    getHeadSha: () => headSha,
    getHeadTree: () => trees.get(commits.get(headSha).tree) || [],
    getHeadFileText: (relPath) => findBlobOnHead(relPath)?.toString("utf8") || null,
    getCommitCount: () => commits.size - 1, // exclude init commit
    getRequestLog: () => [...requestLog],
    seedFilesOnHead,
    rawOverrides,
    close: () => new Promise((resolve) => server.close(resolve))
  };
}

function buildValidBundleFactory({
  storyId = "lighthouse_signal",
  title = "The Signal at Blackrock",
  language = "en",
  customSfxEntry = null, // { id, ext, bytes, sha256, remoteUrl?, previousRelPath?, requiresRemotePreservation? }
  page2PrimaryBytes = Buffer.from("WEBP_P2_V1")
}) {
  const coverBytes = Buffer.from("WEBP_COVER_BYTES_V1");
  const audioBytes = Buffer.from("MP3_MASTER_NARRATION_BYTES_V1");
  const img1Bytes = Buffer.from("WEBP_PAGE_1_BYTES");

  return async (targetVersion) => {
    const p1Words = language === "ar"
      ? [
          { text: "هبّت", startMs: 0, endMs: 900 },
          { text: "الرياحُ", startMs: 900, endMs: 2100 },
          { text: "بقوةٍ.", startMs: 2100, endMs: 4000 }
        ]
      : [
          { text: "The", startMs: 0, endMs: 400 },
          { text: "wind", startMs: 400, endMs: 1400 },
          { text: "howled.", startMs: 1400, endMs: 4000 }
        ];

    if (customSfxEntry) {
      p1Words[1].sfx = {
        id: customSfxEntry.id,
        file: `sfx/${customSfxEntry.id}.${customSfxEntry.ext}`,
        sha256: customSfxEntry.sha256
      };
    }

    const p2Words = language === "ar"
      ? [
          { text: "أضاءت", startMs: 4000, endMs: 6000 },
          { text: "المنارةُ.", startMs: 6000, endMs: 8000 }
        ]
      : [
          { text: "Julian", startMs: 4000, endMs: 5800 },
          { text: "listened.", startMs: 5800, endMs: 8000 }
        ];

    const filesToStage = [
      { bundleRelPath: "cover.webp", bytes: new Uint8Array(coverBytes), sha256: sha256Hex(coverBytes) },
      { bundleRelPath: "narration.mp3", bytes: new Uint8Array(audioBytes), sha256: sha256Hex(audioBytes) },
      { bundleRelPath: "images/page_001_a.webp", bytes: new Uint8Array(img1Bytes), sha256: sha256Hex(img1Bytes) },
      { bundleRelPath: "images/page_002_a.webp", bytes: new Uint8Array(page2PrimaryBytes), sha256: sha256Hex(page2PrimaryBytes) }
    ];

    if (customSfxEntry) {
      filesToStage.push({
        bundleRelPath: `sfx/${customSfxEntry.id}.${customSfxEntry.ext}`,
        bytes: customSfxEntry.bytes ? new Uint8Array(customSfxEntry.bytes) : undefined,
        sha256: customSfxEntry.sha256,
        expectedSha256: customSfxEntry.sha256,
        previousRelPath: customSfxEntry.previousRelPath,
        remoteUrl: customSfxEntry.remoteUrl,
        requiresRemotePreservation: Boolean(customSfxEntry.requiresRemotePreservation)
      });
    }

    const manifest = {
      schemaVersion: 2,
      storyId,
      version: targetVersion,
      title,
      language,
      totalDurationMs: 8000,
      narration: { file: "narration.mp3", sha256: sha256Hex(audioBytes), sizeBytes: audioBytes.byteLength },
      cover: { file: "cover.webp", sha256: sha256Hex(coverBytes), sizeBytes: coverBytes.byteLength, width: 700, height: 1000 },
      pages: [
        {
          pageNumber: 1,
          startTimeMs: 0,
          endTimeMs: 4000,
          primaryImage: "images/page_001_a.webp",
          words: p1Words
        },
        {
          pageNumber: 2,
          startTimeMs: 4000,
          endTimeMs: 8000,
          primaryImage: "images/page_002_a.webp",
          words: p2Words
        }
      ]
    };
    return { manifest, filesToStage };
  };
}

async function clearAndSeedNamedDb({
  emulatorOrigin = VALIDATED_FIRESTORE_ORIGIN,
  projectId,
  namedDb,
  adminUid,
  adminEmail,
  fetchImpl = fetch
}) {
  const emulatorBase = assertStudioNamedDbUrl(
    `${emulatorOrigin}/emulator/v1/projects/${projectId}/databases/${encodeURIComponent(namedDb)}/documents`
  );
  const clearRes = await emulatorFetch(
    emulatorBase,
    { method: "DELETE" },
    { fetchImpl, label: "Studio Firestore Emulator clear" }
  );
  assert.ok(clearRes.ok, `Emulator clear failed on named DB ${namedDb}: ${clearRes.status}`);

  const docBase = assertStudioNamedDbUrl(
    `${emulatorOrigin}/v1/projects/${projectId}/databases/${encodeURIComponent(namedDb)}/documents`
  );
  if (adminUid && adminEmail) {
    const seedUrl = assertStudioNamedDbUrl(`${docBase}/admins?documentId=${encodeURIComponent(adminUid)}`);
    const seedRes = await emulatorFetch(
      seedUrl,
      {
        method: "POST",
        headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
        body: JSON.stringify({
          fields: {
            email: { stringValue: adminEmail },
            createdAt: { timestampValue: new Date(Date.now() - 60000).toISOString() }
          }
        })
      },
      { fetchImpl, label: "Studio Firestore Emulator admin seed" }
    );
    assert.ok(seedRes.ok, `Admin seed failed: ${seedRes.status}`);
  }
  return docBase;
}

test("1. Static security, UI contract & module syntax audit of /admin.html", async () => {
  const core = await loadStudioCoreFromAdminHtml();

  assert.equal(core.EXPECTED_PROJECT_ID, "storymotion-1d8cb");
  assert.equal(core.NAMED_DATABASE_ID, "ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3");
  assert.equal(core.AUTHORIZED_PUBLISHER_EMAIL, "dr.developer.90@gmail.com");
  assert.equal(core.AUTHORIZED_PUBLISHER_UID, "PHA14vbeWyQHeUWPArrnNoDTBYq1");

  // Named DB REST URL construction check using actual admin.html helper
  assert.equal(
    core.firestoreBaseUrl(),
    "https://firestore.googleapis.com/v1/projects/storymotion-1d8cb/databases/ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3/documents"
  );

  // Security, single catalog loader, fail-closed mutation lock, & Stage 1A/1B contract assertions
  assert.doesNotMatch(adminHtml, /localStorage\.setItem\(["']sm_gh_token["']/);
  assert.match(adminHtml, /localStorage\.removeItem\(["']sm_gh_token["']\)/);
  assert.doesNotMatch(adminHtml, /\.innerHTML\s*=/);
  assert.doesNotMatch(adminHtml, /perspective\s*:/i);
  assert.doesNotMatch(adminHtml, /rotateY\s*\(/i);
  assert.match(adminHtml, /setCatalogMutationLock/);
  assert.match(adminHtml, /Read-only — Published Stories Only/);
  assert.match(adminHtml, /"Unrated"/);
  assert.doesNotMatch(adminHtml, /: "New";/);
  assert.match(adminHtml, /scrubAuthSessionData/);
  assert.match(adminHtml, /id="sfxEventsTimelineList"/);
  assert.match(adminHtml, /id="simReadinessBadge"/);
  assert.match(adminHtml, /id="simRetryBtn"/);
  assert.doesNotMatch(adminHtml, /cleanBtn\.addEventListener\(["']click["']/);
  assert.equal((adminHtml.match(/window\.loadPublishedStories\s*=/g) || []).length, 1, "Single loadPublishedStories definition only");

  // Syntax check of entire <script type="module"> in /admin.html
  const scriptMatch = adminHtml.match(/<script type="module">([\s\S]*?)<\/script>/);
  assert.ok(scriptMatch, "Module script block must exist");
  const stripped = scriptMatch[1].replace(/^\s*import\s+.*?;\s*$/gm, "");
  assert.doesNotThrow(() => new Function(stripped), "/admin.html module script must be syntactically valid");
});

test("2. Publisher preflight (verifyAdminAccessCore) enforces fixed UID + verified email + ID token claims (optional /admins diagnostic)", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const emulatorHost = VALIDATED_FIRESTORE_HOST;
  const apiOrigin = VALIDATED_FIRESTORE_ORIGIN;
  const projectId = core.EXPECTED_PROJECT_ID;
  const namedDb = core.NAMED_DATABASE_ID;
  const uid = core.AUTHORIZED_PUBLISHER_UID;

  // 2a. Wrong UID even with matching verified email is rejected
  const authWrongUid = makeAuthObj({ projectId, uid: "other_uid", email: core.AUTHORIZED_PUBLISHER_EMAIL, emailVerified: true });
  const rWrongUid = await core.verifyAdminAccessCore({ user: authWrongUid.currentUser, authObj: authWrongUid, projectId, databaseId: namedDb, apiOrigin });
  assert.equal(rWrongUid.ok, false);
  assert.equal(rWrongUid.reason, "unauthorized_uid");

  // 2b. Right UID with non-authorized email is rejected
  const authWrongEmail = makeAuthObj({ projectId, uid, email: "reader@example.com", emailVerified: true });
  const rWrongEmail = await core.verifyAdminAccessCore({ user: authWrongEmail.currentUser, authObj: authWrongEmail, projectId, databaseId: namedDb, apiOrigin });
  assert.equal(rWrongEmail.ok, false);
  assert.equal(rWrongEmail.reason, "unauthorized_email");

  // 2c. Right UID + email with emailVerified: false is rejected
  const authUnverified = makeAuthObj({ projectId, uid, email: core.AUTHORIZED_PUBLISHER_EMAIL, emailVerified: false });
  const rUnverified = await core.verifyAdminAccessCore({ user: authUnverified.currentUser, authObj: authUnverified, projectId, databaseId: namedDb, apiOrigin });
  assert.equal(rUnverified.ok, false);
  assert.equal(rUnverified.reason, "unverified_email");

  // 2d. Token claim mismatch caught by getIdTokenResultFn inspection
  const authValid = makeAuthObj({ projectId, uid, email: core.AUTHORIZED_PUBLISHER_EMAIL, emailVerified: true });
  const rBadClaim = await core.verifyAdminAccessCore({
    user: authValid.currentUser,
    authObj: authValid,
    projectId,
    databaseId: namedDb,
    apiOrigin,
    getIdTokenResultFn: async () => ({ claims: { user_id: uid, email: core.AUTHORIZED_PUBLISHER_EMAIL, email_verified: false } })
  });
  assert.equal(rBadClaim.ok, false);
  assert.equal(rBadClaim.reason, "token_claim_mismatch");

  // 2e. Missing /admins/{uid} is a non-blocking diagnostic only -> verified publisher STILL passes
  await clearAndSeedNamedDb({ emulatorHost, projectId, namedDb, adminUid: null, adminEmail: null });
  const rNoDoc = await core.verifyAdminAccessCore({ user: authValid.currentUser, authObj: authValid, projectId, databaseId: namedDb, apiOrigin });
  assert.equal(rNoDoc.ok, true);
  assert.equal(rNoDoc.allowlistStatus, "missing");

  // 2f. Mismatched /admins/{uid} email is diagnostic-only -> verified publisher STILL passes
  await clearAndSeedNamedDb({ emulatorHost, projectId, namedDb, adminUid: uid, adminEmail: "wrong@example.com" });
  const rMismatchDoc = await core.verifyAdminAccessCore({ user: authValid.currentUser, authObj: authValid, projectId, databaseId: namedDb, apiOrigin });
  assert.equal(rMismatchDoc.ok, true);
  assert.equal(rMismatchDoc.allowlistStatus, "mismatch");

  // 2g. Matching /admins/{uid} -> verified diagnostic
  await clearAndSeedNamedDb({ emulatorHost, projectId, namedDb, adminUid: uid, adminEmail: core.AUTHORIZED_PUBLISHER_EMAIL });
  const rOk = await core.verifyAdminAccessCore({ user: authValid.currentUser, authObj: authValid, projectId, databaseId: namedDb, apiOrigin });
  assert.equal(rOk.ok, true);
  assert.equal(rOk.allowlistStatus, "verified");
  assert.ok(rOk.details.includes(namedDb));
});

test("3. Word timing quality & publication gate blocks estimated timings and allows imported/approved", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const emulatorHost = VALIDATED_FIRESTORE_HOST;
  const apiOrigin = VALIDATED_FIRESTORE_ORIGIN;
  const gh = await createMockGitHubServer();

  try {
    await clearAndSeedNamedDb({
      emulatorHost,
      projectId: core.EXPECTED_PROJECT_ID,
      namedDb: core.NAMED_DATABASE_ID,
      adminUid: core.AUTHORIZED_PUBLISHER_UID,
      adminEmail: core.AUTHORIZED_PUBLISHER_EMAIL
    });
    const authObj = makeAuthObj({ projectId: core.EXPECTED_PROJECT_ID, uid: core.AUTHORIZED_PUBLISHER_UID, email: core.AUTHORIZED_PUBLISHER_EMAIL });

    // Weighted estimation parses Arabic RTL and SFX cleanly for preview
    const parsedAr = core.parseWordsWithSfx("هبّت [sfx:wind]الرياحُ بقوةٍ!");
    assert.equal(parsedAr.length, 3);
    assert.equal(parsedAr[1].sfx, "wind");
    const estAr = core.computeWeightedWords(parsedAr, 0, 4000);
    assert.equal(estAr[0].startMs, 0);
    assert.equal(estAr[estAr.length - 1].endMs, 4000);

    // Import alignment validation rejects out-of-order / wrong word count
    const badImport = core.applyImportedWordTimings(parsedAr, 0, 4000, [
      { text: "هبّت", startMs: 0, endMs: 2500 },
      { text: "الرياحُ", startMs: 2000, endMs: 3000 }, // overlap
      { text: "بقوةٍ!", startMs: 3000, endMs: 4000 }
    ]);
    assert.equal(badImport.ok, false);

    const goodImport = core.applyImportedWordTimings(parsedAr, 0, 4000, [
      { text: "هبّت", startMs: 0, endMs: 900 },
      { text: "الرياحُ", startMs: 900, endMs: 2100 },
      { text: "بقوةٍ!", startMs: 2100, endMs: 4000 }
    ]);
    assert.equal(goodImport.ok, true);
    assert.equal(goodImport.timingStatus, core.TIMING_STATUS.IMPORTED);

    // Gate rejects estimated page
    await assert.rejects(
      () => core.publishStoryCore({
        owner: "Mina990",
        repo: "storymotion-cdn",
        token: "test_pat",
        storyId: "gated_story",
        title: "Gated Story",
        category: "Mystery",
        language: "ar",
        isPublished: true,
        pageTimingReport: [
          { pageNumber: 1, timingStatus: core.TIMING_STATUS.APPROVED },
          { pageNumber: 2, timingStatus: core.TIMING_STATUS.ESTIMATED }
        ],
        needsTimingReview: false,
        buildManifestAndAssetsFn: buildValidBundleFactory({ storyId: "gated_story", title: "Gated Story", language: "ar" }),
        authObj,
        apiOrigin,
        ghApiOrigin: gh.origin
      }),
      /تقديرياً أو غير موثق البصمة \(Estimated\/Unverified\)/
    );
    assert.equal(gh.getCommitCount(), 0, "Blocked timing gate must NOT push anything to GitHub");

    // Gate rejects needsTimingReview = true even when statuses are imported
    await assert.rejects(
      () => core.publishStoryCore({
        owner: "Mina990",
        repo: "storymotion-cdn",
        token: "test_pat",
        storyId: "gated_story",
        title: "Gated Story",
        category: "Mystery",
        language: "ar",
        isPublished: true,
        pageTimingReport: [
          { pageNumber: 1, timingStatus: core.TIMING_STATUS.IMPORTED },
          { pageNumber: 2, timingStatus: core.TIMING_STATUS.APPROVED }
        ],
        needsTimingReview: true,
        buildManifestAndAssetsFn: buildValidBundleFactory({ storyId: "gated_story", title: "Gated Story", language: "ar" }),
        authObj,
        apiOrigin,
        ghApiOrigin: gh.origin
      }),
      /مراجعة حدود الصفحات/
    );
  } finally {
    await gh.close();
  }
});

test("4. End-to-end publishStoryCore Create (v001) + Republish (v002) with blob reuse & Schema v2 validation", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const emulatorHost = VALIDATED_FIRESTORE_HOST;
  const apiOrigin = VALIDATED_FIRESTORE_ORIGIN;
  const gh = await createMockGitHubServer();

  try {
    const docBase = await clearAndSeedNamedDb({
      emulatorHost,
      projectId: core.EXPECTED_PROJECT_ID,
      namedDb: core.NAMED_DATABASE_ID,
      adminUid: core.AUTHORIZED_PUBLISHER_UID,
      adminEmail: core.AUTHORIZED_PUBLISHER_EMAIL
    });
    const authObj = makeAuthObj({ projectId: core.EXPECTED_PROJECT_ID, uid: core.AUTHORIZED_PUBLISHER_UID, email: core.AUTHORIZED_PUBLISHER_EMAIL });

    const pageTimingReport = [
      { pageNumber: 1, timingStatus: core.TIMING_STATUS.IMPORTED },
      { pageNumber: 2, timingStatus: core.TIMING_STATUS.APPROVED }
    ];

    // Create v001 via real publishStoryCore
    const v1Res = await core.publishStoryCore({
      owner: "Mina990",
      repo: "storymotion-cdn",
      token: "pat_mem",
      storyId: "lighthouse_signal",
      title: "The Signal at Blackrock",
      category: "Mystery",
      language: "en",
      isPublished: true,
      pageTimingReport,
      buildManifestAndAssetsFn: buildValidBundleFactory({ storyId: "lighthouse_signal", title: "The Signal at Blackrock" }),
      authObj,
      apiOrigin,
      ghApiOrigin: gh.origin
    });

    assert.equal(v1Res.targetVersion, 1);
    assert.equal(v1Res.firestoreResult.action, "created_v2");
    assert.equal(v1Res.gitResult.uploadedCount, 5); // cover + narration + 2 imgs + manifest
    assert.equal(v1Res.gitResult.reusedCount, 0);

    // Canonical Schema v2 validation check on exact committed manifest.json (strict additionalProperties: false)
    const committedV1Manifest = JSON.parse(gh.getHeadFileText("stories/lighthouse_signal/versions/v001/manifest.json"));
    assert.deepEqual(canonicalValidateManifestV2(committedV1Manifest), []);

    // Simulate existing reader ratings before republishing v002
    const patchRatingsRes = await studioDocFetch(
      `${docBase}/stories/lighthouse_signal?updateMask.fieldPaths=ratingCount&updateMask.fieldPaths=ratingSum&updateMask.fieldPaths=averageRating`,
      {
        method: "PATCH",
        headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
        body: JSON.stringify({
          fields: {
            ratingCount: { integerValue: "4" },
            ratingSum: { integerValue: "36" },
            averageRating: { doubleValue: 9.0 }
          }
        })
      }
    );
    assert.equal(patchRatingsRes.status, 200);

    // Republish v002 changing only page 2 image + title
    const v2Res = await core.publishStoryCore({
      owner: "Mina990",
      repo: "storymotion-cdn",
      token: "pat_mem",
      storyId: "lighthouse_signal",
      title: "The Signal at Blackrock (v2)",
      category: "Mystery",
      language: "en",
      isPublished: true,
      sourceVersionDir: "stories/lighthouse_signal/versions/v001",
      pageTimingReport,
      buildManifestAndAssetsFn: buildValidBundleFactory({
        storyId: "lighthouse_signal",
        title: "The Signal at Blackrock (v2)",
        page2PrimaryBytes: Buffer.from("WEBP_P2_V2_UPDATED")
      }),
      authObj,
      apiOrigin,
      ghApiOrigin: gh.origin
    });

    assert.equal(v2Res.targetVersion, 2);
    assert.equal(v2Res.firestoreResult.action, "updated_v2");
    assert.equal(v2Res.gitResult.reusedCount, 3, "cover, narration, and page1 image blobs must be reused without re-uploading");
    assert.equal(v2Res.gitResult.uploadedCount, 2, "Only changed page2 image + v002 manifest.json should be uploaded");

    // Verify Named DB document preserved createdAt & rating aggregates while updating to v2
    const afterDoc = core.decodeFirestoreDoc(await (await studioDocFetch(`${docBase}/stories/lighthouse_signal`, {
      headers: { "Authorization": "Bearer owner" }
    })).json());
    assert.equal(afterDoc.fields.version, 2);
    assert.equal(afterDoc.fields.title, "The Signal at Blackrock (v2)");
    assert.equal(afterDoc.fields.ratingCount, 4);
    assert.equal(afterDoc.fields.ratingSum, 36);
    assert.equal(afterDoc.fields.averageRating, 9.0);
    assert.ok(afterDoc.fields.createdAt);
  } finally {
    await gh.close();
  }
});

test("5. Simulated GitHub-succeeds / Firestore-fails recovery & idempotent lost-response reconciliation", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const emulatorHost = VALIDATED_FIRESTORE_HOST;
  const apiOrigin = VALIDATED_FIRESTORE_ORIGIN;
  const gh = await createMockGitHubServer();

  try {
    const docBase = await clearAndSeedNamedDb({
      emulatorHost,
      projectId: core.EXPECTED_PROJECT_ID,
      namedDb: core.NAMED_DATABASE_ID,
      adminUid: core.AUTHORIZED_PUBLISHER_UID,
      adminEmail: core.AUTHORIZED_PUBLISHER_EMAIL
    });
    const authObj = makeAuthObj({ projectId: core.EXPECTED_PROJECT_ID, uid: core.AUTHORIZED_PUBLISHER_UID, email: core.AUTHORIZED_PUBLISHER_EMAIL });

    // Inject HTTP 503 ONLY on Firestore :commit
    let failCommitOnce = true;
    const failingCommitFetch = async (url, opts) => {
      if (failCommitOnce && String(url).includes(":commit")) {
        failCommitOnce = false;
        return new Response(JSON.stringify({ error: { status: "UNAVAILABLE", message: "Simulated Firestore transient 503" } }), {
          status: 503,
          headers: { "Content-Type": "application/json" }
        });
      }
      return fetch(url, opts);
    };

    let caughtErr = null;
    try {
      await core.publishStoryCore({
        owner: "Mina990",
        repo: "storymotion-cdn",
        token: "pat_mem",
        storyId: "outage_story",
        title: "Outage Recovery",
        category: "Drama",
        language: "en",
        isPublished: true,
        pageTimingReport: [
          { pageNumber: 1, timingStatus: core.TIMING_STATUS.IMPORTED },
          { pageNumber: 2, timingStatus: core.TIMING_STATUS.IMPORTED }
        ],
        buildManifestAndAssetsFn: buildValidBundleFactory({ storyId: "outage_story", title: "Outage Recovery" }),
        fetchImpl: failingCommitFetch,
        authObj,
        apiOrigin,
        ghApiOrigin: gh.origin
      });
    } catch (e) {
      caughtErr = e;
    }

    assert.ok(caughtErr?.pendingRetryState, "Failure after GitHub commit must produce pendingRetryState");
    assert.equal(gh.getCommitCount(), 1, "GitHub commit v001 succeeded before Firestore failure");

    // Retry Firestore-only: commits to Firestore WITHOUT touching GitHub!
    const retryRes = await core.retryFirestoreOnlyCore({
      pendingRetryState: caughtErr.pendingRetryState,
      authObj,
      apiOrigin
    });
    assert.equal(retryRes.action, "created_v2");
    assert.equal(gh.getCommitCount(), 1, "Firestore-only retry must NOT push another GitHub commit");

    // Verify lost-response idempotency: retrying again reconciles safely without ALREADY_EXISTS failure
    const idempotentRes = await core.retryFirestoreOnlyCore({
      pendingRetryState: caughtErr.pendingRetryState,
      authObj,
      apiOrigin
    });
    assert.equal(idempotentRes.action, "already_reconciled");

    const liveDoc = core.decodeFirestoreDoc(await (await studioDocFetch(`${docBase}/stories/outage_story`, {
      headers: { "Authorization": "Bearer owner" }
    })).json());
    assert.equal(liveDoc.fields.version, 1);
  } finally {
    await gh.close();
  }
});

test("6. Legacy migration retry safety (delete succeeded, create failed) & non-zero rating protection", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const emulatorHost = VALIDATED_FIRESTORE_HOST;
  const apiOrigin = VALIDATED_FIRESTORE_ORIGIN;
  const gh = await createMockGitHubServer();

  try {
    const docBase = await clearAndSeedNamedDb({
      emulatorHost,
      projectId: core.EXPECTED_PROJECT_ID,
      namedDb: core.NAMED_DATABASE_ID,
      adminUid: core.AUTHORIZED_PUBLISHER_UID,
      adminEmail: core.AUTHORIZED_PUBLISHER_EMAIL
    });
    const authObj = makeAuthObj({ projectId: core.EXPECTED_PROJECT_ID, uid: core.AUTHORIZED_PUBLISHER_UID, email: core.AUTHORIZED_PUBLISHER_EMAIL });

    // 6a. Legacy doc with NON-ZERO ratings MUST abort safely before deleting
    await studioDocFetch(`${docBase}/stories?documentId=rated_legacy`, {
      method: "POST",
      headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
      body: JSON.stringify({
        fields: {
          title: { stringValue: "Rated Legacy" },
          cover_url: { stringValue: "https://example.com/c.jpg" },
          json_url: { stringValue: "https://example.com/story.json" },
          ratingCount: { integerValue: "2" },
          ratingSum: { integerValue: "18" }
        }
      })
    });
    await assert.rejects(
      () => core.commitFirestoreCatalogMetadata({
        storyId: "rated_legacy",
        title: "Rated Legacy",
        category: "Mystery",
        language: "en",
        coverUrl: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/rated_legacy/versions/v001/cover.webp",
        manifestUrl: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/rated_legacy/versions/v001/manifest.json",
        version: 1,
        pageCount: 2,
        durationMs: 8000,
        isPublished: true,
        authObj,
        apiOrigin
      }),
      /ratingCount=2/
    );
    const stillThere = await studioDocFetch(`${docBase}/stories/rated_legacy`, { headers: { "Authorization": "Bearer owner" } });
    assert.equal(stillThere.status, 200, "Legacy doc with non-zero ratings must NOT be deleted");

    // 6b. Legacy doc with 0 ratings: simulate DELETE succeeds, COMMIT_CREATE_STORY_V2 fails with 503
    await studioDocFetch(`${docBase}/stories?documentId=legacy_story`, {
      method: "POST",
      headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
      body: JSON.stringify({
        fields: {
          title: { stringValue: "Old Snake Story" },
          cover_url: { stringValue: "https://example.com/cover.jpg" },
          audio_url: { stringValue: "https://example.com/audio.mp3" },
          json_url: { stringValue: "https://example.com/story.json" },
          page_count: { integerValue: "2" },
          rating_count: { integerValue: "0" },
          rating_sum: { integerValue: "0" }
        }
      })
    });

    let failCreateAfterDelete = true;
    const traceOps = [];
    const partialMigrationFetch = async (url, opts = {}) => {
      if (opts.method === "DELETE" && String(url).includes("/stories/legacy_story")) traceOps.push("DELETE");
      if (failCreateAfterDelete && String(url).includes(":commit")) {
        failCreateAfterDelete = false;
        traceOps.push("COMMIT_FAIL");
        return new Response(JSON.stringify({ error: { status: "ABORTED", message: "Simulated post-delete create outage" } }), {
          status: 503,
          headers: { "Content-Type": "application/json" }
        });
      }
      return fetch(url, opts);
    };

    let err = null;
    try {
      await core.publishStoryCore({
        owner: "Mina990",
        repo: "storymotion-cdn",
        token: "pat_mem",
        storyId: "legacy_story",
        title: "Migrated Clean Story",
        category: "Mystery",
        language: "en",
        isPublished: true,
        pageTimingReport: [
          { pageNumber: 1, timingStatus: core.TIMING_STATUS.IMPORTED },
          { pageNumber: 2, timingStatus: core.TIMING_STATUS.IMPORTED }
        ],
        buildManifestAndAssetsFn: buildValidBundleFactory({ storyId: "legacy_story", title: "Migrated Clean Story" }),
        fetchImpl: partialMigrationFetch,
        authObj,
        apiOrigin,
        ghApiOrigin: gh.origin
      });
    } catch (e) {
      err = e;
    }

    assert.ok(err?.pendingRetryState);
    assert.deepEqual(traceOps, ["DELETE", "COMMIT_FAIL"]);

    // Verify retry re-reads live state (sees 404 after delete) and creates v2 WITHOUT calling DELETE again
    const retryDeletes = [];
    const trackingFetch = async (url, opts = {}) => {
      if (opts.method === "DELETE") retryDeletes.push(String(url));
      return fetch(url, opts);
    };
    const retryOut = await core.retryFirestoreOnlyCore({
      pendingRetryState: err.pendingRetryState,
      fetchImpl: trackingFetch,
      authObj,
      apiOrigin
    });
    assert.equal(retryOut.action, "created_v2");
    assert.equal(retryDeletes.length, 0, "Retry must NOT re-attempt DELETE when live doc is already deleted");

    const migratedDoc = core.decodeFirestoreDoc(await (await studioDocFetch(`${docBase}/stories/legacy_story`, {
      headers: { "Authorization": "Bearer owner" }
    })).json());
    assert.equal(migratedDoc.fields.version, 1);
    assert.equal("cover_url" in migratedDoc.fields, false, "No snake_case legacy fields may remain");
  } finally {
    await gh.close();
  }
});

test("7. Immutable version collision protection on GitHub (no silent vNNN overwrite)", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const emulatorHost = VALIDATED_FIRESTORE_HOST;
  const apiOrigin = VALIDATED_FIRESTORE_ORIGIN;
  const gh = await createMockGitHubServer();

  try {
    const docBase = await clearAndSeedNamedDb({
      emulatorHost,
      projectId: core.EXPECTED_PROJECT_ID,
      namedDb: core.NAMED_DATABASE_ID,
      adminUid: core.AUTHORIZED_PUBLISHER_UID,
      adminEmail: core.AUTHORIZED_PUBLISHER_EMAIL
    });
    const authObj = makeAuthObj({ projectId: core.EXPECTED_PROJECT_ID, uid: core.AUTHORIZED_PUBLISHER_UID, email: core.AUTHORIZED_PUBLISHER_EMAIL });

    const pageTimingReport = [
      { pageNumber: 1, timingStatus: core.TIMING_STATUS.IMPORTED },
      { pageNumber: 2, timingStatus: core.TIMING_STATUS.IMPORTED }
    ];

    // Seed orphaned v001 on GitHub with DIFFERENT content (e.g., manual push or unlinked v001)
    const oldOrphanManifest = (await buildValidBundleFactory({ storyId: "collide_story", title: "Orphaned V1 Content" })(1)).manifest;
    gh.seedFilesOnHead({
      "stories/collide_story/versions/v001/manifest.json": JSON.stringify(oldOrphanManifest, null, 2),
      "stories/collide_story/versions/v001/cover.webp": Buffer.from("OLD_ORPHAN_COVER")
    });

    // Direct collision guard check: commitVersionBundleAtomically targeting existing v001 must throw
    await assert.rejects(
      () => core.commitVersionBundleAtomically({
        owner: "Mina990",
        repo: "storymotion-cdn",
        token: "pat_mem",
        storyId: "collide_story",
        targetVersion: 1,
        manifest: oldOrphanManifest,
        filesToStage: [],
        ghApiOrigin: gh.origin
      }),
      /ممنوع استبدال إصدار منشور أو موجود مسبقاً/
    );

    // Case 7a: Publishing DIFFERENT content must detect existing v001 and automatically advance to v002!
    const pubDiff = await core.publishStoryCore({
      owner: "Mina990",
      repo: "storymotion-cdn",
      token: "pat_mem",
      storyId: "collide_story",
      title: "Fresh V2 Content",
      category: "Mystery",
      language: "en",
      isPublished: true,
      pageTimingReport,
      buildManifestAndAssetsFn: buildValidBundleFactory({ storyId: "collide_story", title: "Fresh V2 Content" }),
      authObj,
      apiOrigin,
      ghApiOrigin: gh.origin
    });
    assert.equal(pubDiff.targetVersion, 2, "Must allocate v002 when differing v001 already exists in GitHub");
    assert.ok(gh.getHeadFileText("stories/collide_story/versions/v001/manifest.json").includes("Orphaned V1 Content"), "v001 must remain untouched");
    assert.ok(gh.getHeadFileText("stories/collide_story/versions/v002/manifest.json").includes("Fresh V2 Content"));

    // Case 7b: Unlinked orphaned bundle with IDENTICAL manifest + assets safely resumes without creating duplicate commit
    const resumeBuilder = buildValidBundleFactory({ storyId: "resume_story", title: "Exact Orphan Bundle" });
    const exactBundle = await resumeBuilder(1);
    const seedMap = {
      "stories/resume_story/versions/v001/manifest.json": JSON.stringify(exactBundle.manifest, null, 2)
    };
    for (const f of exactBundle.filesToStage) {
      seedMap[`stories/resume_story/versions/v001/${f.bundleRelPath}`] = Buffer.from(f.bytes);
    }
    gh.seedFilesOnHead(seedMap);
    const commitsBeforeResume = gh.getCommitCount();

    const pubResume = await core.publishStoryCore({
      owner: "Mina990",
      repo: "storymotion-cdn",
      token: "pat_mem",
      storyId: "resume_story",
      title: "Exact Orphan Bundle",
      category: "Mystery",
      language: "en",
      isPublished: true,
      pageTimingReport,
      buildManifestAndAssetsFn: resumeBuilder,
      authObj,
      apiOrigin,
      ghApiOrigin: gh.origin
    });
    assert.equal(pubResume.versionPlan.action, "resume_existing_version");
    assert.equal(pubResume.targetVersion, 1);
    assert.equal(gh.getCommitCount(), commitsBeforeResume, "Must NOT create a duplicate commit when resuming exact orphaned bundle");

    const resumedDoc = core.decodeFirestoreDoc(await (await studioDocFetch(`${docBase}/stories/resume_story`, {
      headers: { "Authorization": "Bearer owner" }
    })).json());
    assert.equal(resumedDoc.fields.version, 1);
  } finally {
    await gh.close();
  }
});

test("8. Preserve existing custom SFX across edits & abort cleanly if unrecoverable", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const emulatorHost = VALIDATED_FIRESTORE_HOST;
  const apiOrigin = VALIDATED_FIRESTORE_ORIGIN;
  const gh = await createMockGitHubServer();

  try {
    await clearAndSeedNamedDb({
      emulatorHost,
      projectId: core.EXPECTED_PROJECT_ID,
      namedDb: core.NAMED_DATABASE_ID,
      adminUid: core.AUTHORIZED_PUBLISHER_UID,
      adminEmail: core.AUTHORIZED_PUBLISHER_EMAIL
    });
    const authObj = makeAuthObj({ projectId: core.EXPECTED_PROJECT_ID, uid: core.AUTHORIZED_PUBLISHER_UID, email: core.AUTHORIZED_PUBLISHER_EMAIL });

    const customMp3Bytes = Buffer.from("CUSTOM_STUDIO_CHIME_MP3_BYTES_XYZ");
    const customMp3Sha = sha256Hex(customMp3Bytes);
    const pageTimingReport = [
      { pageNumber: 1, timingStatus: core.TIMING_STATUS.IMPORTED },
      { pageNumber: 2, timingStatus: core.TIMING_STATUS.IMPORTED }
    ];

    // 8a. Publish v001 with custom SFX
    await core.publishStoryCore({
      owner: "Mina990",
      repo: "storymotion-cdn",
      token: "pat_mem",
      storyId: "sfx_preserve_story",
      title: "Custom SFX Story",
      category: "Horror",
      language: "en",
      isPublished: true,
      pageTimingReport,
      buildManifestAndAssetsFn: buildValidBundleFactory({
        storyId: "sfx_preserve_story",
        title: "Custom SFX Story",
        customSfxEntry: { id: "custom_chime", ext: "mp3", bytes: customMp3Bytes, sha256: customMp3Sha }
      }),
      authObj,
      apiOrigin,
      ghApiOrigin: gh.origin
    });

    // 8b. Edit & republish v002 WITHOUT re-uploading local custom SFX file (remoteSfxMeta only)
    const remoteSfxMeta = new Map([[
      "custom_chime",
      {
        id: "custom_chime",
        file: "sfx/custom_chime.mp3",
        sha256: customMp3Sha,
        remoteUrl: `${gh.origin}/Mina990/storymotion-cdn/main/stories/sfx_preserve_story/versions/v001/sfx/custom_chime.mp3`
      }
    ]]);

    const resolvedV2Sfx = await core.resolveSfxAssetsForBuild({
      uniqueSfxIds: new Set(["custom_chime"]),
      customSfxFiles: new Map(),
      remoteSfxMeta,
      switchedToSynthIds: new Set(),
      previousManifest: JSON.parse(gh.getHeadFileText("stories/sfx_preserve_story/versions/v001/manifest.json")),
      renderSynthFn: async () => { throw new Error("Synth fallback must NOT run when custom SFX is preserved!"); }
    });

    assert.equal(resolvedV2Sfx.sfxDescriptors.get("custom_chime").file, "sfx/custom_chime.mp3");
    assert.equal(resolvedV2Sfx.sfxDescriptors.get("custom_chime").sha256, customMp3Sha);
    assert.equal(resolvedV2Sfx.sfxFilesToStage[0].requiresRemotePreservation, true);

    const v2Res = await core.publishStoryCore({
      owner: "Mina990",
      repo: "storymotion-cdn",
      token: "pat_mem",
      storyId: "sfx_preserve_story",
      title: "Custom SFX Story v2",
      category: "Horror",
      language: "en",
      isPublished: true,
      sourceVersionDir: "stories/sfx_preserve_story/versions/v001",
      pageTimingReport,
      buildManifestAndAssetsFn: async (targetVer) => {
        const base = await buildValidBundleFactory({
          storyId: "sfx_preserve_story",
          title: "Custom SFX Story v2",
          customSfxEntry: {
            id: "custom_chime",
            ext: "mp3",
            bytes: null,
            sha256: customMp3Sha,
            previousRelPath: "sfx/custom_chime.mp3",
            remoteUrl: remoteSfxMeta.get("custom_chime").remoteUrl,
            requiresRemotePreservation: true
          }
        })(targetVer);
        return base;
      },
      authObj,
      apiOrigin,
      ghApiOrigin: gh.origin
    });

    assert.equal(v2Res.targetVersion, 2);
    const v2Manifest = JSON.parse(gh.getHeadFileText("stories/sfx_preserve_story/versions/v002/manifest.json"));
    assert.equal(v2Manifest.pages[0].words[1].sfx.file, "sfx/custom_chime.mp3");
    assert.equal(v2Manifest.pages[0].words[1].sfx.sha256, customMp3Sha);
    assert.deepEqual(canonicalValidateManifestV2(v2Manifest), []);

    // 8c. If preserved custom SFX is missing from Git tree AND remote raw URL returns 404/corrupted, abort cleanly!
    const missingManifest = JSON.parse(JSON.stringify(v2Manifest));
    missingManifest.version = 3;
    missingManifest.pages[0].words[1].sfx = {
      id: "missing_sfx",
      file: "sfx/missing_sfx.mp3",
      sha256: "f".repeat(64)
    };

    await assert.rejects(
      () => core.commitVersionBundleAtomically({
        owner: "Mina990",
        repo: "storymotion-cdn",
        token: "pat_mem",
        storyId: "sfx_preserve_story",
        targetVersion: 3,
        prevVersion: 2,
        manifest: missingManifest,
        filesToStage: [{
          bundleRelPath: "sfx/missing_sfx.mp3",
          previousRelPath: "sfx/missing_sfx.mp3",
          expectedSha256: "f".repeat(64),
          remoteUrl: `${gh.origin}/Mina990/storymotion-cdn/main/stories/sfx_preserve_story/versions/v002/sfx/missing_sfx.mp3`,
          requiresRemotePreservation: true
        }],
        ghApiOrigin: gh.origin
      }),
      /لن يتم استبداله بتوليد آلي/
    );

    // 8d. Explicit switch back to built-in synth invokes renderSynthFn intentionally
    let synthInvoked = false;
    const switchedRes = await core.resolveSfxAssetsForBuild({
      uniqueSfxIds: new Set(["custom_chime"]),
      customSfxFiles: new Map(),
      remoteSfxMeta,
      switchedToSynthIds: new Set(["custom_chime"]),
      renderSynthFn: async () => {
        synthInvoked = true;
        const b = new Uint8Array(Buffer.from("RIFF_SYNTH_WAV"));
        return { bytes: b, sha256: sha256Hex(b), ext: "wav" };
      }
    });
    assert.equal(synthInvoked, true);
    assert.equal(switchedRes.sfxDescriptors.get("custom_chime").file, "sfx/custom_chime.wav");
  } finally {
    await gh.close();
  }
});

test("9. Paginated catalog loading (loadCatalogStoriesCore) via runQuery returns published + drafts and classifies 3 tiers", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const emulatorHost = VALIDATED_FIRESTORE_HOST;
  const apiOrigin = VALIDATED_FIRESTORE_ORIGIN;

  const docBase = await clearAndSeedNamedDb({
    emulatorHost,
    projectId: core.EXPECTED_PROJECT_ID,
    namedDb: core.NAMED_DATABASE_ID,
    adminUid: null,
    adminEmail: null
  });
  const authObj = makeAuthObj({
    projectId: core.EXPECTED_PROJECT_ID,
    uid: core.AUTHORIZED_PUBLISHER_UID,
    email: core.AUTHORIZED_PUBLISHER_EMAIL,
    emailVerified: true
  });

  const seed = async (id, fields) => {
    const res = await studioDocFetch(`${docBase}/stories?documentId=${encodeURIComponent(id)}`, {
      method: "POST",
      headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
      body: JSON.stringify({ fields })
    });
    assert.equal(res.status, 200);
  };

  const tsNow = new Date(Date.now() - 5000).toISOString();
  const makeV2Fields = (title, isPublished) => ({
    title: { stringValue: title },
    category: { stringValue: "Mystery" },
    language: { stringValue: "en" },
    coverUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/c.jpg" },
    manifestUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/m.json" },
    version: { integerValue: "1" },
    pageCount: { integerValue: "2" },
    durationMs: { integerValue: "8000" },
    isPublished: { booleanValue: isPublished },
    ratingSum: { integerValue: "0" },
    ratingCount: { integerValue: "0" },
    averageRating: { doubleValue: 0.0 },
    createdAt: { timestampValue: tsNow },
    updatedAt: { timestampValue: tsNow }
  });

  await seed("a_pub_v2", makeV2Fields("Published Story", true));
  await seed("b_draft_v2", makeV2Fields("Unpublished Draft", false));
  await seed("c_legacy_v1", {
    title: { stringValue: "Legacy Story" },
    cover_url: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/old.jpg" },
    json_url: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/story.json" },
    audio_url: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/audio.mp3" },
    page_count: { integerValue: "3" }
  });
  await seed("admin_rules_probe", { probe: { booleanValue: true } });

  // Force multi-page pagination (pageSize=2 across 4 docs)
  const catalog = await core.loadCatalogStoriesCore({
    authObj,
    projectId: core.EXPECTED_PROJECT_ID,
    databaseId: core.NAMED_DATABASE_ID,
    apiOrigin,
    pageSize: 2
  });

  assert.equal(catalog.mode, "admin_full");
  assert.equal(catalog.readOnly, false);
  assert.equal(catalog.mutationsDisabled, false);
  assert.equal(catalog.warningLabel, null);
  assert.equal(catalog.docs.length, 4);

  const byId = new Map(catalog.docs.map((d) => [d.id, d]));
  assert.equal(byId.get("a_pub_v2").classification, core.STORY_CLASSIFICATION.VALID_V2);
  assert.equal(byId.get("b_draft_v2").classification, core.STORY_CLASSIFICATION.VALID_V2);
  assert.equal(byId.get("b_draft_v2").fields.isPublished, false);
  assert.equal(byId.get("c_legacy_v1").classification, core.STORY_CLASSIFICATION.LEGACY_V1);
  assert.equal(byId.get("admin_rules_probe").classification, core.STORY_CLASSIFICATION.INCOMPLETE);
  assert.equal(byId.get("admin_rules_probe").isProbeOrTest, true);
});

test("10. PERMISSION_DENIED-only read-only fallback excludes drafts, locks mutations, and never masks 503/400 errors", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const emulatorHost = VALIDATED_FIRESTORE_HOST;
  const apiOrigin = VALIDATED_FIRESTORE_ORIGIN;

  const docBase = await clearAndSeedNamedDb({
    emulatorHost,
    projectId: core.EXPECTED_PROJECT_ID,
    namedDb: core.NAMED_DATABASE_ID,
    adminUid: null,
    adminEmail: null
  });

  const tsNow = new Date(Date.now() - 5000).toISOString();
  const seed = async (id, isPublished) => {
    const res = await studioDocFetch(`${docBase}/stories?documentId=${encodeURIComponent(id)}`, {
      method: "POST",
      headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
      body: JSON.stringify({
        fields: {
          title: { stringValue: id },
          category: { stringValue: "Mystery" },
          language: { stringValue: "en" },
          coverUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/c.jpg" },
          manifestUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/m.json" },
          version: { integerValue: "1" },
          pageCount: { integerValue: "2" },
          durationMs: { integerValue: "8000" },
          isPublished: { booleanValue: isPublished },
          ratingSum: { integerValue: "0" },
          ratingCount: { integerValue: "0" },
          averageRating: { doubleValue: 0.0 },
          createdAt: { timestampValue: tsNow },
          updatedAt: { timestampValue: tsNow }
        }
      })
    });
    assert.equal(res.status, 200);
  };
  await seed("pub_story", true);
  await seed("secret_draft", false);

  // Ordinary signed-in user gets real PERMISSION_DENIED on unfiltered runQuery, then succeeds on isPublished == true fallback
  const nonAdminAuth = makeAuthObj({
    projectId: core.EXPECTED_PROJECT_ID,
    uid: "alice_reader_123",
    email: "alice@example.com",
    emailVerified: true
  });

  const fallbackRes = await core.loadCatalogStoriesCore({
    authObj: nonAdminAuth,
    projectId: core.EXPECTED_PROJECT_ID,
    databaseId: core.NAMED_DATABASE_ID,
    apiOrigin
  });

  assert.equal(fallbackRes.mode, "published_readonly_fallback");
  assert.equal(fallbackRes.readOnly, true);
  assert.equal(fallbackRes.mutationsDisabled, true);
  assert.equal(fallbackRes.warningLabel, "Read-only — Published Stories Only");
  assert.equal(fallbackRes.fullQueryError?.code, "PERMISSION_DENIED");
  assert.equal(fallbackRes.docs.length, 1);
  assert.equal(fallbackRes.docs[0].id, "pub_story");

  // Mutations are blocked in fallback mode
  const adminAuth = makeAuthObj({
    projectId: core.EXPECTED_PROJECT_ID,
    uid: core.AUTHORIZED_PUBLISHER_UID,
    email: core.AUTHORIZED_PUBLISHER_EMAIL,
    emailVerified: true
  });
  await assert.rejects(
    () => core.publishStoryCore({
      owner: "Mina990",
      repo: "storymotion-cdn",
      token: "pat",
      storyId: "pub_story",
      title: "Blocked Publish",
      category: "Mystery",
      language: "en",
      isPublished: true,
      isReadOnlyFallback: true,
      pageTimingReport: [{ pageNumber: 1, timingStatus: core.TIMING_STATUS.APPROVED }],
      buildManifestAndAssetsFn: buildValidBundleFactory({ storyId: "pub_story" }),
      authObj: adminAuth,
      apiOrigin
    }),
    /Read-only — Published Stories Only/
  );

  // Non-PERMISSION_DENIED errors (e.g. 503 UNAVAILABLE) MUST NOT trigger fallback
  const failingFetch = async () => new Response(
    JSON.stringify({ error: { status: "UNAVAILABLE", message: "Backend down" } }),
    { status: 503, headers: { "Content-Type": "application/json" } }
  );
  await assert.rejects(
    () => core.loadCatalogStoriesCore({
      authObj: adminAuth,
      projectId: core.EXPECTED_PROJECT_ID,
      databaseId: core.NAMED_DATABASE_ID,
      apiOrigin,
      fetchImpl: failingFetch
    }),
    /UNAVAILABLE/
  );
});

test("11. Incomplete/probe records are blocked from V2 publish/update and require explicit confirmation for cleanup", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const emulatorHost = VALIDATED_FIRESTORE_HOST;
  const apiOrigin = VALIDATED_FIRESTORE_ORIGIN;

  const docBase = await clearAndSeedNamedDb({
    emulatorHost,
    projectId: core.EXPECTED_PROJECT_ID,
    namedDb: core.NAMED_DATABASE_ID,
    adminUid: core.AUTHORIZED_PUBLISHER_UID,
    adminEmail: core.AUTHORIZED_PUBLISHER_EMAIL
  });
  const authObj = makeAuthObj({
    projectId: core.EXPECTED_PROJECT_ID,
    uid: core.AUTHORIZED_PUBLISHER_UID,
    email: core.AUTHORIZED_PUBLISHER_EMAIL,
    emailVerified: true
  });

  // Seed incomplete probe record & valid v2 story
  await studioDocFetch(`${docBase}/stories?documentId=admin_rules_probe`, {
    method: "POST",
    headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
    body: JSON.stringify({ fields: { isPublished: { booleanValue: false }, probeNote: { stringValue: "probe" } } })
  });
  const tsNow = new Date(Date.now() - 5000).toISOString();
  await studioDocFetch(`${docBase}/stories?documentId=valid_story`, {
    method: "POST",
    headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
    body: JSON.stringify({
      fields: {
        title: { stringValue: "Valid" },
        category: { stringValue: "Mystery" },
        language: { stringValue: "en" },
        coverUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/c.jpg" },
        manifestUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/m.json" },
        version: { integerValue: "1" },
        pageCount: { integerValue: "2" },
        durationMs: { integerValue: "8000" },
        isPublished: { booleanValue: true },
        ratingSum: { integerValue: "0" },
        ratingCount: { integerValue: "0" },
        averageRating: { doubleValue: 0.0 },
        createdAt: { timestampValue: tsNow },
        updatedAt: { timestampValue: tsNow }
      }
    })
  });

  // commitFirestoreCatalogMetadata refuses incomplete record (never silently deletes it)
  await assert.rejects(
    () => core.commitFirestoreCatalogMetadata({
      storyId: "admin_rules_probe",
      title: "Overwrite Attempt",
      category: "Mystery",
      language: "en",
      coverUrl: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/c.jpg",
      manifestUrl: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/m.json",
      version: 1,
      pageCount: 2,
      durationMs: 8000,
      isPublished: false,
      authObj,
      apiOrigin
    }),
    /سجل غير مكتمل/
  );

  // deleteIncompleteRecordCore is disabled by default unless allowMaintenanceDelete: true, requires confirmed: true, and refuses valid_story
  await assert.rejects(
    () => core.deleteIncompleteRecordCore({ storyId: "admin_rules_probe", confirmed: true, authObj, apiOrigin }),
    /تم تعطيل حذف السجلات غير المكتملة/
  );
  await assert.rejects(
    () => core.deleteIncompleteRecordCore({ storyId: "admin_rules_probe", confirmed: false, allowMaintenanceDelete: true, authObj, apiOrigin }),
    /تأكيد صريح/
  );
  await assert.rejects(
    () => core.deleteIncompleteRecordCore({ storyId: "valid_story", confirmed: true, allowMaintenanceDelete: true, authObj, apiOrigin }),
    /رفض الحذف عبر مسار السجل غير المكتمل/
  );

  const probeStillExists = await studioDocFetch(`${docBase}/stories/admin_rules_probe`, {
    headers: { "Authorization": "Bearer owner" }
  });
  assert.equal(probeStillExists.status, 200);

  // Confirmed maintenance cleanup removes ONLY the incomplete record
  const delRes = await core.deleteIncompleteRecordCore({
    storyId: "admin_rules_probe",
    confirmed: true,
    allowMaintenanceDelete: true,
    authObj,
    apiOrigin
  });
  assert.equal(delRes.deletedId, "admin_rules_probe");

  const probeAfterDelete = await studioDocFetch(`${docBase}/stories/admin_rules_probe`, {
    headers: { "Authorization": "Bearer owner" }
  });
  assert.equal(probeAfterDelete.status, 404);
});

test("12. Strict JWT claim check (no uid fallback) & catalog maxPages truncation detection", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const emulatorHost = VALIDATED_FIRESTORE_HOST;
  const apiOrigin = VALIDATED_FIRESTORE_ORIGIN;

  // 12a. Token claims missing both user_id and sub MUST be rejected even when user.uid matches
  const authValid = makeAuthObj({
    projectId: core.EXPECTED_PROJECT_ID,
    uid: core.AUTHORIZED_PUBLISHER_UID,
    email: core.AUTHORIZED_PUBLISHER_EMAIL,
    emailVerified: true
  });
  const missingSubRes = await core.verifyAdminAccessCore({
    user: authValid.currentUser,
    authObj: authValid,
    projectId: core.EXPECTED_PROJECT_ID,
    databaseId: core.NAMED_DATABASE_ID,
    apiOrigin,
    getIdTokenResultFn: async () => ({
      claims: { email: core.AUTHORIZED_PUBLISHER_EMAIL, email_verified: true }
    })
  });
  assert.equal(missingSubRes.ok, false);
  assert.equal(missingSubRes.reason, "token_claim_mismatch");

  // 12b. Catalog exceeding maxPages * pageSize sets truncated: true
  const docBase = await clearAndSeedNamedDb({
    emulatorHost,
    projectId: core.EXPECTED_PROJECT_ID,
    namedDb: core.NAMED_DATABASE_ID,
    adminUid: null,
    adminEmail: null
  });
  const tsNow = new Date(Date.now() - 5000).toISOString();
  for (let i = 1; i <= 5; i++) {
    const res = await studioDocFetch(`${docBase}/stories?documentId=story_${i}`, {
      method: "POST",
      headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
      body: JSON.stringify({
        fields: {
          title: { stringValue: `Story ${i}` },
          category: { stringValue: "Mystery" },
          language: { stringValue: "en" },
          coverUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/c.jpg" },
          manifestUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/m.json" },
          version: { integerValue: "1" },
          pageCount: { integerValue: "2" },
          durationMs: { integerValue: "8000" },
          isPublished: { booleanValue: true },
          ratingSum: { integerValue: "0" },
          ratingCount: { integerValue: "0" },
          averageRating: { doubleValue: 0.0 },
          createdAt: { timestampValue: tsNow },
          updatedAt: { timestampValue: tsNow }
        }
      })
    });
    assert.equal(res.status, 200);
  }

  const truncatedRes = await core.loadCatalogStoriesCore({
    authObj: authValid,
    projectId: core.EXPECTED_PROJECT_ID,
    databaseId: core.NAMED_DATABASE_ID,
    apiOrigin,
    pageSize: 2,
    maxPages: 2
  });
  assert.equal(truncatedRes.docs.length, 4);
  assert.equal(truncatedRes.truncated, true);
  assert.ok(truncatedRes.warningLabel);
});

test("13. Explicit timing provenance rejects untrusted methods, unsupported algorithms, and pageNumber mismatches", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const narSha = "a".repeat(64);
  const page = {
    pageNumber: 1,
    startTimeMs: 0,
    endTimeMs: 4000,
    primaryImage: "images/page_001_a.webp",
    words: [
      { text: "The", startMs: 0, endMs: 500 },
      { text: "wind", startMs: 500, endMs: 1400 },
      { text: "howled.", startMs: 1400, endMs: 4000 }
    ]
  };

  // Unprovenanced legacy v001/v002 manifest fails closed to ESTIMATED
  const noProv = await core.evaluateLoadedPageProvenance({ page, pageProvenance: null, narrationSha256: narSha });
  assert.equal(noProv.verified, false);
  assert.equal(noProv.timingStatus, core.TIMING_STATUS.ESTIMATED);

  // Valid fingerprint with pageNumber identity verifies cleanly
  const fp = await core.computePageTimingFingerprint({
    narrationSha256: narSha,
    pageNumber: 1,
    pageStartMs: page.startTimeMs,
    pageEndMs: page.endTimeMs,
    words: page.words
  });
  const prov = {
    pageNumber: 1,
    status: "APPROVED",
    method: core.PROVENANCE_METHODS.MANUAL_EDITOR,
    algorithmVersion: core.TIMING_ALGORITHM_VERSION,
    sourceFingerprint: fp,
    approvedAt: "2026-11-29T12:00:00Z"
  };

  const okEval = await core.evaluateLoadedPageProvenance({ page, pageProvenance: prov, narrationSha256: narSha });
  assert.equal(okEval.verified, true);
  assert.equal(okEval.timingStatus, core.TIMING_STATUS.APPROVED);

  // Untrusted method (weighted_estimate) MUST be rejected even with matching SHA-256
  const estMethodFp = await core.computePageTimingFingerprint({
    narrationSha256: narSha,
    pageNumber: 1,
    pageStartMs: page.startTimeMs,
    pageEndMs: page.endTimeMs,
    words: page.words,
    algorithmVersion: core.TIMING_ALGORITHM_VERSION
  });
  const untrustedMethodEval = await core.evaluateLoadedPageProvenance({
    page,
    pageProvenance: { ...prov, method: core.PROVENANCE_METHODS.ESTIMATED, sourceFingerprint: estMethodFp },
    narrationSha256: narSha
  });
  assert.equal(untrustedMethodEval.verified, false);
  assert.match(untrustedMethodEval.reason, /^untrusted_method:/);

  // Unsupported algorithmVersion MUST be rejected even if fingerprint uses that string
  const unknownAlgoFp = await core.computePageTimingFingerprint({
    narrationSha256: narSha,
    pageNumber: 1,
    pageStartMs: page.startTimeMs,
    pageEndMs: page.endTimeMs,
    words: page.words,
    algorithmVersion: "sm-provenance-v99"
  });
  const badAlgoEval = await core.evaluateLoadedPageProvenance({
    page,
    pageProvenance: { ...prov, algorithmVersion: "sm-provenance-v99", sourceFingerprint: unknownAlgoFp },
    narrationSha256: narSha
  });
  assert.equal(badAlgoEval.verified, false);
  assert.match(badAlgoEval.reason, /^unsupported_algorithm:/);

  // Page identity mismatch (page 2 provenance placed on page 1) MUST be rejected
  const page2Fp = await core.computePageTimingFingerprint({
    narrationSha256: narSha,
    pageNumber: 2,
    pageStartMs: page.startTimeMs,
    pageEndMs: page.endTimeMs,
    words: page.words
  });
  const swappedPageEval = await core.evaluateLoadedPageProvenance({
    page,
    pageProvenance: { ...prov, pageNumber: 2, sourceFingerprint: page2Fp },
    narrationSha256: narSha
  });
  assert.equal(swappedPageEval.verified, false);
  assert.match(swappedPageEval.reason, /^page_number_mismatch:/);

  // Narration audio change invalidates provenance
  const changedAudio = await core.evaluateLoadedPageProvenance({ page, pageProvenance: prov, narrationSha256: "b".repeat(64) });
  assert.equal(changedAudio.verified, false);
  assert.equal(changedAudio.timingStatus, core.TIMING_STATUS.ESTIMATED);

  // Mutated word timestamp invalidates provenance
  const mutatedPage = { ...page, words: [{ text: "The", startMs: 0, endMs: 600 }, page.words[1], page.words[2]] };
  const mutatedEval = await core.evaluateLoadedPageProvenance({ page: mutatedPage, pageProvenance: prov, narrationSha256: narSha });
  assert.equal(mutatedEval.verified, false);
  assert.equal(mutatedEval.timingStatus, core.TIMING_STATUS.ESTIMATED);

  // Publication gate blocks provenanceValid: false even if status string claims APPROVED
  const gateErrs = core.validatePublicationTimingGate({
    pageTimingReport: [{ pageNumber: 1, timingStatus: core.TIMING_STATUS.APPROVED, provenanceValid: false }],
    needsTimingReview: false
  });
  assert.equal(gateErrs.length, 1);
});

test("14. Hybrid SFX (@offsetMs*gain round-trip + sfxEvents + onsetTrimMs), unified eventId collision rejection, & Schema v2 verification", async () => {
  const core = await loadStudioCoreFromAdminHtml();

  // Verify word-anchored @offsetMs and *gain parse & preserve across weighted + imported alignment
  const parsed = core.parseWordsWithSfx("The [sfx:wind@-300*0.65]wind [sfx:footsteps@+250]echoed.");
  assert.equal(parsed.length, 3);
  assert.equal(parsed[1].sfx, "wind");
  assert.equal(parsed[1].sfxOffsetMs, -300);
  assert.equal(parsed[1].sfxGain, 0.65);
  assert.equal(parsed[2].sfx, "footsteps");
  assert.equal(parsed[2].sfxOffsetMs, 250);
  assert.equal(parsed[2].sfxGain, undefined);

  const weighted = core.computeWeightedWords(parsed, 0, 3000);
  assert.equal(weighted[1].sfxGain, 0.65);

  const imported = core.applyImportedWordTimings(parsed, 0, 3000, [
    { text: "The", startMs: 0, endMs: 400 },
    { text: "wind", startMs: 400, endMs: 1200 },
    { text: "echoed.", startMs: 1200, endMs: 3000 }
  ]);
  assert.equal(imported.ok, true);
  assert.equal(imported.words[1].sfxOffsetMs, -300);
  assert.equal(imported.words[1].sfxGain, 0.65);

  const narSha = "c".repeat(64);
  const wordsP1 = [
    { text: "The", startMs: 0, endMs: 400 },
    { text: "wind", startMs: 400, endMs: 1200, sfx: { id: "wind", file: "sfx/wind.wav", sha256: "d".repeat(64), offsetMs: -300, onsetTrimMs: 60, gain: 0.65 } },
    { text: "echoed.", startMs: 1200, endMs: 3000 }
  ];
  const fp1 = await core.computePageTimingFingerprint({ narrationSha256: narSha, pageNumber: 1, pageStartMs: 0, pageEndMs: 3000, words: wordsP1 });

  const manifest = {
    schemaVersion: 2,
    storyId: "hybrid_sfx_story",
    version: 1,
    title: "Hybrid SFX Story",
    language: "en",
    totalDurationMs: 3000,
    narration: { file: "narration.mp3", sha256: narSha, sizeBytes: 1024 },
    cover: { file: "cover.webp", sha256: "e".repeat(64), sizeBytes: 512, width: 700, height: 1000 },
    pages: [
      { pageNumber: 1, startTimeMs: 0, endTimeMs: 3000, primaryImage: "images/page_001_a.webp", words: wordsP1 }
    ],
    sfxEvents: [
      { eventId: "evt_ambient_1", id: "thunder", file: "sfx/thunder.wav", sha256: "f".repeat(64), startMs: 1100, onsetTrimMs: 40, gain: 1.2, pageNumber: 1 }
    ],
    timingProvenance: {
      schemaVersion: 1,
      algorithmVersion: core.TIMING_ALGORITHM_VERSION,
      narrationSha256: narSha,
      pages: [
        {
          pageNumber: 1,
          status: "IMPORTED",
          method: core.PROVENANCE_METHODS.IMPORTED_JSON,
          algorithmVersion: core.TIMING_ALGORITHM_VERSION,
          sourceFingerprint: fp1,
          approvedAt: "2026-11-29T12:00:00Z"
        }
      ]
    }
  };

  assert.deepEqual(core.validateManifestV2(manifest), []);
  assert.deepEqual(await core.verifyManifestTimingProvenance(manifest), []);
  assert.deepEqual(canonicalValidateManifestV2(manifest), []);

  // Reopen reconstruction (matching editStory tag formatting) -> re-parse -> rebuild preserves gain & offsetMs
  const reconstructedText = manifest.pages[0].words.map((w) => {
    if (!w.sfx?.id) return w.text;
    const off = Number.isInteger(w.sfx.offsetMs) && w.sfx.offsetMs !== 0 ? `@${w.sfx.offsetMs > 0 ? `+${w.sfx.offsetMs}` : w.sfx.offsetMs}` : "";
    const gainPart = typeof w.sfx.gain === "number" && w.sfx.gain !== 1 ? `*${w.sfx.gain}` : "";
    return `[sfx:${w.sfx.id}${off}${gainPart}]${w.text}`;
  }).join(" ");
  assert.equal(reconstructedText, "The [sfx:wind@-300*0.65]wind echoed.");
  const reparsed = core.parseWordsWithSfx(reconstructedText);
  assert.equal(reparsed[1].sfxOffsetMs, -300);
  assert.equal(reparsed[1].sfxGain, 0.65);

  const timeline = core.normalizeManifestSfxEvents(manifest);
  assert.equal(timeline.length, 2);
  assert.equal(timeline[0].sfxId, "wind");
  assert.equal(timeline[0].triggerMs, 100);
  assert.equal(timeline[0].effectiveStartMs, 40);
  assert.equal(timeline[0].gain, 0.65);
  assert.equal(timeline[1].sfxId, "thunder");
  assert.equal(timeline[1].effectiveStartMs, 1060);
  assert.equal(timeline[1].gain, 1.2);

  // Unified eventId namespace: sfxEvents entry colliding with generated word eventId MUST fail validation & normalization
  const collidingManifest = {
    ...manifest,
    sfxEvents: [
      { eventId: core.wordSfxEventId(1, 1, "wind"), id: "thunder", file: "sfx/thunder.wav", sha256: "f".repeat(64), startMs: 1100 }
    ]
  };
  assert.ok(core.validateManifestV2(collidingManifest).some((e) => e.includes("collides with generated word-anchored SFX eventId")));
  assert.ok(canonicalValidateManifestV2(collidingManifest).some((e) => e.includes("collides with generated word-anchored SFX eventId")));
  assert.throws(() => core.normalizeManifestSfxEvents(collidingManifest), /Colliding or duplicate SFX eventId/);

  // Leading silence onset detector test (100ms of silence at 1000Hz then loud impulse)
  const samples = new Float32Array(500);
  for (let i = 100; i < 150; i++) samples[i] = 0.5;
  assert.equal(core.estimateAudioOnsetMs(samples, 1000), 100);
});

test("15. Deterministic look-ahead scheduler state machine (mocked clock mapping, overlaps, pause/resume, forward/backward seek, & replay)", async () => {
  // Note: Exercises pure scheduler timestamp arithmetic & state transitions with mocked clocks;
  // real browser <audio> vs Web Audio output drift requires live browser telemetry.
  const core = await loadStudioCoreFromAdminHtml();

  const scheduledCalls = [];
  let stopCalls = 0;

  const events = core.normalizeManifestSfxEvents({
    totalDurationMs: 12000,
    pages: [
      {
        pageNumber: 1,
        startTimeMs: 0,
        endTimeMs: 4000,
        words: [
          { text: "wind", startMs: 500, endMs: 900, sfx: { id: "wind", file: "sfx/wind.wav", sha256: "a".repeat(64) } }
        ]
      },
      {
        pageNumber: 2,
        startTimeMs: 4000,
        endTimeMs: 8000,
        words: [
          { text: "footsteps", startMs: 4500, endMs: 5100, sfx: { id: "footsteps", file: "sfx/footsteps.wav", sha256: "b".repeat(64), offsetMs: -200 } }
        ]
      },
      {
        pageNumber: 3,
        startTimeMs: 8000,
        endTimeMs: 12000,
        words: [
          { text: "door", startMs: 9000, endMs: 9600, sfx: { id: "door_creak", file: "sfx/door_creak.wav", sha256: "c".repeat(64) } }
        ]
      }
    ],
    sfxEvents: [
      { eventId: "overlap_rain", id: "thunder", file: "sfx/thunder.wav", sha256: "d".repeat(64), startMs: 4300, gain: 0.7 }
    ]
  });

  const scheduler = core.createPreviewScheduler({
    events,
    lookAheadMs: 120,
    tolerancePastMs: 45,
    scheduleFn: (evt, targetCtxTimeSec, rate) => {
      scheduledCalls.push({ sfxId: evt.sfxId, effectiveStartMs: evt.effectiveStartMs, targetCtxTimeSec, rate });
    },
    stopAllFn: () => { stopCalls++; }
  });

  // 15a. At posMs=410ms (ctx=10.0s, rate=1.0), wind (500ms) is inside 120ms look-ahead -> mapped targetCtxTimeSec=10.090s
  const hit1 = scheduler.onTick({ posMs: 410, ctxTimeSec: 10.0, playbackRate: 1.0, isPlaying: true });
  assert.equal(hit1.length, 1);
  assert.equal(hit1[0].sfxId, "wind");
  assert.ok(Math.abs(hit1[0].targetCtxTimeSec - 10.09) < 0.001);

  // 15b. Overlapping cues at 4300ms (footsteps 4500-200=4300 AND overlap_rain 4300) at 1.25x playback rate
  const hitOverlap = scheduler.onTick({ posMs: 4220, ctxTimeSec: 20.0, playbackRate: 1.25, isPlaying: true });
  assert.equal(hitOverlap.length, 2);
  assert.ok(Math.abs(hitOverlap[0].targetCtxTimeSec - 20.064) < 0.001);
  assert.ok(Math.abs(hitOverlap[1].targetCtxTimeSec - 20.064) < 0.001);

  // 15c. Pause stops active nodes; resuming before door_creak still fires door_creak once
  scheduler.onPause();
  assert.equal(stopCalls, 1);
  const hitDoor = scheduler.onTick({ posMs: 8920, ctxTimeSec: 30.0, playbackRate: 1.0, isPlaying: true });
  assert.equal(hitDoor.length, 1);
  assert.equal(hitDoor[0].sfxId, "door_creak");

  // 15d. Forward seek to 8500ms marks earlier events fired; backward seek to 4000ms re-enables page 2 cues
  scheduler.onSeek({ posMs: 8500 });
  assert.equal(scheduler.onTick({ posMs: 4200, ctxTimeSec: 35.0, playbackRate: 1.0, isPlaying: true }).length, 0);
  scheduler.onSeek({ posMs: 4000 });
  const afterBackSeek = scheduler.onTick({ posMs: 4210, ctxTimeSec: 40.0, playbackRate: 1.0, isPlaying: true });
  assert.equal(afterBackSeek.length, 2);

  // 15e. Same-page replay resets page 1 wind trigger
  scheduler.onReplayPage({ pageStartMs: 0 });
  const afterReplay = scheduler.onTick({ posMs: 400, ctxTimeSec: 50.0, playbackRate: 1.0, isPlaying: true });
  assert.equal(afterReplay.length, 1);
  assert.equal(afterReplay[0].sfxId, "wind");
});

test("16. Remote SFX & narration SHA-256 verification fails closed before decodeAudioData", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const validBytes = new Uint8Array([0x52, 0x49, 0x46, 0x46, 0x24, 0x00, 0x00, 0x00]);
  const validSha = sha256Hex(validBytes);
  const tamperedBytes = new Uint8Array([0x52, 0x49, 0x46, 0x46, 0x99, 0x00, 0x00, 0x00]);

  const mockFetch = async (url) => {
    if (url.includes("tampered")) {
      return new Response(tamperedBytes, { status: 200 });
    }
    return new Response(validBytes, { status: 200 });
  };

  // Matching SHA-256 returns verified bytes
  const verified = await core.fetchAndVerifyRemoteAudioBytes({
    url: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/versions/v001/sfx/wind.wav",
    expectedSha256: validSha,
    label: "SFX wind",
    fetchImpl: mockFetch
  });
  assert.deepEqual(verified, validBytes);

  // Tampered payload rejects before decodeAudioData
  await assert.rejects(
    () => core.fetchAndVerifyRemoteAudioBytes({
      url: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/versions/v001/sfx/tampered.wav",
      expectedSha256: validSha,
      label: "SFX tampered",
      fetchImpl: mockFetch
    }),
    /فشل التحقق من سلامة SHA-256/
  );

  // Missing expectedSha256 or non-https URL rejects
  await assert.rejects(
    () => core.fetchAndVerifyRemoteAudioBytes({
      url: "http://insecure.example/wind.wav",
      expectedSha256: validSha,
      fetchImpl: mockFetch
    }),
    /https:\/\//
  );
  await assert.rejects(
    () => core.fetchAndVerifyRemoteAudioBytes({
      url: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/versions/v001/sfx/wind.wav",
      expectedSha256: "",
      fetchImpl: mockFetch
    }),
    /SHA-256/
  );
});

test("17. Studio Schema v3 validation, asset descriptors (role/sizeBytes/mimeType), SFX resolution, and GitHub commit parity", async () => {
  const core = await loadStudioCoreFromAdminHtml();
  const gh = await createMockGitHubServer();
  try {
    const coverBytes = Buffer.from("WEBP_COVER_V3");
    const narrationBytes = Buffer.from("MP3_NARRATION_V3");
    const img1Bytes = Buffer.from("WEBP_PAGE1_V3");
    const img2Bytes = Buffer.from("WEBP_PAGE2_V3");
    const windBytes = Buffer.from("RIFF_WIND_V3");

    const customSfxFiles = new Map([
      ["wind", {
        ext: "wav",
        bytes: new Uint8Array(windBytes),
        sha256: sha256Hex(windBytes),
        onsetTrimMs: 25
      }]
    ]);

    const { sfxDescriptors, sfxFilesToStage } = await core.resolveSfxAssetsForBuild({
      uniqueSfxIds: new Set(["wind"]),
      customSfxFiles,
      remoteSfxMeta: new Map(),
      schemaVersion: 3
    });

    const windDesc = sfxDescriptors.get("wind");
    assert.equal(windDesc.sizeBytes, windBytes.byteLength);
    assert.equal(windDesc.mimeType, "audio/wav");
    assert.equal(windDesc.role, "sfx");
    assert.equal(sfxFilesToStage.length, 1);

    const narSha = sha256Hex(narrationBytes);
    const wordsP1 = [
      {
        text: "Storm",
        startMs: 100,
        endMs: 900,
        sfx: { ...windDesc, gain: 1.1 }
      }
    ];
    const fp1 = await core.computePageTimingFingerprint({
      algorithmVersion: core.TIMING_ALGORITHM_VERSION,
      narrationSha256: narSha,
      pageNumber: 1,
      pageStartMs: 0,
      pageEndMs: 2500,
      words: wordsP1
    });

    const manifestV3 = {
      schemaVersion: 3,
      storyId: "storm_watch",
      version: 1,
      title: "Storm Watch",
      language: "en",
      totalDurationMs: 2500,
      narration: {
        file: "narration.mp3",
        sha256: narSha,
        sizeBytes: narrationBytes.byteLength,
        mimeType: "audio/mpeg",
        role: "narration"
      },
      cover: {
        file: "cover.webp",
        sha256: sha256Hex(coverBytes),
        sizeBytes: coverBytes.byteLength,
        mimeType: "image/webp",
        role: "cover",
        width: 720,
        height: 1080
      },
      pages: [
        {
          pageNumber: 1,
          startTimeMs: 0,
          endTimeMs: 2500,
          primaryImage: {
            file: "images/page_001_a.webp",
            sha256: sha256Hex(img1Bytes),
            sizeBytes: img1Bytes.byteLength,
            mimeType: "image/webp",
            role: "page_primary_image"
          },
          secondaryImage: {
            file: "images/page_001_b.webp",
            sha256: sha256Hex(img2Bytes),
            sizeBytes: img2Bytes.byteLength,
            mimeType: "image/webp",
            role: "page_secondary_image"
          },
          swapAtMs: 1200,
          words: wordsP1
        }
      ],
      timingProvenance: {
        schemaVersion: 1,
        algorithmVersion: core.TIMING_ALGORITHM_VERSION,
        narrationSha256: narSha,
        pages: [
          {
            pageNumber: 1,
            status: "APPROVED",
            method: core.PROVENANCE_METHODS.MANUAL_EDITOR,
            algorithmVersion: core.TIMING_ALGORITHM_VERSION,
            sourceFingerprint: fp1,
            approvedAt: "2026-11-30T10:00:00Z"
          }
        ]
      }
    };

    assert.deepEqual(core.validateManifest(manifestV3), []);
    assert.deepEqual(canonicalValidateManifestV3(manifestV3), []);
    assert.deepEqual(canonicalValidateManifest(manifestV3), []);

    // Verify missing role or mismatched MIME rejects in Studio validator too
    const badRoleManifest = JSON.parse(JSON.stringify(manifestV3));
    badRoleManifest.pages[0].primaryImage.role = "cover";
    assert.ok(core.validateManifest(badRoleManifest).some((e) => e.includes("role must be 'page_primary_image'")));

    // Commit v3 bundle atomically through Git Data API
    const filesToStage = [
      { bundleRelPath: "cover.webp", bytes: new Uint8Array(coverBytes), sha256: sha256Hex(coverBytes) },
      { bundleRelPath: "narration.mp3", bytes: new Uint8Array(narrationBytes), sha256: narSha },
      { bundleRelPath: "images/page_001_a.webp", bytes: new Uint8Array(img1Bytes), sha256: sha256Hex(img1Bytes) },
      { bundleRelPath: "images/page_001_b.webp", bytes: new Uint8Array(img2Bytes), sha256: sha256Hex(img2Bytes) },
      ...sfxFilesToStage
    ];
    const commitRes = await core.commitVersionBundleAtomically({
      owner: "Mina990",
      repo: "storymotion-cdn",
      token: "ghp_test",
      storyId: "storm_watch",
      targetVersion: 1,
      manifest: manifestV3,
      filesToStage,
      ghApiOrigin: gh.origin,
      rawBaseOrigin: gh.origin
    });
    assert.ok(commitRes.manifestUrl.endsWith("/stories/storm_watch/versions/v001/manifest.json"));
    const treeSet = new Set(["cover.webp", "narration.mp3", "images/page_001_a.webp", "images/page_001_b.webp", "sfx/wind.wav"]);
    assert.equal(core.hasAllManifestAssetsInTree(manifestV3, treeSet), true);
    assert.equal(core.areManifestsEquivalentIgnoringVersion({ ...manifestV3, version: 1 }, { ...manifestV3, version: 2 }), true);
  } finally {
    await gh.close();
  }
});

test("18. Studio hardening: named DB URL guard, redirect rejection, Auth Bearer owner origin guard, and scoped Auth ownership cleanup", async () => {
  // 18a. clearAndSeedNamedDb rejects (default) or wrong DB without dispatching HTTP calls
  let dispatched = 0;
  const spyFetch = async () => {
    dispatched += 1;
    return new Response("{}", { status: 200 });
  };
  await assert.rejects(
    () => clearAndSeedNamedDb({
      projectId: "storymotion-1d8cb",
      namedDb: "(default)",
      adminUid: null,
      adminEmail: null,
      fetchImpl: spyFetch
    }),
    /SECURITY GUARD/
  );
  await assert.rejects(
    () => clearAndSeedNamedDb({
      emulatorOrigin: "http://evil.example:8085",
      projectId: "storymotion-1d8cb",
      namedDb: "ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3",
      adminUid: null,
      adminEmail: null,
      fetchImpl: spyFetch
    }),
    /SECURITY GUARD/
  );
  await assert.rejects(
    () => studioAuthAdminCall("storymotion-1d8cb", "accounts:lookup", { localId: ["x"] }, {
      targetOrigin: "http://evil.example:9099",
      fetchImpl: spyFetch
    }),
    /SECURITY GUARD/
  );
  assert.equal(dispatched, 0, "Rejected Studio emulator endpoints must never trigger fetch()");

  // 18b. Redirects returned from loopback emulator servers must be rejected without following
  let targetHitCount = 0;
  const targetServer = http.createServer((req, res) => {
    targetHitCount += 1;
    res.writeHead(200);
    res.end("redirected");
  });
  await new Promise((resolve) => targetServer.listen(0, "127.0.0.1", resolve));
  const targetPort = targetServer.address().port;
  const redirectServer = http.createServer((req, res) => {
    res.writeHead(302, { Location: `http://127.0.0.1:${targetPort}/stolen` });
    res.end();
  });
  await new Promise((resolve) => redirectServer.listen(0, "127.0.0.1", resolve));

  try {
    const redirectPort = redirectServer.address().port;
    const rewriteToRedirector = (url, opts) => {
      const parsed = new URL(String(url));
      parsed.port = String(redirectPort);
      return fetch(parsed.toString(), opts);
    };
    await assert.rejects(
      () => studioDocFetch(
        `${VALIDATED_FIRESTORE_ORIGIN}/v1/projects/storymotion-1d8cb/databases/${encodeURIComponent("ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3")}/documents/stories`,
        { method: "GET" },
        rewriteToRedirector
      ),
      /SECURITY GUARD: Refusing HTTP redirect/
    );
    await assert.rejects(
      () => studioAuthAdminCall("storymotion-1d8cb", "accounts:lookup", { localId: ["x"] }, { fetchImpl: rewriteToRedirector }),
      /SECURITY GUARD: Refusing HTTP redirect/
    );
    assert.equal(targetHitCount, 0, "Studio redirect target must never receive follow-on requests");
  } finally {
    await new Promise((resolve) => redirectServer.close(resolve));
    await new Promise((resolve) => targetServer.close(resolve));
  }

  // 18c. Scoped Auth cleanup & partial-setup rollback are ownership-verified and fail closed
  const foreignUid = `studio_foreign_${Date.now()}`;
  const foreignEmail = `studio.foreign.${Date.now()}@example.com`;
  const suiteUid = `studio_owned_${Date.now()}`;
  const suiteEmail = `studio.owned.${Date.now()}@example.com`;

  await studioAuthAdminCall("storymotion-1d8cb", "accounts", {
    localId: foreignUid,
    email: foreignEmail,
    password: "ForeignStudioPass!1",
    emailVerified: true
  });

  try {
    // 1. accounts + accounts:update succeed -> normal ownership tracking & cleanup work
    await fetchAuthEmulatorIdToken({ projectId: "storymotion-1d8cb", uid: suiteUid, email: suiteEmail });
    assert.equal(studioCreatedAccounts.has(suiteUid), true);
    const tracked = studioCreatedAccounts.get(suiteUid);
    assert.ok(tracked.displayName.startsWith(`__sm_attempt:${STUDIO_RUN_ID}:`));
    await cleanupStudioAuthAccounts("storymotion-1d8cb");
    assert.equal(studioCreatedAccounts.has(suiteUid), false);

    const suiteAfterCleanup = await studioAuthAdminCall("storymotion-1d8cb", "accounts:lookup", { localId: [suiteUid] });
    assert.equal((suiteAfterCleanup.users || []).length, 0);

    const foreignLookup = await studioAuthAdminCall("storymotion-1d8cb", "accounts:lookup", { localId: [foreignUid] });
    assert.equal((foreignLookup.users || []).length, 1, "Foreign account must survive Studio cleanup");

    // 2. Foreign account with same UID or email -> never deleted
    await assert.rejects(
      () => fetchAuthEmulatorIdToken({ projectId: "storymotion-1d8cb", uid: foreignUid, email: "x@example.com" }),
      /AUTH TEST GUARD/
    );
    await assert.rejects(
      () => fetchAuthEmulatorIdToken({ projectId: "storymotion-1d8cb", uid: `other_${Date.now()}`, email: foreignEmail }),
      /AUTH TEST GUARD/
    );
    const foreignAfterGuards = await studioAuthAdminCall("storymotion-1d8cb", "accounts:lookup", { localId: [foreignUid] });
    assert.equal((foreignAfterGuards.users || []).length, 1);

    // 3. accounts fails before account exists -> 0 delete requests, account absent
    const preFailUid = `studio_pre_fail_${Date.now()}`;
    let preFailDeletes = 0;
    await assert.rejects(
      () => fetchAuthEmulatorIdToken({
        projectId: "storymotion-1d8cb",
        uid: preFailUid,
        email: `studio.prefail.${Date.now()}@example.com`,
        fetchImpl: async (url, opts) => {
          const u = String(url);
          if (u.endsWith("/accounts")) {
            return new Response(JSON.stringify({ error: { message: "SIMULATED_STUDIO_CREATE_FAIL" } }), { status: 500 });
          }
          if (u.includes("accounts:delete")) preFailDeletes += 1;
          return fetch(url, opts);
        }
      }),
      /SIMULATED_STUDIO_CREATE_FAIL/
    );
    assert.equal(preFailDeletes, 0);
    assert.equal(studioCreatedAccounts.has(preFailUid), false);
    const preFailLookup = await studioAuthAdminCall("storymotion-1d8cb", "accounts:lookup", { localId: [preFailUid] });
    assert.equal((preFailLookup.users || []).length, 0);

    // 4. accounts succeeds, accounts:update fails -> rollback verifies ownership proof, deletes proven account, surfaces original failure
    const failUid = `studio_fail_${Date.now()}`;
    const rollbackOps = [];
    let sawCreate = false;
    await assert.rejects(
      () => fetchAuthEmulatorIdToken({
        projectId: "storymotion-1d8cb",
        uid: failUid,
        email: `studio.fail.${Date.now()}@example.com`,
        fetchImpl: async (url, opts) => {
          const u = String(url);
          if (u.endsWith("/accounts")) sawCreate = true;
          if (sawCreate) {
            if (u.includes("accounts:lookup")) rollbackOps.push("lookup");
            if (u.includes("accounts:delete")) rollbackOps.push("delete");
          }
          if (u.includes("accounts:update")) {
            return new Response(JSON.stringify({ error: { message: "SIMULATED_STUDIO_UPDATE_FAIL" } }), { status: 500 });
          }
          return fetch(url, opts);
        }
      }),
      /SIMULATED_STUDIO_UPDATE_FAIL/
    );
    assert.equal(studioCreatedAccounts.has(failUid), false);
    assert.deepEqual(rollbackOps, ["lookup", "delete"]);
    const afterFailLookup = await studioAuthAdminCall("storymotion-1d8cb", "accounts:lookup", { localId: [failUid] });
    assert.equal((afterFailLookup.users || []).length, 0);

    // 5. accounts succeeds, account externally replaced with same UID before rollback -> replacement survives, 0 deletes, combined error surfaces
    const replacedUid = `studio_rb_replace_${Date.now()}`;
    const replacedEmail = `studio.rb.replace.${Date.now()}@example.com`;
    let replacedDeletes = 0;
    try {
      await assert.rejects(
        () => fetchAuthEmulatorIdToken({
          projectId: "storymotion-1d8cb",
          uid: replacedUid,
          email: replacedEmail,
          fetchImpl: async (url, opts) => {
            const u = String(url);
            if (u.includes("accounts:delete")) replacedDeletes += 1;
            if (u.includes("accounts:update")) {
              await studioAuthAdminCall("storymotion-1d8cb", "accounts:delete", { localId: replacedUid });
              await studioAuthAdminCall("storymotion-1d8cb", "accounts", {
                localId: replacedUid,
                email: replacedEmail,
                displayName: "ExternalStudioReplacement",
                password: "ForeignStudioReplace!99",
                emailVerified: true
              });
              return new Response(JSON.stringify({ error: { message: "SIMULATED_STUDIO_UPDATE_AFTER_REPLACE" } }), { status: 500 });
            }
            return fetch(url, opts);
          }
        }),
        (err) => {
          assert.match(err.message, /AUTH ROLLBACK GUARD: Preserved unowned\/orphaned Auth account/);
          assert.match(err.message, /SIMULATED_STUDIO_UPDATE_AFTER_REPLACE/);
          assert.match(err.cause?.message || "", /SIMULATED_STUDIO_UPDATE_AFTER_REPLACE/);
          return true;
        }
      );
      assert.equal(replacedDeletes, 0);
      const replacedLive = await studioAuthAdminCall("storymotion-1d8cb", "accounts:lookup", { localId: [replacedUid] });
      assert.equal((replacedLive.users || []).length, 1);
      assert.equal(replacedLive.users[0].displayName, "ExternalStudioReplacement");
    } finally {
      await studioAuthAdminCall("storymotion-1d8cb", "accounts:delete", { localId: replacedUid }, { allowNotFound: true });
    }

    // 6. accounts succeeds, rollback accounts:lookup fails -> fail closed: 0 deletes, account survives, combined error surfaces
    const lookupFailUid = `studio_rb_lookup_fail_${Date.now()}`;
    const lookupFailEmail = `studio.rb.lookup.${Date.now()}@example.com`;
    let lookupFailDeletes = 0;
    let createDone = false;
    try {
      await assert.rejects(
        () => fetchAuthEmulatorIdToken({
          projectId: "storymotion-1d8cb",
          uid: lookupFailUid,
          email: lookupFailEmail,
          fetchImpl: async (url, opts) => {
            const u = String(url);
            if (u.includes("accounts:delete")) lookupFailDeletes += 1;
            if (createDone && u.includes("accounts:lookup")) {
              return new Response(JSON.stringify({ error: { message: "SIMULATED_STUDIO_LOOKUP_FAIL" } }), { status: 500 });
            }
            if (u.includes("accounts:update")) {
              return new Response(JSON.stringify({ error: { message: "SIMULATED_STUDIO_SETUP_UPDATE_FAIL" } }), { status: 500 });
            }
            const res = await fetch(url, opts);
            if (u.endsWith("/accounts") && res.ok) createDone = true;
            return res;
          }
        }),
        (err) => {
          assert.match(err.message, /AUTH ROLLBACK GUARD: Aborted rollback deletion/);
          assert.match(err.message, /SIMULATED_STUDIO_LOOKUP_FAIL/);
          assert.match(err.message, /SIMULATED_STUDIO_SETUP_UPDATE_FAIL/);
          assert.match(err.cause?.message || "", /SIMULATED_STUDIO_SETUP_UPDATE_FAIL/);
          return true;
        }
      );
      assert.equal(lookupFailDeletes, 0);
      const orphanLive = await studioAuthAdminCall("storymotion-1d8cb", "accounts:lookup", { localId: [lookupFailUid] });
      assert.equal((orphanLive.users || []).length, 1);
    } finally {
      await studioAuthAdminCall("storymotion-1d8cb", "accounts:delete", { localId: lookupFailUid }, { allowNotFound: true });
    }

    // 7. accounts succeeds, account deleted externally before rollback (users: []) -> 0 deletes, original error surfaces cleanly
    const vanishedUid = `studio_rb_vanished_${Date.now()}`;
    const vanishedEmail = `studio.rb.vanished.${Date.now()}@example.com`;
    let vanishedDeletes = 0;
    await assert.rejects(
      () => fetchAuthEmulatorIdToken({
        projectId: "storymotion-1d8cb",
        uid: vanishedUid,
        email: vanishedEmail,
        fetchImpl: async (url, opts) => {
          const u = String(url);
          if (u.includes("accounts:delete")) vanishedDeletes += 1;
          if (u.includes("accounts:update")) {
            await studioAuthAdminCall("storymotion-1d8cb", "accounts:delete", { localId: vanishedUid });
            return new Response(JSON.stringify({ error: { message: "SIMULATED_STUDIO_UPDATE_VANISHED" } }), { status: 500 });
          }
          return fetch(url, opts);
        }
      }),
      /SIMULATED_STUDIO_UPDATE_VANISHED/
    );
    assert.equal(vanishedDeletes, 0);

    // 8. Externally replaced account at a previously owned UID must NOT be deleted by cleanup
    const hijackUid = `studio_hijack_${Date.now()}`;
    const hijackEmail = `studio.hijack.${Date.now()}@example.com`;
    await fetchAuthEmulatorIdToken({ projectId: "storymotion-1d8cb", uid: hijackUid, email: hijackEmail });
    await studioAuthAdminCall("storymotion-1d8cb", "accounts:delete", { localId: hijackUid });
    await studioAuthAdminCall("storymotion-1d8cb", "accounts", {
      localId: hijackUid,
      email: hijackEmail,
      password: "ExternalStudioReplace!1",
      emailVerified: true
    });
    try {
      await assert.rejects(
        () => cleanupStudioAuthAccounts("storymotion-1d8cb"),
        /AUTH TEST GUARD: Refusing cleanup deletion/
      );
      const stillThere = await studioAuthAdminCall("storymotion-1d8cb", "accounts:lookup", { localId: [hijackUid] });
      assert.equal((stillThere.users || []).length, 1);
    } finally {
      await studioAuthAdminCall("storymotion-1d8cb", "accounts:delete", { localId: hijackUid }, { allowNotFound: true });
    }
  } finally {
    await studioAuthAdminCall("storymotion-1d8cb", "accounts:delete", { localId: foreignUid }, { allowNotFound: true });
  }
});
