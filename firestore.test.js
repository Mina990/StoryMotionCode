const { test, before, after, beforeEach, afterEach } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const http = require("node:http");
const crypto = require("node:crypto");
const { spawnSync } = require("node:child_process");
const {
  validateEmulatorHost,
  assertLoopbackHttpUrl,
  emulatorFetch,
} = require("./scripts/emulator-host.cjs");

const PROJECT_ID = process.env.GCP_PROJECT || process.env.GCLOUD_PROJECT || "storymotion-1d8cb";
const NAMED_DB = "ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3";
const ALICE_UID = "alice_reader_123";
const BOB_UID = "bob_reader_456";
const CHARLIE_UID = "charlie_reader_789";
const AUTHORIZED_ADMIN_UID = "PHA14vbeWyQHeUWPArrnNoDTBYq1";
const AUTHORIZED_ADMIN_EMAIL = "dr.developer.90@gmail.com";
const OTHER_ADMIN_UID = "rogue_admin_999";
const OTHER_ADMIN_EMAIL = "other.user@gmail.com";

// Fail-closed emulator host validation before any network request can be issued.
const validatedFirestoreHost = validateEmulatorHost(process.env.FIRESTORE_EMULATOR_HOST, {
  name: "FIRESTORE_EMULATOR_HOST",
  defaultHost: "127.0.0.1:8085",
});
const validatedAuthHost = validateEmulatorHost(process.env.FIREBASE_AUTH_EMULATOR_HOST, {
  name: "FIREBASE_AUTH_EMULATOR_HOST",
  defaultHost: "127.0.0.1:9099",
});

const FIRESTORE_EMULATOR_HOST = validatedFirestoreHost.hostPort;
const FIRESTORE_EMULATOR_ORIGIN = validatedFirestoreHost.origin;
const AUTH_EMULATOR_HOST = validatedAuthHost.hostPort;
const AUTH_EMULATOR_ORIGIN = validatedAuthHost.origin;

const NAMED_DOC_ROOT = `projects/${PROJECT_ID}/databases/${NAMED_DB}/documents`;
const NAMED_DOC_BASE = `${FIRESTORE_EMULATOR_ORIGIN}/v1/projects/${PROJECT_ID}/databases/${encodeURIComponent(NAMED_DB)}/documents`;
const NAMED_EMULATOR_DOC_BASE = `${FIRESTORE_EMULATOR_ORIGIN}/emulator/v1/projects/${PROJECT_ID}/databases/${encodeURIComponent(NAMED_DB)}/documents`;
const DEFAULT_DB_PATTERN = /\/databases\/(?:\(default\)|%28default%29)(?:\/|$)/i;

// Guard ensuring all Firestore endpoints target the validated local emulator and exact named database.
function assertNamedDatabaseUrl(url) {
  const s = assertLoopbackHttpUrl(url, {
    expectedOrigin: FIRESTORE_EMULATOR_ORIGIN,
    label: "Firestore Emulator request",
  });
  if (DEFAULT_DB_PATTERN.test(s)) {
    throw new Error(`SECURITY TEST GUARD: Refusing accidental (default) database request: ${s}`);
  }
  const expectedSegment = `/databases/${encodeURIComponent(NAMED_DB)}/`;
  if (!s.includes(expectedSegment)) {
    throw new Error(`SECURITY TEST GUARD: Request URL missing exact named database '${NAMED_DB}': ${s}`);
  }
  return s;
}

function namedDocName(relPath) {
  const clean = relPath.replace(/^\/+/, "");
  return `${NAMED_DOC_ROOT}/${clean}`;
}

function namedDocUrl(relPath, query = "") {
  const clean = relPath.replace(/^\/+/, "");
  const suffix = query ? (query.startsWith("?") ? query : `?${query}`) : "";
  return assertNamedDatabaseUrl(`${NAMED_DOC_BASE}/${clean}${suffix}`);
}

function namedCollectionUrl(colPath, query = "") {
  return namedDocUrl(colPath, query);
}

function namedActionUrl(action) {
  return assertNamedDatabaseUrl(`${NAMED_DOC_BASE}:${action}`);
}

function pastTime(offsetMs = 5000) {
  return new Date(Date.now() - offsetMs);
}

function isPlainObject(val) {
  return val !== null && typeof val === "object" && !Array.isArray(val) && !(val instanceof Date);
}

function toFsValue(val) {
  if (val === null || val === undefined) {
    return { nullValue: null };
  }
  if (typeof val === "boolean") {
    return { booleanValue: val };
  }
  if (typeof val === "number") {
    if (Number.isInteger(val)) {
      return { integerValue: String(val) };
    }
    return { doubleValue: val };
  }
  if (val instanceof Date) {
    return { timestampValue: val.toISOString() };
  }
  if (typeof val === "string") {
    return { stringValue: val };
  }
  if (Array.isArray(val)) {
    return { arrayValue: { values: val.map((item) => toFsValue(item)) } };
  }
  if (isPlainObject(val)) {
    return { mapValue: { fields: toFsFields(val) } };
  }
  throw new Error(`Unsupported Firestore value type: ${typeof val}`);
}

function setNestedField(fieldsObj, dottedPath, value) {
  const parts = dottedPath.split(".");
  let cursor = fieldsObj;
  for (let i = 0; i < parts.length - 1; i += 1) {
    const key = parts[i];
    if (!cursor[key] || !cursor[key].mapValue) {
      cursor[key] = { mapValue: { fields: {} } };
    }
    cursor = cursor[key].mapValue.fields;
  }
  cursor[parts[parts.length - 1]] = toFsValue(value);
}

function toFsFields(obj, { expandDottedKeys = false } = {}) {
  const fields = {};
  for (const [k, v] of Object.entries(obj)) {
    if (expandDottedKeys && k.includes(".")) {
      setNestedField(fields, k, v);
    } else {
      fields[k] = toFsValue(v);
    }
  }
  return fields;
}

function fromFsValue(v) {
  if (!v || typeof v !== "object") return undefined;
  if ("nullValue" in v) return null;
  if ("booleanValue" in v) return Boolean(v.booleanValue);
  if ("integerValue" in v) return Number(v.integerValue);
  if ("doubleValue" in v) return Number(v.doubleValue);
  if ("timestampValue" in v) return v.timestampValue;
  if ("stringValue" in v) return v.stringValue;
  if ("arrayValue" in v) return (v.arrayValue.values || []).map(fromFsValue);
  if ("mapValue" in v) return fromFsFields(v.mapValue.fields || {});
  return v;
}

function fromFsFields(fields = {}) {
  const out = {};
  for (const [k, v] of Object.entries(fields)) {
    out[k] = fromFsValue(v);
  }
  return out;
}

function validStoryPayload(overrides = {}) {
  return {
    title: "The Clockmaker's Lantern",
    category: "Mystery",
    language: "en",
    coverUrl: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/clockmaker_lanterne/versions/v001/cover.webp",
    manifestUrl: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/clockmaker_lanterne/versions/v001/manifest.json",
    version: 1,
    pageCount: 2,
    durationMs: 8400,
    isPublished: true,
    ratingSum: 0,
    ratingCount: 0,
    averageRating: 0.0,
    createdAt: pastTime(10000),
    updatedAt: pastTime(10000),
    ...overrides,
  };
}

function validAppConfigPayload(overrides = {}) {
  return {
    maintenanceMode: false,
    maintenanceMessage: "",
    minimumSupportedVersionCode: 1,
    updatedAt: pastTime(5000),
    ...overrides,
  };
}

function validUserPayload(overrides = {}) {
  return {
    displayName: "Alice Reader",
    email: "alice@example.com",
    photoUrl: "https://example.com/alice.png",
    preferences: {
      autoTurn: false,
      narrationVolume: 1.0,
      sfxEnabled: true,
      textScale: 1.0,
    },
    createdAt: pastTime(10000),
    updatedAt: pastTime(10000),
    ...overrides,
  };
}

function validUserPayloadWithoutPreferences(overrides = {}) {
  const payload = validUserPayload(overrides);
  delete payload.preferences;
  return payload;
}

// --- Firebase Auth Emulator Client Helpers (scoped ownership & loopback-guarded) ---

const SUITE_RUN_ID = `fs_rules_${process.pid}_${Date.now()}_${crypto.randomUUID()}`;
let authSetupQueue = Promise.resolve();
const createdTestAccounts = new Map();

function parseAuthCustomAttrs(raw) {
  if (!raw || typeof raw !== "string") return {};
  try {
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === "object" ? parsed : {};
  } catch {
    return {};
  }
}

function isSuiteOwnedAuthUser(user, record) {
  if (!user || !record) return false;
  if (user.localId !== record.uid) return false;
  if ((user.email || "") !== (record.email || "")) return false;
  if (record.displayName && user.displayName !== record.displayName) return false;
  if (typeof user.createdAt !== "string" || user.createdAt.length === 0) return false;
  if (user.createdAt !== record.createdAt) return false;
  const attrs = parseAuthCustomAttrs(user.customAttributes);
  return attrs.__smTestRunId === record.runId;
}

function verifyRollbackAuthOwnership(user, { uid, email, password, attemptDisplayName, runId }) {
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
    const attrs = parseAuthCustomAttrs(user.customAttributes);
    if (attrs.__smTestRunId !== runId) {
      return { owned: false, reason: "customAttributes.__smTestRunId mismatch" };
    }
  }
  return { owned: true };
}

