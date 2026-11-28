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
const ALICE_UID = "alice_reader_123";
const BOB_UID = "bob_reader_456";
const AUTHORIZED_ADMIN_UID = "story_admin_dr_dev";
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

test("Signed-in reader can list published stories via aligned query, but cannot read unpublished or unfiltered", async () => {
  await seedAdminAndStory("clockmaker_lanterne", true);
  await seedAdminAndStory("draft_story", false);

  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@example.com",
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    aliceDb.collection("stories").where("isPublished", "==", true).get()
  );
  await assertSucceeds(aliceDb.collection("stories").doc("clockmaker_lanterne").get());

  // Unfiltered list or unpublished draft read must be denied for non-admin
  await assertFails(aliceDb.collection("stories").get());
  await assertFails(aliceDb.collection("stories").doc("draft_story").get());
});

test("Single authorized publisher gate: only verified dr.developer.90@gmail.com with matching /admins/{uid} can publish", async () => {
  // 1. dr.developer.90@gmail.com WITHOUT /admins/{uid} doc (even with token.admin custom claim) MUST fail
  const unprovisionedOwnerDb = testEnv.authenticatedContext(AUTHORIZED_ADMIN_UID, {
    email: AUTHORIZED_ADMIN_EMAIL,
    email_verified: true,
    admin: true,
  }).firestore();
  await assertFails(unprovisionedOwnerDb.collection("stories").doc("s1").set(validStoryPayload()));
  await assertFails(unprovisionedOwnerDb.collection("app_config").doc("global").set(validAppConfigPayload()));

  // 2. Provision matching /admins/{uid} doc for AUTHORIZED_ADMIN_UID
  await seedAdminDoc(AUTHORIZED_ADMIN_UID, AUTHORIZED_ADMIN_EMAIL);

  // 3. dr.developer.90@gmail.com with email_verified: false MUST fail even when /admins/{uid} exists
  const unverifiedOwnerDb = testEnv.authenticatedContext(AUTHORIZED_ADMIN_UID, {
    email: AUTHORIZED_ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  await assertFails(unverifiedOwnerDb.collection("stories").doc("s1").set(validStoryPayload()));

  // 4. Different verified email EVEN WITH /admins/{uid} doc and token.admin MUST fail
  await seedAdminDoc(OTHER_ADMIN_UID, OTHER_ADMIN_EMAIL);
  const rogueEmailDb = testEnv.authenticatedContext(OTHER_ADMIN_UID, {
    email: OTHER_ADMIN_EMAIL,
    email_verified: true,
    admin: true,
  }).firestore();
  await assertFails(rogueEmailDb.collection("stories").doc("s1").set(validStoryPayload()));
  await assertFails(rogueEmailDb.collection("app_config").doc("global").set(validAppConfigPayload()));

  // 5. /admins/{uid} with mismatched email field MUST fail even if signed in as verified dr.developer.90@gmail.com
  const mismatchedDocUid = "mismatched_doc_uid";
  await seedAdminDoc(mismatchedDocUid, OTHER_ADMIN_EMAIL);
  const mismatchedDocDb = testEnv.authenticatedContext(mismatchedDocUid, {
    email: AUTHORIZED_ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  await assertFails(mismatchedDocDb.collection("stories").doc("s1").set(validStoryPayload()));

  // 6. Ordinary authenticated user CANNOT write stories or escalate privileges into /admins
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@example.com",
    email_verified: true,
  }).firestore();
  await assertFails(aliceDb.collection("stories").doc("s1").set(validStoryPayload()));
  await assertFails(aliceDb.collection("admins").doc(ALICE_UID).set({
    email: AUTHORIZED_ADMIN_EMAIL,
    createdAt: pastTime(),
  }));
  await assertFails(aliceDb.collection("admins").doc(AUTHORIZED_ADMIN_UID).get());
  await assertFails(aliceDb.collection("admins").get());

  // 7. Verified dr.developer.90@gmail.com WITH matching /admins/{uid} succeeds
  const adminDb = authorizedAdminDb();
  await assertSucceeds(adminDb.collection("admins").doc(AUTHORIZED_ADMIN_UID).get());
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

