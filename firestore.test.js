const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function validHistoryPayload(uid) {
  const past = new Date(Date.now() - 2000);
  return {
    userId: uid,
    title: "Follow-up email draft",
    originalText: "I recieve there email yesterday.",
    correctedText: "I received their email yesterday.",
    score: 94,
    issueCount: 2,
    toneSummary: "Direct · Polite",
    readabilityLevel: "Clear",
    languageCode: "en",
    source: "studio",
    createdAt: past,
    updatedAt: past,
  };
}

test("Unauthenticated user cannot read or write history or dictionary", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("history").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("history")
      .doc("entry_1")
      .set(validHistoryPayload(ALICE_UID))
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("dictionary")
      .doc("word_inkwell")
      .set({
        userId: ALICE_UID,
        word: "Inkwell",
        addedAt: new Date(Date.now() - 2000),
      })
  );
});

test("Owner can create, list, update, and delete history entries", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const col = aliceDb.collection("users").doc(ALICE_UID).collection("history");

  // Matches Kotlin create payload (no @DocumentId id field)
  await assertSucceeds(col.doc("entry_1").set(validHistoryPayload(ALICE_UID)));

  // Matches Kotlin observeHistory() query
  await assertSucceeds(col.orderBy("updatedAt", "desc").limit(100).get());

  // Valid partial update keeping userId and createdAt immutable
  await assertSucceeds(
    col.doc("entry_1").update({
      title: "Updated email draft",
      score: 99,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field on create
  await assertFails(
    col.doc("entry_ghost").set({
      ...validHistoryPayload(ALICE_UID),
      isAdmin: true,
    })
  );

  // Reject @DocumentId "id" stored inside payload
  await assertFails(
    col.doc("entry_id_field").set({
      id: "entry_id_field",
      ...validHistoryPayload(ALICE_UID),
    })
  );

  // Reject forged future timestamp
  await assertFails(
    col.doc("entry_future").set({
      ...validHistoryPayload(ALICE_UID),
      createdAt: new Date(Date.now() + 60000),
    })
  );

  // Reject invalid score bounds and invalid source enum
  await assertFails(
    col.doc("entry_bad_score").set({
      ...validHistoryPayload(ALICE_UID),
      score: 150,
    })
  );
  await assertFails(
    col.doc("entry_bad_source").set({
      ...validHistoryPayload(ALICE_UID),
      source: "overlay",
    })
  );

  // Reject immutable createdAt modification on update
  await assertFails(
    col.doc("entry_1").update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Owner can delete
  await assertSucceeds(col.doc("entry_1").delete());
});

test("Cross-user isolation blocks Bob from reading or modifying Alice's data", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db
      .collection("users")
      .doc(ALICE_UID)
      .collection("history")
      .doc("entry_1")
      .set(validHistoryPayload(ALICE_UID));
    await db
      .collection("users")
      .doc(ALICE_UID)
      .collection("dictionary")
      .doc("word_1")
      .set({
        userId: ALICE_UID,
        word: "Inkwell",
        addedAt: new Date(Date.now() - 2000),
      });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("history").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("history")
      .doc("entry_1")
      .get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("history")
      .doc("entry_1")
      .delete()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("dictionary").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("dictionary")
      .doc("word_1")
      .delete()
  );
});

test("Owner can manage personal dictionary words and rejects invalid payloads", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const dict = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("dictionary");

  await assertSucceeds(
    dict.doc("word_inkwell").set({
      userId: ALICE_UID,
      word: "Inkwell",
      addedAt: new Date(Date.now() - 2000),
    })
  );

  await assertSucceeds(dict.get());

  await assertFails(
    dict.doc("word_spoof").set({
      userId: BOB_UID,
      word: "Spoof",
      addedAt: new Date(Date.now() - 2000),
    })
  );

  await assertFails(
    dict.doc("word_huge").set({
      userId: ALICE_UID,
      word: "x".repeat(100),
      addedAt: new Date(Date.now() - 2000),
    })
  );

  await assertSucceeds(dict.doc("word_inkwell").delete());
});
