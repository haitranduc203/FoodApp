import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import {
  deepEqualNormalized,
  ImportError,
  importSeedToEmulator,
} from "../import-seed-emulator.mjs";
import { DEFAULT_SEED_PATH, normalizeSeedForRtdb } from "../validate-seed.mjs";
import {
  adminRequest,
  ensureEmulatorAvailable,
  TEST_EMULATOR_URL,
  withTempDirAsync,
} from "./test-helpers.mjs";

const ATOMIC_TEST_NAMESPACE = "demo-uilovefoodapp-test-atomic-rtdb";
const officialSeed = JSON.parse(fs.readFileSync(DEFAULT_SEED_PATH, "utf8"));

test("ATOMIC-01: Valid import performs exactly 1 atomic root PATCH (0 DELETEs) and read-back matches payload", async () => {
  await ensureEmulatorAvailable();

  const recordedRequests = [];
  const spyFetch = async (url, options) => {
    recordedRequests.push({ method: options?.method ?? "GET", url: String(url) });
    return fetch(url, options);
  };

  const res = await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: ATOMIC_TEST_NAMESPACE,
    fetchImpl: spyFetch,
  });

  assert.equal(res.writeRequestCount, 1);
  assert.equal(res.emulatorVerified, true);
  assert.equal(res.readBackCounts.categories, 9);
  assert.equal(res.readBackCounts.foods, 64);
  assert.equal(res.readBackCounts.storeSettingsKeys, 12);

  const dataWrites = recordedRequests.filter(
    (r) => ["PUT", "PATCH", "POST", "DELETE"].includes(r.method) && !r.url.includes("/.settings/rules.json")
  );
  assert.equal(dataWrites.length, 1, `Expected exactly 1 atomic data write, got ${JSON.stringify(dataWrites)}`);
  assert.equal(dataWrites[0].method, "PATCH");
  assert.ok(dataWrites[0].url.includes("/.json?ns="));

  const deleteCalls = recordedRequests.filter((r) => r.method === "DELETE");
  assert.equal(deleteCalls.length, 0, "Normal/atomic import must NEVER send DELETE requests");
});

test("ATOMIC-02: Invalid payload (mutated Category + illegal Firebase key in Foods + mutated StoreSettings) is blocked at BOTH validation layer and atomic Emulator write boundary with ZERO partial update", async () => {
  await ensureEmulatorAvailable();

  // Establish known clean baseline first
  await importSeedToEmulator({ emulatorUrl: TEST_EMULATOR_URL, namespace: ATOMIC_TEST_NAMESPACE });

  const baselineCat = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/Category", "GET")).data;
  const baselineFoods = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/Foods", "GET")).data;
  const baselineStore = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/StoreSettings", "GET")).data;

  // Prepare malformed payload with mutated Category, illegal Foods key "food.001", and mutated StoreSettings
  const malformedSeed = structuredClone(officialSeed);
  malformedSeed.Category.cat_001.name = "MUTATED_CATEGORY_MUST_NOT_COMMIT";
  malformedSeed.StoreSettings.storeName = "MUTATED_STORE_MUST_NOT_COMMIT";
  delete malformedSeed.Foods.food_001;
  malformedSeed.Foods["food.001"] = { ...officialSeed.Foods.food_001, id: "food.001" };

  // Layer 1: Official importer MUST reject at VALIDATION_ERROR BEFORE any network call
  await withTempDirAsync("foodapp-atomic02-", async (tmpDir) => {
    const badSeedFile = path.join(tmpDir, "bad-seed.json");
    fs.writeFileSync(badSeedFile, JSON.stringify(malformedSeed, null, 2), "utf8");

    let fetchCount = 0;
    const spyFetch = async (...args) => {
      fetchCount++;
      return fetch(...args);
    };

    await assert.rejects(
      () =>
        importSeedToEmulator({
          emulatorUrl: TEST_EMULATOR_URL,
          namespace: ATOMIC_TEST_NAMESPACE,
          seedPath: badSeedFile,
          fetchImpl: spyFetch,
        }),
      (err) => err instanceof ImportError && err.code === "VALIDATION_ERROR"
    );
    assert.equal(fetchCount, 0, "Official importer must reject invalid seed before any network call");
  });

  // Layer 2: Isolated raw write-boundary test sending single atomic root PATCH directly to Emulator
  const rawPatchRes = await fetch(
    `${TEST_EMULATOR_URL}/.json?ns=${encodeURIComponent(ATOMIC_TEST_NAMESPACE)}`,
    {
      method: "PATCH",
      headers: {
        Authorization: "Bearer owner",
        "Content-Type": "application/json; charset=utf-8",
      },
      body: JSON.stringify({
        Category: malformedSeed.Category,
        Foods: malformedSeed.Foods,
        StoreSettings: malformedSeed.StoreSettings,
      }),
      redirect: "manual",
    }
  );
  assert.equal(rawPatchRes.status, 400, `Expected Emulator HTTP 400 for illegal key in atomic PATCH, got ${rawPatchRes.status}`);

  // Prove ZERO partial update occurred across all 3 nodes
  const afterCat = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/Category", "GET")).data;
  const afterFoods = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/Foods", "GET")).data;
  const afterStore = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/StoreSettings", "GET")).data;

  assert.equal(deepEqualNormalized(baselineCat, afterCat).equal, true, "Category was partially mutated!");
  assert.equal(deepEqualNormalized(baselineFoods, afterFoods).equal, true, "Foods was partially mutated!");
  assert.equal(deepEqualNormalized(baselineStore, afterStore).equal, true, "StoreSettings was partially mutated!");
});

