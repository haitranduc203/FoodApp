import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import {
  AUTHORIZED_ADMIN_WRITE_EXPRESSIONS,
  ImportError,
  importSeedToEmulator,
  validateRulesPolicy,
} from "../import-seed-emulator.mjs";
import {
  adminRequest,
  ensureEmulatorAvailable,
  makeEmulatorJwt,
  readNamespaceRulesReadOnly,
  TEST_EMULATOR_URL,
  withTempDirAsync,
} from "./test-helpers.mjs";

const RULES_TEST_NAMESPACE = "demo-uilovefoodapp-test-rules-rtdb";
const nsQuery = `ns=${encodeURIComponent(RULES_TEST_NAMESPACE)}`;
const VALID_ADMIN_EXPR = [...AUTHORIZED_ADMIN_WRITE_EXPRESSIONS][0];

function makeBaseValidRules() {
  return {
    rules: {
      ".read": false,
      ".write": false,
      Category: { ".read": true, ".write": VALID_ADMIN_EXPR },
      Foods: {
        ".read": true,
        ".write": VALID_ADMIN_EXPR,
        ".indexOn": ["categoryId", "isActive", "isFeatured", "priceVnd", "createdAt"],
      },
      StoreSettings: { ".read": true, ".write": VALID_ADMIN_EXPR },
      PublicStats: {
        BestSelling: { ".read": true, ".write": VALID_ADMIN_EXPR },
      },
    },
  };
}

test("RULE-01: Missing Security Rules file blocks import BEFORE any data write and preserves existing state", async () => {
  await ensureEmulatorAvailable();
  await adminRequest(RULES_TEST_NAMESPACE, "/RuleSentinel", "PUT", { intact: true });

  let dataWriteAttempted = false;
  const spyFetch = async (url, options) => {
    if (options?.method === "PATCH") dataWriteAttempted = true;
    return fetch(url, options);
  };

  await assert.rejects(
    () =>
      importSeedToEmulator({
        emulatorUrl: TEST_EMULATOR_URL,
        namespace: RULES_TEST_NAMESPACE,
        rulesPath: path.join(process.cwd(), "non-existent-database.rules.json"),
        fetchImpl: spyFetch,
      }),
    (err) => err instanceof ImportError && err.code === "RULES_ERROR"
  );
  assert.equal(dataWriteAttempted, false);

  const sentinel = (await adminRequest(RULES_TEST_NAMESPACE, "/RuleSentinel", "GET")).data;
  assert.deepEqual(sentinel, { intact: true });
});

test("RULE-02: Malformed JSON or unsafe permissive Security Rules blocks import BEFORE any network call", async () => {
  await ensureEmulatorAvailable();

  await withTempDirAsync("foodapp-rule02-", async (tmpDir) => {
    const brokenJsonPath = path.join(tmpDir, "broken.rules.json");
    fs.writeFileSync(brokenJsonPath, '{ "rules": { ".read": false, ', "utf8");

    const unsafeRulesPath = path.join(tmpDir, "unsafe.rules.json");
    fs.writeFileSync(unsafeRulesPath, JSON.stringify({ rules: { ".read": true, ".write": true } }), "utf8");

    let fetchCount = 0;
    const spyFetch = async (...args) => {
      fetchCount++;
      return fetch(...args);
    };

    await assert.rejects(
      () =>
        importSeedToEmulator({
          emulatorUrl: TEST_EMULATOR_URL,
          namespace: RULES_TEST_NAMESPACE,
          rulesPath: brokenJsonPath,
          fetchImpl: spyFetch,
        }),
      (err) => err instanceof ImportError && err.code === "RULES_ERROR"
    );
    await assert.rejects(
      () =>
        importSeedToEmulator({
          emulatorUrl: TEST_EMULATOR_URL,
          namespace: RULES_TEST_NAMESPACE,
          rulesPath: unsafeRulesPath,
          fetchImpl: spyFetch,
        }),
      (err) => err instanceof ImportError && err.code === "RULES_ERROR"
    );
    assert.equal(fetchCount, 0, "Malformed or unsafe rules must fail before contacting Emulator");
  });
});