async function rollbackFailedAuthSetup({ uid, email, password, attemptDisplayName, setupErr, fetchImpl = fetch }) {
  const setupMsg = setupErr instanceof Error ? setupErr.message : String(setupErr);
  let lookup;
  try {
    lookup = await authEmulatorAdminCall("accounts:lookup", { localId: [uid] }, { fetchImpl });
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

  const ownership = verifyRollbackAuthOwnership(users[0], {
    uid,
    email,
    password,
    attemptDisplayName,
    runId: SUITE_RUN_ID,
  });
  if (!ownership.owned) {
    throw new Error(
      `AUTH ROLLBACK GUARD: Preserved unowned/orphaned Auth account uid='${uid}' without deletion (${ownership.reason}); original setup error: ${setupMsg}`,
      { cause: setupErr }
    );
  }

  try {
    await authEmulatorAdminCall("accounts:delete", { localId: uid }, { allowNotFound: true, fetchImpl });
  } catch (deleteErr) {
    const deleteMsg = deleteErr instanceof Error ? deleteErr.message : String(deleteErr);
    throw new Error(
      `AUTH ROLLBACK GUARD: Verified ownership of uid='${uid}' during rollback cleanup, but accounts:delete failed (${deleteMsg}); orphaned account remains; original setup error: ${setupMsg}`,
      { cause: setupErr }
    );
  }
  throw setupErr;
}

async function authEmulatorAdminCall(
  endpoint,
  body,
  { allowNotFound = false, targetOrigin = AUTH_EMULATOR_ORIGIN, fetchImpl = fetch } = {}
) {
  const rawUrl = `${targetOrigin}/identitytoolkit.googleapis.com/v1/projects/${PROJECT_ID}/${endpoint}`;
  const url = assertLoopbackHttpUrl(rawUrl, {
    expectedOrigin: AUTH_EMULATOR_ORIGIN,
    label: "Auth Emulator admin call",
  });
  const res = await emulatorFetch(
    url,
    {
      method: "POST",
      headers: {
        "Authorization": "Bearer owner",
        "Content-Type": "application/json",
      },
      body: JSON.stringify(body),
    },
    { fetchImpl, label: `Auth Emulator admin '${endpoint}'` }
  );
  const text = await res.text();
  let parsed = {};
  try {
    parsed = text ? JSON.parse(text) : {};
  } catch {
    parsed = { raw: text };
  }
  if (!res.ok) {
    const msg = parsed?.error?.message || "";
    if (allowNotFound && (msg.includes("USER_NOT_FOUND") || msg.includes("EMAIL_NOT_FOUND"))) {
      return parsed;
    }
    throw new Error(`Auth Emulator admin call '${endpoint}' failed (${res.status}): ${text}`);
  }
  return parsed;
}

async function cleanupTrackedAuthAccounts() {
  const entries = [...createdTestAccounts.entries()];
  const failures = [];
  for (const [uid, record] of entries) {
    try {
      const lookup = await authEmulatorAdminCall("accounts:lookup", { localId: [uid] });
      const users = lookup.users || [];
      if (users.length === 0) {
        createdTestAccounts.delete(uid);
        continue;
      }
      const liveUser = users[0];
      if (!isSuiteOwnedAuthUser(liveUser, record)) {
        createdTestAccounts.delete(uid);
        failures.push(
          `AUTH TEST GUARD: Refusing cleanup deletion of uid='${uid}' — live Auth Emulator identity/createdAt/ownership marker no longer matches suite run '${record.runId}'.`
        );
        continue;
      }
      await authEmulatorAdminCall("accounts:delete", { localId: uid }, { allowNotFound: true });
      createdTestAccounts.delete(uid);
    } catch (err) {
      failures.push(`${uid}: ${err instanceof Error ? err.message : String(err)}`);
    }
  }
  if (failures.length > 0) {
    throw new Error(`Failed to clean up tracked Auth Emulator accounts: ${failures.join("; ")}`);
  }
}

async function mintAuthEmulatorIdToken({ uid, email, emailVerified = true, customClaims = null, fetchImpl = fetch }) {
  const run = async () => {
    if (customClaims && Object.prototype.hasOwnProperty.call(customClaims, "__smTestRunId")) {
      throw new Error("customClaims cannot override reserved __smTestRunId ownership marker.");
    }

    const byUid = await authEmulatorAdminCall("accounts:lookup", { localId: [uid] }, { fetchImpl });
    for (const existingUser of byUid.users || []) {
      const tracked = createdTestAccounts.get(existingUser.localId);
      if (!isSuiteOwnedAuthUser(existingUser, tracked)) {
        throw new Error(
          `AUTH TEST GUARD: Refusing to delete or overwrite pre-existing Auth Emulator account uid='${existingUser.localId}' not owned by this test suite.`
        );
      }
      await authEmulatorAdminCall("accounts:delete", { localId: existingUser.localId }, { fetchImpl });
      createdTestAccounts.delete(existingUser.localId);
    }

    if (email) {
      const byEmail = await authEmulatorAdminCall("accounts:lookup", { email: [email] }, { fetchImpl });
      for (const existingUser of byEmail.users || []) {
        const tracked = createdTestAccounts.get(existingUser.localId);
        if (!isSuiteOwnedAuthUser(existingUser, tracked)) {
          throw new Error(
            `AUTH TEST GUARD: Refusing to delete pre-existing Auth Emulator account uid='${existingUser.localId}' holding email '${email}' not owned by this test suite.`
          );
        }
        await authEmulatorAdminCall("accounts:delete", { localId: existingUser.localId }, { fetchImpl });
        createdTestAccounts.delete(existingUser.localId);
      }
    }

    const attemptNonce = `${SUITE_RUN_ID}:${crypto.randomUUID()}`;
    const attemptDisplayName = `__sm_attempt:${attemptNonce}`;
    const password = `EmulatorPass!_${attemptNonce}_${uid}`;
    let createdInEmulator = false;
    try {
      const createRes = await authEmulatorAdminCall(
        "accounts",
        {
          localId: uid,
          email,
          password,
          displayName: attemptDisplayName,
          emailVerified,
        },
        { fetchImpl }
      );
      if (createRes?.localId !== uid) {
        throw new Error(`Auth Emulator 'accounts' returned unexpected localId '${createRes?.localId}' for '${uid}'.`);
      }
      createdInEmulator = true;

      const mergedClaims = {
        ...(customClaims || {}),
        __smTestRunId: SUITE_RUN_ID,
      };
      await authEmulatorAdminCall(
        "accounts:update",
        {
          localId: uid,
          customAttributes: JSON.stringify(mergedClaims),
        },
        { fetchImpl }
      );

      const verifyLookup = await authEmulatorAdminCall("accounts:lookup", { localId: [uid] }, { fetchImpl });
      const liveCreated = (verifyLookup.users || [])[0];
      assert.ok(liveCreated && liveCreated.localId === uid, `Auth Emulator failed to return created account '${uid}'`);
      assert.ok(typeof liveCreated.createdAt === "string" && liveCreated.createdAt.length > 0, "Expected createdAt on Auth Emulator account");
      assert.equal(liveCreated.displayName, attemptDisplayName);
      assert.equal(parseAuthCustomAttrs(liveCreated.customAttributes).__smTestRunId, SUITE_RUN_ID);

      createdTestAccounts.set(uid, {
        uid,
        email: liveCreated.email || email || "",
        displayName: liveCreated.displayName,
        createdAt: liveCreated.createdAt,
        runId: SUITE_RUN_ID,
      });
    } catch (setupErr) {
      if (createdInEmulator) {
        await rollbackFailedAuthSetup({
          uid,
          email,
          password,
          attemptDisplayName,
          setupErr,
          fetchImpl,
        });
      }
      throw setupErr;
    }

    const signInUrl = assertLoopbackHttpUrl(
      `${AUTH_EMULATOR_ORIGIN}/identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=fake-emulator-api-key`,
      { expectedOrigin: AUTH_EMULATOR_ORIGIN, label: "Auth Emulator signIn" }
    );
    const signInRes = await emulatorFetch(
      signInUrl,
      {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          email,
          password,
          returnSecureToken: true,
        }),
      },
      { fetchImpl, label: "Auth Emulator signInWithPassword" }
    );
    const signInJson = await signInRes.json();
    assert.equal(
      signInRes.status,
      200,
      `Auth Emulator signInWithPassword failed for ${uid}: ${JSON.stringify(signInJson)}`
    );
    assert.ok(signInJson.idToken, "Expected Firebase Auth Emulator ID token");

    const parts = signInJson.idToken.split(".");
    assert.equal(parts.length, 3, "Expected valid JWT structure from Firebase Auth Emulator");
    const claims = JSON.parse(Buffer.from(parts[1], "base64url").toString("utf8"));
    assert.equal(claims.iss, `https://securetoken.google.com/${PROJECT_ID}`);
    assert.equal(claims.aud, PROJECT_ID);
    assert.equal(claims.user_id, uid);
    assert.equal(claims.sub, uid);
    assert.equal(claims.email, email);
    assert.equal(Boolean(claims.email_verified), Boolean(emailVerified));
    if (customClaims) {
      for (const [k, v] of Object.entries(customClaims)) {
        assert.equal(claims[k], v);
      }
    }
    return signInJson.idToken;
  };

  const next = authSetupQueue.then(run, run);
  authSetupQueue = next.catch(() => {});
  return next;
}

// --- Named Database Privileged Setup & Cleanup (strictly separated from assertions) ---

async function clearNamedDbOnly({ targetBase = NAMED_EMULATOR_DOC_BASE, fetchImpl = fetch } = {}) {
  const url = assertNamedDatabaseUrl(targetBase);
  const res = await emulatorFetch(url, { method: "DELETE" }, { fetchImpl, label: "Firestore Emulator clear" });
  assert.equal(res.status, 200, `Named DB clear failed on '${NAMED_DB}': ${res.status}`);
}

async function seedNamedDocPrivileged(docRelPath, data, { fetchImpl = fetch } = {}) {
  const url = namedDocUrl(docRelPath);
  const res = await emulatorFetch(
    url,
    {
      method: "PATCH",
      headers: {
        "Authorization": "Bearer owner",
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ fields: toFsFields(data) }),
    },
    { fetchImpl, label: "Firestore Emulator privileged seed" }
  );
  const bodyText = await res.text();
  assert.equal(res.status, 200, `Privileged seed failed for ${docRelPath}: ${res.status} ${bodyText}`);
  return JSON.parse(bodyText);
}

async function seedAdminDoc(uid = AUTHORIZED_ADMIN_UID, email = AUTHORIZED_ADMIN_EMAIL) {
  await seedNamedDocPrivileged(`admins/${uid}`, {
    email,
    createdAt: pastTime(60000),
  });
}

