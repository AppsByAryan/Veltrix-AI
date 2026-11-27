const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_001";
const BOB_UID = "bob_uid_002";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validCreatePayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    uid,
    displayName: "Aarav Sharma",
    email: "aarav@veltrix.test",
    photoUrl: "https://example.com/aarav.jpg",
    preferredLanguage: "ENGLISH",
    responseStyle: "BALANCED",
    accountRole: "STANDARD",
    memoryEnabled: true,
    memoryInitialized: false,
    educationModeEnabled: false,
    schoolModeRestricted: false,
    createdAt: now,
    updatedAt: now,
    lastSignInAt: now,
    ...overrides,
  };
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
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

// =============================================================================
// 1. Default-Deny & Unauthenticated Isolation
// =============================================================================

test("Unauthenticated client cannot get, list, create, update, or delete /users profiles", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("users")
      .doc(ALICE_UID)
      .set(validCreatePayload(ALICE_UID));
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").get());
  await assertFails(
    unauthDb
      .collection("users")
      .doc(BOB_UID)
      .set(validCreatePayload(BOB_UID))
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).update({
      displayName: "Tampered",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).delete());
});

test("Default-deny blocks arbitrary unmapped collections even for authenticated users", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection("admin").doc("config").get());
  await assertFails(
    aliceDb.collection("admin").doc("config").set({ enabled: true })
  );
});

// =============================================================================
// 2. Kotlin-Mirrored Owner Create, Read, Partial Update & Delete
// =============================================================================

test("Authenticated owner: valid Kotlin create (with and without optional fields), get, partial update, and delete succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const aliceRef = aliceDb.collection("users").doc(ALICE_UID);

  // Create mirroring FirestoreUserRepository.ensureUserProfile (optional email/photo omitted)
  const minimalCreate = validCreatePayload(ALICE_UID);
  delete minimalCreate.email;
  delete minimalCreate.photoUrl;
  await assertSucceeds(aliceRef.set(minimalCreate));

  // Single-document owner get succeeds
  await assertSucceeds(aliceRef.get());

  // Partial update mirroring updateDisplayName + updateAssistantPreferences + lastSignInAt refresh
  await assertSucceeds(
    aliceRef.update({
      displayName: "Aarav S.",
      email: "aarav.sharma@veltrix.test",
      photoUrl: "https://example.com/avatar-v2.png",
      preferredLanguage: "HINGLISH",
      responseStyle: "EDUCATIONAL",
      educationModeEnabled: true,
      schoolModeRestricted: true,
      lastSignInAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Owner deletion succeeds (mirrors deleteUserProfile before Auth account deletion)
  await assertSucceeds(aliceRef.delete());
});

// =============================================================================
// 3. Cross-User Isolation & Enumeration Protection
// =============================================================================

test("Authenticated user cannot list /users collection or access another user's profile", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("users")
      .doc(BOB_UID)
      .set(validCreatePayload(BOB_UID, { displayName: "Bob Verma" }));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Enumeration denied
  await assertFails(aliceDb.collection("users").get());
  await assertFails(
    aliceDb.collection("users").where("uid", "==", ALICE_UID).get()
  );

  // Cross-user get, create, update, delete denied
  await assertFails(aliceDb.collection("users").doc(BOB_UID).get());
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .set(validCreatePayload(BOB_UID))
  );
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).update({
      displayName: "Hijacked Bob",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(aliceDb.collection("users").doc(BOB_UID).delete());

  // Spoofing another UID inside own doc path denied
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .set(validCreatePayload(BOB_UID))
  );
});

// =============================================================================
// 4. Schema Bounds, Immutability & Privilege-Escalation Guards
// =============================================================================

