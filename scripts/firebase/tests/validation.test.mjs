import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import {
  DEFAULT_SEED_PATH,
  LEGACY_REPLACED_ASSETS,
  normalizeSeedForRtdb,
  runNegativeSelfTests,
  validateFirebaseKey,
  validateSeedFile,
  validateSeedObject,
} from "../validate-seed.mjs";

const officialSeedRaw = JSON.parse(fs.readFileSync(DEFAULT_SEED_PATH, "utf8"));

test("Official firebase-seed.json passes full validation with 0 errors and 0 warnings", () => {
  const result = validateSeedFile(DEFAULT_SEED_PATH);
  assert.equal(result.valid, true, `Unexpected validation errors: ${result.errors.join("; ")}`);
  assert.equal(result.summary.totalCategories, 9);
  assert.equal(result.summary.totalFoods, 64);
  assert.equal(result.summary.validCategoryImages, 9);
  assert.equal(result.summary.validFoodImages, 64);
  assert.equal(result.summary.totalValidImages, 73);
  assert.equal(result.summary.preservedLegacyAssets, LEGACY_REPLACED_ASSETS.size);
  assert.equal(result.summary.errorCount, 0);
  assert.equal(result.summary.warningCount, 0);
  assert.ok(result.normalizedData);
});

test("All 23 built-in negative and boundary checks (NEG-01..NEG-23) PASS", () => {
  const suite = runNegativeSelfTests(DEFAULT_SEED_PATH);
  assert.equal(suite.results.length, 23);
  for (const item of suite.results) {
    assert.equal(item.passed, true, `${item.id} (${item.name}) failed: ${item.detail}`);
  }
  assert.equal(suite.allPassed, true);
});

test("Firebase key validation rejects all forbidden RTDB characters including '$', control chars, and whitespace", () => {
  for (const bad of ["food.001", "food$001", "food#001", "food[001]", "food/001", " food_001", "food_001 ", "", "food\u00001", "food\u001f1", "food\u007f1"]) {
    assert.equal(validateFirebaseKey(bad).ok, false, `Expected key ${JSON.stringify(bad)} to be rejected`);
  }
  assert.equal(validateFirebaseKey(123).ok, false, "Numeric non-string key must be rejected");
  assert.equal(validateFirebaseKey("food_001").ok, true);
});

test("NEG-14 extended: numeric non-string ID value (id: 0) is rejected", () => {
  const clone = structuredClone(officialSeedRaw);
  clone.Foods.food_001.id = 0;
  const res = validateSeedObject(clone);
  assert.equal(res.valid, false);
  assert.ok(res.errors.some((e) => e.includes('invalid "id"')));
});

test("Generic validation layer supports future catalog expansion beyond 64 foods without fixed seed cap", () => {
  const clone = structuredClone(officialSeedRaw);
  clone.Foods.food_065 = {
    ...clone.Foods.food_001,
    id: "food_065",
    name: "Pizza hải sản đặc biệt mở rộng",
    description: "Món mở rộng thử nghiệm vượt giới hạn 64 món cho danh mục tương lai.",
    imagePath: "https://cdn.example.com/menu/food_065.jpg",
  };

  // Fixed demo mode rejects 65 foods
  const strictRes = validateSeedObject(clone, { strictDemoCatalog: true });
  assert.equal(strictRes.valid, false);
  assert.ok(strictRes.errors.some((e) => e.includes("Demo catalog Foods count mismatch")));

  // Generic Firebase mode allows 65 foods (and arbitrary safe keys when enforceSeedIdFormat: false)
  const genericRes = validateSeedObject(clone, { strictDemoCatalog: false });
  assert.equal(genericRes.valid, true, `Unexpected errors in generic mode: ${genericRes.errors.join("; ")}`);
  assert.equal(genericRes.summary.totalFoods, 65);

  clone.Foods.food_1000_promo = {
    ...clone.Foods.food_001,
    id: "food_1000_promo",
    name: "Combo Tết Đặc Biệt",
    description: "Món dùng khóa dài mở rộng hơn 3 chữ số.",
    imagePath: "https://cdn.example.com/menu/food_1000_promo.jpg",
  };
  const flexibleRes = validateSeedObject(clone, { strictDemoCatalog: false, enforceSeedIdFormat: false });
  assert.equal(flexibleRes.valid, true, `Unexpected errors in flexible generic mode: ${flexibleRes.errors.join("; ")}`);

  // Even in flexible generic mode, illegal Firebase key chars are ALWAYS rejected
  clone.Foods["food.illegal"] = {
    ...clone.Foods.food_001,
    id: "food.illegal",
    name: "Món khóa lỗi",
    description: "Mô tả món khóa lỗi kiểm thử.",
    imagePath: "https://cdn.example.com/menu/bad.jpg",
  };
  const illegalGenericRes = validateSeedObject(clone, { strictDemoCatalog: false, enforceSeedIdFormat: false });
  assert.equal(illegalGenericRes.valid, false);
  assert.ok(illegalGenericRes.errors.some((e) => e.includes("illegal Firebase RTDB key")));
});

test("normalizeSeedForRtdb omits optional null fields cleanly without mutating input and preserves 0/false", () => {
  const input = structuredClone(officialSeedRaw);
  input.Foods.food_001.rating = null;
  input.Foods.food_002.calories = null;
  input.Foods.food_003.rating = 0;
  input.Foods.food_003.calories = 0;
  input.Foods.food_004.isAvailable = false;

  const normalized = normalizeSeedForRtdb(input);

  // Input object was NOT mutated
  assert.equal(input.Foods.food_001.rating, null);
  assert.equal(input.Foods.food_002.calories, null);

  // Normalized output omits optional nulls
  assert.equal("rating" in normalized.Foods.food_001, false);
  assert.equal("calories" in normalized.Foods.food_002, false);

  // Valid 0 and false are preserved verbatim
  assert.equal(normalized.Foods.food_003.rating, 0);
  assert.equal(normalized.Foods.food_003.calories, 0);
  assert.equal(normalized.Foods.food_004.isAvailable, false);
});

import { withTempDir } from "./test-helpers.mjs";

test("Unused asset allowlist strictly permits ONLY the 10 legacy replaced files and warns on any other unreferenced file", () => {
  assert.equal(LEGACY_REPLACED_ASSETS.size, 10);
  assert.equal(LEGACY_REPLACED_ASSETS.has("category/cat4.png"), true);
  assert.equal(LEGACY_REPLACED_ASSETS.has("category/cat9.png"), true);
  assert.equal(LEGACY_REPLACED_ASSETS.has("food/Shrimp Scampi.jpg"), true);
  assert.equal(LEGACY_REPLACED_ASSETS.has("food/unknown_unused.jpg"), false);

  withTempDir("foodapp-unused-asset-", (tmpRoot) => {
    const srcAssets = path.resolve(path.dirname(DEFAULT_SEED_PATH), "..", "..", "app", "src", "main", "assets");
    const dstAssets = path.join(tmpRoot, "app", "src", "main", "assets");
    fs.cpSync(srcAssets, dstAssets, { recursive: true });
    fs.writeFileSync(path.join(dstAssets, "food", "sneaky_unused.jpg"), "dummy", "utf8");

    const res = validateSeedObject(officialSeedRaw, { projectRoot: tmpRoot });
    assert.equal(res.valid, true);
    assert.ok(
      res.warnings.some((w) => w.includes("Unexpected unused food asset on disk: food/sneaky_unused.jpg")),
      `Expected unused asset warning, got: ${JSON.stringify(res.warnings)}`
    );
  });
});