async function seedAdminAndStory(storyId = "clockmaker_lanterne", published = true) {
  await seedAdminDoc(AUTHORIZED_ADMIN_UID, AUTHORIZED_ADMIN_EMAIL);
  await seedNamedDocPrivileged(`stories/${storyId}`, validStoryPayload({ isPublished: published }));
}

// --- REST Client for Real Security Rules Evaluation (Unauthenticated or Auth Emulator Token) ---

async function restFetch(url, { method = "GET", idToken = null, body = undefined, fetchImpl = fetch } = {}) {
  const validatedUrl = assertNamedDatabaseUrl(url);
  const headers = {};
  if (idToken !== null && idToken !== undefined) {
    assert.notEqual(idToken, "owner", "Authorization assertions must NEVER use owner bypass token");
    headers["Authorization"] = `Bearer ${idToken}`;
  }
  if (body !== undefined) {
    headers["Content-Type"] = "application/json";
  }
  const res = await emulatorFetch(
    validatedUrl,
    {
      method,
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
    },
    { fetchImpl, label: "Firestore Emulator REST call" }
  );
  const text = await res.text();
  let json = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    json = { raw: text };
  }
  return { status: res.status, ok: res.ok, json, text };
}

function createNamedDbClient(idToken = null) {
  return {
    getDoc(relPath) {
      return restFetch(namedDocUrl(relPath), { method: "GET", idToken });
    },
    listDocs(colPath, pageSize = 100) {
      return restFetch(namedCollectionUrl(colPath, `pageSize=${pageSize}`), { method: "GET", idToken });
    },
    setDoc(relPath, data) {
      return restFetch(namedDocUrl(relPath), {
        method: "PATCH",
        idToken,
        body: { fields: toFsFields(data) },
      });
    },
    updateDoc(relPath, data, maskPaths = null) {
      const paths = maskPaths || Object.keys(data);
      const params = new URLSearchParams();
      params.append("currentDocument.exists", "true");
      for (const p of paths) {
        params.append("updateMask.fieldPaths", p);
      }
      return restFetch(namedDocUrl(relPath, params.toString()), {
        method: "PATCH",
        idToken,
        body: { fields: toFsFields(data, { expandDottedKeys: true }) },
      });
    },
    deleteDoc(relPath) {
      return restFetch(namedDocUrl(relPath), { method: "DELETE", idToken });
    },
    runQuery(structuredQuery) {
      return restFetch(namedActionUrl("runQuery"), {
        method: "POST",
        idToken,
        body: { structuredQuery },
      });
    },
    commitWrites(writes, transaction = undefined) {
      const payload = transaction ? { transaction, writes } : { writes };
      return restFetch(namedActionUrl("commit"), {
        method: "POST",
        idToken,
        body: payload,
      });
    },
    beginTransaction() {
      return restFetch(namedActionUrl("beginTransaction"), {
        method: "POST",
        idToken,
        body: { options: { readWrite: {} } },
      });
    },
    batchGet(relPaths, transaction) {
      return restFetch(namedActionUrl("batchGet"), {
        method: "POST",
        idToken,
        body: {
          transaction,
          documents: relPaths.map(namedDocName),
        },
      });
    },
  };
}

function assertRestSucceeds(resp, label = "operation") {
  assert.equal(
    resp.status,
    200,
    `Expected HTTP 200 for ${label} on named DB '${NAMED_DB}', got ${resp.status}: ${resp.text}`
  );
  return resp.json;
}

function assertRestDenied(resp, label = "operation") {
  assert.equal(
    resp.status,
    403,
    `Expected HTTP 403 PERMISSION_DENIED for ${label} on named DB '${NAMED_DB}', got ${resp.status}: ${resp.text}`
  );
  return resp.json;
}

async function verifyFirebaseJsonNamedDbConfig() {
  const firebaseConfig = JSON.parse(fs.readFileSync("./firebase.json", "utf8"));
  assert.ok(
    Array.isArray(firebaseConfig.firestore),
    "firebase.json must declare firestore array with explicit named database rules"
  );
  const dbRuleMapping = firebaseConfig.firestore.find((entry) => entry && entry.database === NAMED_DB);
  assert.ok(
    dbRuleMapping,
    `firebase.json must explicitly map database '${NAMED_DB}' to firestore.rules`
  );
  assert.equal(
    dbRuleMapping.rules,
    "firestore.rules",
    `firebase.json must bind '${NAMED_DB}' to 'firestore.rules'`
  );
  assert.ok(fs.existsSync("./firestore.rules"), "firestore.rules must exist");
  assert.ok(
    firebaseConfig.emulators?.auth,
    "firebase.json must configure the local Auth Emulator for emulator ID token tests"
  );
}

before(async () => {
  await verifyFirebaseJsonNamedDbConfig();
  await clearNamedDbOnly();
});

afterEach(async () => {
  await cleanupTrackedAuthAccounts();
});

after(async () => {
  try {
    await clearNamedDbOnly();
  } finally {
    await cleanupTrackedAuthAccounts();
  }
});

beforeEach(async () => {
  await cleanupTrackedAuthAccounts();
  await clearNamedDbOnly();
});

test("Negative control: named DB loads firestore.rules explicitly and rejects (default)/other-DB/non-loopback URLs without network dispatch", async () => {
  let dispatchedUrls = [];
  const spyFetch = async (url) => {
    dispatchedUrls.push(String(url));
    throw new Error(`Unexpected network call for ${url}`);
  };

  // 1. Assert named-DB URL guard rejects (default), %28default%29, and mismatched database IDs
  const rejectedDbUrls = [
    `${FIRESTORE_EMULATOR_ORIGIN}/v1/projects/${PROJECT_ID}/databases/(default)/documents/stories`,
    `${FIRESTORE_EMULATOR_ORIGIN}/v1/projects/${PROJECT_ID}/databases/%28default%29/documents/stories`,
    `${FIRESTORE_EMULATOR_ORIGIN}/emulator/v1/projects/${PROJECT_ID}/databases/(default)/documents`,
    `${FIRESTORE_EMULATOR_ORIGIN}/v1/projects/${PROJECT_ID}/databases/other-db/documents/stories`,
  ];
  for (const badUrl of rejectedDbUrls) {
    assert.throws(() => assertNamedDatabaseUrl(badUrl), /SECURITY TEST GUARD/);
    await assert.rejects(() => restFetch(badUrl, { fetchImpl: spyFetch }), /SECURITY TEST GUARD/);
    await assert.rejects(() => clearNamedDbOnly({ targetBase: badUrl, fetchImpl: spyFetch }), /SECURITY TEST GUARD/);
  }
  assert.equal(dispatchedUrls.length, 0, "Rejected URLs must never dispatch HTTP requests");

  // 2. Assert every privileged setup/cleanup helper invokes named-DB URL validation cleanly
  const validEmulatorClearUrl = `${FIRESTORE_EMULATOR_ORIGIN}/emulator/v1/projects/${PROJECT_ID}/databases/${encodeURIComponent(NAMED_DB)}/documents`;
  assert.equal(assertNamedDatabaseUrl(validEmulatorClearUrl), validEmulatorClearUrl);

  // 3. Verify configured rules are actively loaded on NAMED_DB (an implicitly created open-rules DB would NOT deny with 403)
  await seedAdminAndStory("clockmaker_lanterne", true);
  const unauthClient = createNamedDbClient(null);
  assertRestDenied(await unauthClient.getDoc("stories/clockmaker_lanterne"), "unauth preflight read on NAMED_DB");
  assertRestDenied(
    await unauthClient.setDoc("stories/open_rules_probe", validStoryPayload()),
    "unauth preflight write on NAMED_DB"
  );

  // 4. Verify clearNamedDbOnly() clears seeded named DB documents cleanly with zero (default) requests
  await clearNamedDbOnly();
  const adminToken = await mintAuthEmulatorIdToken({
    uid: AUTHORIZED_ADMIN_UID,
    email: AUTHORIZED_ADMIN_EMAIL,
    emailVerified: true,
  });
  const adminClient = createNamedDbClient(adminToken);
  const namedAfterClear = await adminClient.getDoc("stories/clockmaker_lanterne");
  assert.equal(namedAfterClear.status, 404, "clearNamedDbOnly() must clear documents on NAMED_DB");
});

test("Unauthenticated users cannot read or write catalog, config, admins, or user documents on named DB", async () => {
  await seedAdminAndStory();
  const unauth = createNamedDbClient(null);

  assertRestDenied(
    await unauth.runQuery({
      from: [{ collectionId: "stories" }],
      where: {
        fieldFilter: {
          field: { fieldPath: "isPublished" },
          op: "EQUAL",
          value: { booleanValue: true },
        },
      },
    }),
    "unauth published stories query"
  );
  assertRestDenied(await unauth.getDoc("stories/clockmaker_lanterne"), "unauth story get");
  assertRestDenied(await unauth.setDoc("stories/new_story", validStoryPayload()), "unauth story write");
  assertRestDenied(await unauth.getDoc("app_config/global"), "unauth app_config get");
  assertRestDenied(await unauth.getDoc(`admins/${AUTHORIZED_ADMIN_UID}`), "unauth admins get");
  assertRestDenied(await unauth.getDoc(`users/${ALICE_UID}`), "unauth users get");
});