test("Rejects role escalation, shadow fields, and @DocumentId 'id' leakage", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const aliceRef = aliceDb.collection("users").doc(ALICE_UID);

  // Cannot self-assign ADMIN role on create
  await assertFails(
    aliceRef.set(validCreatePayload(ALICE_UID, { accountRole: "ADMIN" }))
  );

  // Cannot smuggle shadow fields or 'id'
  await assertFails(
    aliceRef.set(validCreatePayload(ALICE_UID, { isAdmin: true }))
  );
  await assertFails(
    aliceRef.set(validCreatePayload(ALICE_UID, { id: ALICE_UID }))
  );

  // Seed valid profile and test update guards
  await assertSucceeds(aliceRef.set(validCreatePayload(ALICE_UID)));

  // Valid partial update on full profile (with email/photoUrl present) succeeds
  await assertSucceeds(
    aliceRef.update({
      displayName: "Aarav Updated",
      responseStyle: "CONCISE",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cannot mutate immutable accountRole, uid, or createdAt
  await assertFails(
    aliceRef.update({
      accountRole: "ADMIN",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceRef.update({
      uid: BOB_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceRef.update({
      shadowFlag: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Rejects invalid enums, oversized strings, empty displayName, and future timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const aliceRef = aliceDb.collection("users").doc(ALICE_UID);

  // Empty displayName rejected
  await assertFails(
    aliceRef.set(validCreatePayload(ALICE_UID, { displayName: "" }))
  );

  // Oversized displayName (>120 chars) rejected
  await assertFails(
    aliceRef.set(
      validCreatePayload(ALICE_UID, { displayName: "A".repeat(121) })
    )
  );

  // Oversized email (>254 chars) rejected
  await assertFails(
    aliceRef.set(
      validCreatePayload(ALICE_UID, {
        email: `${"a".repeat(245)}@veltrix.io`,
      })
    )
  );

  // Oversized photoUrl (>1024 chars) rejected
  await assertFails(
    aliceRef.set(
      validCreatePayload(ALICE_UID, {
        photoUrl: `https://example.com/${"x".repeat(1020)}`,
      })
    )
  );

  // Invalid language enum rejected
  await assertFails(
    aliceRef.set(
      validCreatePayload(ALICE_UID, { preferredLanguage: "FRENCH" })
    )
  );

  // Invalid responseStyle enum rejected
  await assertFails(
    aliceRef.set(validCreatePayload(ALICE_UID, { responseStyle: "CHAOTIC" }))
  );

  // Tampered future createdAt / updatedAt rejected (ts <= request.time)
  const futureDate = new Date(Date.now() + 60000);
  await assertFails(
    aliceRef.set(validCreatePayload(ALICE_UID, { createdAt: futureDate }))
  );
  await assertFails(
    aliceRef.set(validCreatePayload(ALICE_UID, { updatedAt: futureDate }))
  );
});

// =============================================================================
// 5. Stage 3 — /users/{userId}/memories/{memoryId} Security & Schema Bounds
// =============================================================================

function validMemoryPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    uid,
    category: "LANGUAGE_STYLE",
    content: "Prefers Hinglish explanations with balanced detail.",
    normalizedKey: "language_style:profile_baseline",
    source: "PROFILE_INIT",
    confidence: 0.95,
    pinned: false,
    createdAt: now,
    updatedAt: now,
    lastReferencedAt: now,
    ...overrides,
  };
}

test("Stage 3: Unauthenticated client cannot read, list, create, update, or delete memories", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("users")
      .doc(ALICE_UID)
      .collection("memories")
      .doc("init_language_style")
      .set(validMemoryPayload(ALICE_UID));
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceMemories = unauthDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("memories");

  await assertFails(aliceMemories.get());
  await assertFails(aliceMemories.doc("init_language_style").get());
  await assertFails(
    aliceMemories.doc("unauth_mem").set(validMemoryPayload(ALICE_UID))
  );
  await assertFails(
    aliceMemories.doc("init_language_style").update({
      content: "Tampered",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(aliceMemories.doc("init_language_style").delete());
});

test("Stage 3: Authenticated owner can list empty memories, create, query ordered list, update, and delete", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const memoriesCol = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("memories");

  // Empty subcollection list must succeed (no existing() inspection in allow list)
  await assertSucceeds(memoriesCol.orderBy("updatedAt", "desc").get());

  // Mirror Kotlin FirestoreMemoryRepository.saveMemory payload (NO @DocumentId 'id' field)
  const memRef = memoriesCol.doc("init_language_style");
  await assertSucceeds(memRef.set(validMemoryPayload(ALICE_UID)));

  // Single get & ordered list matching Kotlin repository query succeed
  await assertSucceeds(memRef.get());
  await assertSucceeds(memoriesCol.orderBy("updatedAt", "desc").limit(50).get());

  // Mirror Kotlin partial update (content, category, pinned, updatedAt, lastReferencedAt)
  await assertSucceeds(
    memRef.update({
      category: "EDUCATIONAL_GOAL",
      content: "Preparing for Class 12 Physics board exams with step-by-step practice.",
      normalizedKey: "educational_goal:class_12_physics",
      pinned: true,
      updatedAt: new Date(Date.now() - 500),
      lastReferencedAt: new Date(Date.now() - 500),
    })
  );

  // Owner deletion succeeds
  await assertSucceeds(memRef.delete());
});

test("Stage 3: Cross-user isolation strictly blocks accessing or modifying another user's memories", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("users")
      .doc(BOB_UID)
      .collection("memories")
      .doc("bob_mem_1")
      .set(validMemoryPayload(BOB_UID, { content: "Bob is learning Rust." }));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobMemories = aliceDb
    .collection("users")
    .doc(BOB_UID)
    .collection("memories");

  await assertFails(bobMemories.get());
  await assertFails(bobMemories.doc("bob_mem_1").get());
  await assertFails(
    bobMemories.doc("injected").set(validMemoryPayload(BOB_UID))
  );
  await assertFails(
    bobMemories.doc("bob_mem_1").update({
      content: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(bobMemories.doc("bob_mem_1").delete());

  // Spoofing another UID inside own subcollection path is rejected
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("memories")
      .doc("spoofed")
      .set(validMemoryPayload(BOB_UID))
  );
});

test("Stage 3: Memory schema enforces bounds, enums, immutability, no 'id' leakage, and non-future timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const memoriesCol = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("memories");

  // Reject @DocumentId 'id' leakage and shadow fields
  await assertFails(
    memoriesCol.doc("m_id_leak").set(validMemoryPayload(ALICE_UID, { id: "m_id_leak" }))
  );
  await assertFails(
    memoriesCol.doc("m_shadow").set(validMemoryPayload(ALICE_UID, { secretToken: "xyz" }))
  );

  // Reject invalid category / source / confidence / content bounds / future timestamp
  await assertFails(
    memoriesCol.doc("m_bad_cat").set(validMemoryPayload(ALICE_UID, { category: "PASSWORD" }))
  );
  await assertFails(
    memoriesCol.doc("m_bad_src").set(validMemoryPayload(ALICE_UID, { source: "SCRAPED" }))
  );
  await assertFails(
    memoriesCol.doc("m_short").set(validMemoryPayload(ALICE_UID, { content: "Hi" }))
  );
  await assertFails(
    memoriesCol.doc("m_long").set(validMemoryPayload(ALICE_UID, { content: "X".repeat(501) }))
  );
  await assertFails(
    memoriesCol.doc("m_conf").set(validMemoryPayload(ALICE_UID, { confidence: 1.5 }))
  );
  await assertFails(
    memoriesCol
      .doc("m_future")
      .set(validMemoryPayload(ALICE_UID, { updatedAt: new Date(Date.now() + 60000) }))
  );

  // Seed valid memory and verify immutable uid / createdAt cannot be mutated
  const memRef = memoriesCol.doc("m_valid");
  await assertSucceeds(memRef.set(validMemoryPayload(ALICE_UID)));

  await assertFails(
    memRef.update({
      uid: BOB_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    memRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

// =============================================================================
// 6. Stage 5 — /users/{userId}/conversations/{conversationId} & Retention Policy
// =============================================================================

function validConversationPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    uid,
    title: "Newton's Second Law Review",
    userPrompt: "Explain Newton's second law with an intuitive cricket example.",
    assistantResponse: "Force equals mass times acceleration (F = ma). When a bowler bowls a heavier ball faster, it takes more force to stop.",
    language: "ENGLISH",
    safetyClassification: "LOW_RISK",
    modeTag: "Gemini 3.8 • 2 mem",
    sourceChannel: "VOICE",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

test("Stage 5: Unauthenticated client cannot read, list, create, update, or delete conversations", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_1")
      .set(validConversationPayload(ALICE_UID));
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceConvs = unauthDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations");

  await assertFails(aliceConvs.get());
  await assertFails(aliceConvs.doc("conv_1").get());
  await assertFails(
    aliceConvs.doc("conv_unauth").set(validConversationPayload(ALICE_UID))
  );
  await assertFails(
    aliceConvs.doc("conv_1").update({
      title: "Tampered",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(aliceConvs.doc("conv_1").delete());
});

test("Stage 5: Authenticated owner can list empty conversations, create, query ordered list, update title/retention, and delete", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const aliceProfileRef = aliceDb.collection("users").doc(ALICE_UID);
  const convsCol = aliceProfileRef.collection("conversations");

  // Owner can set and update historyRetentionPolicy on /users/{uid}
  await assertSucceeds(
    aliceProfileRef.set(validCreatePayload(ALICE_UID, { historyRetentionPolicy: "DAYS_30" }))
  );
  await assertSucceeds(
    aliceProfileRef.update({
      historyRetentionPolicy: "DAYS_7",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Empty subcollection list succeeds
  await assertSucceeds(convsCol.orderBy("createdAt", "desc").limit(100).get());

  // Create mirroring FirestoreConversationRepository.saveConversation (no 'id' field)
  const convRef = convsCol.doc("conv_sync_1");
  await assertSucceeds(convRef.set(validConversationPayload(ALICE_UID)));

  // Get & ordered query succeed
  await assertSucceeds(convRef.get());
  await assertSucceeds(convsCol.orderBy("createdAt", "desc").limit(100).get());

  // Allowed partial update (title + updatedAt only)
  await assertSucceeds(
    convRef.update({
      title: "Physics Revision — F = ma",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Owner delete succeeds
  await assertSucceeds(convRef.delete());
});

test("Stage 5: Cross-user isolation strictly blocks reading, writing, or deleting another user's conversations", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("users")
      .doc(BOB_UID)
      .collection("conversations")
      .doc("bob_conv_1")
      .set(validConversationPayload(BOB_UID));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobConvs = aliceDb
    .collection("users")
    .doc(BOB_UID)
    .collection("conversations");

  await assertFails(bobConvs.get());
  await assertFails(bobConvs.doc("bob_conv_1").get());
  await assertFails(
    bobConvs.doc("injected").set(validConversationPayload(BOB_UID))
  );
  await assertFails(
    bobConvs.doc("bob_conv_1").update({
      title: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(bobConvs.doc("bob_conv_1").delete());

  // Spoofing Bob's UID inside Alice's own subcollection is denied
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("spoofed")
      .set(validConversationPayload(BOB_UID))
  );
});

test("Stage 5: Conversation schema enforces bounds, enums, immutability, no 'id' leakage, and valid retention policy", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const aliceProfileRef = aliceDb.collection("users").doc(ALICE_UID);
  const convsCol = aliceProfileRef.collection("conversations");

  // Invalid historyRetentionPolicy on profile rejected
  await assertFails(
    aliceProfileRef.set(validCreatePayload(ALICE_UID, { historyRetentionPolicy: "FOREVER_999" }))
  );

  // Reject @DocumentId 'id' leakage and shadow fields
  await assertFails(
    convsCol.doc("c_id").set(validConversationPayload(ALICE_UID, { id: "c_id" }))
  );
  await assertFails(
    convsCol.doc("c_shadow").set(validConversationPayload(ALICE_UID, { audioRaw: "bytes" }))
  );

  // Reject invalid enums & oversized fields & future timestamp
  await assertFails(
    convsCol.doc("c_chan").set(validConversationPayload(ALICE_UID, { sourceChannel: "SMS" }))
  );
  await assertFails(
    convsCol.doc("c_safe").set(validConversationPayload(ALICE_UID, { safetyClassification: "UNKNOWN" }))
  );
  await assertFails(
    convsCol.doc("c_prompt").set(validConversationPayload(ALICE_UID, { userPrompt: "x".repeat(4001) }))
  );
  await assertFails(
    convsCol.doc("c_reply").set(validConversationPayload(ALICE_UID, { assistantResponse: "y".repeat(8001) }))
  );
  await assertFails(
    convsCol.doc("c_future").set(validConversationPayload(ALICE_UID, { createdAt: new Date(Date.now() + 60000) }))
  );

  // Seed valid conversation and verify immutable fields cannot be mutated
  const convRef = convsCol.doc("c_valid");
  await assertSucceeds(convRef.set(validConversationPayload(ALICE_UID)));

  await assertFails(
    convRef.update({
      userPrompt: "Rewritten history",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    convRef.update({
      uid: BOB_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    convRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});


