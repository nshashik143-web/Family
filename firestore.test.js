const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_family_owner";
const BOB_UID = "bob_other_user";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validMemberPayload(uid, overrides = {}) {
  const past = new Date(Date.now() - 5000);
  return {
    userId: uid,
    name: "Grandpa Rao",
    years: "1945–2018",
    spouse: "Grandma Rao",
    parentId: "",
    photoDataUrl: "",
    notes: "Loved morning filter coffee and Sunday cricket.",
    sortOrder: 0,
    createdAt: past,
    updatedAt: past,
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

test("Unauthenticated user cannot read, list, or write family members", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("members").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("members").doc("m1").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("members").doc("m1").set(validMemberPayload(ALICE_UID))
  );
});

test("Authenticated owner can create, list, get, partially update, and delete members", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const membersRef = aliceDb.collection("users").doc(ALICE_UID).collection("members");

  // Empty collection list succeeds
  await assertSucceeds(membersRef.get());

  // Create root and child member (mirroring Kotlin payload without @DocumentId 'id')
  await assertSucceeds(membersRef.doc("member_1").set(validMemberPayload(ALICE_UID)));
  await assertSucceeds(
    membersRef.doc("member_2").set(
      validMemberPayload(ALICE_UID, {
        name: "Arjun",
        years: "1974–",
        spouse: "Meera",
        parentId: "member_1",
        notes: "Archivist of the family photo trunks.",
        sortOrder: 1,
      })
    )
  );

  // List & get succeed
  await assertSucceeds(membersRef.get());
  await assertSucceeds(membersRef.doc("member_1").get());

  // Partial update preserves immutable userId & createdAt
  await assertSucceeds(
    membersRef.doc("member_1").update({
      notes: "Loved morning filter coffee, classical music, and Sunday cricket.",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Delete succeeds
  await assertSucceeds(membersRef.doc("member_2").delete());
});

test("Cross-user reads, lists, writes, updates, and deletes are rejected", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context
      .firestore()
      .collection("users")
      .doc(BOB_UID)
      .collection("members")
      .doc("bob_root")
      .set(validMemberPayload(BOB_UID, { name: "Grandpa Patel" }));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobMembersRef = aliceDb.collection("users").doc(BOB_UID).collection("members");

  await assertFails(bobMembersRef.get());
  await assertFails(bobMembersRef.doc("bob_root").get());
  await assertFails(bobMembersRef.doc("alice_inject").set(validMemberPayload(ALICE_UID)));
  await assertFails(bobMembersRef.doc("bob_root").update({ name: "Hijacked", updatedAt: new Date(Date.now() - 1000) }));
  await assertFails(bobMembersRef.doc("bob_root").delete());
});

test("Rejects @DocumentId 'id' field, extra ghost fields, spoofed userId, and immutable mutations", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const membersRef = aliceDb.collection("users").doc(ALICE_UID).collection("members");

  await assertSucceeds(membersRef.doc("member_1").set(validMemberPayload(ALICE_UID)));

  // Reject 'id' field in payload
  await assertFails(
    membersRef.doc("member_bad_id").set({
      ...validMemberPayload(ALICE_UID),
      id: "member_bad_id",
    })
  );

  // Reject ghost field
  await assertFails(
    membersRef.doc("member_ghost").set({
      ...validMemberPayload(ALICE_UID),
      isAdmin: true,
    })
  );

  // Reject spoofed userId
  await assertFails(
    membersRef.doc("member_spoof").set(validMemberPayload(BOB_UID))
  );

  // Reject future timestamp
  await assertFails(
    membersRef.doc("member_future").set(
      validMemberPayload(ALICE_UID, {
        createdAt: new Date(Date.now() + 120000),
        updatedAt: new Date(Date.now() + 120000),
      })
    )
  );

  // Reject mutating createdAt or userId
  await assertFails(
    membersRef.doc("member_1").update({
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    membersRef.doc("member_1").update({
      userId: BOB_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject invalid parentId format, empty name, and oversized fields
  await assertFails(membersRef.doc("member_empty_name").set(validMemberPayload(ALICE_UID, { name: "" })));
  await assertFails(membersRef.doc("member_bad_parent").set(validMemberPayload(ALICE_UID, { parentId: "../other" })));
  await assertFails(membersRef.doc("member_huge_notes").set(validMemberPayload(ALICE_UID, { notes: "a".repeat(2001) })));
  await assertFails(
    membersRef.doc("member_huge_photo").set(validMemberPayload(ALICE_UID, { photoDataUrl: "a".repeat(300001) }))
  );
});

test("Rejects poisoned document IDs and out-of-range sortOrder", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const membersRef = aliceDb.collection("users").doc(ALICE_UID).collection("members");

  await assertFails(membersRef.doc("bad id spaces").set(validMemberPayload(ALICE_UID)));
  await assertFails(membersRef.doc("a".repeat(129)).set(validMemberPayload(ALICE_UID)));
  await assertFails(membersRef.doc("m_neg").set(validMemberPayload(ALICE_UID, { sortOrder: -1 })));
  await assertFails(membersRef.doc("m_big").set(validMemberPayload(ALICE_UID, { sortOrder: 1000001 })));
});