test("Signed-in reader can list published stories via aligned query, but cannot read unpublished, incomplete, or unfiltered on named DB", async () => {
  await seedAdminAndStory("clockmaker_lanterne", true);
  await seedAdminAndStory("draft_story", false);
  await seedNamedDocPrivileged("stories/incomplete_missing_flag", {
    note: "probe without isPublished",
  });

  const aliceToken = await mintAuthEmulatorIdToken({
    uid: ALICE_UID,
    email: "alice@example.com",
    emailVerified: true,
  });
  const alice = createNamedDbClient(aliceToken);

  const publishedRows = assertRestSucceeds(
    await alice.runQuery({
      from: [{ collectionId: "stories" }],
      where: {
        fieldFilter: {
          field: { fieldPath: "isPublished" },
          op: "EQUAL",
          value: { booleanValue: true },
        },
      },
    }),
    "alice published runQuery"
  ).filter((row) => row.document);
  assert.equal(publishedRows.length, 1);
  assert.ok(publishedRows[0].document.name.endsWith(`/databases/${NAMED_DB}/documents/stories/clockmaker_lanterne`));

  const pubDoc = assertRestSucceeds(
    await alice.getDoc("stories/clockmaker_lanterne"),
    "alice published getDoc"
  );
  assert.ok(pubDoc.name.endsWith(`/databases/${NAMED_DB}/documents/stories/clockmaker_lanterne`));

  // Unfiltered list/query, unpublished draft read, and missing-isPublished doc read must be denied for non-admin
  assertRestDenied(await alice.listDocs("stories"), "alice unfiltered listDocs");
  assertRestDenied(await alice.runQuery({ from: [{ collectionId: "stories" }] }), "alice unfiltered runQuery");
  assertRestDenied(await alice.getDoc("stories/draft_story"), "alice draft getDoc");
  assertRestDenied(await alice.getDoc("stories/incomplete_missing_flag"), "alice incomplete getDoc");

  // Reader cannot favorite or record progress on an unpublished or incomplete story
  assertRestDenied(
    await alice.setDoc(`users/${ALICE_UID}/favorites/draft_story`, { createdAt: pastTime(500) }),
    "alice favorite draft_story"
  );
  assertRestDenied(
    await alice.setDoc(`users/${ALICE_UID}/progress/incomplete_missing_flag`, {
      currentPage: 1,
      positionMs: 100,
      durationMs: 1000,
      completed: false,
      updatedAt: pastTime(500),
    }),
    "alice progress incomplete_missing_flag"
  );
});

test("Single authorized publisher gate: fixed UID PHA14vbeWyQHeUWPArrnNoDTBYq1 + verified dr.developer.90@gmail.com only on named DB", async () => {
  // 1. Authorized UID + verified dr.developer.90@gmail.com succeeds EVEN WITHOUT /admins/{uid} doc
  const ownerTokenNoDoc = await mintAuthEmulatorIdToken({
    uid: AUTHORIZED_ADMIN_UID,
    email: AUTHORIZED_ADMIN_EMAIL,
    emailVerified: true,
  });
  const ownerNoAllowlist = createNamedDbClient(ownerTokenNoDoc);
  assertRestSucceeds(await ownerNoAllowlist.setDoc("app_config/global", validAppConfigPayload()), "publisher app_config set without /admins doc");
  assertRestSucceeds(await ownerNoAllowlist.setDoc("stories/s0", validStoryPayload({ isPublished: false })), "publisher draft create without /admins doc");
  assertRestSucceeds(await ownerNoAllowlist.getDoc("stories/s0"), "publisher draft get without /admins doc");
  assertRestSucceeds(await ownerNoAllowlist.runQuery({ from: [{ collectionId: "stories" }] }), "publisher unfiltered list without /admins doc");
  assertRestSucceeds(await ownerNoAllowlist.deleteDoc("stories/s0"), "publisher delete without /admins doc");

  // 2. Authorized UID + dr.developer.90@gmail.com with email_verified: false MUST fail even if /admins/{uid} exists
  await seedAdminDoc(AUTHORIZED_ADMIN_UID, AUTHORIZED_ADMIN_EMAIL);
  const unverifiedOwnerToken = await mintAuthEmulatorIdToken({
    uid: AUTHORIZED_ADMIN_UID,
    email: AUTHORIZED_ADMIN_EMAIL,
    emailVerified: false,
  });
  const unverifiedOwner = createNamedDbClient(unverifiedOwnerToken);
  assertRestDenied(await unverifiedOwner.setDoc("stories/s1", validStoryPayload()), "unverified owner story set");
  assertRestDenied(await unverifiedOwner.runQuery({ from: [{ collectionId: "stories" }] }), "unverified owner stories list");
  assertRestDenied(await unverifiedOwner.getDoc(`admins/${AUTHORIZED_ADMIN_UID}`), "unverified owner admins read");

  // 3. Same verified email (dr.developer.90@gmail.com) under a DIFFERENT UID MUST fail even with /admins/{uid} + token.admin
  await seedAdminDoc(OTHER_ADMIN_UID, AUTHORIZED_ADMIN_EMAIL);
  const wrongUidRightEmailToken = await mintAuthEmulatorIdToken({
    uid: OTHER_ADMIN_UID,
    email: AUTHORIZED_ADMIN_EMAIL,
    emailVerified: true,
    customClaims: { admin: true },
  });
  const wrongUidRightEmail = createNamedDbClient(wrongUidRightEmailToken);
  assertRestDenied(await wrongUidRightEmail.setDoc("stories/s1", validStoryPayload()), "wrong UID + right email story write");
  assertRestDenied(await wrongUidRightEmail.setDoc("app_config/global", validAppConfigPayload()), "wrong UID + right email app_config write");
  assertRestDenied(await wrongUidRightEmail.runQuery({ from: [{ collectionId: "stories" }] }), "wrong UID + right email unfiltered list");
  assertRestDenied(await wrongUidRightEmail.getDoc(`admins/${OTHER_ADMIN_UID}`), "wrong UID + right email admins get");

  // 4. Right UID (PHA14vbeWyQHeUWPArrnNoDTBYq1) with a DIFFERENT verified email MUST fail
  const rightUidWrongEmailToken = await mintAuthEmulatorIdToken({
    uid: AUTHORIZED_ADMIN_UID,
    email: OTHER_ADMIN_EMAIL,
    emailVerified: true,
  });
  const rightUidWrongEmail = createNamedDbClient(rightUidWrongEmailToken);
  assertRestDenied(await rightUidWrongEmail.setDoc("stories/s1", validStoryPayload()), "right UID + wrong email story write");
  assertRestDenied(await rightUidWrongEmail.runQuery({ from: [{ collectionId: "stories" }] }), "right UID + wrong email unfiltered list");

  // 5. Ordinary authenticated user CANNOT write stories, app_config, or read/write /admins
  const aliceToken = await mintAuthEmulatorIdToken({
    uid: ALICE_UID,
    email: "alice@example.com",
    emailVerified: true,
  });
  const alice = createNamedDbClient(aliceToken);
  assertRestDenied(await alice.setDoc("stories/s1", validStoryPayload()), "alice story write");
  assertRestDenied(await alice.setDoc("app_config/global", validAppConfigPayload()), "alice app_config write");
  assertRestDenied(
    await alice.setDoc(`admins/${ALICE_UID}`, { email: AUTHORIZED_ADMIN_EMAIL, createdAt: pastTime() }),
    "alice admins create"
  );
  assertRestDenied(await alice.getDoc(`admins/${ALICE_UID}`), "alice own admins read");
  assertRestDenied(await alice.getDoc(`admins/${AUTHORIZED_ADMIN_UID}`), "alice publisher admins read");
  assertRestDenied(await alice.runQuery({ from: [{ collectionId: "admins" }] }), "alice admins list");

  // 6. Authorized publisher can read /admins/{ownUid}, create/update/delete stories, but CANNOT list/write/delete /admins
  const adminToken = await mintAuthEmulatorIdToken({
    uid: AUTHORIZED_ADMIN_UID,
    email: AUTHORIZED_ADMIN_EMAIL,
    emailVerified: true,
  });
  const admin = createNamedDbClient(adminToken);
  assertRestSucceeds(await admin.getDoc(`admins/${AUTHORIZED_ADMIN_UID}`), "admin own /admins read");
  assertRestDenied(await admin.runQuery({ from: [{ collectionId: "admins" }] }), "admin /admins list denied");
  assertRestDenied(
    await admin.setDoc(`admins/${AUTHORIZED_ADMIN_UID}`, { email: AUTHORIZED_ADMIN_EMAIL }),
    "admin /admins write denied"
  );
  assertRestSucceeds(await admin.setDoc("app_config/global", validAppConfigPayload()), "admin app_config set");
  assertRestSucceeds(await admin.setDoc("stories/s1", validStoryPayload()), "admin story create");

  // Admin can update v2 metadata while preserving createdAt and aggregates
  assertRestSucceeds(
    await admin.updateDoc("stories/s1", {
      version: 2,
      manifestUrl: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/versions/v002/manifest.json",
      updatedAt: pastTime(1000),
    }),
    "admin v2 metadata update"
  );

  // Admin cannot alter rating aggregates or overwrite createdAt directly
  assertRestDenied(
    await admin.updateDoc("stories/s1", {
      ratingCount: 5,
      ratingSum: 50,
      averageRating: 10.0,
      updatedAt: pastTime(500),
    }),
    "admin direct rating aggregate tamper"
  );
  assertRestDenied(
    await admin.updateDoc("stories/s1", {
      createdAt: pastTime(500),
      updatedAt: pastTime(400),
    }),
    "admin createdAt overwrite"
  );

  // Ordinary user cannot delete story; verified authorized admin can
  assertRestDenied(await alice.deleteDoc("stories/s1"), "alice delete story denied");
  assertRestSucceeds(await admin.deleteDoc("stories/s1"), "admin delete story");
  // Even admin cannot delete /admins/{uid} from client SDK/REST
  assertRestDenied(await admin.deleteDoc(`admins/${AUTHORIZED_ADMIN_UID}`), "admin delete /admins denied");
});

