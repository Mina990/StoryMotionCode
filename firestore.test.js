const { test, before, after, beforeEach } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");

const PROJECT_ID = process.env.GCP_PROJECT || process.env.GCLOUD_PROJECT || "storymotion-1d8cb";
const NAMED_DB = "ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3";
const ALICE_UID = "alice_reader_123";
const BOB_UID = "bob_reader_456";
const CHARLIE_UID = "charlie_reader_789";
const AUTHORIZED_ADMIN_UID = "PHA14vbeWyQHeUWPArrnNoDTBYq1";
const AUTHORIZED_ADMIN_EMAIL = "dr.developer.90@gmail.com";
const OTHER_ADMIN_UID = "rogue_admin_999";
const OTHER_ADMIN_EMAIL = "other.user@gmail.com";

const FIRESTORE_EMULATOR_HOST = process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085";
const AUTH_EMULATOR_HOST = process.env.FIREBASE_AUTH_EMULATOR_HOST || "127.0.0.1:9099";

const NAMED_DOC_ROOT = `projects/${PROJECT_ID}/databases/${NAMED_DB}/documents`;
const NAMED_DOC_BASE = `http://${FIRESTORE_EMULATOR_HOST}/v1/projects/${PROJECT_ID}/databases/${encodeURIComponent(NAMED_DB)}/documents`;
const NAMED_EMULATOR_DOC_BASE = `http://${FIRESTORE_EMULATOR_HOST}/emulator/v1/projects/${PROJECT_ID}/databases/${encodeURIComponent(NAMED_DB)}/documents`;
const DEFAULT_DB_PATTERN = /\/databases\/(?:\(default\)|%28default%29)(?:\/|$)/i;

// Guard ensuring all standard test endpoints target the exact named database and never (default).
function assertNamedDatabaseUrl(url) {
  const s = String(url);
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
      autoTurn: true,
      narrationVolume: 1.0,
      sfxEnabled: true,
      textScale: 1.0,
    },
    createdAt: pastTime(10000),
    updatedAt: pastTime(10000),
    ...overrides,
  };
}

// --- Firebase Auth Emulator Client Helpers (real emulator-issued ID tokens) ---

let authSetupQueue = Promise.resolve();