test("RULE-03: Policy-compliant Rules rejected by Firebase Emulator compiler block import BEFORE any data PATCH and preserve existing data", async () => {
  await ensureEmulatorAvailable();

  await adminRequest(RULES_TEST_NAMESPACE, "/Category/cat_before_rule03", "PUT", { id: "cat_before_rule03", name: "Keep" });

  await withTempDirAsync("foodapp-rule03-", async (tmpDir) => {
    // Passes strict .read/.write policy allowlist, but carries invalid Firebase `.validate` syntax so real Emulator returns HTTP 400
    const badValidateRules = makeBaseValidRules();
    badValidateRules.rules.Category[".validate"] = "invalid_syntax(((";
    const badExprRulesPath = path.join(tmpDir, "bad-validate.rules.json");
    fs.writeFileSync(badExprRulesPath, JSON.stringify(badValidateRules, null, 2), "utf8");

    let patchCalled = false;
    const spyFetch = async (url, options) => {
      if (options?.method === "PATCH") patchCalled = true;
      return fetch(url, options);
    };

    await assert.rejects(
      () =>
        importSeedToEmulator({
          emulatorUrl: TEST_EMULATOR_URL,
          namespace: RULES_TEST_NAMESPACE,
          rulesPath: badExprRulesPath,
          fetchImpl: spyFetch,
        }),
      (err) =>
        err instanceof ImportError &&
        err.code === "RULES_ERROR" &&
        err.details?.rulesState === "rejected" &&
        err.details?.seedWriteState === "not_attempted" &&
        err.message.includes("HTTP 400")
    );
    assert.equal(patchCalled, false, "Data PATCH must NOT run when Emulator rejects Rules");
  });

  const preserved = (await adminRequest(RULES_TEST_NAMESPACE, "/Category/cat_before_rule03", "GET")).data;
  assert.deepEqual(preserved, { id: "cat_before_rule03", name: "Keep" });
});

test("P2-03 (RULE-11..RULE-17, RULE-22): Rules policy validator rejects boolean true, string 'true', spaced/parenthesized tautologies, always-true logic, child/wildcard writes, Roles self-promotion, and public private reads WITHOUT modifying target namespace Rules or data", async () => {
  await ensureEmulatorAvailable();

  // First establish clean valid baseline (data + official Rules) on RULES_TEST_NAMESPACE
  await importSeedToEmulator({ emulatorUrl: TEST_EMULATOR_URL, namespace: RULES_TEST_NAMESPACE });
  const rulesBefore = await readNamespaceRulesReadOnly(RULES_TEST_NAMESPACE);
  const priceBefore = (await adminRequest(RULES_TEST_NAMESPACE, "/Foods/food_001/priceVnd", "GET")).data;

  const unsafeFixtures = [
    {
      id: "RULE-11 (Boolean .write: true on Foods)",
      mutate: (r) => { r.rules.Foods[".write"] = true; },
    },
    {
      id: "RULE-12 (String .write: 'true' on Foods)",
      mutate: (r) => { r.rules.Foods[".write"] = "true"; },
    },
    {
      id: "RULE-13a (Spaced string .write: '  true  ' on Category)",
      mutate: (r) => { r.rules.Category[".write"] = "  true  "; },
    },
    {
      id: "RULE-13b (Parenthesized .write: '(true)' on StoreSettings)",
      mutate: (r) => { r.rules.StoreSettings[".write"] = " ( true ) "; },
    },
    {
      id: "RULE-14a (Tautology .write: '1 == 1')",
      mutate: (r) => { r.rules.Foods[".write"] = "1 == 1"; },
    },
    {
      id: "RULE-14b (Always-true OR .write: 'auth == null || true')",
      mutate: (r) => { r.rules.Foods[".write"] = "auth == null || true"; },
    },
    {
      id: "RULE-14c (Appended OR true on admin expression)",
      mutate: (r) => { r.rules.Foods[".write"] = `${VALID_ADMIN_EXPR} || true`; },
    },
    {
      id: "RULE-15 (Child node opening write: Foods/food_001/.write = 'true')",
      mutate: (r) => { r.rules.Foods.food_001 = { ".write": "true" }; },
    },
    {
      id: "RULE-16a (Wildcard under Foods opening write: Foods/$foodId/.write = 'true')",
      mutate: (r) => { r.rules.Foods.$foodId = { ".write": "true" }; },
    },
    {
      id: "RULE-16b (Root wildcard opening write: $other/.write = true)",
      mutate: (r) => { r.rules.$other = { ".write": true }; },
    },
    {
      id: "RULE-16c (Root wildcard opening read: $other/.read = true)",
      mutate: (r) => { r.rules.$other = { ".read": true }; },
    },
    {
      id: "RULE-17a (Roles self-promotion: Roles/$uid/.write = 'auth.uid === $uid')",
      mutate: (r) => { r.rules.Roles = { "$uid": { ".write": "auth.uid === $uid" } }; },
    },
    {
      id: "RULE-17b (Roles public write: Roles/.write = 'auth != null')",
      mutate: (r) => { r.rules.Roles = { ".write": "auth != null" }; },
    },
    {
      id: "RULE-23-policy (Private node Orders opening public read: Orders/.read = true)",
      mutate: (r) => { r.rules.Orders = { ".read": true, ".write": false }; },
    },
    {
      id: "RULE-23-policy-roles (Private node Roles opening public read: Roles/.read = true)",
      mutate: (r) => { r.rules.Roles = { ".read": true, ".write": false }; },
    },
  ];

  await withTempDirAsync("foodapp-rules-policy-", async (tmpDir) => {
    for (let i = 0; i < unsafeFixtures.length; i++) {
      const fx = unsafeFixtures[i];
      const doc = makeBaseValidRules();
      fx.mutate(doc);

      // Direct policy validator check
      assert.throws(
        () => validateRulesPolicy(doc, fx.id),
        (err) => err instanceof ImportError && err.code === "RULES_ERROR",
        `Policy validator failed to reject ${fx.id}`
      );

      // End-to-end importer check: ZERO network calls sent to Emulator
      const filePath = path.join(tmpDir, `unsafe_${i}.rules.json`);
      fs.writeFileSync(filePath, JSON.stringify(doc, null, 2), "utf8");
      let netCalls = 0;
      const spyFetch = async (...args) => {
        netCalls++;
        return fetch(...args);
      };

      await assert.rejects(
        () =>
          importSeedToEmulator({
            emulatorUrl: TEST_EMULATOR_URL,
            namespace: RULES_TEST_NAMESPACE,
            rulesPath: filePath,
            fetchImpl: spyFetch,
          }),
        (err) => err instanceof ImportError && err.code === "RULES_ERROR",
        `Importer failed to reject ${fx.id}`
      );
      assert.equal(netCalls, 0, `${fx.id} must be rejected before ANY network request`);
    }
  });

  // RULE-22: Target namespace Rules AND data remain 100% untouched
  const rulesAfter = await readNamespaceRulesReadOnly(RULES_TEST_NAMESPACE);
  const priceAfter = (await adminRequest(RULES_TEST_NAMESPACE, "/Foods/food_001/priceVnd", "GET")).data;
  assert.equal(rulesAfter.raw, rulesBefore.raw, "Target namespace Rules must not change on rejected input");
  assert.equal(priceAfter, priceBefore, "Target namespace data must not change on rejected input");
});