test("User profile, favorites, and reading progress enforce strict owner isolation and schema bounds on named DB", async () => {
  await seedAdminAndStory("clockmaker_lanterne", true);

  const aliceToken = await mintAuthEmulatorIdToken({
    uid: ALICE_UID,
    email: "alice@example.com",
    emailVerified: true,
  });
  const bobToken = await mintAuthEmulatorIdToken({
    uid: BOB_UID,
    email: "bob@example.com",
    emailVerified: true,
  });
  const alice = createNamedDbClient(aliceToken);
  const bob = createNamedDbClient(bobToken);

  // Reject ghost fields (e.g. isAdmin flag) and future timestamps
  assertRestDenied(
    await alice.setDoc(`users/${ALICE_UID}`, validUserPayload({ isAdmin: true })),
    "user ghost field isAdmin rejected"
  );
  assertRestDenied(
    await alice.setDoc(`users/${ALICE_UID}`, validUserPayload({ createdAt: new Date(Date.now() + 60000) })),
    "user future createdAt rejected"
  );
  // Reject invalid preferences when explicitly provided
  assertRestDenied(
    await bob.setDoc(
      `users/${BOB_UID}`,
      validUserPayload({
        displayName: "Bob Reader",
        email: "bob@example.com",
        preferences: { autoTurn: false, narrationVolume: 1.0, sfxEnabled: true, textScale: 5.0 },
      })
    ),
    "user invalid preferences.textScale rejected"
  );

  // Bob can create and update a profile WITHOUT preferences (deferred Phase 6 schema)
  assertRestSucceeds(
    await bob.setDoc(
      `users/${BOB_UID}`,
      validUserPayloadWithoutPreferences({ displayName: "Bob Reader", email: "bob@example.com" })
    ),
    "bob profile create without preferences"
  );
  assertRestSucceeds(
    await bob.updateDoc(`users/${BOB_UID}`, {
      displayName: "Bob Updated",
      updatedAt: pastTime(300),
    }),
    "bob profile update without preferences"
  );

  // Alice can also create an existing-format profile WITH valid preferences
  assertRestSucceeds(
    await alice.setDoc(`users/${ALICE_UID}`, validUserPayload()),
    "alice valid profile create"
  );

  // Partial update on Alice's profile succeeds & preserves existing preferences; createdAt mutation fails
  assertRestSucceeds(
    await alice.updateDoc(
      `users/${ALICE_UID}`,
      {
        "preferences.autoTurn": true,
        updatedAt: pastTime(500),
      },
      ["preferences.autoTurn", "updatedAt"]
    ),
    "alice partial preferences update"
  );
  assertRestSucceeds(
    await alice.updateDoc(`users/${ALICE_UID}`, {
      displayName: "Alice Renamed",
      updatedAt: pastTime(400),
    }),
    "alice unrelated displayName update preserves preferences"
  );
  const aliceAfterRename = fromFsFields(
    assertRestSucceeds(await alice.getDoc(`users/${ALICE_UID}`), "alice profile read after rename").fields
  );
  assert.equal(aliceAfterRename.preferences.autoTurn, true);

  // Full document overwrite attempting to strip existing preferences must be denied
  assertRestDenied(
    await alice.setDoc(`users/${ALICE_UID}`, validUserPayloadWithoutPreferences()),
    "alice overwrite stripping existing preferences denied"
  );
  assertRestDenied(
    await alice.updateDoc(`users/${ALICE_UID}`, {
      createdAt: pastTime(200),
      updatedAt: pastTime(100),
    }),
    "alice createdAt mutation denied"
  );

  // Bob cannot read or modify Alice's profile
  assertRestDenied(await bob.getDoc(`users/${ALICE_UID}`), "bob cross-user profile read");
  assertRestDenied(
    await bob.updateDoc(`users/${ALICE_UID}`, { displayName: "Hijack", updatedAt: pastTime() }),
    "bob cross-user profile update"
  );

  // Favorites: Alice can add/list/remove favorite for existing published story; Bob cannot
  assertRestSucceeds(
    await alice.setDoc(`users/${ALICE_UID}/favorites/clockmaker_lanterne`, {
      createdAt: pastTime(500),
    }),
    "alice favorite create"
  );
  assertRestSucceeds(await alice.listDocs(`users/${ALICE_UID}/favorites`), "alice favorite list");
  assertRestDenied(await bob.listDocs(`users/${ALICE_UID}/favorites`), "bob cross-user favorite list");
  assertRestDenied(
    await bob.deleteDoc(`users/${ALICE_UID}/favorites/clockmaker_lanterne`),
    "bob cross-user favorite delete"
  );
  assertRestSucceeds(
    await alice.deleteDoc(`users/${ALICE_UID}/favorites/clockmaker_lanterne`),
    "alice favorite delete"
  );

  // Progress: valid create & update succeed against story pageCount=2 & durationMs=8400
  assertRestSucceeds(
    await alice.setDoc(`users/${ALICE_UID}/progress/clockmaker_lanterne`, {
      currentPage: 1,
      positionMs: 1200,
      durationMs: 8400,
      completed: false,
      updatedAt: pastTime(500),
    }),
    "alice progress create"
  );
  assertRestDenied(
    await alice.updateDoc(`users/${ALICE_UID}/progress/clockmaker_lanterne`, {
      positionMs: 99999,
      updatedAt: pastTime(200),
    }),
    "alice progress out-of-bounds position rejected"
  );
  // Reject currentPage > story.pageCount, wrong durationMs, and inconsistent completed=true
  assertRestDenied(
    await alice.updateDoc(`users/${ALICE_UID}/progress/clockmaker_lanterne`, {
      currentPage: 3,
      updatedAt: pastTime(200),
    }),
    "alice progress currentPage > story.pageCount update rejected"
  );
  assertRestDenied(
    await alice.updateDoc(`users/${ALICE_UID}/progress/clockmaker_lanterne`, {
      durationMs: 4200,
      updatedAt: pastTime(200),
    }),
    "alice progress durationMs != story.durationMs update rejected"
  );
  assertRestDenied(
    await alice.updateDoc(`users/${ALICE_UID}/progress/clockmaker_lanterne`, {
      completed: true,
      currentPage: 1,
      positionMs: 1200,
      updatedAt: pastTime(200),
    }),
    "alice progress inconsistent completed=true update rejected"
  );
  assertRestDenied(
    await bob.setDoc(`users/${BOB_UID}/progress/clockmaker_lanterne`, {
      currentPage: 5,
      positionMs: 1000,
      durationMs: 8400,
      completed: false,
      updatedAt: pastTime(300),
    }),
    "bob progress currentPage > story.pageCount create rejected"
  );
  assertRestDenied(
    await bob.setDoc(`users/${BOB_UID}/progress/clockmaker_lanterne`, {
      currentPage: 1,
      positionMs: 1000,
      durationMs: 9999,
      completed: false,
      updatedAt: pastTime(300),
    }),
    "bob progress durationMs != story.durationMs create rejected"
  );
  assertRestSucceeds(
    await alice.updateDoc(`users/${ALICE_UID}/progress/clockmaker_lanterne`, {
      currentPage: 2,
      positionMs: 8400,
      completed: true,
      updatedAt: pastTime(150),
    }),
    "alice progress valid completed=true update"
  );
  // Creating new progress on unpublished story is denied, while existing progress remains readable after unpublish
  await seedNamedDocPrivileged("stories/unpublished_story", validStoryPayload({ isPublished: false }));
  assertRestDenied(
    await alice.setDoc(`users/${ALICE_UID}/progress/unpublished_story`, {
      currentPage: 1,
      positionMs: 100,
      durationMs: 8400,
      completed: false,
      updatedAt: pastTime(200),
    }),
    "alice progress create on unpublished story denied"
  );
  await seedNamedDocPrivileged("stories/clockmaker_lanterne", validStoryPayload({ isPublished: false }));
  assertRestSucceeds(
    await alice.getDoc(`users/${ALICE_UID}/progress/clockmaker_lanterne`),
    "alice existing progress readable after story unpublished"
  );
  assertRestDenied(
    await bob.getDoc(`users/${ALICE_UID}/progress/clockmaker_lanterne`),
    "bob cross-user progress read"
  );
});

test("Ratings: atomic create/update/multi-user aggregate/delete succeed; forged aggregates fail on named DB", async () => {
  await seedAdminAndStory("clockmaker_lanterne", true);

  const aliceToken = await mintAuthEmulatorIdToken({
    uid: ALICE_UID,
    email: "alice@example.com",
    emailVerified: true,
  });
  const bobToken = await mintAuthEmulatorIdToken({
    uid: BOB_UID,
    email: "bob@example.com",
    emailVerified: true,
  });
  const alice = createNamedDbClient(aliceToken);
  const bob = createNamedDbClient(bobToken);

  const storyName = namedDocName("stories/clockmaker_lanterne");
  const aliceRatingRel = `users/${ALICE_UID}/ratings/clockmaker_lanterne`;
  const bobRatingRel = `users/${BOB_UID}/ratings/clockmaker_lanterne`;

  function buildRatingSetWrite(ratingRel, rating, timeObj) {
    return {
      update: {
        name: namedDocName(ratingRel),
        fields: toFsFields({ rating, updatedAt: timeObj }),
      },
    };
  }

  function buildStoryAggregateWrite(ratingCount, ratingSum, averageRating) {
    return {
      update: {
        name: storyName,
        fields: toFsFields({ ratingCount, ratingSum, averageRating }),
      },
      updateMask: { fieldPaths: ["ratingCount", "ratingSum", "averageRating"] },
    };
  }

  // Out-of-range rating (11) must fail
  assertRestDenied(
    await alice.commitWrites([
      buildRatingSetWrite(aliceRatingRel, 11, pastTime(500)),
      buildStoryAggregateWrite(1, 11, 11.0),
    ]),
    "out-of-range rating batch"
  );

  // Writing private rating alone without updating aggregate must fail
  assertRestDenied(
    await alice.setDoc(aliceRatingRel, { rating: 8, updatedAt: pastTime(500) }),
    "unpaired private rating write"
  );

  // Forging story aggregate alone without private rating must fail
  assertRestDenied(
    await alice.updateDoc("stories/clockmaker_lanterne", {
      ratingCount: 1,
      ratingSum: 8,
      averageRating: 8.0,
    }),
    "forged story aggregate alone"
  );

  // Alice creates rating 8/10
  assertRestSucceeds(
    await alice.commitWrites([
      buildRatingSetWrite(aliceRatingRel, 8, pastTime(500)),
      buildStoryAggregateWrite(1, 8, 8.0),
    ]),
    "alice create rating 8/10"
  );

  // Bob creates rating 6/10 subsequently -> count=2, sum=14, avg=7.0
  assertRestSucceeds(
    await bob.commitWrites([
      buildRatingSetWrite(bobRatingRel, 6, pastTime(400)),
      buildStoryAggregateWrite(2, 14, 7.0),
    ]),
    "bob create rating 6/10"
  );

  // Bob cannot read or delete Alice's private rating
  assertRestDenied(await bob.getDoc(aliceRatingRel), "bob read alice rating denied");
  assertRestDenied(await bob.deleteDoc(aliceRatingRel), "bob delete alice rating denied");

  // Alice updates rating 8 -> 10 -> count=2, sum=16, avg=8.0
  assertRestSucceeds(
    await alice.commitWrites([
      buildRatingSetWrite(aliceRatingRel, 10, pastTime(300)),
      buildStoryAggregateWrite(2, 16, 8.0),
    ]),
    "alice update rating 8 -> 10"
  );

  // Alice deletes her own rating -> count=1, sum=6, avg=6.0
  assertRestSucceeds(
    await alice.commitWrites([
      { delete: namedDocName(aliceRatingRel) },
      buildStoryAggregateWrite(1, 6, 6.0),
    ]),
    "alice delete rating"
  );

  // Bob deletes his rating -> returns to count=0, sum=0, avg=0.0
  assertRestSucceeds(
    await bob.commitWrites([
      { delete: namedDocName(bobRatingRel) },
      buildStoryAggregateWrite(0, 0, 0.0),
    ]),
    "bob delete rating"
  );

  const finalStorySnap = fromFsFields(
    assertRestSucceeds(await alice.getDoc("stories/clockmaker_lanterne"), "read story after rating cleanup").fields
  );
  assert.equal(finalStorySnap.ratingCount, 0);
  assert.equal(finalStorySnap.ratingSum, 0);
  assert.equal(finalStorySnap.averageRating, 0);
});