test("ATOMIC-03: Repeated imports are idempotent, create no duplicates, and preserve non-seed sibling nodes", async () => {
  await ensureEmulatorAvailable();

  const probeVal = { tag: "atomic-03-preserved" };
  await adminRequest(ATOMIC_TEST_NAMESPACE, "/ReviewProbe", "PUT", probeVal);

  const r1 = await importSeedToEmulator({ emulatorUrl: TEST_EMULATOR_URL, namespace: ATOMIC_TEST_NAMESPACE });
  const r2 = await importSeedToEmulator({ emulatorUrl: TEST_EMULATOR_URL, namespace: ATOMIC_TEST_NAMESPACE });
  const r3 = await importSeedToEmulator({ emulatorUrl: TEST_EMULATOR_URL, namespace: ATOMIC_TEST_NAMESPACE });

  assert.deepEqual(r1.readBackCounts, { categories: 9, foods: 64, storeSettingsKeys: 12 });
  assert.deepEqual(r2.readBackCounts, { categories: 9, foods: 64, storeSettingsKeys: 12 });
  assert.deepEqual(r3.readBackCounts, { categories: 9, foods: 64, storeSettingsKeys: 12 });

  const probeAfter = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/ReviewProbe", "GET")).data;
  assert.deepEqual(probeAfter, probeVal);
});

test("ATOMIC-04: Re-importing removes stale extra records inside Category & Foods while preserving non-seed nodes", async () => {
  await ensureEmulatorAvailable();

  const probeVal = { tag: "atomic-04-preserved" };
  await adminRequest(ATOMIC_TEST_NAMESPACE, "/ReviewProbe", "PUT", probeVal);
  await adminRequest(ATOMIC_TEST_NAMESPACE, "/Category/cat_099", "PUT", { id: "cat_099", name: "Extra Cat" });
  await adminRequest(ATOMIC_TEST_NAMESPACE, "/Foods/food_099", "PUT", { id: "food_099", name: "Extra Food" });

  await importSeedToEmulator({ emulatorUrl: TEST_EMULATOR_URL, namespace: ATOMIC_TEST_NAMESPACE });

  const extraCat = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/Category/cat_099", "GET")).data;
  const extraFood = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/Foods/food_099", "GET")).data;
  const catAll = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/Category", "GET")).data;
  const foodsAll = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/Foods", "GET")).data;
  const probeAfter = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/ReviewProbe", "GET")).data;

  assert.equal(extraCat, null, "Stale extra Category entry should be replaced out");
  assert.equal(extraFood, null, "Stale extra Food entry should be replaced out");
  assert.equal(Object.keys(catAll).length, 9);
  assert.equal(Object.keys(foodsAll).length, 64);
  assert.deepEqual(probeAfter, probeVal, "Non-seed node must be preserved");
});

test("ATOMIC-NULLABLE: Optional null fields (rating=null, calories=null) normalize cleanly through atomic import and read-back while preserving 0", async () => {
  await ensureEmulatorAvailable();

  const nullableSeed = structuredClone(officialSeed);
  nullableSeed.Foods.food_001.rating = null;
  nullableSeed.Foods.food_002.calories = null;
  nullableSeed.Foods.food_003.rating = 0;
  nullableSeed.Foods.food_004.calories = 0;

  await withTempDirAsync("foodapp-nullable-", async (tmpDir) => {
    const tempSeedPath = path.join(tmpDir, "nullable-seed.json");
    fs.writeFileSync(tempSeedPath, JSON.stringify(nullableSeed, null, 2), "utf8");

    const importRes = await importSeedToEmulator({
      emulatorUrl: TEST_EMULATOR_URL,
      namespace: ATOMIC_TEST_NAMESPACE,
      seedPath: tempSeedPath,
    });
    assert.equal(importRes.readBackCounts.foods, 64);

    const f1 = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/Foods/food_001", "GET")).data;
    const f2 = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/Foods/food_002", "GET")).data;
    const f3 = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/Foods/food_003", "GET")).data;
    const f4 = (await adminRequest(ATOMIC_TEST_NAMESPACE, "/Foods/food_004", "GET")).data;

    assert.equal("rating" in f1, false, "rating: null must be omitted in RTDB");
    assert.equal("calories" in f2, false, "calories: null must be omitted in RTDB");
    assert.equal(f3.rating, 0, "rating: 0 must be preserved verbatim");
    assert.equal(f4.calories, 0, "calories: 0 must be preserved verbatim");

    const normalized = normalizeSeedForRtdb(nullableSeed);
    assert.equal(deepEqualNormalized(normalized.Foods.food_001, f1).equal, true);
  });

  // Restore clean official seed in atomic test namespace
  await importSeedToEmulator({ emulatorUrl: TEST_EMULATOR_URL, namespace: ATOMIC_TEST_NAMESPACE });
});