test("RULE-04..RULE-10 & RULE-18..RULE-21, RULE-23: Official database.rules.json enforces complete Guest, Customer, and Admin permission matrix across all 7 nodes on real Firebase Emulator", async () => {
  await ensureEmulatorAvailable();

  // RULE-04 & RULE-18: Apply official database.rules.json & atomic import succeed
  const importRes = await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: RULES_TEST_NAMESPACE,
  });
  assert.equal(importRes.readBackCounts.categories, 9);
  assert.equal(importRes.readBackCounts.foods, 64);

  // Seed test harness Roles (ADMIN & CUSTOMER), private Orders node, and PublicStats/BestSelling
  await adminRequest(RULES_TEST_NAMESPACE, "/Roles", "PUT", {
    customer_test_01: "CUSTOMER",
    admin_test_01: "ADMIN",
  });
  await adminRequest(RULES_TEST_NAMESPACE, "/Orders/order_private_01", "PUT", {
    userId: "customer_test_01",
    totalVnd: 185000,
    status: "PENDING",
  });
  await adminRequest(RULES_TEST_NAMESPACE, "/PublicStats/BestSelling/food_001", "PUT", {
    soldCount: 5,
  });

  const customerJwt = makeEmulatorJwt("customer_test_01");
  const adminJwt = makeEmulatorJwt("admin_test_01");

  const req = (nodePath, method = "GET", { token = null, body = undefined } = {}) => {
    const authParam = token ? `&auth=${encodeURIComponent(token)}` : "";
    const opts = { method, redirect: "manual" };
    if (body !== undefined) {
      opts.headers = { "Content-Type": "application/json" };
      opts.body = JSON.stringify(body);
    }
    return fetch(`${TEST_EMULATOR_URL}${nodePath}.json?${nsQuery}${authParam}`, opts);
  };

  // --- READ MATRIX ---
  // RULE-05: Guest reads public nodes -> 200
  for (const pubPath of ["/Category", "/Foods", "/StoreSettings", "/PublicStats/BestSelling"]) {
    assert.equal((await req(pubPath, "GET")).status, 200, `Guest GET ${pubPath} must be 200`);
    assert.equal((await req(pubPath, "GET", { token: customerJwt })).status, 200, `Customer GET ${pubPath} must be 200`);
    assert.equal((await req(pubPath, "GET", { token: adminJwt })).status, 200, `Admin GET ${pubPath} must be 200`);
  }

  // RULE-10 & RULE-23: Private nodes (Orders, Roles, root /) -> DENIED (401) for Guest, Customer, AND Admin (no client read rule opened)
  for (const privPath of ["/Orders", "/Roles", "/"]) {
    assert.equal((await req(privPath, "GET")).status, 401, `Guest GET ${privPath} must be 401`);
    assert.equal((await req(privPath, "GET", { token: customerJwt })).status, 401, `Customer GET ${privPath} must be 401`);
    assert.equal((await req(privPath, "GET", { token: adminJwt })).status, 401, `Admin GET ${privPath} must be 401`);
  }

  // --- WRITE MATRIX ---
  const originalPrice = await (await req("/Foods/food_001/priceVnd", "GET")).json();

  // RULE-06 & RULE-19: Guest cannot write Category, Foods, StoreSettings, PublicStats/BestSelling, Roles, Orders, root
  assert.equal((await req("/Category/cat_001/name", "PUT", { body: "Hacked" })).status, 401);
  assert.equal((await req("/Foods/food_001/priceVnd", "PUT", { body: 1000 })).status, 401);
  assert.equal((await req("/StoreSettings/shippingFeeVnd", "PUT", { body: 0 })).status, 401);
  assert.equal((await req("/PublicStats/BestSelling/food_001/soldCount", "PUT", { body: 999 })).status, 401);
  assert.equal((await req("/Roles/guest_01", "PUT", { body: "ADMIN" })).status, 401);
  assert.equal((await req("/Orders/order_hack", "PUT", { body: { totalVnd: 0 } })).status, 401);
  assert.equal((await req("/", "PATCH", { body: { Hacked: true } })).status, 401);

  // RULE-07, RULE-08 & RULE-20: Customer cannot write Category, Foods, StoreSettings, PublicStats, Roles (self-promote), Orders, root
  assert.equal((await req("/Category/cat_001/name", "PUT", { token: customerJwt, body: "Hacked" })).status, 401);
  assert.equal((await req("/Foods/food_001/priceVnd", "PUT", { token: customerJwt, body: 1000 })).status, 401);
  assert.equal((await req("/StoreSettings/shippingFeeVnd", "PUT", { token: customerJwt, body: 0 })).status, 401);
  assert.equal((await req("/PublicStats/BestSelling/food_001/soldCount", "PUT", { token: customerJwt, body: 999 })).status, 401);
  assert.equal((await req("/Roles/customer_test_01", "PUT", { token: customerJwt, body: "ADMIN" })).status, 401);
  assert.equal((await req("/Orders/order_hack", "PUT", { token: customerJwt, body: { totalVnd: 0 } })).status, 401);
  assert.equal((await req("/", "PATCH", { token: customerJwt, body: { Hacked: true } })).status, 401);

  // Confirm values unchanged after Guest + Customer attacks
  assert.equal(await (await req("/Foods/food_001/priceVnd", "GET")).json(), originalPrice);
  assert.equal(await (await req("/StoreSettings/shippingFeeVnd", "GET")).json(), 15000);
  assert.equal((await adminRequest(RULES_TEST_NAMESPACE, "/Roles/customer_test_01", "GET")).data, "CUSTOMER");

  // RULE-09 & RULE-21: Admin (real non-owner JWT whose uid has Roles/admin_test_01 == 'ADMIN')
  // CAN write Category, Foods, StoreSettings, PublicStats/BestSelling — and CANNOT write Roles, Orders, or root
  assert.equal((await req("/Category/cat_001/name", "PUT", { token: adminJwt, body: "Pizza Đặc Biệt" })).status, 200);
  assert.equal((await req("/Category/cat_001/name", "PUT", { token: adminJwt, body: "Pizza" })).status, 200);

  assert.equal((await req("/Foods/food_001/priceVnd", "PUT", { token: adminJwt, body: 95000 })).status, 200);
  assert.equal(await (await req("/Foods/food_001/priceVnd", "GET")).json(), 95000);
  assert.equal((await req("/Foods/food_001/priceVnd", "PUT", { token: adminJwt, body: originalPrice })).status, 200);

  assert.equal((await req("/StoreSettings/minimumOrderVnd", "PUT", { token: adminJwt, body: 25000 })).status, 200);
  assert.equal((await req("/StoreSettings/minimumOrderVnd", "PUT", { token: adminJwt, body: 30000 })).status, 200);

  assert.equal((await req("/PublicStats/BestSelling/food_001/soldCount", "PUT", { token: adminJwt, body: 10 })).status, 200);

  // Admin still blocked by default-deny on Roles, Orders, and root
  assert.equal((await req("/Roles/customer_test_01", "PUT", { token: adminJwt, body: "ADMIN" })).status, 401);
  assert.equal((await req("/Orders/order_private_01/status", "PUT", { token: adminJwt, body: "CANCELLED" })).status, 401);
  assert.equal((await req("/", "PATCH", { token: adminJwt, body: { Hacked: true } })).status, 401);
});