test("Ratings: true parallel concurrent writes (Promise.allSettled race protection + Promise.all contended transaction retry convergence) on named DB", async () => {
  await seedAdminAndStory("clockmaker_lanterne", true);

  const [aliceToken, bobToken, charlieToken] = await Promise.all([
    mintAuthEmulatorIdToken({ uid: ALICE_UID, email: "alice@example.com", emailVerified: true }),
    mintAuthEmulatorIdToken({ uid: BOB_UID, email: "bob@example.com", emailVerified: true }),
    mintAuthEmulatorIdToken({ uid: CHARLIE_UID, email: "charlie@example.com", emailVerified: true }),
  ]);

  const alice = createNamedDbClient(aliceToken);
  const bob = createNamedDbClient(bobToken);
  const charlie = createNamedDbClient(charlieToken);

  // Part A: Parallel unretried blind batches from 3 users (Promise.allSettled).
  // Rules must commit only 1 and reject stale-snapshot races (zero lost-update overwrite).
  const sendBlindBatch = async (client, uid, rating) => {
    const resp = await client.commitWrites([
      {
        update: {
          name: namedDocName(`users/${uid}/ratings/clockmaker_lanterne`),
          fields: toFsFields({ rating, updatedAt: pastTime(2000) }),
        },
      },
      {
        update: {
          name: namedDocName("stories/clockmaker_lanterne"),
          fields: toFsFields({
            ratingCount: 1,
            ratingSum: rating,
            averageRating: rating,
          }),
        },
        updateMask: { fieldPaths: ["ratingCount", "ratingSum", "averageRating"] },
      },
    ]);
    if (!resp.ok) {
      const err = new Error(`Batch rejected (${resp.status}): ${resp.text}`);
      err.status = resp.status;
      throw err;
    }
    return resp.json;
  };

  const blindResults = await Promise.allSettled([
    sendBlindBatch(alice, ALICE_UID, 8),
    sendBlindBatch(bob, BOB_UID, 6),
    sendBlindBatch(charlie, CHARLIE_UID, 10),
  ]);
  const fulfilledBlind = blindResults.filter((r) => r.status === "fulfilled");
  const rejectedBlind = blindResults.filter((r) => r.status === "rejected");
  assert.equal(fulfilledBlind.length, 1, "Exactly one stale blind batch should commit");
  assert.equal(rejectedBlind.length, 2, "Stale concurrent batches must be rejected by rules");

  const afterPartA = fromFsFields(
    assertRestSucceeds(await alice.getDoc("stories/clockmaker_lanterne"), "read story after blind race").fields
  );
  assert.equal(afterPartA.ratingCount, 1);

  // Reset named DB cleanly for Part B (and re-mint tokens cleanly after user wipe)
  await clearNamedDbOnly();
  await seedAdminAndStory("clockmaker_lanterne", true);

  // Part B: True parallel multi-user concurrent Firestore REST transactions via Promise.all
  // using beginTransaction + batchGet + commit with optimistic updateTime precondition retries.
  const submitRatingTxWithRetry = async (client, uid, newRating, maxAttempts = 8) => {
    for (let attempt = 1; attempt <= maxAttempts; attempt += 1) {
      const beginResp = await client.beginTransaction();
      assert.equal(beginResp.status, 200, `beginTransaction failed: ${beginResp.status} ${beginResp.text}`);
      const transaction = beginResp.json.transaction;

      const bgResp = await client.batchGet(
        ["stories/clockmaker_lanterne", `users/${uid}/ratings/clockmaker_lanterne`],
        transaction
      );
      if (!bgResp.ok) {
        if ((bgResp.status === 409 || bgResp.status === 403) && attempt < maxAttempts) {
          await new Promise((resolve) => setTimeout(resolve, 25 * attempt + Math.floor(Math.random() * 25)));
          continue;
        }
        throw new Error(`batchGet failed (${bgResp.status}): ${bgResp.text}`);
      }

      const rows = bgResp.json;
      const storyFound = rows.find((r) => r.found && r.found.name.endsWith("/stories/clockmaker_lanterne"))?.found;
      assert.ok(storyFound, "Story document must exist inside transaction");
      const ratingFound = rows.find((r) => r.found && r.found.name.includes(`/users/${uid}/ratings/`))?.found;

      const storyFields = fromFsFields(storyFound.fields);
      const curCount = storyFields.ratingCount || 0;
      const curSum = storyFields.ratingSum || 0;
      const oldRating = ratingFound ? fromFsFields(ratingFound.fields).rating : null;

      const nextCount = oldRating === null ? curCount + 1 : curCount;
      const nextSum = oldRating === null ? curSum + newRating : curSum + newRating - oldRating;
      const nextAvg = nextCount === 0 ? 0 : nextSum / nextCount;

      const commitResp = await client.commitWrites(
        [
          {
            update: {
              name: namedDocName(`users/${uid}/ratings/clockmaker_lanterne`),
              fields: toFsFields({ rating: newRating, updatedAt: pastTime(2000) }),
            },
            currentDocument: oldRating === null ? { exists: false } : { updateTime: ratingFound.updateTime },
          },
          {
            update: {
              name: namedDocName("stories/clockmaker_lanterne"),
              fields: toFsFields({
                ratingCount: nextCount,
                ratingSum: nextSum,
                averageRating: nextAvg,
              }),
            },
            updateMask: { fieldPaths: ["ratingCount", "ratingSum", "averageRating"] },
            currentDocument: { updateTime: storyFound.updateTime },
          },
        ],
        transaction
      );

      if (commitResp.ok) {
        return;
      }
      const retriable = commitResp.status === 409 || commitResp.status === 403 || commitResp.status === 400;
      if (!retriable || attempt === maxAttempts) {
        throw new Error(`Transaction commit failed for ${uid} (${commitResp.status}): ${commitResp.text}`);
      }
      await new Promise((resolve) => setTimeout(resolve, 25 * attempt + Math.floor(Math.random() * 25)));
    }
  };

  await Promise.all([
    submitRatingTxWithRetry(alice, ALICE_UID, 9),
    submitRatingTxWithRetry(bob, BOB_UID, 7),
    submitRatingTxWithRetry(charlie, CHARLIE_UID, 8),
  ]);

  const storyAfterParallel = fromFsFields(
    assertRestSucceeds(await alice.getDoc("stories/clockmaker_lanterne"), "read story after parallel tx").fields
  );
  assert.equal(storyAfterParallel.ratingCount, 3);
  assert.equal(storyAfterParallel.ratingSum, 24);
  assert.equal(storyAfterParallel.averageRating, 8);

  const [rAlice, rBob, rCharlie] = await Promise.all([
    alice.getDoc(`users/${ALICE_UID}/ratings/clockmaker_lanterne`),
    bob.getDoc(`users/${BOB_UID}/ratings/clockmaker_lanterne`),
    charlie.getDoc(`users/${CHARLIE_UID}/ratings/clockmaker_lanterne`),
  ]);
  assert.equal(fromFsFields(assertRestSucceeds(rAlice, "read alice rating").fields).rating, 9);
  assert.equal(fromFsFields(assertRestSucceeds(rBob, "read bob rating").fields).rating, 7);
  assert.equal(fromFsFields(assertRestSucceeds(rCharlie, "read charlie rating").fields).rating, 8);
});