async function authEmulatorAdminCall(endpoint, body, { allowNotFound = false } = {}) {
  const url = `http://${AUTH_EMULATOR_HOST}/identitytoolkit.googleapis.com/v1/projects/${PROJECT_ID}/${endpoint}`;
  const res = await fetch(url, {
    method: "POST",
    headers: {
      "Authorization": "Bearer owner",
      "Content-Type": "application/json",
    },
    body: JSON.stringify(body),
  });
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

async function clearAuthEmulatorAccounts() {
  const res = await fetch(
    `http://${AUTH_EMULATOR_HOST}/emulator/v1/projects/${PROJECT_ID}/accounts`,
    { method: "DELETE" }
  );
  assert.equal(res.status, 200, `Failed to clear Auth Emulator accounts: ${res.status}`);
}

async function mintAuthEmulatorIdToken({ uid, email, emailVerified = true, customClaims = null }) {
  const run = async () => {
    await authEmulatorAdminCall("accounts:delete", { localId: uid }, { allowNotFound: true });
    if (email) {
      const lookup = await authEmulatorAdminCall("accounts:lookup", { email: [email] });
      for (const existingUser of lookup.users || []) {
        await authEmulatorAdminCall(
          "accounts:delete",
          { localId: existingUser.localId },
          { allowNotFound: true }
        );
      }
    }

    const password = `EmulatorPass!_${uid}`;
    await authEmulatorAdminCall("accounts", {
      localId: uid,
      email,
      password,
      emailVerified,
    });

    if (customClaims && Object.keys(customClaims).length > 0) {
      await authEmulatorAdminCall("accounts:update", {
        localId: uid,
        customAttributes: JSON.stringify(customClaims),
      });
    }

    const signInRes = await fetch(
      `http://${AUTH_EMULATOR_HOST}/identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=fake-emulator-api-key`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          email,
          password,
          returnSecureToken: true,
        }),
      }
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

async function clearNamedDbOnly() {
  const url = assertNamedDatabaseUrl(NAMED_EMULATOR_DOC_BASE);
  const res = await fetch(url, { method: "DELETE" });
  assert.equal(res.status, 200, `Named DB clear failed on '${NAMED_DB}': ${res.status}`);
}

async function seedNamedDocPrivileged(docRelPath, data) {
  const url = namedDocUrl(docRelPath);
  const res = await fetch(url, {
    method: "PATCH",
    headers: {
      "Authorization": "Bearer owner",
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ fields: toFsFields(data) }),
  });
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

async function restFetch(url, { method = "GET", idToken = null, body = undefined } = {}) {
  assertNamedDatabaseUrl(url);
  const headers = {};
  if (idToken !== null && idToken !== undefined) {
    assert.notEqual(idToken, "owner", "Authorization assertions must NEVER use owner bypass token");
    headers["Authorization"] = `Bearer ${idToken}`;
  }
  if (body !== undefined) {
    headers["Content-Type"] = "application/json";
  }
  const res = await fetch(url, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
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
  await clearAuthEmulatorAccounts();
  await clearNamedDbOnly();
});

after(async () => {
  await clearNamedDbOnly();
  await clearAuthEmulatorAccounts();
});

beforeEach(async () => {
  await clearNamedDbOnly();
  await clearAuthEmulatorAccounts();
});

test("Negative control: named DB loads firestore.rules explicitly and (default) DB is never used or cleared", async () => {
  // 1. Assert named-DB URL guard rejects any accidental (default) URL or mismatched database ID
  assert.throws(
    () => assertNamedDatabaseUrl(`http://${FIRESTORE_EMULATOR_HOST}/v1/projects/${PROJECT_ID}/databases/(default)/documents/stories`),
    /SECURITY TEST GUARD/
  );
  assert.throws(
    () => assertNamedDatabaseUrl(`http://${FIRESTORE_EMULATOR_HOST}/v1/projects/${PROJECT_ID}/databases/other-db/documents/stories`),
    /SECURITY TEST GUARD/
  );

  // 2. Verify configured rules are actively loaded on NAMED_DB (an implicitly created open-rules DB would NOT deny with 403)
  await seedAdminAndStory("clockmaker_lanterne", true);
  const unauthClient = createNamedDbClient(null);
  assertRestDenied(await unauthClient.getDoc("stories/clockmaker_lanterne"), "unauth preflight read on NAMED_DB");
  assertRestDenied(
    await unauthClient.setDoc("stories/open_rules_probe", validStoryPayload()),
    "unauth preflight write on NAMED_DB"
  );

  // 3. Canary test proving clearNamedDbOnly() clears ONLY NAMED_DB and leaves (default) untouched
  const defaultDocBase = `http://${FIRESTORE_EMULATOR_HOST}/v1/projects/${PROJECT_ID}/databases/${encodeURIComponent("(default)")}/documents`;
  const canaryId = `default_isolation_canary_${Date.now()}`;
  const seedCanaryRes = await fetch(`${defaultDocBase}/stories?documentId=${encodeURIComponent(canaryId)}`, {
    method: "POST",
    headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
    body: JSON.stringify({ fields: { canary: { booleanValue: true } } }),
  });
  assert.equal(seedCanaryRes.status, 200);

  try {
    await clearNamedDbOnly();

    // Named DB story was cleared
    const adminToken = await mintAuthEmulatorIdToken({
      uid: AUTHORIZED_ADMIN_UID,
      email: AUTHORIZED_ADMIN_EMAIL,
      emailVerified: true,
    });
    const adminClient = createNamedDbClient(adminToken);
    const namedAfterClear = await adminClient.getDoc("stories/clockmaker_lanterne");
    assert.equal(namedAfterClear.status, 404, "clearNamedDbOnly() must clear documents on NAMED_DB");

    // (default) DB canary survived untouched
    const canaryAfterNamedClear = await fetch(`${defaultDocBase}/stories/${canaryId}`, {
      headers: { "Authorization": "Bearer owner" },
    });
    assert.equal(canaryAfterNamedClear.status, 200, "clearNamedDbOnly() must NOT clear (default) database");
  } finally {
    // Clean up only the canary document from (default)
    await fetch(`${defaultDocBase}/stories/${canaryId}`, {
      method: "DELETE",
      headers: { "Authorization": "Bearer owner" },
    });
  }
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
  assertRestSucceeds(
    await alice.setDoc(`users/${ALICE_UID}`, validUserPayload()),
    "alice valid profile create"
  );

  // Partial update on Alice's profile succeeds; createdAt mutation fails
  assertRestSucceeds(
    await alice.updateDoc(
      `users/${ALICE_UID}`,
      {
        "preferences.autoTurn": false,
        updatedAt: pastTime(500),
      },
      ["preferences.autoTurn", "updatedAt"]
    ),
    "alice partial preferences update"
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

  // Progress: valid create & update succeed; invalid position > duration fails; Bob cannot read/write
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
    "alice progress out-of-bounds rejected"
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
