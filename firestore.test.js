const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "storymotion-1d8cb";
const NAMED_DB = "ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3";
const ALICE_UID = "alice_reader_123";
const BOB_UID = "bob_reader_456";
const AUTHORIZED_ADMIN_UID = "PHA14vbeWyQHeUWPArrnNoDTBYq1";
const AUTHORIZED_ADMIN_EMAIL = "dr.developer.90@gmail.com";
const OTHER_ADMIN_UID = "rogue_admin_999";
const OTHER_ADMIN_EMAIL = "other.user@gmail.com";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastTime(offsetMs = 5000) {
  return new Date(Date.now() - offsetMs);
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

function authorizedAdminDb() {
  return testEnv.authenticatedContext(AUTHORIZED_ADMIN_UID, {
    email: AUTHORIZED_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
}

async function seedAdminDoc(uid = AUTHORIZED_ADMIN_UID, email = AUTHORIZED_ADMIN_EMAIL) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("admins").doc(uid).set({
      email,
      createdAt: pastTime(60000),
    });
  });
}

async function seedAdminAndStory(storyId = "clockmaker_lanterne", published = true) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("admins").doc(AUTHORIZED_ADMIN_UID).set({
      email: AUTHORIZED_ADMIN_EMAIL,
      createdAt: pastTime(60000),
    });
    await db.collection("stories").doc(storyId).set(
      validStoryPayload({ isPublished: published })
    );
  });
}