test("Named DB REST catalog endpoints: listDocuments vs unfiltered runQuery vs published-only runQuery (Auth Emulator tokens)", async () => {
  const baseStory = (published) =>
    validStoryPayload({
      title: published ? "Published Tale" : "Draft Tale",
      coverUrl: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/c.jpg",
      manifestUrl: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/m.json",
      isPublished: published,
      createdAt: pastTime(5000),
      updatedAt: pastTime(5000),
    });

  await seedNamedDocPrivileged("stories/pub_1", baseStory(true));
  await seedNamedDocPrivileged("stories/draft_1", baseStory(false));
  await seedNamedDocPrivileged("stories/admin_rules_probe", { probe: true });

  const adminToken = await mintAuthEmulatorIdToken({
    uid: AUTHORIZED_ADMIN_UID,
    email: AUTHORIZED_ADMIN_EMAIL,
    emailVerified: true,
  });
  const readerToken = await mintAuthEmulatorIdToken({
    uid: ALICE_UID,
    email: "alice@example.com",
    emailVerified: true,
  });

  const admin = createNamedDbClient(adminToken);
  const reader = createNamedDbClient(readerToken);

  // 1. Authorized publisher: listDocuments (GET /stories?pageSize=100) returns all 3 docs
  const adminListJson = assertRestSucceeds(await admin.listDocs("stories", 100), "admin listDocuments");
  assert.equal((adminListJson.documents || []).length, 3);

  // 2. Authorized publisher: unfiltered POST :runQuery returns all 3 docs (including draft & incomplete probe)
  const adminQueryRows = assertRestSucceeds(
    await admin.runQuery({
      from: [{ collectionId: "stories" }],
      orderBy: [{ field: { fieldPath: "__name__" }, direction: "ASCENDING" }],
      limit: 100,
    }),
    "admin unfiltered runQuery"
  ).filter((x) => x.document);
  assert.equal(adminQueryRows.length, 3);

  // 3. Ordinary reader: listDocuments and unfiltered runQuery are DENIED (403)
  assertRestDenied(await reader.listDocs("stories", 100), "reader listDocuments denied");
  assertRestDenied(
    await reader.runQuery({ from: [{ collectionId: "stories" }], limit: 100 }),
    "reader unfiltered runQuery denied"
  );

  // 4. Ordinary reader: filtered isPublished == true runQuery succeeds and returns ONLY pub_1
  const readerPublishedRows = assertRestSucceeds(
    await reader.runQuery({
      from: [{ collectionId: "stories" }],
      where: {
        fieldFilter: {
          field: { fieldPath: "isPublished" },
          op: "EQUAL",
          value: { booleanValue: true },
        },
      },
      limit: 100,
    }),
    "reader published runQuery"
  ).filter((x) => x.document);
  assert.equal(readerPublishedRows.length, 1);
  assert.ok(readerPublishedRows[0].document.name.endsWith(`/databases/${NAMED_DB}/documents/stories/pub_1`));
});

