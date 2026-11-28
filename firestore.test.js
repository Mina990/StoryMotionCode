const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_reader_123";
const BOB_UID = "bob_reader_456";
const ADMIN_UID = "story_admin_001";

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

async function seedAdminAndStory(storyId = "clockmaker_lanterne", published = true) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("admins").doc(ADMIN_UID).set({
      email: "admin@storymotion.app",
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

test("Unauthenticated users cannot read catalog, config, or user documents", async () => {
  await seedAdminAndStory();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  await assertFails(unauthDb.collection("stories").where("isPublished", "==", true).get());
  await assertFails(unauthDb.collection("stories").doc("clockmaker_lanterne").get());
  await assertFails(unauthDb.collection("app_config").doc("global").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
});

test("Signed-in reader can list published stories via aligned query, but cannot list unpublished or unfiltered", async () => {
  await seedAdminAndStory("clockmaker_lanterne", true);
  await seedAdminAndStory("draft_story", false);

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertSucceeds(
    aliceDb.collection("stories").where("isPublished", "==", true).get()
  );
  await assertSucceeds(aliceDb.collection("stories").doc("clockmaker_lanterne").get());

  // Unfiltered list or unpublished draft read must be denied for non-admin
  await assertFails(aliceDb.collection("stories").get());
  await assertFails(aliceDb.collection("stories").doc("draft_story").get());
});

test("Only admin can create, update metadata, or delete stories; admin update preserves rating aggregates", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("admins").doc(ADMIN_UID).set({
      email: "admin@storymotion.app",
      createdAt: pastTime(60000),
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();

  // Ordinary user cannot create story or escalate to admin
  await assertFails(aliceDb.collection("stories").doc("s1").set(validStoryPayload()));
  await assertFails(aliceDb.collection("admins").doc(ALICE_UID).set({ email: "a@b.com", createdAt: pastTime() }));

  // Admin can create story with zeroed aggregates
  await assertSucceeds(adminDb.collection("stories").doc("s1").set(validStoryPayload()));

  // Admin can publish v2 metadata while preserving rating aggregates
  await assertSucceeds(
    adminDb.collection("stories").doc("s1").update({
      version: 2,
      manifestUrl: "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/versions/v002/manifest.json",
      updatedAt: pastTime(1000),
    })
  );

  // Admin cannot tamper with rating aggregates via metadata update
  await assertFails(
    adminDb.collection("stories").doc("s1").update({
      ratingCount: 5,
      ratingSum: 50,
      averageRating: 10.0,
      updatedAt: pastTime(500),
    })
  );

  // Ordinary user cannot delete story; admin can
  await assertFails(aliceDb.collection("stories").doc("s1").delete());
  await assertSucceeds(adminDb.collection("stories").doc("s1").delete());
});

test("User profile, favorites, and reading progress enforce strict owner isolation and schema bounds", async () => {
  await seedAdminAndStory("clockmaker_lanterne", true);

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Create Alice's profile (and reject ghost fields or future timestamps)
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

test("Ratings: atomic 2-doc create/update/delete succeed; forged aggregates or out-of-range ratings fail", async () => {
  await seedAdminAndStory("clockmaker_lanterne", true);

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  const storyRef = aliceDb.collection("stories").doc("clockmaker_lanterne");
  const aliceRatingRef = aliceDb.collection("users").doc(ALICE_UID).collection("ratings").doc("clockmaker_lanterne");

  // Out-of-range rating (11 or 0) must fail
  const badBatch = aliceDb.batch();
  badBatch.set(aliceRatingRef, { rating: 11, updatedAt: pastTime(500) });
  badBatch.update(storyRef, { ratingCount: 1, ratingSum: 11, averageRating: 11.0 });
  await assertFails(badBatch.commit());

  // Writing private rating alone without updating aggregate must fail
  await assertFails(aliceRatingRef.set({ rating: 8, updatedAt: pastTime(500) }));

  // Forging story aggregate alone without private rating must fail
  await assertFails(storyRef.update({ ratingCount: 1, ratingSum: 8, averageRating: 8.0 }));

  // Valid atomic rating create (8/10) succeeds
  const createBatch = aliceDb.batch();
  createBatch.set(aliceRatingRef, { rating: 8, updatedAt: pastTime(500) });
  createBatch.update(storyRef, { ratingCount: 1, ratingSum: 8, averageRating: 8.0 });
  await assertSucceeds(createBatch.commit());

  // Bob cannot read Alice's private rating
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("ratings").doc("clockmaker_lanterne").get());

  // Valid atomic rating update (8 -> 10) keeps count=1, sum=10, avg=10.0
  const updateBatch = aliceDb.batch();
  updateBatch.update(aliceRatingRef, { rating: 10, updatedAt: pastTime(300) });
  updateBatch.update(storyRef, { ratingCount: 1, ratingSum: 10, averageRating: 10.0 });
  await assertSucceeds(updateBatch.commit());

  // Valid atomic rating delete (account deletion cleanup) returns count=0, sum=0, avg=0.0
  const deleteBatch = aliceDb.batch();
  deleteBatch.delete(aliceRatingRef);
  deleteBatch.update(storyRef, { ratingCount: 0, ratingSum: 0, averageRating: 0.0 });
  await assertSucceeds(deleteBatch.commit());
});
