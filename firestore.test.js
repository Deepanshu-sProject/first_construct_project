const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_supervisor_1";
const BOB_UID = "bob_supervisor_2";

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

function validMaterialLogPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    materialName: "OPC 53 Grade Cement",
    category: "CEMENT",
    unit: "bags",
    dateKey: "2026-12-10",
    zone: "Block A Batching Yard",
    allocatedQty: 120,
    usedQty: 108,
    wastedQty: 6,
    unitCost: 8.5,
    source: "MANUAL",
    notes: "6 bags damaged by morning drizzle",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validCameraPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    name: "Gate 1 Stockpile Cam",
    zone: "North Material Yard",
    feedType: "IP_SNAPSHOT",
    streamUrl: "http://192.168.1.50/snapshot.jpg",
    trackedMaterial: "CEMENT",
    refreshSeconds: 10,
    active: true,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validScanPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    cameraName: "Gate 1 Stockpile Cam",
    zone: "North Material Yard",
    scanMode: "DAILY_COMPARISON",
    dateKey: "2026-12-10",
    summary: "Morning-to-evening shift shows 42 cement bags consumed and 3 torn bags near pallet edge.",
    recommendedAction: "Cover open pallets with waterproof tarpaulin before night shift.",
    materialsCount: 2,
    totalEstimatedUsed: 42,
    totalEstimatedWasted: 3,
    alerts: ["3 torn cement bags exposed to moisture", "Loose rebar offcuts near walkway"],
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/material_logs`).get());
  await assertFails(
    unauthDb
      .collection(`users/${ALICE_UID}/material_logs`)
      .doc("log_1")
      .set(validMaterialLogPayload(ALICE_UID))
  );
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/cameras`).get());
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/cctv_scans`).get());
});

test("Owner can create, list, partially update, and delete MaterialLog", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ref = aliceDb.collection(`users/${ALICE_UID}/material_logs`).doc("log_101");

  await assertSucceeds(ref.set(validMaterialLogPayload(ALICE_UID)));
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/material_logs`).get());
  await assertSucceeds(ref.get());

  // Partial update mirroring Kotlin repository
  await assertSucceeds(
    ref.update({
      usedQty: 110,
      wastedQty: 5,
      notes: "Reclaimed 1 bag",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(ref.delete());
});

test("MaterialLog rejects shadow fields, @DocumentId id key, future timestamps, and immutable createdAt changes", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const logs = aliceDb.collection(`users/${ALICE_UID}/material_logs`);

  // Extra @DocumentId 'id' key rejected
  await assertFails(
    logs.doc("log_bad_id").set(validMaterialLogPayload(ALICE_UID, { id: "log_bad_id" }))
  );

  // Shadow ghost field rejected
  await assertFails(
    logs.doc("log_ghost").set(validMaterialLogPayload(ALICE_UID, { isVerified: true }))
  );

  // Future timestamp rejected
  await assertFails(
    logs
      .doc("log_future")
      .set(validMaterialLogPayload(ALICE_UID, { createdAt: new Date(Date.now() + 60000) }))
  );

  // Invalid category rejected
  await assertFails(
    logs.doc("log_cat").set(validMaterialLogPayload(ALICE_UID, { category: "GOLD_BARS" }))
  );

  // Valid create followed by forbidden createdAt mutation
  await assertSucceeds(logs.doc("log_imm").set(validMaterialLogPayload(ALICE_UID)));
  await assertFails(
    logs.doc("log_imm").update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Cross-user isolation blocks Bob from reading or modifying Alice's logs, cameras, or scans", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db
      .collection(`users/${ALICE_UID}/material_logs`)
      .doc("alice_log")
      .set(validMaterialLogPayload(ALICE_UID));
    await db
      .collection(`users/${ALICE_UID}/cameras`)
      .doc("alice_cam")
      .set(validCameraPayload(ALICE_UID));
    await db
      .collection(`users/${ALICE_UID}/cctv_scans`)
      .doc("alice_scan")
      .set(validScanPayload(ALICE_UID));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection(`users/${ALICE_UID}/material_logs`).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/material_logs`).doc("alice_log").get());
  await assertFails(
    bobDb
      .collection(`users/${ALICE_UID}/material_logs`)
      .doc("alice_log")
      .update({ wastedQty: 999, updatedAt: new Date(Date.now() - 1000) })
  );
  await assertFails(bobDb.collection(`users/${ALICE_UID}/cameras`).doc("alice_cam").delete());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/cctv_scans`).get());
});

test("CctvCamera supports create, toggle active update, edit update, and rejects invalid refreshSeconds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const camRef = aliceDb.collection(`users/${ALICE_UID}/cameras`).doc("cam_north_1");

  await assertSucceeds(camRef.set(validCameraPayload(ALICE_UID)));
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/cameras`).get());

  // Toggle active action
  await assertSucceeds(
    camRef.update({
      active: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Invalid refresh interval (< 2s)
  await assertFails(
    aliceDb
      .collection(`users/${ALICE_UID}/cameras`)
      .doc("cam_bad")
      .set(validCameraPayload(ALICE_UID, { refreshSeconds: 0 }))
  );
});

test("CctvScanReport supports create, list, delete, rejects updates, and enforces alerts bound", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const scanRef = aliceDb.collection(`users/${ALICE_UID}/cctv_scans`).doc("scan_1");

  await assertSucceeds(scanRef.set(validScanPayload(ALICE_UID)));
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/cctv_scans`).get());

  // Scan reports are immutable audit entries
  await assertFails(
    scanRef.update({
      summary: "Tampered report",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Bounded alerts list (max 10)
  const tooManyAlerts = Array.from({ length: 11 }, (_, i) => `Alert ${i}`);
  await assertFails(
    aliceDb
      .collection(`users/${ALICE_UID}/cctv_scans`)
      .doc("scan_overflow")
      .set(validScanPayload(ALICE_UID, { alerts: tooManyAlerts }))
  );

  await assertSucceeds(scanRef.delete());
});
