#!/usr/bin/env node
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
export const DEFAULT_PROJECT_ROOT = path.resolve(__dirname, "..", "..");
export const DEFAULT_SEED_PATH = path.join(DEFAULT_PROJECT_ROOT, "docs", "seed", "firebase-seed.json");

export const EXPECTED_CATEGORY_COUNT = 9;
export const EXPECTED_FOOD_COUNT = 64;
const EXPECTED_SHIPPING_FEE_VND = 15000;
const EXPECTED_FREE_SHIPPING_THRESHOLD_VND = 150000;
const EXPECTED_TIMEZONE = "Asia/Ho_Chi_Minh";

export const CATEGORY_ID_REGEX = /^cat_[0-9]{3}$/;
export const FOOD_ID_REGEX = /^food_[0-9]{3}$/;
const FIREBASE_FORBIDDEN_KEY_CHARS = /[.$#\[\]\/\x00-\x1f\x7f]/;
const FIREBASE_MAX_KEY_BYTES = 768;

/**
 * Exact 10 original assets retained in app/src/main/assets/ solely to preserve
 * compatibility with live old Firebase RTDB (asia-southeast1) until Task 3.2
 * migrates the Android app to the new schema. Any OTHER unreferenced asset on disk
 * still fails/warns validation.
 */
export const LEGACY_REPLACED_ASSETS = new Set([
  "category/cat4.png",
  "category/cat9.png",
  "food/Four Cheese Delight.jpg",
  "food/Southern-Style Chicken Biscuit.jpg",
  "food/Garlic Parmesan Chicken.jpg",
  "food/Kimchi Hot Dog.jpg",
  "food/Spicy Tuna Roll.jpg",
  "food/Smoked BBQ Brisket.jpg",
  "food/Bacon-Wrapped Filet Mignon.jpg",
  "food/Shrimp Scampi.jpg",
]);

const ALLOWED_ROOT_KEYS = new Set(["Category", "Foods", "StoreSettings"]);
const ALLOWED_CATEGORY_KEYS = new Set(["id", "name", "imagePath"]);
const REQUIRED_CATEGORY_KEYS = ["id", "name", "imagePath"];

const ALLOWED_FOOD_KEYS = new Set([
  "id",
  "categoryId",
  "name",
  "description",
  "priceVnd",
  "imagePath",
  "rating",
  "preparationTimeMinutes",
  "calories",
  "isActive",
  "isAvailable",
  "isFeatured",
  "createdAt",
  "updatedAt",
]);
export const OPTIONAL_FOOD_KEYS = new Set(["rating", "calories"]);
const REQUIRED_FOOD_KEYS = [...ALLOWED_FOOD_KEYS].filter((k) => !OPTIONAL_FOOD_KEYS.has(k));

const ALLOWED_STORE_KEYS = new Set([
  "storeName",
  "address",
  "phone",
  "isAcceptingOrders",
  "openingTime",
  "closingTime",
  "timezone",
  "shippingFeeVnd",
  "freeShippingThresholdVnd",
  "minimumOrderVnd",
  "estimatedPreparationMinutes",
  "updatedAt",
]);
const REQUIRED_STORE_KEYS = [...ALLOWED_STORE_KEYS];

const FORBIDDEN_LEGACY_KEYS = new Set([
  "Id",
  "CategoryId",
  "Title",
  "Description",
  "Price",
  "PriceId",
  "LocationId",
  "LocationsId",
  "TimeId",
  "TimeValue",
  "BestFood",
  "Star",
  "Calorie",
  "ImagePath",
  "Name",
  "numberInCart",
]);

const SECRET_PATTERNS = [
  { name: "Private key PEM", regex: /-----BEGIN [A-Z ]*PRIVATE KEY-----/ },
  { name: "Google API key", regex: /\bAIza[0-9A-Za-z_-]{35}\b/ },
  { name: "Google OAuth token", regex: /\bya29\.[0-9A-Za-z_-]+/ },
  { name: "Service account JSON", regex: /"type"\s*:\s*"service_account"/ },
  { name: "Private key ID", regex: /"private_key_id"\s*:/ },
];

function isPlainObject(value) {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function isNonEmptyString(value) {
  return typeof value === "string" && value.trim().length > 0;
}

function isSafePositiveInt(value) {
  return typeof value === "number" && Number.isSafeInteger(value) && value > 0;
}

function isSafeNonNegativeInt(value) {
  return typeof value === "number" && Number.isSafeInteger(value) && value >= 0;
}

/**
 * Validates Firebase Realtime Database key/ID constraints:
 * - Non-empty string
 * - No leading/trailing whitespace
 * - No forbidden RTDB key chars (., $, #, [, ], /) or ASCII control chars (0x00-0x1F, 0x7F)
 * - <= 768 UTF-8 bytes
 */
export function validateFirebaseKey(key, expectedRegex = null) {
  if (typeof key !== "string" || key.length === 0) {
    return { ok: false, reason: "must be a non-empty string" };
  }
  if (key !== key.trim()) {
    return { ok: false, reason: `contains leading or trailing whitespace (${JSON.stringify(key)})` };
  }
  if (FIREBASE_FORBIDDEN_KEY_CHARS.test(key)) {
    return {
      ok: false,
      reason: `contains illegal Firebase RTDB key or control character (${JSON.stringify(key)})`,
    };
  }
  if (Buffer.byteLength(key, "utf8") > FIREBASE_MAX_KEY_BYTES) {
    return { ok: false, reason: `exceeds Firebase RTDB 768-byte key limit` };
  }
  if (expectedRegex && !expectedRegex.test(key)) {
    return {
      ok: false,
      reason: `does not match required ID format ${expectedRegex} (got ${JSON.stringify(key)})`,
    };
  }
  return { ok: true };
}

/**
 * Pure normalization aligned with Firebase Realtime Database null-removal semantics.
 * - Never mutates the input object.
 * - Omits optional fields (`rating`, `calories`) when their value is `null` or `undefined`.
 * - Preserves valid falsy/zero values (`0`, `false`) verbatim.
 */
export function normalizeSeedForRtdb(seed) {
  if (!isPlainObject(seed)) return seed;

  const normalizedCategory = isPlainObject(seed.Category)
    ? Object.fromEntries(
        Object.entries(seed.Category).map(([key, cat]) => [
          key,
          isPlainObject(cat) ? { ...cat } : cat,
        ])
      )
    : seed.Category;

  const normalizedFoods = isPlainObject(seed.Foods)
    ? Object.fromEntries(
        Object.entries(seed.Foods).map(([key, food]) => {
          if (!isPlainObject(food)) return [key, food];
          const copy = {};
          for (const [field, val] of Object.entries(food)) {
            if (OPTIONAL_FOOD_KEYS.has(field) && (val === null || val === undefined)) {
              continue;
            }
            copy[field] = val;
          }
          return [key, copy];
        })
      )
    : seed.Foods;

  const normalizedStore = isPlainObject(seed.StoreSettings)
    ? { ...seed.StoreSettings }
    : seed.StoreSettings;

  return {
    Category: normalizedCategory,
    Foods: normalizedFoods,
    StoreSettings: normalizedStore,
  };
}

/**
 * Verifies exact case-sensitive existence of an asset inside app/src/main/assets
 * (Windows fs.existsSync is case-insensitive, whereas Android APK AssetManager is case-sensitive).
 */
function verifyAssetPathCaseSensitive(assetsRoot, relativeUriPath) {
  if (!relativeUriPath || relativeUriPath.includes("\\")) {
    return { ok: false, reason: "Asset path contains empty path or backslash" };
  }
  if (/[\s\x00-\x1f]/.test(relativeUriPath)) {
    return { ok: false, reason: "Asset URI must percent-encode spaces and control characters" };
  }

  const rawSegments = relativeUriPath.split("/");
  if (rawSegments.some((seg) => seg.length === 0)) {
    return { ok: false, reason: "Asset URI contains empty path segment" };
  }

  const decodedSegments = [];
  for (const seg of rawSegments) {
    let decoded;
    try {
      decoded = decodeURIComponent(seg);
    } catch {
      return { ok: false, reason: `Malformed percent-encoding in segment "${seg}"` };
    }
    if (
      decoded === "." ||
      decoded === ".." ||
      decoded.includes("/") ||
      decoded.includes("\\") ||
      decoded.includes("\0")
    ) {
      return { ok: false, reason: `Path traversal or illegal separator in segment "${seg}"` };
    }
    decodedSegments.push(decoded);
  }

  const resolvedTarget = path.resolve(assetsRoot, ...decodedSegments);
  const resolvedRootWithSep = path.resolve(assetsRoot) + path.sep;
  if (!resolvedTarget.startsWith(resolvedRootWithSep)) {
    return { ok: false, reason: "Resolved asset path escapes app/src/main/assets" };
  }

  let currentDir = path.resolve(assetsRoot);
  for (let i = 0; i < decodedSegments.length; i++) {
    const targetName = decodedSegments[i];
    if (!fs.existsSync(currentDir) || !fs.statSync(currentDir).isDirectory()) {
      return { ok: false, reason: `Asset directory missing: ${currentDir}` };
    }
    const entries = fs.readdirSync(currentDir);
    if (!entries.includes(targetName)) {
      const ciMatch = entries.find((e) => e.toLowerCase() === targetName.toLowerCase());
      if (ciMatch) {
        return {
          ok: false,
          reason: `Case mismatch for asset "${targetName}" (actual file on disk is "${ciMatch}")`,
        };
      }
      return { ok: false, reason: `Asset file does not exist: ${decodedSegments.join("/")}` };
    }
    currentDir = path.join(currentDir, targetName);
  }

  if (!fs.statSync(currentDir).isFile()) {
    return { ok: false, reason: `Asset target is not a file: ${decodedSegments.join("/")}` };
  }
  return { ok: true, relativeAsset: decodedSegments.join("/") };
}

function validateImagePath(imagePath, assetsRoot, expectedAssetSubfolder) {
  if (!isNonEmptyString(imagePath)) {
    return { ok: false, reason: "imagePath must be a non-empty string" };
  }
  const assetPrefix = "file:///android_asset/";
  if (imagePath.startsWith(assetPrefix)) {
    const rel = imagePath.slice(assetPrefix.length);
    const check = verifyAssetPathCaseSensitive(assetsRoot, rel);
    if (!check.ok) return check;
    if (expectedAssetSubfolder && !check.relativeAsset.startsWith(`${expectedAssetSubfolder}/`)) {
      return {
        ok: false,
        reason: `Expected asset under "${expectedAssetSubfolder}/", got "${check.relativeAsset}"`,
      };
    }
    return { ok: true, kind: "asset", relativeAsset: check.relativeAsset };
  }

  if (imagePath.startsWith("https://")) {
    try {
      const parsed = new URL(imagePath);
      if (parsed.protocol !== "https:" || !parsed.hostname || parsed.hostname.includes("..")) {
        return { ok: false, reason: `Invalid HTTPS image URL: ${imagePath}` };
      }
      return { ok: true, kind: "https", url: parsed.toString() };
    } catch {
      return { ok: false, reason: `Malformed HTTPS image URL: ${imagePath}` };
    }
  }

  return {
    ok: false,
    reason: `imagePath must start with "file:///android_asset/" or "https://" (got "${imagePath}")`,
  };
}

/**
 * Layer 1: Generic Firebase Realtime Database data validation (extensible for future catalogs).
 */
function validateGenericFirebaseData(seed, { assetsRoot, enforceSeedIdFormat, errors, warnings }) {
  const catIdPattern = enforceSeedIdFormat ? CATEGORY_ID_REGEX : null;
  const foodIdPattern = enforceSeedIdFormat ? FOOD_ID_REGEX : null;
  const serialized = JSON.stringify(seed);
  if (typeof serialized === "string") {
    if (serialized.includes("\uFFFD")) {
      errors.push("Encoding error: seed contains Unicode replacement character (U+FFFD)");
    }
    for (const pat of SECRET_PATTERNS) {
      if (pat.regex.test(serialized)) {
        errors.push(`Security violation: detected ${pat.name} pattern inside seed data`);
      }
    }
  }

  if (!isPlainObject(seed)) {
    errors.push("Root JSON must be a plain object (not array or primitive)");
    return null;
  }

  for (const required of ALLOWED_ROOT_KEYS) {
    if (!(required in seed) || seed[required] === null) {
      errors.push(`Missing or null required top-level node "${required}"`);
    }
  }
  for (const key of Object.keys(seed)) {
    if (!ALLOWED_ROOT_KEYS.has(key)) {
      errors.push(`Unexpected top-level node "${key}" (only Category, Foods, StoreSettings allowed)`);
    }
  }

  const categoryNode = seed.Category;
  const foodsNode = seed.Foods;
  const storeNode = seed.StoreSettings;

  if (!isPlainObject(categoryNode)) {
    errors.push("Node 'Category' must be a keyed JSON object (not an array or null)");
  }
  if (!isPlainObject(foodsNode)) {
    errors.push("Node 'Foods' must be a keyed JSON object (not an array or null)");
  }
  if (!isPlainObject(storeNode)) {
    errors.push("Node 'StoreSettings' must be a JSON object (not null)");
  }

  const seenGlobalIds = new Set();
  const categoryIds = new Set();
  const categoryNames = new Set();
  const usedCategoryAssets = new Map();
  let validCategoryImages = 0;

  if (isPlainObject(categoryNode)) {
    for (const [firebaseKey, cat] of Object.entries(categoryNode)) {
      const ctx = `Category.${JSON.stringify(firebaseKey)}`;
      const keyCheck = validateFirebaseKey(firebaseKey, catIdPattern);
      if (!keyCheck.ok) {
        errors.push(`${ctx}: invalid Firebase key — ${keyCheck.reason}`);
      }

      if (!isPlainObject(cat)) {
        errors.push(`${ctx}: must be an object`);
        continue;
      }
      for (const reqField of REQUIRED_CATEGORY_KEYS) {
        if (cat[reqField] === null || cat[reqField] === undefined) {
          errors.push(`${ctx}: required field "${reqField}" must not be null or undefined`);
        }
      }
      for (const field of Object.keys(cat)) {
        if (FORBIDDEN_LEGACY_KEYS.has(field)) {
          errors.push(`${ctx}: contains forbidden legacy field "${field}"`);
        } else if (!ALLOWED_CATEGORY_KEYS.has(field)) {
          errors.push(`${ctx}: contains unknown field "${field}"`);
        }
      }

      const idCheck = validateFirebaseKey(cat.id, catIdPattern);
      if (!idCheck.ok) {
        errors.push(`${ctx}: invalid "id" — ${idCheck.reason}`);
      } else {
        if (cat.id !== firebaseKey) {
          errors.push(`${ctx}: "id" (${JSON.stringify(cat.id)}) must match Firebase key ${JSON.stringify(firebaseKey)}`);
        }
        if (seenGlobalIds.has(cat.id)) {
          errors.push(`${ctx}: duplicate id "${cat.id}"`);
        }
        seenGlobalIds.add(cat.id);
        if (keyCheck.ok) {
          categoryIds.add(firebaseKey);
        }
      }

      if (!isNonEmptyString(cat.name)) {
        errors.push(`${ctx}: "name" must be a non-empty string`);
      } else {
        if (cat.name !== cat.name.trim()) {
          warnings.push(`${ctx}: "name" has leading/trailing whitespace`);
        }
        const norm = cat.name.trim().toLowerCase();
        if (categoryNames.has(norm)) {
          errors.push(`${ctx}: duplicate category name "${cat.name}"`);
        }
        categoryNames.add(norm);
      }

      const imgRes = validateImagePath(cat.imagePath, assetsRoot, "category");
      if (!imgRes.ok) {
        errors.push(`${ctx}: invalid imagePath — ${imgRes.reason}`);
      } else {
        validCategoryImages++;
        if (imgRes.kind === "asset") {
          const prev = usedCategoryAssets.get(imgRes.relativeAsset);
          if (prev) {
            errors.push(`${ctx}: duplicate category asset "${imgRes.relativeAsset}" already used by ${prev}`);
          } else {
            usedCategoryAssets.set(imgRes.relativeAsset, firebaseKey);
          }
        }
      }
    }
  }

  let activeAndAvailableCount = 0;
  let outOfStockCount = 0;
  let hiddenCount = 0;
  let featuredCount = 0;
  let validFoodImages = 0;
  const foodIds = new Set();
  const foodNames = new Set();
  const foodDescriptions = new Set();
  const usedFoodAssets = new Map();
  const distinctPrices = new Set();
  const activeAvailablePerCategory = new Map();

  if (isPlainObject(foodsNode)) {
    for (const [firebaseKey, food] of Object.entries(foodsNode)) {
      const ctx = `Foods.${JSON.stringify(firebaseKey)}`;
      const keyCheck = validateFirebaseKey(firebaseKey, foodIdPattern);
      if (!keyCheck.ok) {
        errors.push(`${ctx}: invalid Firebase key — ${keyCheck.reason}`);
      }

      if (!isPlainObject(food)) {
        errors.push(`${ctx}: must be an object`);
        continue;
      }

      for (const reqField of REQUIRED_FOOD_KEYS) {
        if (food[reqField] === null || food[reqField] === undefined) {
          errors.push(`${ctx}: required field "${reqField}" must not be null or undefined`);
        }
      }

      for (const field of Object.keys(food)) {
        if (FORBIDDEN_LEGACY_KEYS.has(field)) {
          errors.push(`${ctx}: contains forbidden legacy field "${field}"`);
        } else if (!ALLOWED_FOOD_KEYS.has(field)) {
          errors.push(`${ctx}: contains unknown field "${field}"`);
        }
      }

      const idCheck = validateFirebaseKey(food.id, foodIdPattern);
      if (!idCheck.ok) {
        errors.push(`${ctx}: invalid "id" — ${idCheck.reason}`);
      } else {
        if (food.id !== firebaseKey) {
          errors.push(`${ctx}: "id" (${JSON.stringify(food.id)}) must match Firebase key ${JSON.stringify(firebaseKey)}`);
        }
        if (seenGlobalIds.has(food.id)) {
          errors.push(`${ctx}: duplicate id "${food.id}"`);
        }
        seenGlobalIds.add(food.id);
        if (keyCheck.ok) {
          foodIds.add(firebaseKey);
        }
      }

      const catIdCheck = validateFirebaseKey(food.categoryId, catIdPattern);
      if (!catIdCheck.ok) {
        errors.push(`${ctx}: invalid "categoryId" — ${catIdCheck.reason}`);
      } else if (!categoryIds.has(food.categoryId)) {
        errors.push(`${ctx}: orphan food — categoryId "${food.categoryId}" does not exist in Category`);
      }

      if (!isNonEmptyString(food.name)) {
        errors.push(`${ctx}: "name" must be a non-empty string`);
      } else {
        if (/^(món|mon|food|item)\s*\d+$/i.test(food.name.trim())) {
          errors.push(`${ctx}: generic placeholder name "${food.name}" is not allowed`);
        }
        if (/lorem ipsum/i.test(food.name)) {
          errors.push(`${ctx}: "name" contains Lorem Ipsum`);
        }
        const normName = food.name.trim().toLowerCase();
        if (foodNames.has(normName)) {
          errors.push(`${ctx}: duplicate food name "${food.name}"`);
        }
        foodNames.add(normName);
      }

      if (!isNonEmptyString(food.description)) {
        errors.push(`${ctx}: "description" must be a non-empty string`);
      } else {
        if (/lorem ipsum/i.test(food.description)) {
          errors.push(`${ctx}: "description" contains Lorem Ipsum`);
        }
        if (food.description !== food.description.trim()) {
          warnings.push(`${ctx}: "description" has leading or trailing whitespace`);
        }
        const normDesc = food.description.trim().toLowerCase();
        if (foodDescriptions.has(normDesc)) {
          errors.push(`${ctx}: duplicate food description reused across multiple items`);
        }
        foodDescriptions.add(normDesc);
      }

      if (!isSafePositiveInt(food.priceVnd)) {
        errors.push(`${ctx}: "priceVnd" must be a positive integer VND (got ${JSON.stringify(food.priceVnd)})`);
      } else {
        distinctPrices.add(food.priceVnd);
        if (food.priceVnd % 1000 !== 0) {
          warnings.push(`${ctx}: "priceVnd" (${food.priceVnd}) is not rounded to 1,000 VND`);
        }
      }

      // Optional field: rating (omitted or null -> omitted in RTDB; 0..5 preserved)
      if (food.rating !== undefined && food.rating !== null) {
        if (typeof food.rating !== "number" || !Number.isFinite(food.rating) || food.rating < 0 || food.rating > 5) {
          errors.push(`${ctx}: "rating" must be a number between 0 and 5 (got ${JSON.stringify(food.rating)})`);
        }
      }

      if (!isSafePositiveInt(food.preparationTimeMinutes)) {
        errors.push(
          `${ctx}: "preparationTimeMinutes" must be a positive integer (got ${JSON.stringify(food.preparationTimeMinutes)})`
        );
      }

      // Optional field: calories (omitted or null -> omitted in RTDB; >= 0 integer preserved)
      if (food.calories !== undefined && food.calories !== null) {
        if (!isSafeNonNegativeInt(food.calories)) {
          errors.push(`${ctx}: "calories" must be a non-negative integer (got ${JSON.stringify(food.calories)})`);
        }
      }

      for (const boolField of ["isActive", "isAvailable", "isFeatured"]) {
        if (typeof food[boolField] !== "boolean") {
          errors.push(`${ctx}: "${boolField}" must be a boolean (got ${typeof food[boolField]})`);
        }
      }

      if (
        typeof food.isActive === "boolean" &&
        typeof food.isAvailable === "boolean" &&
        typeof food.isFeatured === "boolean"
      ) {
        if (!food.isActive) {
          hiddenCount++;
          if (food.isFeatured) {
            errors.push(`${ctx}: hidden item (isActive=false) must not have isFeatured=true`);
          }
        } else if (!food.isAvailable) {
          outOfStockCount++;
          if (food.isFeatured) {
            warnings.push(`${ctx}: out-of-stock item has isFeatured=true`);
          }
        } else {
          activeAndAvailableCount++;
          activeAvailablePerCategory.set(
            food.categoryId,
            (activeAvailablePerCategory.get(food.categoryId) ?? 0) + 1
          );
        }
        if (food.isFeatured) {
          featuredCount++;
        }
      }

      if (!isSafePositiveInt(food.createdAt)) {
        errors.push(`${ctx}: "createdAt" must be a positive integer epoch ms (got ${JSON.stringify(food.createdAt)})`);
      }
      if (!isSafePositiveInt(food.updatedAt)) {
        errors.push(`${ctx}: "updatedAt" must be a positive integer epoch ms (got ${JSON.stringify(food.updatedAt)})`);
      }
      if (isSafePositiveInt(food.createdAt) && isSafePositiveInt(food.updatedAt) && food.updatedAt < food.createdAt) {
        errors.push(`${ctx}: "updatedAt" (${food.updatedAt}) must be >= "createdAt" (${food.createdAt})`);
      }

      const imgRes = validateImagePath(food.imagePath, assetsRoot, "food");
      if (!imgRes.ok) {
        errors.push(`${ctx}: invalid imagePath — ${imgRes.reason}`);
      } else {
        validFoodImages++;
        if (imgRes.kind === "asset") {
          const prev = usedFoodAssets.get(imgRes.relativeAsset);
          if (prev) {
            errors.push(`${ctx}: duplicate food asset "${imgRes.relativeAsset}" already used by ${prev}`);
          } else {
            usedFoodAssets.set(imgRes.relativeAsset, firebaseKey);
          }
        }
      }
    }
  }

  // Validate StoreSettings
  if (isPlainObject(storeNode)) {
    for (const reqField of REQUIRED_STORE_KEYS) {
      if (storeNode[reqField] === null || storeNode[reqField] === undefined) {
        errors.push(`StoreSettings.${reqField}: required field must not be null or undefined`);
      }
    }
    for (const field of Object.keys(storeNode)) {
      if (!ALLOWED_STORE_KEYS.has(field)) {
        errors.push(`StoreSettings: contains unknown field "${field}"`);
      }
    }
    for (const strField of ["storeName", "address", "phone"]) {
      if (!isNonEmptyString(storeNode[strField])) {
        errors.push(`StoreSettings.${strField}: must be a non-empty string`);
      }
    }
    if (typeof storeNode.isAcceptingOrders !== "boolean") {
      errors.push(`StoreSettings.isAcceptingOrders: must be a boolean (got ${typeof storeNode.isAcceptingOrders})`);
    }
    const timeRegex = /^([01]\d|2[0-3]):[0-5]\d$/;
    if (typeof storeNode.openingTime !== "string" || !timeRegex.test(storeNode.openingTime)) {
      errors.push(`StoreSettings.openingTime: must match HH:mm 24h format (got ${JSON.stringify(storeNode.openingTime)})`);
    }
    if (typeof storeNode.closingTime !== "string" || !timeRegex.test(storeNode.closingTime)) {
      errors.push(`StoreSettings.closingTime: must match HH:mm 24h format (got ${JSON.stringify(storeNode.closingTime)})`);
    }
    if (storeNode.timezone !== EXPECTED_TIMEZONE) {
      errors.push(`StoreSettings.timezone: expected "${EXPECTED_TIMEZONE}", got ${JSON.stringify(storeNode.timezone)}`);
    } else {
      try {
        Intl.DateTimeFormat(undefined, { timeZone: storeNode.timezone });
      } catch {
        errors.push(`StoreSettings.timezone: invalid IANA timezone "${storeNode.timezone}"`);
      }
    }
    if (!isSafePositiveInt(storeNode.shippingFeeVnd) || storeNode.shippingFeeVnd !== EXPECTED_SHIPPING_FEE_VND) {
      errors.push(
        `StoreSettings.shippingFeeVnd: expected integer ${EXPECTED_SHIPPING_FEE_VND}, got ${JSON.stringify(storeNode.shippingFeeVnd)}`
      );
    }
    if (
      !isSafePositiveInt(storeNode.freeShippingThresholdVnd) ||
      storeNode.freeShippingThresholdVnd !== EXPECTED_FREE_SHIPPING_THRESHOLD_VND
    ) {
      errors.push(
        `StoreSettings.freeShippingThresholdVnd: expected integer ${EXPECTED_FREE_SHIPPING_THRESHOLD_VND}, got ${JSON.stringify(storeNode.freeShippingThresholdVnd)}`
      );
    }
    if (!isSafeNonNegativeInt(storeNode.minimumOrderVnd)) {
      errors.push(
        `StoreSettings.minimumOrderVnd: must be a non-negative integer (got ${JSON.stringify(storeNode.minimumOrderVnd)})`
      );
    }
    if (!isSafePositiveInt(storeNode.estimatedPreparationMinutes)) {
      errors.push(
        `StoreSettings.estimatedPreparationMinutes: must be a positive integer (got ${JSON.stringify(storeNode.estimatedPreparationMinutes)})`
      );
    }
    if (!isSafePositiveInt(storeNode.updatedAt)) {
      errors.push(`StoreSettings.updatedAt: must be a positive integer epoch ms (got ${JSON.stringify(storeNode.updatedAt)})`);
    }
  }

  return {
    categoryIds,
    foodIds,
    usedCategoryAssets,
    usedFoodAssets,
    distinctPrices,
    activeAvailablePerCategory,
    counts: {
      categories: isPlainObject(categoryNode) ? Object.keys(categoryNode).length : 0,
      foods: isPlainObject(foodsNode) ? Object.keys(foodsNode).length : 0,
      activeAndAvailable: activeAndAvailableCount,
      outOfStock: outOfStockCount,
      hidden: hiddenCount,
      featured: featuredCount,
      validCategoryImages,
      validFoodImages,
    },
  };
}

/**
 * Layer 2: Fixed demo seed catalog rules (9 categories cat_001..cat_009, 64 foods food_001..food_064,
 * required demo scenarios, and disk asset inventory tracking with explicit 10-file legacy allowlist).
 * Separated from Layer 1 so future catalogs with >64 items can disable `strictDemoCatalog`.
 */
function validateDemoSeedCatalog(
  seed,
  genericStats,
  { assetsRoot, expectedCategoryCount, expectedFoodCount, errors, warnings }
) {
  const { categoryIds, foodIds, usedCategoryAssets, usedFoodAssets, distinctPrices, activeAvailablePerCategory, counts } =
    genericStats;

  if (counts.categories !== expectedCategoryCount) {
    errors.push(`Demo catalog Category count mismatch: expected ${expectedCategoryCount}, got ${counts.categories}`);
  }
  if (counts.foods !== expectedFoodCount) {
    errors.push(`Demo catalog Foods count mismatch: expected ${expectedFoodCount}, got ${counts.foods}`);
  }

  // Verify exact expected ID sets: cat_001..cat_009 and food_001..food_064
  const expectedCatSet = new Set(
    Array.from({ length: expectedCategoryCount }, (_, i) => `cat_${String(i + 1).padStart(3, "0")}`)
  );
  const expectedFoodSet = new Set(
    Array.from({ length: expectedFoodCount }, (_, i) => `food_${String(i + 1).padStart(3, "0")}`)
  );

  if (isPlainObject(seed.Category)) {
    for (const expectedId of expectedCatSet) {
      if (!(expectedId in seed.Category)) {
        errors.push(`Demo catalog missing expected Category ID "${expectedId}"`);
      }
    }
    for (const actualId of Object.keys(seed.Category)) {
      if (!expectedCatSet.has(actualId)) {
        errors.push(
          `Demo catalog Category ID "${actualId}" is outside expected range cat_001..cat_${String(expectedCategoryCount).padStart(3, "0")}`
        );
      }
    }
  }

  if (isPlainObject(seed.Foods)) {
    for (const expectedId of expectedFoodSet) {
      if (!(expectedId in seed.Foods)) {
        errors.push(`Demo catalog missing expected Food ID "${expectedId}"`);
      }
    }
    for (const actualId of Object.keys(seed.Foods)) {
      if (!expectedFoodSet.has(actualId)) {
        errors.push(
          `Demo catalog Food ID "${actualId}" is outside expected range food_001..food_${String(expectedFoodCount).padStart(3, "0")}`
        );
      }
    }
  }

  if (counts.foods > 1 && distinctPrices.size <= 1) {
    errors.push("Foods pricing invalid: all dishes share a single uniform priceVnd");
  }

  for (const catId of categoryIds) {
    if ((activeAvailablePerCategory.get(catId) ?? 0) < 1) {
      errors.push(`Category "${catId}" has 0 active & available dishes`);
    }
  }

  if (counts.featured === 0) errors.push("Demo scenario missing: at least 1 featured dish required");
  if (counts.outOfStock === 0) errors.push("Demo scenario missing: at least 1 out-of-stock dish required");
  if (counts.hidden === 0) errors.push("Demo scenario missing: at least 1 hidden dish required");

  // Track active assets vs explicitly preserved legacy assets vs unexpected unused assets on disk
  let preservedLegacyAssets = 0;
  const catAssetsDir = path.join(assetsRoot, "category");
  const foodAssetsDir = path.join(assetsRoot, "food");

  if (fs.existsSync(catAssetsDir)) {
    for (const file of fs.readdirSync(catAssetsDir)) {
      const rel = `category/${file}`;
      if (usedCategoryAssets.has(rel)) continue;
      if (LEGACY_REPLACED_ASSETS.has(rel)) {
        preservedLegacyAssets++;
      } else {
        warnings.push(`Unexpected unused category asset on disk: ${rel}`);
      }
    }
  }
  if (fs.existsSync(foodAssetsDir)) {
    for (const file of fs.readdirSync(foodAssetsDir)) {
      const rel = `food/${file}`;
      if (usedFoodAssets.has(rel)) continue;
      if (LEGACY_REPLACED_ASSETS.has(rel)) {
        preservedLegacyAssets++;
      } else {
        warnings.push(`Unexpected unused food asset on disk: ${rel}`);
      }
    }
  }

  counts.preservedLegacyAssets = preservedLegacyAssets;
  counts.matchedFoodIds = foodIds.size;
}

export function validateSeedObject(seed, options = {}) {
  const projectRoot = options.projectRoot ?? DEFAULT_PROJECT_ROOT;
  const assetsRoot = path.join(projectRoot, "app", "src", "main", "assets");
  const strictDemoCatalog = options.strictDemoCatalog ?? true;
  const enforceSeedIdFormat = options.enforceSeedIdFormat ?? true;
  const expectedCategoryCount = options.expectedCategoryCount ?? EXPECTED_CATEGORY_COUNT;
  const expectedFoodCount = options.expectedFoodCount ?? EXPECTED_FOOD_COUNT;

  const errors = [];
  const warnings = [];

  const genericStats = validateGenericFirebaseData(seed, {
    assetsRoot,
    enforceSeedIdFormat,
    errors,
    warnings,
  });
  if (!genericStats) {
    return buildResult({ errors, warnings, rawData: seed, normalizedData: null });
  }

  if (strictDemoCatalog) {
    validateDemoSeedCatalog(seed, genericStats, {
      assetsRoot,
      expectedCategoryCount,
      expectedFoodCount,
      errors,
      warnings,
    });
  }

  const normalizedData = errors.length === 0 ? normalizeSeedForRtdb(seed) : null;
  return buildResult({
    errors,
    warnings,
    ...genericStats.counts,
    rawData: seed,
    normalizedData,
  });
}

function buildResult(stats) {
  const errors = stats.errors ?? [];
  const warnings = stats.warnings ?? [];
  const validCategoryImages = stats.validCategoryImages ?? 0;
  const validFoodImages = stats.validFoodImages ?? 0;
  return {
    valid: errors.length === 0,
    summary: {
      totalCategories: stats.categories ?? 0,
      totalFoods: stats.foods ?? 0,
      activeAndAvailableFoods: stats.activeAndAvailable ?? 0,
      outOfStockFoods: stats.outOfStock ?? 0,
      hiddenFoods: stats.hidden ?? 0,
      featuredFoods: stats.featured ?? 0,
      validCategoryImages,
      validFoodImages,
      totalValidImages: validCategoryImages + validFoodImages,
      preservedLegacyAssets: stats.preservedLegacyAssets ?? 0,
      errorCount: errors.length,
      warningCount: warnings.length,
    },
    errors,
    warnings,
    rawData: stats.rawData ?? null,
    normalizedData: stats.normalizedData ?? null,
  };
}

export function validateSeedFile(seedPath = DEFAULT_SEED_PATH, options = {}) {
  if (!fs.existsSync(seedPath)) {
    return buildResult({ errors: [`Seed file not found: ${seedPath}`], warnings: [] });
  }
  let rawText;
  try {
    rawText = fs.readFileSync(seedPath, "utf8");
  } catch (err) {
    return buildResult({ errors: [`Unable to read seed file: ${err.message}`], warnings: [] });
  }
  if (rawText.charCodeAt(0) === 0xfeff) {
    return buildResult({
      errors: ["Encoding error: UTF-8 BOM (U+FEFF) is not allowed; save JSON as UTF-8 without BOM"],
      warnings: [],
    });
  }
  let parsed;
  try {
    parsed = JSON.parse(rawText);
  } catch (err) {
    return buildResult({ errors: [`Invalid JSON syntax: ${err.message}`], warnings: [] });
  }
  return validateSeedObject(parsed, options);
}

/**
 * Complete negative & boundary self-test suite (NEG-01 .. NEG-23).
 * Mutates only in-memory clones; never alters the official seed file on disk.
 */
export function runNegativeSelfTests(seedPath = DEFAULT_SEED_PATH, options = {}) {
  const baseRaw = fs.readFileSync(seedPath, "utf8");
  const clone = () => JSON.parse(baseRaw);

  const cases = [
    {
      id: "NEG-01",
      name: "Non-existent categoryId (orphan food)",
      mutate(data) {
        data.Foods.food_001.categoryId = "cat_999";
      },
      verify: (res) => !res.valid && res.errors.some((e) => /orphan food.*cat_999/i.test(e)),
    },
    {
      id: "NEG-02",
      name: "Negative priceVnd",
      mutate(data) {
        data.Foods.food_002.priceVnd = -50000;
      },
      verify: (res) => !res.valid && res.errors.some((e) => /priceVnd.*positive integer/i.test(e)),
    },
    {
      id: "NEG-03",
      name: "Wrong Boolean type (string 'true')",
      mutate(data) {
        data.Foods.food_003.isAvailable = "true";
      },
      verify: (res) => !res.valid && res.errors.some((e) => /isAvailable.*must be a boolean/i.test(e)),
    },
    {
      id: "NEG-04",
      name: "Non-existent asset image",
      mutate(data) {
        data.Foods.food_004.imagePath = "file:///android_asset/food/does_not_exist.jpg";
      },
      verify: (res) => !res.valid && res.errors.some((e) => /does not exist/i.test(e)),
    },
    {
      id: "NEG-05",
      name: "Case-mismatch asset image (Windows vs Android APK case-sensitivity)",
      mutate(data) {
        data.Foods.food_006.imagePath = "file:///android_asset/food/Meat%20Feast%20Pizza.jpg";
      },
      verify: (res) => !res.valid && res.errors.some((e) => /Case mismatch/i.test(e)),
    },
    {
      id: "NEG-06",
      name: "ID mismatch with Firebase key",
      mutate(data) {
        data.Foods.food_005.id = "food_999";
      },
      verify: (res) => !res.valid && res.errors.some((e) => /must match Firebase key/i.test(e)),
    },
    {
      id: "NEG-07",
      name: "StoreSettings wrong data type",
      mutate(data) {
        data.StoreSettings.shippingFeeVnd = "15000";
        data.StoreSettings.isAcceptingOrders = 1;
      },
      verify: (res) =>
        !res.valid && res.errors.some((e) => /StoreSettings\.(shippingFeeVnd|isAcceptingOrders)/i.test(e)),
    },
    {
      id: "NEG-08",
      name: "Legacy USD Price or numberInCart field left in Foods",
      mutate(data) {
        data.Foods.food_001.Price = 10.99;
        data.Foods.food_001.numberInCart = 2;
      },
      verify: (res) => !res.valid && res.errors.some((e) => /forbidden legacy field/i.test(e)),
    },
    {
      id: "NEG-09",
      name: "Asset path traversal escaping assets directory",
      mutate(data) {
        data.Foods.food_007.imagePath = "file:///android_asset/food/..%2F..%2FAndroidManifest.xml";
      },
      verify: (res) => !res.valid && res.errors.some((e) => /Path traversal|illegal separator/i.test(e)),
    },
    {
      id: "NEG-10",
      name: "Illegal Firebase key containing dot (food.001)",
      mutate(data) {
        const item = { ...data.Foods.food_001, id: "food.001" };
        delete data.Foods.food_001;
        data.Foods["food.001"] = item;
      },
      verify: (res) => !res.valid && res.errors.some((e) => /illegal Firebase RTDB key/i.test(e)),
    },
    {
      id: "NEG-11",
      name: "Illegal Firebase key containing hash (food#001)",
      mutate(data) {
        const item = { ...data.Foods.food_001, id: "food#001" };
        delete data.Foods.food_001;
        data.Foods["food#001"] = item;
      },
      verify: (res) => !res.valid && res.errors.some((e) => /illegal Firebase RTDB key/i.test(e)),
    },
    {
      id: "NEG-12",
      name: "Illegal Firebase key containing slash (food/001)",
      mutate(data) {
        const item = { ...data.Foods.food_001, id: "food/001" };
        delete data.Foods.food_001;
        data.Foods["food/001"] = item;
      },
      verify: (res) => !res.valid && res.errors.some((e) => /illegal Firebase RTDB key/i.test(e)),
    },
    {
      id: "NEG-13",
      name: "Illegal Firebase key containing brackets (food[001])",
      mutate(data) {
        const item = { ...data.Foods.food_001, id: "food[001]" };
        delete data.Foods.food_001;
        data.Foods["food[001]"] = item;
      },
      verify: (res) => !res.valid && res.errors.some((e) => /illegal Firebase RTDB key/i.test(e)),
    },
    {
      id: "NEG-14",
      name: "Numeric string ID ('0') violating seed ID convention",
      mutate(data) {
        const item = { ...data.Foods.food_001, id: "0" };
        delete data.Foods.food_001;
        data.Foods["0"] = item;
      },
      verify: (res) => !res.valid && res.errors.some((e) => /required ID format/i.test(e)),
    },
    {
      id: "NEG-15",
      name: "ID with leading/trailing whitespace (' food_001 ')",
      mutate(data) {
        const item = { ...data.Foods.food_001, id: " food_001 " };
        delete data.Foods.food_001;
        data.Foods[" food_001 "] = item;
      },
      verify: (res) => !res.valid && res.errors.some((e) => /leading or trailing whitespace/i.test(e)),
    },
    {
      id: "NEG-16",
      name: "Out-of-range food ID (food_099 replacing food_001)",
      mutate(data) {
        const item = { ...data.Foods.food_001, id: "food_099" };
        delete data.Foods.food_001;
        data.Foods["food_099"] = item;
      },
      verify: (res) =>
        !res.valid &&
        res.errors.some((e) => /missing expected Food ID "food_001"/i.test(e)) &&
        res.errors.some((e) => /outside expected range/i.test(e)),
    },
    {
      id: "NEG-17",
      name: "Out-of-range category ID (cat_099 replacing cat_001)",
      mutate(data) {
        const cat = { ...data.Category.cat_001, id: "cat_099" };
        delete data.Category.cat_001;
        data.Category["cat_099"] = cat;
        for (const f of Object.values(data.Foods)) {
          if (f.categoryId === "cat_001") f.categoryId = "cat_099";
        }
      },
      verify: (res) =>
        !res.valid &&
        res.errors.some((e) => /missing expected Category ID "cat_001"/i.test(e)) &&
        res.errors.some((e) => /outside expected range/i.test(e)),
    },
    {
      id: "NEG-18",
      name: "Required field set to null (Foods.food_001.name & StoreSettings.storeName)",
      mutate(data) {
        data.Foods.food_001.name = null;
        data.StoreSettings.storeName = null;
      },
      verify: (res) =>
        !res.valid &&
        res.errors.some((e) => /required field "name" must not be null/i.test(e)) &&
        res.errors.some((e) => /StoreSettings\.storeName: required field must not be null/i.test(e)),
    },
    {
      id: "NEG-19",
      name: "Optional field rating = null normalized by omitting key without mutating input",
      mutate(data) {
        data.Foods.food_001.rating = null;
      },
      verify: (res, input) =>
        res.valid &&
        res.normalizedData !== null &&
        !("rating" in res.normalizedData.Foods.food_001) &&
        input.Foods.food_001.rating === null,
    },
    {
      id: "NEG-20",
      name: "Optional field calories = null normalized by omitting key without mutating input",
      mutate(data) {
        data.Foods.food_001.calories = null;
      },
      verify: (res, input) =>
        res.valid &&
        res.normalizedData !== null &&
        !("calories" in res.normalizedData.Foods.food_001) &&
        input.Foods.food_001.calories === null,
    },
    {
      id: "NEG-21",
      name: "Valid zero values rating = 0 and calories = 0 preserved verbatim",
      mutate(data) {
        data.Foods.food_001.rating = 0;
        data.Foods.food_001.calories = 0;
      },
      verify: (res) =>
        res.valid &&
        res.normalizedData !== null &&
        res.normalizedData.Foods.food_001.rating === 0 &&
        res.normalizedData.Foods.food_001.calories === 0,
    },
    {
      id: "NEG-22",
      name: "Valid boolean false (isAvailable = false) preserved verbatim",
      mutate(data) {
        data.Foods.food_003.isAvailable = false;
      },
      verify: (res) =>
        res.valid &&
        res.normalizedData !== null &&
        res.normalizedData.Foods.food_003.isAvailable === false,
    },
    {
      id: "NEG-23",
      name: "Firebase key containing ASCII control character (\\u0007)",
      mutate(data) {
        const badKey = "food_001\u0007";
        const item = { ...data.Foods.food_001, id: badKey };
        delete data.Foods.food_001;
        data.Foods[badKey] = item;
      },
      verify: (res) => !res.valid && res.errors.some((e) => /illegal Firebase RTDB key or control/i.test(e)),
    },
  ];

  const results = [];
  let allPassed = true;
  for (const tc of cases) {
    const mutated = clone();
    tc.mutate(mutated);
    const res = validateSeedObject(mutated, options);
    const passed = Boolean(tc.verify(res, mutated));
    if (!passed) {
      allPassed = false;
    }
    results.push({
      id: tc.id,
      name: tc.name,
      passed,
      valid: res.valid,
      detectedErrors: res.errors,
    });
  }
  return { allPassed, results };
}

function main() {
  const args = process.argv.slice(2);
  const runSelfTest = args.includes("--self-test");
  const allowNonDemo = args.includes("--generic-only");
  const positionalPath = args.find((a) => !a.startsWith("--"));
  const seedPath = positionalPath ? path.resolve(positionalPath) : DEFAULT_SEED_PATH;

  const result = validateSeedFile(seedPath, { strictDemoCatalog: !allowNonDemo });
  console.log("=== SEED VALIDATION SUMMARY ===");
  console.log(`File                      : ${seedPath}`);
  console.log(`Total Categories          : ${result.summary.totalCategories}`);
  console.log(`Total Foods               : ${result.summary.totalFoods}`);
  console.log(`Active & Available        : ${result.summary.activeAndAvailableFoods}`);
  console.log(`Out of Stock              : ${result.summary.outOfStockFoods}`);
  console.log(`Hidden (isActive=false)   : ${result.summary.hiddenFoods}`);
  console.log(`Featured (isFeatured)     : ${result.summary.featuredFoods}`);
  console.log(
    `Valid Active Seed Images  : ${result.summary.totalValidImages} (${result.summary.validCategoryImages} categories + ${result.summary.validFoodImages} foods)`
  );
  console.log(`Preserved Legacy Assets   : ${result.summary.preservedLegacyAssets}`);
  console.log(`Errors                    : ${result.summary.errorCount}`);
  console.log(`Warnings                  : ${result.summary.warningCount}`);

  if (result.warnings.length > 0) {
    console.warn("\nWarnings:");
    for (const w of result.warnings) console.warn(`  [WARN] ${w}`);
  }
  if (!result.valid) {
    console.error("\nValidation FAILED:");
    for (const e of result.errors) console.error(`  [ERROR] ${e}`);
    process.exit(1);
  }
  console.log("\n[PASS] Official seed file is 100% valid.");

  if (runSelfTest) {
    console.log("\n=== NEGATIVE & BOUNDARY SELF-TEST SUITE (NEG-01..NEG-23) ===");
    const selfTest = runNegativeSelfTests(seedPath);
    for (const r of selfTest.results) {
      const detail = r.detectedErrors[0] ?? (r.valid ? "VALID & NORMALIZED" : "NO ERROR");
      console.log(`  [${r.passed ? "PASS" : "FAIL"}] ${r.id} (${r.name}) -> ${detail}`);
    }
    if (!selfTest.allPassed) {
      console.error("\n[FAIL] One or more negative/boundary self-tests failed.");
      process.exit(1);
    }
    console.log(`\n[PASS] All ${selfTest.results.length}/${selfTest.results.length} negative & boundary checks passed.`);
  }
}

if (path.resolve(process.argv[1] ?? "") === __filename) {
  main();
}