function makeEmulatorBearerJwt({ uid, email, emailVerified = true }) {
  const b64u = (obj) => Buffer.from(JSON.stringify(obj)).toString("base64url");
  return `${b64u({ alg: "none", typ: "JWT" })}.${b64u({
    iss: `https://securetoken.google.com/${PROJECT_ID}`,
    aud: PROJECT_ID,
    auth_time: Math.floor(Date.now() / 1000) - 60,
    user_id: uid,
    sub: uid,
    iat: Math.floor(Date.now() / 1000) - 60,
    exp: Math.floor(Date.now() / 1000) + 3600,
    email,
    email_verified: emailVerified,
    firebase: { sign_in_provider: "google.com" },
  })}.`;
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Unauthenticated users cannot read or write catalog, config, admins, or user documents", async () => {
  await seedAdminAndStory();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  await assertFails(unauthDb.collection("stories").where("isPublished", "==", true).get());
  await assertFails(unauthDb.collection("stories").doc("clockmaker_lanterne").get());
  await assertFails(unauthDb.collection("stories").doc("new_story").set(validStoryPayload()));
  await assertFails(unauthDb.collection("app_config").doc("global").get());
  await assertFails(unauthDb.collection("admins").doc(AUTHORIZED_ADMIN_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
});

test("Signed-in reader can list published stories via aligned query, but cannot read unpublished, incomplete, or unfiltered", async () => {
  await seedAdminAndStory("clockmaker_lanterne", true);
  await seedAdminAndStory("draft_story", false);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("stories").doc("incomplete_missing_flag").set({
      note: "probe without isPublished",
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@example.com",
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    aliceDb.collection("stories").where("isPublished", "==", true).get()
  );
  await assertSucceeds(aliceDb.collection("stories").doc("clockmaker_lanterne").get());

  // Unfiltered list, unpublished draft read, and missing-isPublished doc read must be denied for non-admin
  await assertFails(aliceDb.collection("stories").get());
  await assertFails(aliceDb.collection("stories").doc("draft_story").get());
  await assertFails(aliceDb.collection("stories").doc("incomplete_missing_flag").get());

  // Reader cannot favorite, record progress, or rate an unpublished or incomplete story
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("favorites").doc("draft_story").set({
      createdAt: pastTime(500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("progress").doc("incomplete_missing_flag").set({
      currentPage: 1,
      positionMs: 100,
      durationMs: 1000,
      completed: false,
      updatedAt: pastTime(500),
    })
  );
});

test("Single authorized publisher gate: fixed UID PHA14vbeWyQHeUWPArrnNoDTBYq1 + verified dr.developer.90@gmail.com only", async () => {
  // 1. Authorized UID + verified dr.developer.90@gmail.com succeeds EVEN WITHOUT /admins/{uid} doc
  const ownerNoAllowlistDocDb = authorizedAdminDb();
  await assertSucceeds(ownerNoAllowlistDocDb.collection("app_config").doc("global").set(validAppConfigPayload()));
  await assertSucceeds(ownerNoAllowlistDocDb.collection("stories").doc("s0").set(validStoryPayload({ isPublished: false })));
  await assertSucceeds(ownerNoAllowlistDocDb.collection("stories").doc("s0").get());
  await assertSucceeds(ownerNoAllowlistDocDb.collection("stories").get());
  await assertSucceeds(ownerNoAllowlistDocDb.collection("stories").doc("s0").delete());

  // 2. Authorized UID + dr.developer.90@gmail.com with email_verified: false MUST fail even if /admins/{uid} exists
  await seedAdminDoc(AUTHORIZED_ADMIN_UID, AUTHORIZED_ADMIN_EMAIL);
  const unverifiedOwnerDb = testEnv.authenticatedContext(AUTHORIZED_ADMIN_UID, {
    email: AUTHORIZED_ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  await assertFails(unverifiedOwnerDb.collection("stories").doc("s1").set(validStoryPayload()));
  await assertFails(unverifiedOwnerDb.collection("stories").get());

  // 3. Same verified email (dr.developer.90@gmail.com) under a DIFFERENT UID MUST fail even with /admins/{uid} + token.admin
  await seedAdminDoc(OTHER_ADMIN_UID, AUTHORIZED_ADMIN_EMAIL);
  const wrongUidRightEmailDb = testEnv.authenticatedContext(OTHER_ADMIN_UID, {
    email: AUTHORIZED_ADMIN_EMAIL,
    email_verified: true,
    admin: true,
  }).firestore();
  await assertFails(wrongUidRightEmailDb.collection("stories").doc("s1").set(validStoryPayload()));
  await assertFails(wrongUidRightEmailDb.collection("app_config").doc("global").set(validAppConfigPayload()));
  await assertFails(wrongUidRightEmailDb.collection("stories").get());

  // 4. Right UID (PHA14vbeWyQHeUWPArrnNoDTBYq1) with a DIFFERENT verified email MUST fail
  const rightUidWrongEmailDb = testEnv.authenticatedContext(AUTHORIZED_ADMIN_UID, {
    email: OTHER_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  await assertFails(rightUidWrongEmailDb.collection("stories").doc("s1").set(validStoryPayload()));
  await assertFails(rightUidWrongEmailDb.collection("stories").get());

  // 5. Ordinary authenticated user CANNOT write stories, app_config, or read/write /admins
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@example.com",
    email_verified: true,
  }).firestore();
  await assertFails(aliceDb.collection("stories").doc("s1").set(validStoryPayload()));
  await assertFails(aliceDb.collection("app_config").doc("global").set(validAppConfigPayload()));
  await assertFails(aliceDb.collection("admins").doc(ALICE_UID).set({
    email: AUTHORIZED_ADMIN_EMAIL,
    createdAt: pastTime(),
  }));
  await assertFails(aliceDb.collection("admins").doc(ALICE_UID).get());
  await assertFails(aliceDb.collection("admins").doc(AUTHORIZED_ADMIN_UID).get());
  await assertFails(aliceDb.collection("admins").get());
  await assertFails(wrongUidRightEmailDb.collection("admins").doc(OTHER_ADMIN_UID).get());
  await assertFails(unverifiedOwnerDb.collection("admins").doc(AUTHORIZED_ADMIN_UID).get());

  // 6. Authorized publisher can read /admins/{ownUid}, create/update/delete stories, but CANNOT list/write/delete /admins
  const adminDb = authorizedAdminDb();
  await assertSucceeds(adminDb.collection("admins").doc(AUTHORIZED_ADMIN_UID).get());
  await assertFails(adminDb.collection("admins").get());
  await assertFails(adminDb.collection("admins").doc(AUTHORIZED_ADMIN_UID).set({ email: AUTHORIZED_ADMIN_EMAIL }));
  await assertSucceeds(adminDb.collection("app_config").doc("global").set(validAppConfigPayload()));
  await assertSucceeds(adminDb.collection("stories").doc("s1").set(validStoryPayload()));

  // Admin can update v2 metadata while preserving createdAt and aggregates
  await assertSucceeds(
    adminDb.collection("stories").doc("s1").update({
      version: 2,
      manifestUrl: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/versions/v002/manifest.json",
      updatedAt: pastTime(1000),
    })
  );

  // Admin cannot alter rating aggregates or overwrite createdAt directly
  await assertFails(
    adminDb.collection("stories").doc("s1").update({
      ratingCount: 5,
      ratingSum: 50,
      averageRating: 10.0,
      updatedAt: pastTime(500),
    })
  );
  await assertFails(
    adminDb.collection("stories").doc("s1").update({
      createdAt: pastTime(500),
      updatedAt: pastTime(400),
    })
  );

  // Ordinary user cannot delete story; verified authorized admin can
  await assertFails(aliceDb.collection("stories").doc("s1").delete());
  await assertSucceeds(adminDb.collection("stories").doc("s1").delete());
  // Even admin cannot delete /admins/{uid} from client SDK/REST
  await assertFails(adminDb.collection("admins").doc(AUTHORIZED_ADMIN_UID).delete());
});

test("User profile, favorites, and reading progress enforce strict owner isolation and schema bounds", async () => {
  await seedAdminAndStory("clockmaker_lanterne", true);

  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@example.com",
    email_verified: true,
  }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, {
    email: "bob@example.com",
    email_verified: true,
  }).firestore();

  // Reject ghost fields (e.g. isAdmin flag) and future timestamps
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set(validUserPayload({ isAdmin: true }))
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set(validUserPayload({ createdAt: new Date(Date.now() + 60000) }))
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(validUserPayload())
  );

  // Partial update on Alice's profile succeeds; createdAt mutation fails
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      "preferences.autoTurn": false,
      updatedAt: pastTime(500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: pastTime(200),
      updatedAt: pastTime(100),
    })
  );

  // Bob cannot read or modify Alice's profile
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).update({ displayName: "Hijack", updatedAt: pastTime() }));

  // Favorites: Alice can add/list/remove favorite for existing story; Bob cannot
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("favorites").doc("clockmaker_lanterne").set({
      createdAt: pastTime(500),
    })
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("favorites").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("favorites").get());

  // Progress: valid create & update succeed; invalid position > duration fails
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("progress").doc("clockmaker_lanterne").set({
      currentPage: 1,
      positionMs: 1200,
      durationMs: 8400,
      completed: false,
      updatedAt: pastTime(500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("progress").doc("clockmaker_lanterne").update({
      positionMs: 99999,
      updatedAt: pastTime(200),
    })
  );
});

test("Ratings: atomic create/update/multi-user aggregate/delete succeed; forged aggregates fail", async () => {
  await seedAdminAndStory("clockmaker_lanterne", true);

  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@example.com",
    email_verified: true,
  }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, {
    email: "bob@example.com",
    email_verified: true,
  }).firestore();

  const aliceStoryRef = aliceDb.collection("stories").doc("clockmaker_lanterne");
  const bobStoryRef = bobDb.collection("stories").doc("clockmaker_lanterne");
  const aliceRatingRef = aliceDb.collection("users").doc(ALICE_UID).collection("ratings").doc("clockmaker_lanterne");
  const bobRatingRef = bobDb.collection("users").doc(BOB_UID).collection("ratings").doc("clockmaker_lanterne");

  // Out-of-range rating (11) must fail
  const badBatch = aliceDb.batch();
  badBatch.set(aliceRatingRef, { rating: 11, updatedAt: pastTime(500) });
  badBatch.update(aliceStoryRef, { ratingCount: 1, ratingSum: 11, averageRating: 11.0 });
  await assertFails(badBatch.commit());

  // Writing private rating alone without updating aggregate must fail
  await assertFails(aliceRatingRef.set({ rating: 8, updatedAt: pastTime(500) }));

  // Forging story aggregate alone without private rating must fail
  await assertFails(aliceStoryRef.update({ ratingCount: 1, ratingSum: 8, averageRating: 8.0 }));

  // Alice creates rating 8/10
  const aliceCreate = aliceDb.batch();
  aliceCreate.set(aliceRatingRef, { rating: 8, updatedAt: pastTime(500) });
  aliceCreate.update(aliceStoryRef, { ratingCount: 1, ratingSum: 8, averageRating: 8.0 });
  await assertSucceeds(aliceCreate.commit());

  // Bob creates rating 6/10 concurrently/subsequently -> count=2, sum=14, avg=7.0
  const bobCreate = bobDb.batch();
  bobCreate.set(bobRatingRef, { rating: 6, updatedAt: pastTime(400) });
  bobCreate.update(bobStoryRef, { ratingCount: 2, ratingSum: 14, averageRating: 7.0 });
  await assertSucceeds(bobCreate.commit());

  // Bob cannot read or delete Alice's private rating
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("ratings").doc("clockmaker_lanterne").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("ratings").doc("clockmaker_lanterne").delete());

  // Alice updates rating 8 -> 10 -> count=2, sum=16, avg=8.0
  const aliceUpdate = aliceDb.batch();
  aliceUpdate.update(aliceRatingRef, { rating: 10, updatedAt: pastTime(300) });
  aliceUpdate.update(aliceStoryRef, { ratingCount: 2, ratingSum: 16, averageRating: 8.0 });
  await assertSucceeds(aliceUpdate.commit());

  // Alice deletes her own rating -> count=1, sum=6, avg=6.0
  const aliceDelete = aliceDb.batch();
  aliceDelete.delete(aliceRatingRef);
  aliceDelete.update(aliceStoryRef, { ratingCount: 1, ratingSum: 6, averageRating: 6.0 });
  await assertSucceeds(aliceDelete.commit());

  // Bob deletes his rating -> returns to count=0, sum=0, avg=0.0
  const bobDelete = bobDb.batch();
  bobDelete.delete(bobRatingRef);
  bobDelete.update(bobStoryRef, { ratingCount: 0, ratingSum: 0, averageRating: 0.0 });
  await assertSucceeds(bobDelete.commit());

  const finalStorySnap = await aliceStoryRef.get();
  assert.equal(finalStorySnap.get("ratingCount"), 0);
  assert.equal(finalStorySnap.get("ratingSum"), 0);
  assert.equal(finalStorySnap.get("averageRating"), 0);
});

test("Ratings: true parallel concurrent writes (Promise.allSettled race protection + Promise.all contended retry convergence)", async () => {
  await seedAdminAndStory("clockmaker_lanterne", true);
  const CHARLIE_UID = "charlie_reader_789";

  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@example.com",
    email_verified: true,
  }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, {
    email: "bob@example.com",
    email_verified: true,
  }).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID, {
    email: "charlie@example.com",
    email_verified: true,
  }).firestore();

  // Part A: Parallel unretried blind batches from 3 users (Promise.allSettled).
  // Rules must commit only 1 and reject stale-snapshot races (zero lost-update overwrite).
  const makeBlindBatch = (db, uid, rating) => {
    const b = db.batch();
    b.set(db.collection("users").doc(uid).collection("ratings").doc("clockmaker_lanterne"), {
      rating,
      updatedAt: pastTime(2000),
    });
    b.update(db.collection("stories").doc("clockmaker_lanterne"), {
      ratingCount: 1,
      ratingSum: rating,
      averageRating: rating,
    });
    return b.commit();
  };

  const blindResults = await Promise.allSettled([
    makeBlindBatch(aliceDb, ALICE_UID, 8),
    makeBlindBatch(bobDb, BOB_UID, 6),
    makeBlindBatch(charlieDb, CHARLIE_UID, 10),
  ]);
  const fulfilledBlind = blindResults.filter((r) => r.status === "fulfilled");
  const rejectedBlind = blindResults.filter((r) => r.status === "rejected");
  assert.equal(fulfilledBlind.length, 1, "Exactly one stale blind batch should commit");
  assert.equal(rejectedBlind.length, 2, "Stale concurrent batches must be rejected by rules");

  const afterPartA = await aliceDb.collection("stories").doc("clockmaker_lanterne").get();
  assert.equal(afterPartA.get("ratingCount"), 1);

  // Reset story cleanly for Part B
  await testEnv.clearFirestore();
  await seedAdminAndStory("clockmaker_lanterne", true);

  // Part B: True parallel multi-user concurrent transactions via Promise.all with bounded contention retry.
  // Note: Firestore Emulator evaluates rules before optimistic ABORTED checks, surfacing concurrent
  // snapshot contention as permission-denied/aborted; bounded client retry converges deterministically.
  const submitRatingWithRetry = async (db, uid, newRating, maxAttempts = 6) => {
    for (let attempt = 1; attempt <= maxAttempts; attempt++) {
      try {
        await db.runTransaction(async (tx) => {
          const sRef = db.collection("stories").doc("clockmaker_lanterne");
          const rRef = db.collection("users").doc(uid).collection("ratings").doc("clockmaker_lanterne");
          const [sSnap, rSnap] = await Promise.all([tx.get(sRef), tx.get(rRef)]);
          const curCount = sSnap.get("ratingCount") || 0;
          const curSum = sSnap.get("ratingSum") || 0;
          const oldRating = rSnap.exists ? rSnap.get("rating") : null;

          const nextCount = oldRating === null ? curCount + 1 : curCount;
          const nextSum = oldRating === null ? curSum + newRating : curSum + newRating - oldRating;
          const nextAvg = nextCount === 0 ? 0 : nextSum / nextCount;

          tx.set(rRef, { rating: newRating, updatedAt: pastTime(2000) });
          tx.update(sRef, {
            ratingCount: nextCount,
            ratingSum: nextSum,
            averageRating: nextAvg,
          });
        });
        return;
      } catch (err) {
        const retriable = err && (err.code === "aborted" || err.code === "permission-denied");
        if (!retriable || attempt === maxAttempts) throw err;
        await new Promise((resolve) => setTimeout(resolve, 25 * attempt + Math.floor(Math.random() * 25)));
      }
    }
  };

  await Promise.all([
    submitRatingWithRetry(aliceDb, ALICE_UID, 9),
    submitRatingWithRetry(bobDb, BOB_UID, 7),
    submitRatingWithRetry(charlieDb, CHARLIE_UID, 8),
  ]);

  const storyAfterParallel = await aliceDb.collection("stories").doc("clockmaker_lanterne").get();
  assert.equal(storyAfterParallel.get("ratingCount"), 3);
  assert.equal(storyAfterParallel.get("ratingSum"), 24);
  assert.equal(storyAfterParallel.get("averageRating"), 8);

  const [rAlice, rBob, rCharlie] = await Promise.all([
    aliceDb.collection("users").doc(ALICE_UID).collection("ratings").doc("clockmaker_lanterne").get(),
    bobDb.collection("users").doc(BOB_UID).collection("ratings").doc("clockmaker_lanterne").get(),
    charlieDb.collection("users").doc(CHARLIE_UID).collection("ratings").doc("clockmaker_lanterne").get(),
  ]);
  assert.equal(rAlice.get("rating"), 9);
  assert.equal(rBob.get("rating"), 7);
  assert.equal(rCharlie.get("rating"), 8);
});

test("Named DB REST catalog endpoints: listDocuments vs unfiltered runQuery vs published-only runQuery", async () => {
  const emulatorBase = `http://${emulatorHost}:${emulatorPort}/emulator/v1/projects/${PROJECT_ID}/databases/${encodeURIComponent(NAMED_DB)}/documents`;
  const docBase = `http://${emulatorHost}:${emulatorPort}/v1/projects/${PROJECT_ID}/databases/${encodeURIComponent(NAMED_DB)}/documents`;

  const clearRes = await fetch(emulatorBase, { method: "DELETE" });
  assert.equal(clearRes.status, 200);

  const seedStory = async (id, fields) => {
    const res = await fetch(`${docBase}/stories?documentId=${encodeURIComponent(id)}`, {
      method: "POST",
      headers: { "Authorization": "Bearer owner", "Content-Type": "application/json" },
      body: JSON.stringify({ fields }),
    });
    assert.equal(res.status, 200);
  };

  const tsNow = new Date(Date.now() - 5000).toISOString();
  const baseStoryFields = (published) => ({
    title: { stringValue: published ? "Published Tale" : "Draft Tale" },
    category: { stringValue: "Mystery" },
    language: { stringValue: "en" },
    coverUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/c.jpg" },
    manifestUrl: { stringValue: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/m.json" },
    version: { integerValue: "1" },
    pageCount: { integerValue: "2" },
    durationMs: { integerValue: "8000" },
    isPublished: { booleanValue: published },
    ratingSum: { integerValue: "0" },
    ratingCount: { integerValue: "0" },
    averageRating: { doubleValue: 0.0 },
    createdAt: { timestampValue: tsNow },
    updatedAt: { timestampValue: tsNow },
  });

  await seedStory("pub_1", baseStoryFields(true));
  await seedStory("draft_1", baseStoryFields(false));
  await seedStory("admin_rules_probe", { probe: { booleanValue: true } });

  const adminJwt = makeEmulatorBearerJwt({
    uid: AUTHORIZED_ADMIN_UID,
    email: AUTHORIZED_ADMIN_EMAIL,
    emailVerified: true,
  });
  const readerJwt = makeEmulatorBearerJwt({
    uid: ALICE_UID,
    email: "alice@example.com",
    emailVerified: true,
  });

  // 1. Authorized publisher: listDocuments (GET /stories?pageSize=100) returns all 3 docs
  const adminListRes = await fetch(`${docBase}/stories?pageSize=100`, {
    headers: { "Authorization": `Bearer ${adminJwt}` },
  });
  assert.equal(adminListRes.status, 200);
  const adminListJson = await adminListRes.json();
  assert.equal((adminListJson.documents || []).length, 3);

  // 2. Authorized publisher: unfiltered POST :runQuery returns all 3 docs (including draft & incomplete probe)
  const adminQueryRes = await fetch(`${docBase}:runQuery`, {
    method: "POST",
    headers: { "Authorization": `Bearer ${adminJwt}`, "Content-Type": "application/json" },
    body: JSON.stringify({
      structuredQuery: {
        from: [{ collectionId: "stories" }],
        orderBy: [{ field: { fieldPath: "__name__" }, direction: "ASCENDING" }],
        limit: 100,
      },
    }),
  });
  assert.equal(adminQueryRes.status, 200);
  const adminQueryDocs = (await adminQueryRes.json()).filter((x) => x.document);
  assert.equal(adminQueryDocs.length, 3);

  // 3. Ordinary reader: listDocuments and unfiltered runQuery are DENIED (403)
  const readerListRes = await fetch(`${docBase}/stories?pageSize=100`, {
    headers: { "Authorization": `Bearer ${readerJwt}` },
  });
  assert.equal(readerListRes.status, 403);

  const readerUnfilteredRes = await fetch(`${docBase}:runQuery`, {
    method: "POST",
    headers: { "Authorization": `Bearer ${readerJwt}`, "Content-Type": "application/json" },
    body: JSON.stringify({ structuredQuery: { from: [{ collectionId: "stories" }], limit: 100 } }),
  });
  assert.equal(readerUnfilteredRes.status, 403);

  // 4. Ordinary reader: filtered isPublished == true runQuery succeeds and returns ONLY pub_1
  const readerPublishedRes = await fetch(`${docBase}:runQuery`, {
    method: "POST",
    headers: { "Authorization": `Bearer ${readerJwt}`, "Content-Type": "application/json" },
    body: JSON.stringify({
      structuredQuery: {
        from: [{ collectionId: "stories" }],
        where: {
          fieldFilter: {
            field: { fieldPath: "isPublished" },
            op: "EQUAL",
            value: { booleanValue: true },
          },
        },
        limit: 100,
      },
    }),
  });
  assert.equal(readerPublishedRes.status, 200);
  const readerPublishedDocs = (await readerPublishedRes.json()).filter((x) => x.document);
  assert.equal(readerPublishedDocs.length, 1);
  assert.ok(readerPublishedDocs[0].document.name.endsWith("/stories/pub_1"));
});