test("Hardening verification: loopback emulator host validation & pre-network termination", async () => {
  // Positive loopback endpoints
  for (const good of ["127.0.0.1:8085", "localhost:9099", "[::1]:8085"]) {
    const parsed = validateEmulatorHost(good, { name: "TEST_HOST" });
    assert.equal(parsed.origin, `http://${good}`);
  }

  // Negative non-loopback, lookalike, scheme, path, and malformed endpoints
  const badHosts = [
    "",
    "   ",
    "127.0.0.1",
    "127.0.0.1:0",
    "127.0.0.1:65536",
    "127.0.0.1:08085",
    "127.0.0.2:8085",
    "0.0.0.0:8085",
    "10.0.0.1:8085",
    "192.168.1.10:8085",
    "169.254.169.254:8085",
    "8.8.8.8:8085",
    "firestore.googleapis.com:443",
    "evil.example:8085",
    "127.0.0.1.evil.com:8085",
    "localhost.localdomain:9099",
    "localhost.:9099",
    "http://127.0.0.1:8085",
    "https://127.0.0.1:8085",
    "127.0.0.1:8085/v1/projects",
    "127.0.0.1:8085?x=1",
    "user@127.0.0.1:8085",
    "::1:8085",
  ];
  for (const bad of badHosts) {
    assert.throws(() => validateEmulatorHost(bad, { name: "TEST_HOST" }), /Invalid TEST_HOST/);
  }

  // Verify Auth Emulator Bearer owner helper rejects non-loopback / mismatched origin before fetch
  let authFetchCount = 0;
  await assert.rejects(
    () => authEmulatorAdminCall("accounts:lookup", { localId: ["x"] }, {
      targetOrigin: "http://evil.example:9099",
      fetchImpl: async () => {
        authFetchCount += 1;
        return new Response("{}", { status: 200 });
      },
    }),
    /SECURITY GUARD/
  );
  await assert.rejects(
    () => authEmulatorAdminCall("accounts:lookup", { localId: ["x"] }, {
      targetOrigin: "https://127.0.0.1:9099",
      fetchImpl: async () => {
        authFetchCount += 1;
        return new Response("{}", { status: 200 });
      },
    }),
    /SECURITY GUARD/
  );
  assert.equal(authFetchCount, 0, "Auth admin calls must never issue network requests to unvalidated origins");

  // Subprocess pre-network check: start a local canary HTTP server and verify invalid emulator env terminates before connecting
  let receivedRequests = 0;
  const server = http.createServer((req, res) => {
    receivedRequests += 1;
    res.writeHead(200);
    res.end("hit");
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  try {
    const port = server.address().port;
    const invalidConfigs = [
      { FIRESTORE_EMULATOR_HOST: `http://127.0.0.1:${port}`, FIREBASE_AUTH_EMULATOR_HOST: AUTH_EMULATOR_HOST },
      { FIRESTORE_EMULATOR_HOST: `127.0.0.1.evil.test:${port}`, FIREBASE_AUTH_EMULATOR_HOST: AUTH_EMULATOR_HOST },
      { FIRESTORE_EMULATOR_HOST: FIRESTORE_EMULATOR_HOST, FIREBASE_AUTH_EMULATOR_HOST: `http://127.0.0.1:${port}` },
      { FIRESTORE_EMULATOR_HOST: FIRESTORE_EMULATOR_HOST, FIREBASE_AUTH_EMULATOR_HOST: `10.0.0.1:${port}` },
    ];
    for (const badEnv of invalidConfigs) {
      const childEnv = { ...process.env, ...badEnv };
      delete childEnv.NODE_TEST_CONTEXT;

      const runnerRes = spawnSync(process.execPath, ["scripts/run-with-emulator-env.mjs", "firestore.test.js"], {
        env: childEnv,
        encoding: "utf8",
      });
      assert.notEqual(runnerRes.status, 0, "Runner must exit non-zero on invalid emulator host");

      const directRes = spawnSync(process.execPath, ["--test", "firestore.test.js"], {
        env: childEnv,
        encoding: "utf8",
      });
      assert.notEqual(directRes.status, 0, "firestore.test.js must exit non-zero on invalid emulator host");

      const studioRes = spawnSync(process.execPath, ["--test", "studio/admin-studio.test.mjs"], {
        env: childEnv,
        encoding: "utf8",
      });
      assert.notEqual(studioRes.status, 0, "studio/admin-studio.test.mjs must exit non-zero on invalid emulator host");
    }
    assert.equal(receivedRequests, 0, "No network request may be attempted when emulator host validation fails");
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});

test("Hardening verification: Auth Emulator cleanup & partial-setup rollback are ownership-verified and fail closed", async () => {
  const foreignUid = `foreign_preexisting_${Date.now()}`;
  const foreignEmail = `foreign.${Date.now()}@example.com`;
  const suiteUid = `suite_owned_${Date.now()}`;
  const suiteEmail = `suite.${Date.now()}@example.com`;

  // Create a foreign account outside createdTestAccounts to simulate a pre-existing account in the Auth Emulator
  await authEmulatorAdminCall("accounts", {
    localId: foreignUid,
    email: foreignEmail,
    password: "ForeignPassword!1",
    emailVerified: true,
  });

  try {
    // 1. accounts succeeds + accounts:update succeeds -> normal ownership tracking + live cleanup verification (Case 2 & Case 8)
    await mintAuthEmulatorIdToken({ uid: suiteUid, email: suiteEmail, emailVerified: true });
    assert.equal(createdTestAccounts.has(suiteUid), true);
    const trackedRecord = createdTestAccounts.get(suiteUid);
    assert.ok(trackedRecord.displayName.startsWith(`__sm_attempt:${SUITE_RUN_ID}:`));
    await cleanupTrackedAuthAccounts();
    assert.equal(createdTestAccounts.has(suiteUid), false);

    const suiteAfterCleanup = await authEmulatorAdminCall("accounts:lookup", { localId: [suiteUid] });
    assert.equal((suiteAfterCleanup.users || []).length, 0, "Suite-owned account must be deleted by cleanup");

    const foreignAfterCleanup = await authEmulatorAdminCall("accounts:lookup", { localId: [foreignUid] });
    assert.equal((foreignAfterCleanup.users || []).length, 1, "Unowned Auth Emulator account must NOT be deleted");

    // 2. Foreign account with same UID or email is never deleted (Case 7)
    await assert.rejects(
      () => mintAuthEmulatorIdToken({ uid: foreignUid, email: "other@example.com", emailVerified: true }),
      /AUTH TEST GUARD: Refusing to delete or overwrite pre-existing Auth Emulator account/
    );
    const stillExistsByUid = await authEmulatorAdminCall("accounts:lookup", { localId: [foreignUid] });
    assert.equal((stillExistsByUid.users || []).length, 1);

    await assert.rejects(
      () => mintAuthEmulatorIdToken({ uid: `colliding_${Date.now()}`, email: foreignEmail, emailVerified: true }),
      /AUTH TEST GUARD: Refusing to delete pre-existing Auth Emulator account.*holding email/
    );
    const stillExistsByEmail = await authEmulatorAdminCall("accounts:lookup", { localId: [foreignUid] });
    assert.equal((stillExistsByEmail.users || []).length, 1);

    // 3. accounts fails before account exists -> 0 delete requests, account absent (Case 1)
    const preFailUid = `pre_create_fail_${Date.now()}`;
    const preFailEmail = `pre.fail.${Date.now()}@example.com`;
    let preFailDeletes = 0;
    await assert.rejects(
      () =>
        mintAuthEmulatorIdToken({
          uid: preFailUid,
          email: preFailEmail,
          fetchImpl: async (url, opts) => {
            const u = String(url);
            if (u.endsWith("/accounts")) {
              return new Response(JSON.stringify({ error: { message: "SIMULATED_CREATE_FAILURE" } }), { status: 500 });
            }
            if (u.includes("accounts:delete")) preFailDeletes += 1;
            return fetch(url, opts);
          },
        }),
      /SIMULATED_CREATE_FAILURE/
    );
    assert.equal(preFailDeletes, 0, "Failed accounts creation must dispatch 0 accounts:delete calls");
    assert.equal(createdTestAccounts.has(preFailUid), false);
    const preFailLookup = await authEmulatorAdminCall("accounts:lookup", { localId: [preFailUid] });
    assert.equal((preFailLookup.users || []).length, 0);

    // 4. accounts succeeds, accounts:update fails -> rollback runs lookup, verifies ownership proof, deletes proven account, surfaces original failure (Case 3)
    const failUid = `mid_setup_fail_${Date.now()}`;
    const failEmail = `mid.fail.${Date.now()}@example.com`;
    const rollbackOps = [];
    let sawAccountsCreate = false;
    await assert.rejects(
      () =>
        mintAuthEmulatorIdToken({
          uid: failUid,
          email: failEmail,
          fetchImpl: async (url, opts) => {
            const u = String(url);
            if (u.endsWith("/accounts")) {
              sawAccountsCreate = true;
            }
            if (sawAccountsCreate) {
              if (u.includes("accounts:lookup")) rollbackOps.push("lookup");
              if (u.includes("accounts:delete")) rollbackOps.push("delete");
            }
            if (u.includes("accounts:update")) {
              return new Response(JSON.stringify({ error: { message: "SIMULATED_UPDATE_FAILURE" } }), { status: 500 });
            }
            return fetch(url, opts);
          },
        }),
      /SIMULATED_UPDATE_FAILURE/
    );
    assert.equal(createdTestAccounts.has(failUid), false, "Failed account setup must never register UID as owned");
    assert.deepEqual(rollbackOps, ["lookup", "delete"], "Rollback must verify ownership via accounts:lookup before accounts:delete");
    const afterRollbackLookup = await authEmulatorAdminCall("accounts:lookup", { localId: [failUid] });
    assert.equal((afterRollbackLookup.users || []).length, 0, "Ownership-verified rollback account must be deleted");

    // 5. accounts succeeds, account externally replaced with same UID before rollback -> replacement survives, 0 deletes, combined error surfaces (Case 4)
    const replacedUid = `rollback_replaced_${Date.now()}`;
    const replacedEmail = `rollback.replaced.${Date.now()}@example.com`;
    let replacedDeletes = 0;
    try {
      await assert.rejects(
        () =>
          mintAuthEmulatorIdToken({
            uid: replacedUid,
            email: replacedEmail,
            fetchImpl: async (url, opts) => {
              const u = String(url);
              if (u.includes("accounts:delete")) {
                replacedDeletes += 1;
              }
              if (u.includes("accounts:update")) {
                // Simulate external deletion & replacement with same UID/email but foreign credentials before update
                await authEmulatorAdminCall("accounts:delete", { localId: replacedUid });
                await authEmulatorAdminCall("accounts", {
                  localId: replacedUid,
                  email: replacedEmail,
                  displayName: "ExternalReplacementUser",
                  password: "ForeignReplacementPass!99",
                  emailVerified: true,
                });
                return new Response(JSON.stringify({ error: { message: "SIMULATED_UPDATE_AFTER_REPLACE" } }), { status: 500 });
              }
              return fetch(url, opts);
            },
          }),
        (err) => {
          assert.match(err.message, /AUTH ROLLBACK GUARD: Preserved unowned\/orphaned Auth account/);
          assert.match(err.message, /SIMULATED_UPDATE_AFTER_REPLACE/);
          assert.match(err.cause?.message || "", /SIMULATED_UPDATE_AFTER_REPLACE/);
          return true;
        }
      );
      assert.equal(replacedDeletes, 0, "Rollback must NEVER delete an externally replaced account");
      assert.equal(createdTestAccounts.has(replacedUid), false);
      const replacedLive = await authEmulatorAdminCall("accounts:lookup", { localId: [replacedUid] });
      assert.equal((replacedLive.users || []).length, 1, "External replacement account must survive rollback");
      assert.equal(replacedLive.users[0].displayName, "ExternalReplacementUser");
    } finally {
      await authEmulatorAdminCall("accounts:delete", { localId: replacedUid }, { allowNotFound: true });
    }

    // 6. accounts succeeds, rollback accounts:lookup fails -> fail closed: 0 deletes, account survives, combined error surfaces (Case 5)
    const lookupFailUid = `rollback_lookup_fail_${Date.now()}`;
    const lookupFailEmail = `rollback.lookup.fail.${Date.now()}@example.com`;
    let lookupFailDeletes = 0;
    let createCompleted = false;
    try {
      await assert.rejects(
        () =>
          mintAuthEmulatorIdToken({
            uid: lookupFailUid,
            email: lookupFailEmail,
            fetchImpl: async (url, opts) => {
              const u = String(url);
              if (u.includes("accounts:delete")) {
                lookupFailDeletes += 1;
              }
              if (createCompleted && u.includes("accounts:lookup")) {
                return new Response(JSON.stringify({ error: { message: "SIMULATED_ROLLBACK_LOOKUP_FAIL" } }), { status: 500 });
              }
              if (u.includes("accounts:update")) {
                return new Response(JSON.stringify({ error: { message: "SIMULATED_SETUP_UPDATE_FAIL" } }), { status: 500 });
              }
              const res = await fetch(url, opts);
              if (u.endsWith("/accounts") && res.ok) {
                createCompleted = true;
              }
              return res;
            },
          }),
        (err) => {
          assert.match(err.message, /AUTH ROLLBACK GUARD: Aborted rollback deletion/);
          assert.match(err.message, /SIMULATED_ROLLBACK_LOOKUP_FAIL/);
          assert.match(err.message, /SIMULATED_SETUP_UPDATE_FAIL/);
          assert.match(err.cause?.message || "", /SIMULATED_SETUP_UPDATE_FAIL/);
          return true;
        }
      );
      assert.equal(lookupFailDeletes, 0, "Rollback must fail closed (0 deletes) when accounts:lookup fails");
      const orphanLive = await authEmulatorAdminCall("accounts:lookup", { localId: [lookupFailUid] });
      assert.equal((orphanLive.users || []).length, 1, "Account must survive fail-closed rollback when lookup fails");
    } finally {
      await authEmulatorAdminCall("accounts:delete", { localId: lookupFailUid }, { allowNotFound: true });
    }

    // 7. accounts succeeds, account deleted externally before rollback (users: []) -> 0 deletes, original error surfaces cleanly (Case 6)
    const vanishedUid = `rollback_vanished_${Date.now()}`;
    const vanishedEmail = `rollback.vanished.${Date.now()}@example.com`;
    let vanishedDeletes = 0;
    await assert.rejects(
      () =>
        mintAuthEmulatorIdToken({
          uid: vanishedUid,
          email: vanishedEmail,
          fetchImpl: async (url, opts) => {
            const u = String(url);
            if (u.includes("accounts:delete")) {
              vanishedDeletes += 1;
            }
            if (u.includes("accounts:update")) {
              await authEmulatorAdminCall("accounts:delete", { localId: vanishedUid });
              return new Response(JSON.stringify({ error: { message: "SIMULATED_UPDATE_ON_VANISHED" } }), { status: 500 });
            }
            return fetch(url, opts);
          },
        }),
      /SIMULATED_UPDATE_ON_VANISHED/
    );
    assert.equal(vanishedDeletes, 0, "Rollback must issue 0 deletes when account no longer exists on lookup");

    // 8. If a tracked account is replaced externally (different createdAt / missing ownership marker), cleanup must refuse deletion (Case 8)
    const hijackUid = `hijack_guard_${Date.now()}`;
    const hijackEmail = `hijack.${Date.now()}@example.com`;
    await mintAuthEmulatorIdToken({ uid: hijackUid, email: hijackEmail, emailVerified: true });
    assert.equal(createdTestAccounts.has(hijackUid), true);

    await authEmulatorAdminCall("accounts:delete", { localId: hijackUid });
    await authEmulatorAdminCall("accounts", {
      localId: hijackUid,
      email: hijackEmail,
      password: "ExternalReplacement!1",
      emailVerified: true,
    });
    try {
      await assert.rejects(
        () => cleanupTrackedAuthAccounts(),
        /AUTH TEST GUARD: Refusing cleanup deletion/
      );
      const replacedUser = await authEmulatorAdminCall("accounts:lookup", { localId: [hijackUid] });
      assert.equal((replacedUser.users || []).length, 1, "Externally replaced account must NOT be deleted by stale UID tracking");
    } finally {
      await authEmulatorAdminCall("accounts:delete", { localId: hijackUid }, { allowNotFound: true });
    }
  } finally {
    await authEmulatorAdminCall("accounts:delete", { localId: foreignUid }, { allowNotFound: true });
  }
});

test("Hardening verification: HTTP redirects from loopback emulator responses are rejected without following", async () => {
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
    const redirectFirestoreUrl = `${FIRESTORE_EMULATOR_ORIGIN}/v1/projects/${PROJECT_ID}/databases/${encodeURIComponent(NAMED_DB)}/documents/stories`;
    const redirectAuthUrl = `${AUTH_EMULATOR_ORIGIN}/identitytoolkit.googleapis.com/v1/projects/${PROJECT_ID}/accounts:lookup`;

    // Route validated loopback call to our local redirector port (same host, ephemeral server port) using fetchImpl rewrite on loopback only
    const rewriteToRedirector = (url, opts) => {
      const parsed = new URL(String(url));
      parsed.port = String(redirectPort);
      return fetch(parsed.toString(), opts);
    };

    await assert.rejects(
      () => restFetch(redirectFirestoreUrl, { fetchImpl: rewriteToRedirector }),
      /SECURITY GUARD: Refusing HTTP redirect/
    );
    await assert.rejects(
      () => authEmulatorAdminCall("accounts:lookup", { localId: ["x"] }, { fetchImpl: rewriteToRedirector }),
      /SECURITY GUARD: Refusing HTTP redirect/
    );
    await assert.rejects(
      () =>
        emulatorFetch(
          redirectAuthUrl,
          { method: "POST" },
          {
            fetchImpl: async () => new Response(null, { status: 307, headers: { Location: "https://evil.example/" } }),
            label: "Synthetic 307 redirect",
          }
        ),
      /SECURITY GUARD: Refusing HTTP redirect/
    );

    assert.equal(targetHitCount, 0, "Redirect target must NEVER receive any follow-on request");
  } finally {
    await new Promise((resolve) => redirectServer.close(resolve));
    await new Promise((resolve) => targetServer.close(resolve));
  }
});

