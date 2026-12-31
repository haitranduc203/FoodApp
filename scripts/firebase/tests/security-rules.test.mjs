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
        ".indexOn": [
          "categoryId",
          "isActive",
          "isFeatured",
          "priceVnd",
          "createdAt",
        ],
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
  await adminRequest(RULES_TEST_NAMESPACE, "/RuleSentinel", "PUT", {
    intact: true,
  });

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
    (err) => err instanceof ImportError && err.code === "RULES_ERROR",
  );
  assert.equal(dataWriteAttempted, false);

  const sentinel = (
    await adminRequest(RULES_TEST_NAMESPACE, "/RuleSentinel", "GET")
  ).data;
  assert.deepEqual(sentinel, { intact: true });
});

test("RULE-02: Malformed JSON or unsafe permissive Security Rules blocks import BEFORE any network call", async () => {
  await ensureEmulatorAvailable();

  await withTempDirAsync("foodapp-rule02-", async (tmpDir) => {
    const brokenJsonPath = path.join(tmpDir, "broken.rules.json");
    fs.writeFileSync(brokenJsonPath, '{ "rules": { ".read": false, ', "utf8");

    const unsafeRulesPath = path.join(tmpDir, "unsafe.rules.json");
    fs.writeFileSync(
      unsafeRulesPath,
      JSON.stringify({ rules: { ".read": true, ".write": true } }),
      "utf8",
    );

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
      (err) => err instanceof ImportError && err.code === "RULES_ERROR",
    );
    await assert.rejects(
      () =>
        importSeedToEmulator({
          emulatorUrl: TEST_EMULATOR_URL,
          namespace: RULES_TEST_NAMESPACE,
          rulesPath: unsafeRulesPath,
          fetchImpl: spyFetch,
        }),
      (err) => err instanceof ImportError && err.code === "RULES_ERROR",
    );
    assert.equal(
      fetchCount,
      0,
      "Malformed or unsafe rules must fail before contacting Emulator",
    );
  });
});

test("RULE-03: Policy-compliant Rules rejected by Firebase Emulator compiler block import BEFORE any data PATCH and preserve existing data", async () => {
  await ensureEmulatorAvailable();

  await adminRequest(
    RULES_TEST_NAMESPACE,
    "/Category/cat_before_rule03",
    "PUT",
    { id: "cat_before_rule03", name: "Keep" },
  );

  await withTempDirAsync("foodapp-rule03-", async (tmpDir) => {
    // Passes strict .read/.write policy allowlist, but carries invalid Firebase `.validate` syntax so real Emulator returns HTTP 400
    const badValidateRules = makeBaseValidRules();
    badValidateRules.rules.Category[".validate"] = "invalid_syntax(((";
    const badExprRulesPath = path.join(tmpDir, "bad-validate.rules.json");
    fs.writeFileSync(
      badExprRulesPath,
      JSON.stringify(badValidateRules, null, 2),
      "utf8",
    );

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
        err.message.includes("HTTP 400"),
    );
    assert.equal(
      patchCalled,
      false,
      "Data PATCH must NOT run when Emulator rejects Rules",
    );
  });

  const preserved = (
    await adminRequest(
      RULES_TEST_NAMESPACE,
      "/Category/cat_before_rule03",
      "GET",
    )
  ).data;
  assert.deepEqual(preserved, { id: "cat_before_rule03", name: "Keep" });
});

test("P2-03 (RULE-11..RULE-17, RULE-22): Rules policy validator rejects boolean true, string 'true', spaced/parenthesized tautologies, always-true logic, child/wildcard writes, Roles self-promotion, and public private reads WITHOUT modifying target namespace Rules or data", async () => {
  await ensureEmulatorAvailable();

  // First establish clean valid baseline (data + official Rules) on RULES_TEST_NAMESPACE
  await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: RULES_TEST_NAMESPACE,
  });
  const rulesBefore = await readNamespaceRulesReadOnly(RULES_TEST_NAMESPACE);
  const priceBefore = (
    await adminRequest(RULES_TEST_NAMESPACE, "/Foods/food_001/priceVnd", "GET")
  ).data;

  const unsafeFixtures = [
    {
      id: "RULE-11 (Boolean .write: true on Foods)",
      mutate: (r) => {
        r.rules.Foods[".write"] = true;
      },
    },
    {
      id: "RULE-12 (String .write: 'true' on Foods)",
      mutate: (r) => {
        r.rules.Foods[".write"] = "true";
      },
    },
    {
      id: "RULE-13a (Spaced string .write: '  true  ' on Category)",
      mutate: (r) => {
        r.rules.Category[".write"] = "  true  ";
      },
    },
    {
      id: "RULE-13b (Parenthesized .write: '(true)' on StoreSettings)",
      mutate: (r) => {
        r.rules.StoreSettings[".write"] = " ( true ) ";
      },
    },
    {
      id: "RULE-14a (Tautology .write: '1 == 1')",
      mutate: (r) => {
        r.rules.Foods[".write"] = "1 == 1";
      },
    },
    {
      id: "RULE-14b (Always-true OR .write: 'auth == null || true')",
      mutate: (r) => {
        r.rules.Foods[".write"] = "auth == null || true";
      },
    },
    {
      id: "RULE-14c (Appended OR true on admin expression)",
      mutate: (r) => {
        r.rules.Foods[".write"] = `${VALID_ADMIN_EXPR} || true`;
      },
    },
    {
      id: "RULE-15 (Child node opening write: Foods/food_001/.write = 'true')",
      mutate: (r) => {
        r.rules.Foods.food_001 = { ".write": "true" };
      },
    },
    {
      id: "RULE-16a (Wildcard under Foods opening write: Foods/$foodId/.write = 'true')",
      mutate: (r) => {
        r.rules.Foods.$foodId = { ".write": "true" };
      },
    },
    {
      id: "RULE-16b (Root wildcard opening write: $other/.write = true)",
      mutate: (r) => {
        r.rules.$other = { ".write": true };
      },
    },
    {
      id: "RULE-16c (Root wildcard opening read: $other/.read = true)",
      mutate: (r) => {
        r.rules.$other = { ".read": true };
      },
    },
    {
      id: "RULE-17a (Roles self-promotion: Roles/$uid/.write = 'auth.uid === $uid')",
      mutate: (r) => {
        r.rules.Roles = { $uid: { ".write": "auth.uid === $uid" } };
      },
    },
    {
      id: "RULE-17b (Roles public write: Roles/.write = 'auth != null')",
      mutate: (r) => {
        r.rules.Roles = { ".write": "auth != null" };
      },
    },
    {
      id: "RULE-23-policy (Private node Orders opening public read: Orders/.read = true)",
      mutate: (r) => {
        r.rules.Orders = { ".read": true, ".write": false };
      },
    },
    {
      id: "RULE-23-policy-roles (Private node Roles opening public read: Roles/.read = true)",
      mutate: (r) => {
        r.rules.Roles = { ".read": true, ".write": false };
      },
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
        `Policy validator failed to reject ${fx.id}`,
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
        `Importer failed to reject ${fx.id}`,
      );
      assert.equal(
        netCalls,
        0,
        `${fx.id} must be rejected before ANY network request`,
      );
    }
  });

  // RULE-22: Target namespace Rules AND data remain 100% untouched
  const rulesAfter = await readNamespaceRulesReadOnly(RULES_TEST_NAMESPACE);
  const priceAfter = (
    await adminRequest(RULES_TEST_NAMESPACE, "/Foods/food_001/priceVnd", "GET")
  ).data;
  assert.equal(
    rulesAfter.raw,
    rulesBefore.raw,
    "Target namespace Rules must not change on rejected input",
  );
  assert.equal(
    priceAfter,
    priceBefore,
    "Target namespace data must not change on rejected input",
  );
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
  await adminRequest(
    RULES_TEST_NAMESPACE,
    "/PublicStats/BestSelling/food_001",
    "PUT",
    {
      soldCount: 5,
    },
  );

  const customerJwt = makeEmulatorJwt("customer_test_01");
  const adminJwt = makeEmulatorJwt("admin_test_01");

  const req = (
    nodePath,
    method = "GET",
    { token = null, body = undefined } = {},
  ) => {
    const authParam = token ? `&auth=${encodeURIComponent(token)}` : "";
    const opts = { method, redirect: "manual" };
    if (body !== undefined) {
      opts.headers = { "Content-Type": "application/json" };
      opts.body = JSON.stringify(body);
    }
    return fetch(
      `${TEST_EMULATOR_URL}${nodePath}.json?${nsQuery}${authParam}`,
      opts,
    );
  };

  // --- READ MATRIX ---
  // RULE-05: Guest reads public nodes -> 200
  for (const pubPath of [
    "/Category",
    "/Foods",
    "/StoreSettings",
    "/PublicStats/BestSelling",
  ]) {
    assert.equal(
      (await req(pubPath, "GET")).status,
      200,
      `Guest GET ${pubPath} must be 200`,
    );
    assert.equal(
      (await req(pubPath, "GET", { token: customerJwt })).status,
      200,
      `Customer GET ${pubPath} must be 200`,
    );
    assert.equal(
      (await req(pubPath, "GET", { token: adminJwt })).status,
      200,
      `Admin GET ${pubPath} must be 200`,
    );
  }

  // RULE-10 & RULE-23: Private nodes (Roles, root /) -> DENIED (401) for Guest, Customer, AND Admin
  for (const privPath of ["/Roles", "/"]) {
    assert.equal(
      (await req(privPath, "GET")).status,
      401,
      `Guest GET ${privPath} must be 401`,
    );
    assert.equal(
      (await req(privPath, "GET", { token: customerJwt })).status,
      401,
      `Customer GET ${privPath} must be 401`,
    );
    assert.equal(
      (await req(privPath, "GET", { token: adminJwt })).status,
      401,
      `Admin GET ${privPath} must be 401`,
    );
  }
  // Orders root: Guest & unscoped Customer GET -> 401; ADMIN GET -> 200 (Task 6.5)
  assert.equal(
    (await req("/Orders", "GET")).status,
    401,
    "Guest GET /Orders must be 401",
  );
  assert.equal(
    (await req("/Orders", "GET", { token: customerJwt })).status,
    401,
    "Unscoped Customer GET /Orders must be 401",
  );
  assert.equal(
    (await req("/Orders", "GET", { token: adminJwt })).status,
    200,
    "Admin GET /Orders must be 200",
  );

  // --- WRITE MATRIX ---
  const originalPrice = await (
    await req("/Foods/food_001/priceVnd", "GET")
  ).json();

  // RULE-06 & RULE-19: Guest cannot write Category, Foods, StoreSettings, PublicStats/BestSelling, Roles, Orders, root
  assert.equal(
    (await req("/Category/cat_001/name", "PUT", { body: "Hacked" })).status,
    401,
  );
  assert.equal(
    (await req("/Foods/food_001/priceVnd", "PUT", { body: 1000 })).status,
    401,
  );
  assert.equal(
    (await req("/StoreSettings/shippingFeeVnd", "PUT", { body: 0 })).status,
    401,
  );
  assert.equal(
    (
      await req("/PublicStats/BestSelling/food_001/soldCount", "PUT", {
        body: 999,
      })
    ).status,
    401,
  );
  assert.equal(
    (await req("/Roles/guest_01", "PUT", { body: "ADMIN" })).status,
    401,
  );
  assert.equal(
    (await req("/Orders/order_hack", "PUT", { body: { totalVnd: 0 } })).status,
    401,
  );
  assert.equal(
    (await req("/", "PATCH", { body: { Hacked: true } })).status,
    401,
  );

  // RULE-07, RULE-08 & RULE-20: Customer cannot write Category, Foods, StoreSettings, PublicStats, Roles (self-promote), Orders, root
  assert.equal(
    (
      await req("/Category/cat_001/name", "PUT", {
        token: customerJwt,
        body: "Hacked",
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req("/Foods/food_001/priceVnd", "PUT", {
        token: customerJwt,
        body: 1000,
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req("/StoreSettings/shippingFeeVnd", "PUT", {
        token: customerJwt,
        body: 0,
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req("/PublicStats/BestSelling/food_001/soldCount", "PUT", {
        token: customerJwt,
        body: 999,
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req("/Roles/customer_test_01", "PUT", {
        token: customerJwt,
        body: "ADMIN",
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req("/Orders/order_hack", "PUT", {
        token: customerJwt,
        body: { totalVnd: 0 },
      })
    ).status,
    401,
  );
  assert.equal(
    (await req("/", "PATCH", { token: customerJwt, body: { Hacked: true } }))
      .status,
    401,
  );

  // Confirm values unchanged after Guest + Customer attacks
  assert.equal(
    await (await req("/Foods/food_001/priceVnd", "GET")).json(),
    originalPrice,
  );
  assert.equal(
    await (await req("/StoreSettings/shippingFeeVnd", "GET")).json(),
    15000,
  );
  assert.equal(
    (await adminRequest(RULES_TEST_NAMESPACE, "/Roles/customer_test_01", "GET"))
      .data,
    "CUSTOMER",
  );

  // RULE-09 & RULE-21: Admin (real non-owner JWT whose uid has Roles/admin_test_01 == 'ADMIN')
  // CAN write Category, Foods, StoreSettings, PublicStats/BestSelling — and CANNOT write Roles, Orders, or root
  assert.equal(
    (
      await req("/Category/cat_001/name", "PUT", {
        token: adminJwt,
        body: "Pizza Đặc Biệt",
      })
    ).status,
    200,
  );
  assert.equal(
    (
      await req("/Category/cat_001/name", "PUT", {
        token: adminJwt,
        body: "Pizza",
      })
    ).status,
    200,
  );

  assert.equal(
    (
      await req("/Foods/food_001/priceVnd", "PUT", {
        token: adminJwt,
        body: 95000,
      })
    ).status,
    200,
  );
  assert.equal(
    await (await req("/Foods/food_001/priceVnd", "GET")).json(),
    95000,
  );
  assert.equal(
    (
      await req("/Foods/food_001/priceVnd", "PUT", {
        token: adminJwt,
        body: originalPrice,
      })
    ).status,
    200,
  );

  assert.equal(
    (
      await req("/StoreSettings/minimumOrderVnd", "PUT", {
        token: adminJwt,
        body: 25000,
      })
    ).status,
    200,
  );
  assert.equal(
    (
      await req("/StoreSettings/minimumOrderVnd", "PUT", {
        token: adminJwt,
        body: 30000,
      })
    ).status,
    200,
  );

  assert.equal(
    (
      await req("/PublicStats/BestSelling/food_001/soldCount", "PUT", {
        token: adminJwt,
        body: 10,
      })
    ).status,
    200,
  );

  // Admin still blocked by default-deny on Roles, Orders, and root
  assert.equal(
    (
      await req("/Roles/customer_test_01", "PUT", {
        token: adminJwt,
        body: "ADMIN",
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req("/Orders/order_private_01/status", "PUT", {
        token: adminJwt,
        body: "CANCELLED",
      })
    ).status,
    401,
  );
  assert.equal(
    (await req("/", "PATCH", { token: adminJwt, body: { Hacked: true } }))
      .status,
    401,
  );
});

test("Task 5 (RULE-24..RULE-32): Security Rules enforce strict owner-only Users, Addresses, and read-only self Roles while blocking privilege escalation and unsafe policy mutations", async () => {
  await ensureEmulatorAvailable();

  // Policy validator rejects unsafe Task 5 mutations BEFORE any network request
  const unsafeTask5Fixtures = [
    {
      id: "RULE-24a (Users/$uid public read)",
      mutate: (r) => {
        r.rules.Users = {
          $uid: {
            ".read": true,
            ".write": "auth != null && auth.uid === $uid",
          },
        };
      },
    },
    {
      id: "RULE-24b (Users/$uid write missing uid equality)",
      mutate: (r) => {
        r.rules.Users = {
          $uid: {
            ".read": "auth != null && auth.uid === $uid",
            ".write": "auth != null",
          },
        };
      },
    },
    {
      id: "RULE-24c (Addresses/$uid read missing uid equality)",
      mutate: (r) => {
        r.rules.Addresses = {
          $uid: {
            ".read": "auth != null",
            ".write": "auth != null && auth.uid === $uid",
          },
        };
      },
    },
    {
      id: "RULE-24d (Roles/$uid client self-write)",
      mutate: (r) => {
        r.rules.Roles = {
          $uid: {
            ".read": "auth != null && auth.uid === $uid",
            ".write": "auth != null && auth.uid === $uid",
          },
        };
      },
    },
    {
      id: "RULE-24e (Top-level Users public read)",
      mutate: (r) => {
        r.rules.Users = { ".read": true };
      },
    },
  ];
  for (const fx of unsafeTask5Fixtures) {
    const doc = makeBaseValidRules();
    fx.mutate(doc);
    assert.throws(
      () => validateRulesPolicy(doc, fx.id),
      (err) => err instanceof ImportError && err.code === "RULES_ERROR",
      `Policy validator must reject ${fx.id}`,
    );
  }

  // Apply official database.rules.json to RULES_TEST_NAMESPACE
  await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: RULES_TEST_NAMESPACE,
  });
  await adminRequest(RULES_TEST_NAMESPACE, "/Roles", "PUT", {
    customer_a: "CUSTOMER",
    customer_b: "CUSTOMER",
    admin_t5: "ADMIN",
  });

  const customerAJwt = makeEmulatorJwt("customer_a");
  const customerBJwt = makeEmulatorJwt("customer_b");
  const adminJwt = makeEmulatorJwt("admin_t5");

  const req = (
    nodePath,
    method = "GET",
    { token = null, body = undefined } = {},
  ) => {
    const authParam = token ? `&auth=${encodeURIComponent(token)}` : "";
    const opts = { method, redirect: "manual" };
    if (body !== undefined) {
      opts.headers = { "Content-Type": "application/json" };
      opts.body = JSON.stringify(body);
    }
    return fetch(
      `${TEST_EMULATOR_URL}${nodePath}.json?${nsQuery}${authParam}`,
      opts,
    );
  };

  // RULE-25: Roles/{uid} self-read allowed, cross-user & guest read denied, ALL client writes denied (TC19)
  const ownRoleRes = await req("/Roles/customer_a", "GET", {
    token: customerAJwt,
  });
  assert.equal(ownRoleRes.status, 200);
  assert.equal(await ownRoleRes.json(), "CUSTOMER");
  const adminRoleRes = await req("/Roles/admin_t5", "GET", { token: adminJwt });
  assert.equal(adminRoleRes.status, 200);
  assert.equal(await adminRoleRes.json(), "ADMIN");

  assert.equal((await req("/Roles/customer_a", "GET")).status, 401);
  assert.equal(
    (await req("/Roles/customer_b", "GET", { token: customerAJwt })).status,
    401,
  );
  assert.equal(
    (await req("/Roles/admin_t5", "GET", { token: customerAJwt })).status,
    401,
  );
  assert.equal(
    (await req("/Roles/customer_a", "GET", { token: adminJwt })).status,
    401,
  );
  assert.equal((await req("/Roles", "GET", { token: adminJwt })).status, 401);

  assert.equal(
    (
      await req("/Roles/customer_a", "PUT", {
        token: customerAJwt,
        body: "ADMIN",
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req("/Roles/customer_a", "PUT", {
        token: customerAJwt,
        body: "CUSTOMER",
      })
    ).status,
    401,
  );
  assert.equal(
    (await req("/Roles/customer_b", "PUT", { token: adminJwt, body: "ADMIN" }))
      .status,
    401,
  );

  // RULE-26..RULE-28: Users/{uid} owner CRUD, immutable createdAt, reject unknown fields, block other users & guests
  const validProfileA = {
    uid: "customer_a",
    fullName: "Nguyễn Văn A",
    email: "a@example.com",
    phone: "0901234567",
    createdAt: 1700000000000,
    updatedAt: 1700000000000,
  };
  assert.equal(
    (
      await req("/Users/customer_a", "PUT", {
        token: customerAJwt,
        body: validProfileA,
      })
    ).status,
    200,
  );
  const readProfileA = await req("/Users/customer_a", "GET", {
    token: customerAJwt,
  });
  assert.equal(readProfileA.status, 200);
  assert.equal((await readProfileA.json()).fullName, "Nguyễn Văn A");

  // Updating profile with preserved createdAt succeeds
  assert.equal(
    (
      await req("/Users/customer_a", "PUT", {
        token: customerAJwt,
        body: {
          ...validProfileA,
          fullName: "Nguyễn Văn A Updated",
          updatedAt: 1700000001000,
        },
      })
    ).status,
    200,
  );

  // Attempting to tamper with createdAt or inject rogue "role" field fails validation (401)
  assert.equal(
    (
      await req("/Users/customer_a", "PUT", {
        token: customerAJwt,
        body: { ...validProfileA, createdAt: 1700009999999 },
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req("/Users/customer_a", "PUT", {
        token: customerAJwt,
        body: { ...validProfileA, role: "ADMIN" },
      })
    ).status,
    401,
  );

  // Cross-user and guest access to Users/customer_a strictly denied
  assert.equal((await req("/Users/customer_a", "GET")).status, 401);
  assert.equal(
    (await req("/Users/customer_a", "GET", { token: customerBJwt })).status,
    401,
  );
  assert.equal(
    (
      await req("/Users/customer_a", "PUT", {
        token: customerBJwt,
        body: validProfileA,
      })
    ).status,
    401,
  );
  assert.equal(
    (await req("/Users/customer_a", "GET", { token: adminJwt })).status,
    401,
  );

  // RULE-29..RULE-36: Addresses/{uid} owner CRUD, defaultAddressId sole source of truth,
  // parent-level dangling-pointer & pointer-deletion prevention, no duplicated isDefault flag,
  // and cross-user denial (P2-03 Task 5.2)
  const validAddr1 = {
    id: "addr_1",
    recipientName: "Nguyễn Văn A",
    phone: "0901234567",
    addressLine: "123 Lê Lợi, Quận 1, TP.HCM",
    note: "Gọi trước khi giao",
    createdAt: 1700000000000,
    updatedAt: 1700000000000,
  };
  const validAddr2 = {
    id: "addr_2",
    recipientName: "Văn phòng A",
    phone: "0901234567",
    addressLine: "200 Điện Biên Phủ, Bình Thạnh, TP.HCM",
    note: "",
    createdAt: 1700000000100,
    updatedAt: 1700000000100,
  };
  // Writing address WITHOUT parent defaultAddressId is rejected at list level
  assert.equal(
    (
      await req("/Addresses/customer_a/addr_1", "PUT", {
        token: customerAJwt,
        body: validAddr1,
      })
    ).status,
    401,
  );
  // Duplicated per-child isDefault flag is strictly rejected by $other:false
  assert.equal(
    (
      await req("/Addresses/customer_a", "PUT", {
        token: customerAJwt,
        body: {
          defaultAddressId: "addr_1",
          addr_1: { ...validAddr1, isDefault: true },
        },
      })
    ).status,
    401,
  );
  // Canonical list write with defaultAddressId succeeds
  assert.equal(
    (
      await req("/Addresses/customer_a", "PUT", {
        token: customerAJwt,
        body: {
          defaultAddressId: "addr_1",
          addr_1: validAddr1,
          addr_2: validAddr2,
        },
      })
    ).status,
    200,
  );
  // Switching defaultAddressId atomically to existing addr_2 succeeds
  assert.equal(
    (
      await req("/Addresses/customer_a", "PATCH", {
        token: customerAJwt,
        body: { defaultAddressId: "addr_2" },
      })
    ).status,
    200,
  );
  // Deleting currently-default addr_2 directly without repointing defaultAddressId is REJECTED (no dangling ref!)
  assert.equal(
    (
      await req("/Addresses/customer_a/addr_2", "DELETE", {
        token: customerAJwt,
      })
    ).status,
    401,
  );
  // Deleting defaultAddressId alone while addresses remain is REJECTED
  assert.equal(
    (
      await req("/Addresses/customer_a/defaultAddressId", "DELETE", {
        token: customerAJwt,
      })
    ).status,
    401,
  );
  // Dangling defaultAddressId pointing to missing address is REJECTED
  assert.equal(
    (
      await req("/Addresses/customer_a/defaultAddressId", "PUT", {
        token: customerAJwt,
        body: "addr_nonexistent",
      })
    ).status,
    401,
  );
  // Deleting non-default addr_1 while defaultAddressId stays addr_2 succeeds
  assert.equal(
    (
      await req("/Addresses/customer_a/addr_1", "DELETE", {
        token: customerAJwt,
      })
    ).status,
    200,
  );
  // Mismatched id != $addressId or rogue field rejected
  assert.equal(
    (
      await req("/Addresses/customer_a/addr_bad", "PUT", {
        token: customerAJwt,
        body: { ...validAddr2, id: "addr_other" },
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req("/Addresses/customer_a/addr_rogue", "PUT", {
        token: customerAJwt,
        body: { ...validAddr2, id: "addr_rogue", extraField: true },
      })
    ).status,
    401,
  );
  // Cross-user & guest access to Addresses/customer_a strictly denied
  assert.equal((await req("/Addresses/customer_a", "GET")).status, 401);
  assert.equal(
    (await req("/Addresses/customer_a", "GET", { token: customerBJwt })).status,
    401,
  );
  assert.equal(
    (
      await req("/Addresses/customer_a/addr_2", "PUT", {
        token: customerBJwt,
        body: validAddr2,
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req("/Addresses/customer_a", "DELETE", {
        token: customerBJwt,
      })
    ).status,
    401,
  );

  // Owner can delete entire own Addresses node cleanly (removing last address + defaultAddressId together)
  assert.equal(
    (
      await req("/Addresses/customer_a", "DELETE", {
        token: customerAJwt,
      })
    ).status,
    200,
  );
});

test("TASK-6 (TC21, TC22, TC23): Orders Security Rules enforce owner/admin reads, non-existent recovery lookup, create-only initial invariants, and reject tampering/deletion/self-PAID", async () => {
  await ensureEmulatorAvailable();

  await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: RULES_TEST_NAMESPACE,
  });

  await adminRequest(RULES_TEST_NAMESPACE, "/Orders", "DELETE");
  await adminRequest(RULES_TEST_NAMESPACE, "/OrderCancellations", "DELETE");
  await adminRequest(RULES_TEST_NAMESPACE, "/Roles", "PUT", {
    admin_orders_1: "ADMIN",
    customer_orders_a: "CUSTOMER",
    customer_orders_b: "CUSTOMER",
  });

  const adminJwt = makeEmulatorJwt("admin_orders_1");
  const customerAJwt = makeEmulatorJwt("customer_orders_a");
  const customerBJwt = makeEmulatorJwt("customer_orders_b");

  const req = async (
    nodePath,
    method = "GET",
    { token = null, body = undefined, extraQuery = "" } = {},
  ) => {
    const authPart = token ? `&auth=${encodeURIComponent(token)}` : "";
    const extraPart = extraQuery ? `&${extraQuery}` : "";
    const res = await fetch(
      `${TEST_EMULATOR_URL}${nodePath}.json?${nsQuery}${authPart}${extraPart}`,
      {
        method,
        headers:
          body !== undefined
            ? { "Content-Type": "application/json", Accept: "application/json" }
            : { Accept: "application/json" },
        body: body !== undefined ? JSON.stringify(body) : undefined,
      },
    );
    const text = await res.text();
    let json = null;
    try {
      json = JSON.parse(text);
    } catch {
      json = text;
    }
    return { status: res.status, data: json };
  };

  const orderIdA = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
  const orderIdMissing = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
  const now = 1797210000000;
  const svTs = { ".sv": "timestamp" };

  const makeValidOrder = (orderId, userId) => ({
    orderId,
    userId,
    paymentMethod: "COD",
    paymentStatus: "UNPAID",
    status: "PENDING",
    subtotal: 178000,
    shippingFee: 0,
    totalAmount: 178000,
    note: "Giao giờ trưa",
    createdAt: svTs,
    deliveryAddress: {
      addressId: "addr_1",
      recipientName: "Nguyễn Văn A",
      phone: "0901234567",
      addressLine: "125 Nguyễn Thị Minh Khai, Quận 1",
      note: "Gọi trước",
    },
    items: {
      item_0: {
        foodId: "food_001",
        foodName: "Pizza phô mai Margherita",
        imagePath: "file:///android_asset/food/margherita.jpg",
        unitPriceVnd: 89000,
        quantity: 2,
        note: "Ít cay",
        lineTotalVnd: 178000,
      },
    },
    statusHistory: {
      evt_created: {
        eventId: "evt_created",
        status: "PENDING",
        timestamp: svTs,
        actorUid: userId,
        actorRole: "CUSTOMER",
        reason: "",
      },
    },
  });

  // TC22: Unauthenticated read of non-existent orderId is DENIED (401)
  assert.equal((await req(`/Orders/${orderIdMissing}`, "GET")).status, 401);

  // TC22: Authenticated customer reading non-existent orderId receives 200 + null (recovery check)
  const missingLookup = await req(`/Orders/${orderIdMissing}`, "GET", {
    token: customerAJwt,
  });
  assert.equal(missingLookup.status, 200);
  assert.equal(missingLookup.data, null);

  // TC23: Creating order with wrong userId, wrong status, PAID, mismatched total, or 2 initial events is REJECTED
  const badOwner = makeValidOrder(orderIdA, "customer_orders_b");
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PUT", {
        token: customerAJwt,
        body: badOwner,
      })
    ).status,
    401,
  );
  const badStatus = {
    ...makeValidOrder(orderIdA, "customer_orders_a"),
    status: "CONFIRMED",
  };
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PUT", {
        token: customerAJwt,
        body: badStatus,
      })
    ).status,
    401,
  );
  const badPaid = {
    ...makeValidOrder(orderIdA, "customer_orders_a"),
    paymentStatus: "PAID",
  };
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PUT", {
        token: customerAJwt,
        body: badPaid,
      })
    ).status,
    401,
  );
  const badTotal = {
    ...makeValidOrder(orderIdA, "customer_orders_a"),
    totalAmount: 1000,
  };
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PUT", {
        token: customerAJwt,
        body: badTotal,
      })
    ).status,
    401,
  );
  const twoEvents = makeValidOrder(orderIdA, "customer_orders_a");
  twoEvents.statusHistory.evt_extra = {
    eventId: "evt_extra",
    status: "PENDING",
    timestamp: now + 1,
    actorUid: "customer_orders_a",
    actorRole: "CUSTOMER",
    reason: "",
  };
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PUT", {
        token: customerAJwt,
        body: twoEvents,
      })
    ).status,
    401,
  );

  // Valid customer order creation succeeds (200)
  const validOrderA = makeValidOrder(orderIdA, "customer_orders_a");
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PUT", {
        token: customerAJwt,
        body: validOrderA,
      })
    ).status,
    200,
  );

  // TC21: Owner reads own order & queries by own userId; full /Orders read, other UID query, and other customer's order read are DENIED
  const ownerDirect = await req(`/Orders/${orderIdA}`, "GET", {
    token: customerAJwt,
  });
  assert.equal(ownerDirect.status, 200);
  assert.equal(ownerDirect.data.orderId, orderIdA);

  const ownerQuery = await req("/Orders", "GET", {
    token: customerAJwt,
    extraQuery: `orderBy=${encodeURIComponent('"userId"')}&equalTo=${encodeURIComponent('"customer_orders_a"')}`,
  });
  assert.equal(ownerQuery.status, 200);
  assert.equal(ownerQuery.data[orderIdA].userId, "customer_orders_a");

  // Full list query by customer DENIED
  assert.equal(
    (await req("/Orders", "GET", { token: customerAJwt })).status,
    401,
  );
  // Querying another user's orders DENIED
  assert.equal(
    (
      await req("/Orders", "GET", {
        token: customerBJwt,
        extraQuery: `orderBy=${encodeURIComponent('"userId"')}&equalTo=${encodeURIComponent('"customer_orders_a"')}`,
      })
    ).status,
    401,
  );
  // Direct read of customer A's existing order by customer B DENIED
  assert.equal(
    (await req(`/Orders/${orderIdA}`, "GET", { token: customerBJwt })).status,
    401,
  );
  // Admin can read full /Orders and direct order
  assert.equal((await req("/Orders", "GET", { token: adminJwt })).status, 200);
  assert.equal(
    (await req(`/Orders/${orderIdA}`, "GET", { token: adminJwt })).status,
    200,
  );

  // TC23: Tampering immutable fields, self-marking PAID on cancel, editing old history, or deleting order are ALL REJECTED
  const tamperedMoney = {
    ...validOrderA,
    status: "CANCELLED",
    totalAmount: 1,
    subtotal: 1,
    statusHistory: {
      ...validOrderA.statusHistory,
      evt_cancel: {
        eventId: "evt_cancel",
        status: "CANCELLED",
        timestamp: now + 10,
        actorUid: "customer_orders_a",
        actorRole: "CUSTOMER",
        reason: "Đổi ý",
      },
    },
  };
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PUT", {
        token: customerAJwt,
        body: tamperedMoney,
      })
    ).status,
    401,
  );

  const tamperedSelfPaid = {
    ...validOrderA,
    status: "CANCELLED",
    paymentStatus: "PAID",
    paidAt: now + 10,
    statusHistory: {
      ...validOrderA.statusHistory,
      evt_cancel: {
        eventId: "evt_cancel",
        status: "CANCELLED",
        timestamp: now + 10,
        actorUid: "customer_orders_a",
        actorRole: "CUSTOMER",
        reason: "Đổi ý",
      },
    },
  };
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PUT", {
        token: customerAJwt,
        body: tamperedSelfPaid,
      })
    ).status,
    401,
  );

  const tamperedAddress = {
    ...validOrderA,
    status: "CANCELLED",
    deliveryAddress: {
      ...validOrderA.deliveryAddress,
      addressLine: "Địa chỉ giả",
    },
    statusHistory: {
      ...validOrderA.statusHistory,
      evt_cancel: {
        eventId: "evt_cancel",
        status: "CANCELLED",
        timestamp: now + 10,
        actorUid: "customer_orders_a",
        actorRole: "CUSTOMER",
        reason: "Đổi ý",
      },
    },
  };
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PUT", {
        token: customerAJwt,
        body: tamperedAddress,
      })
    ).status,
    401,
  );

  const tamperedHistory = {
    ...validOrderA,
    status: "CANCELLED",
    statusHistory: {
      evt_created: {
        ...validOrderA.statusHistory.evt_created,
        reason: "Sửa lịch sử cũ",
      },
      evt_cancel: {
        eventId: "evt_cancel",
        status: "CANCELLED",
        timestamp: now + 10,
        actorUid: "customer_orders_a",
        actorRole: "CUSTOMER",
        reason: "Đổi ý",
      },
    },
  };
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PUT", {
        token: customerAJwt,
        body: tamperedHistory,
      })
    ).status,
    401,
  );

  // Deleting order by customer or admin is REJECTED
  assert.equal(
    (await req(`/Orders/${orderIdA}`, "DELETE", { token: customerAJwt }))
      .status,
    401,
  );
  assert.equal(
    (await req(`/Orders/${orderIdA}`, "DELETE", { token: adminJwt })).status,
    401,
  );

  // Task 6.1 P2-03 regression: bad subtotal vs item_0 lineTotalVnd on single-item create is REJECTED
  const orderIdBadSubtotal = "cccccccc-cccc-4ccc-8ccc-cccccccccccc";
  const badSubtotalOrder = {
    ...makeValidOrder(orderIdBadSubtotal, "customer_orders_a"),
    subtotal: 1,
    shippingFee: 0,
    totalAmount: 1,
  };
  assert.equal(
    (
      await req(`/Orders/${orderIdBadSubtotal}`, "PUT", {
        token: customerAJwt,
        body: badSubtotalOrder,
      })
    ).status,
    401,
  );

  // Task 6.1 P2-03 regression: 2-item order protects against item deletion, item addition,
  // cancel-without-event, double-cancel-events, and multi-location root PATCH tampering
  const orderIdTwoItems = "dddddddd-dddd-4ddd-8ddd-dddddddddddd";
  const twoItemOrder = makeValidOrder(orderIdTwoItems, "customer_orders_a");
  twoItemOrder.items.item_1 = {
    ...twoItemOrder.items.item_0,
    note: "Thêm phô mai",
  };
  twoItemOrder.subtotal = 356000;
  twoItemOrder.totalAmount = 356000;
  assert.equal(
    (
      await req(`/Orders/${orderIdTwoItems}`, "PUT", {
        token: customerAJwt,
        body: twoItemOrder,
      })
    ).status,
    200,
  );

  // 1) PUT cancelling without adding evt_cancelled -> 401
  assert.equal(
    (
      await req(`/Orders/${orderIdTwoItems}`, "PUT", {
        token: customerAJwt,
        body: { ...twoItemOrder, status: "CANCELLED" },
      })
    ).status,
    401,
  );
  // 2) PATCH cancelling without adding evt_cancelled -> 401
  assert.equal(
    (
      await req(`/Orders/${orderIdTwoItems}`, "PATCH", {
        token: customerAJwt,
        body: { status: "CANCELLED" },
      })
    ).status,
    401,
  );
  // 3) PUT cancelling while deleting items/item_1 -> 401
  const cancelRemoveItemPut = structuredClone(twoItemOrder);
  cancelRemoveItemPut.status = "CANCELLED";
  delete cancelRemoveItemPut.items.item_1;
  cancelRemoveItemPut.statusHistory.evt_cancelled = {
    eventId: "evt_cancelled",
    status: "CANCELLED",
    fromStatus: "PENDING",
    timestamp: svTs,
    actorUid: "customer_orders_a",
    actorRole: "CUSTOMER",
    reason: "Hủy xóa món",
  };
  assert.equal(
    (
      await req(`/Orders/${orderIdTwoItems}`, "PUT", {
        token: customerAJwt,
        body: cancelRemoveItemPut,
      })
    ).status,
    401,
  );
  // 4) PATCH cancelling while deleting items/item_1 OR adding items/item_99 -> 401
  assert.equal(
    (
      await req(`/Orders/${orderIdTwoItems}`, "PATCH", {
        token: customerAJwt,
        body: {
          status: "CANCELLED",
          "items/item_1": null,
          "statusHistory/evt_cancelled":
            cancelRemoveItemPut.statusHistory.evt_cancelled,
        },
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req(`/Orders/${orderIdTwoItems}`, "PATCH", {
        token: customerAJwt,
        body: {
          status: "CANCELLED",
          "items/item_99": twoItemOrder.items.item_0,
          "statusHistory/evt_cancelled":
            cancelRemoveItemPut.statusHistory.evt_cancelled,
        },
      })
    ).status,
    401,
  );
  // 5) Direct DELETE on items/item_1 or statusHistory/evt_created -> 401
  assert.equal(
    (
      await req(`/Orders/${orderIdTwoItems}/items/item_1`, "DELETE", {
        token: customerAJwt,
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req(
        `/Orders/${orderIdTwoItems}/statusHistory/evt_created`,
        "DELETE",
        {
          token: customerAJwt,
        },
      )
    ).status,
    401,
  );
  // 6) PATCH adding TWO cancel events (evt_cancelled + second) -> 401
  assert.equal(
    (
      await req(`/Orders/${orderIdTwoItems}`, "PATCH", {
        token: customerAJwt,
        body: {
          status: "CANCELLED",
          "statusHistory/evt_cancelled":
            cancelRemoveItemPut.statusHistory.evt_cancelled,
          "statusHistory/second": {
            ...cancelRemoveItemPut.statusHistory.evt_cancelled,
            eventId: "second",
          },
        },
      })
    ).status,
    401,
  );
  // 7) Root multi-location PATCH attempting cancel + delete item_1 -> 401
  assert.equal(
    (
      await req("/", "PATCH", {
        token: customerAJwt,
        body: {
          [`Orders/${orderIdTwoItems}/status`]: "CANCELLED",
          [`Orders/${orderIdTwoItems}/items/item_1`]: null,
          [`Orders/${orderIdTwoItems}/statusHistory/evt_cancelled`]:
            cancelRemoveItemPut.statusHistory.evt_cancelled,
        },
      })
    ).status,
    401,
  );
  // 8) Appending evt_cancelled WITHOUT transitioning status -> 401
  assert.equal(
    (
      await req(
        `/Orders/${orderIdTwoItems}/statusHistory/evt_cancelled`,
        "PUT",
        {
          token: customerAJwt,
          body: cancelRemoveItemPut.statusHistory.evt_cancelled,
        },
      )
    ).status,
    401,
  );
  // 9) Legitimate Customer atomic PATCH cancel (PENDING -> CANCELLED + single evt_cancelled) -> 200
  assert.equal(
    (
      await req(`/Orders/${orderIdTwoItems}`, "PATCH", {
        token: customerAJwt,
        body: {
          status: "CANCELLED",
          "statusHistory/evt_cancelled":
            cancelRemoveItemPut.statusHistory.evt_cancelled,
        },
      })
    ).status,
    200,
  );
  // 10) Legitimate Admin atomic PATCH lifecycle on orderIdA (PENDING -> CONFIRMED -> PREPARING -> DELIVERING -> COMPLETED+PAID) -> 200
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "CONFIRMED",
          "statusHistory/evt_confirmed": {
            eventId: "evt_confirmed",
            status: "CONFIRMED",
            fromStatus: "PENDING",
            timestamp: svTs,
            actorUid: "admin_orders_1",
            actorRole: "ADMIN",
            reason: "",
          },
        },
      })
    ).status,
    200,
  );
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "PREPARING",
          "statusHistory/evt_preparing": {
            eventId: "evt_preparing",
            status: "PREPARING",
            fromStatus: "CONFIRMED",
            timestamp: svTs,
            actorUid: "admin_orders_1",
            actorRole: "ADMIN",
            reason: "",
          },
        },
      })
    ).status,
    200,
  );
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "DELIVERING",
          "statusHistory/evt_delivering": {
            eventId: "evt_delivering",
            status: "DELIVERING",
            fromStatus: "PREPARING",
            timestamp: svTs,
            actorUid: "admin_orders_1",
            actorRole: "ADMIN",
            reason: "",
          },
        },
      })
    ).status,
    200,
  );
  assert.equal(
    (
      await req(`/Orders/${orderIdA}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "COMPLETED",
          paymentStatus: "PAID",
          paidAt: svTs,
          completedAt: svTs,
          "statusHistory/evt_completed": {
            eventId: "evt_completed",
            status: "COMPLETED",
            fromStatus: "DELIVERING",
            timestamp: svTs,
            actorUid: "admin_orders_1",
            actorRole: "ADMIN",
            reason: "",
          },
        },
      })
    ).status,
    200,
  );

  // Task 6.2 (P2-03): Atomic mutual exclusion between Orders/$orderId and OrderCancellations/$uid/$orderId
  const orderIdTombstoned = "55555555-5555-4555-8555-555555555555";
  // 1) Customer A writes cancellation tombstone when Orders/{id} does not exist -> 200
  assert.equal(
    (
      await req(
        `/OrderCancellations/customer_orders_a/${orderIdTombstoned}`,
        "PUT",
        {
          token: customerAJwt,
          body: {
            orderId: orderIdTombstoned,
            userId: "customer_orders_a",
            cancelledAt: now + 70,
          },
        },
      )
    ).status,
    200,
  );
  // 2) Delayed create on Orders/{id} AFTER tombstone MUST be rejected -> 401
  assert.equal(
    (
      await req(`/Orders/${orderIdTombstoned}`, "PUT", {
        token: customerAJwt,
        body: makeValidOrder(orderIdTombstoned, "customer_orders_a"),
      })
    ).status,
    401,
  );
  // 3) Tombstone is create-only; overwriting or deleting it -> 401
  assert.equal(
    (
      await req(
        `/OrderCancellations/customer_orders_a/${orderIdTombstoned}`,
        "PUT",
        {
          token: customerAJwt,
          body: {
            orderId: orderIdTombstoned,
            userId: "customer_orders_a",
            cancelledAt: now + 71,
          },
        },
      )
    ).status,
    401,
  );
  assert.equal(
    (
      await req(
        `/OrderCancellations/customer_orders_a/${orderIdTombstoned}`,
        "DELETE",
        {
          token: customerAJwt,
        },
      )
    ).status,
    401,
  );
  // 4) Customer B cannot read or write Customer A's tombstones -> 401
  assert.equal(
    (
      await req(
        `/OrderCancellations/customer_orders_a/${orderIdTombstoned}`,
        "GET",
        {
          token: customerBJwt,
        },
      )
    ).status,
    401,
  );
  assert.equal(
    (
      await req(
        `/OrderCancellations/customer_orders_a/66666666-6666-4666-8666-666666666666`,
        "PUT",
        {
          token: customerBJwt,
          body: {
            orderId: "66666666-6666-4666-8666-666666666666",
            userId: "customer_orders_a",
            cancelledAt: now + 72,
          },
        },
      )
    ).status,
    401,
  );
  // 5) Writing tombstone AFTER Orders/{orderIdA} already exists MUST be rejected -> 401
  assert.equal(
    (
      await req(`/OrderCancellations/customer_orders_a/${orderIdA}`, "PUT", {
        token: customerAJwt,
        body: {
          orderId: orderIdA,
          userId: "customer_orders_a",
          cancelledAt: now + 73,
        },
      })
    ).status,
    401,
  );
  // 6) Task 6.3 (P2-02): Root multi-location PATCH creating Orders/{id} and
  //    OrderCancellations/{uid}/{id} simultaneously MUST be rejected -> 401 and both remain null
  const orderIdJoint = "77777777-7777-4777-8777-777777777777";
  assert.equal(
    (
      await req("/", "PATCH", {
        token: customerAJwt,
        body: {
          [`Orders/${orderIdJoint}`]: makeValidOrder(
            orderIdJoint,
            "customer_orders_a",
          ),
          [`OrderCancellations/customer_orders_a/${orderIdJoint}`]: {
            orderId: orderIdJoint,
            userId: "customer_orders_a",
            cancelledAt: now + 74,
          },
        },
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req(`/Orders/${orderIdJoint}`, "GET", {
        token: customerAJwt,
      })
    ).data,
    null,
  );
  assert.equal(
    (
      await req(
        `/OrderCancellations/customer_orders_a/${orderIdJoint}`,
        "GET",
        {
          token: customerAJwt,
        },
      )
    ).data,
    null,
  );

  // Cleanup test nodes via admin bypass
  await adminRequest(RULES_TEST_NAMESPACE, "/Orders", "DELETE");
  await adminRequest(RULES_TEST_NAMESPACE, "/OrderCancellations", "DELETE");
});

test("TASK-7: Orders runTransaction full-node transitions, anti-tamper items/history, and NotificationReads isolation", async () => {
  await ensureEmulatorAvailable();
  await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: RULES_TEST_NAMESPACE,
  });

  const req = async (subPath, method = "GET", opts = {}) => {
    const query = [`ns=${encodeURIComponent(RULES_TEST_NAMESPACE)}`];
    if (opts.token) query.push(`auth=${encodeURIComponent(opts.token)}`);
    if (opts.extraQuery) query.push(opts.extraQuery);
    const res = await fetch(
      `${TEST_EMULATOR_URL}${subPath}.json?${query.join("&")}`,
      {
        method,
        headers:
          opts.body !== undefined
            ? { "Content-Type": "application/json" }
            : undefined,
        body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined,
      },
    );
    const text = await res.text();
    let data = null;
    try {
      data = JSON.parse(text);
    } catch {
      data = text;
    }
    return { status: res.status, data };
  };

  await adminRequest(RULES_TEST_NAMESPACE, "/Orders", "DELETE");
  await adminRequest(RULES_TEST_NAMESPACE, "/NotificationReads", "DELETE");
  await adminRequest(RULES_TEST_NAMESPACE, "/Roles/admin_t7", "PUT", "ADMIN");
  await adminRequest(
    RULES_TEST_NAMESPACE,
    "/Roles/cust_t7_a",
    "PUT",
    "CUSTOMER",
  );
  await adminRequest(
    RULES_TEST_NAMESPACE,
    "/Roles/cust_t7_b",
    "PUT",
    "CUSTOMER",
  );

  const adminJwt = makeEmulatorJwt("admin_t7");
  const custAJwt = makeEmulatorJwt("cust_t7_a");
  const custBJwt = makeEmulatorJwt("cust_t7_b");
  const now = 1797900000000;

  const makeOrder = (id, uid) => ({
    orderId: id,
    userId: uid,
    paymentMethod: "COD",
    paymentStatus: "UNPAID",
    status: "PENDING",
    subtotal: 178000,
    shippingFee: 0,
    totalAmount: 178000,
    note: "Giao giờ trưa",
    createdAt: now,
    deliveryAddress: {
      addressId: "addr_1",
      recipientName: "Nguyễn Văn A",
      phone: "0901234567",
      addressLine: "125 NTMK, Q1",
      note: "Gọi trước",
    },
    items: {
      item_0: {
        foodId: "food_001",
        foodName: "Pizza Margherita",
        imagePath: "file:///android_asset/food/margherita.jpg",
        unitPriceVnd: 89000,
        quantity: 1,
        note: "",
        lineTotalVnd: 89000,
      },
      item_1: {
        foodId: "food_002",
        foodName: "Pizza Pepperoni",
        imagePath: "file:///android_asset/food/pepperoni.jpg",
        unitPriceVnd: 89000,
        quantity: 1,
        note: "Ít cay",
        lineTotalVnd: 89000,
      },
    },
    statusHistory: {
      evt_created: {
        eventId: "evt_created",
        status: "PENDING",
        timestamp: { ".sv": "timestamp" },
        actorUid: uid,
        actorRole: "CUSTOMER",
        reason: "",
      },
    },
  });

  const svTs = { ".sv": "timestamp" };
  const makeOrderWithSv = (orderId, uid, itemCount = 2) => {
    const base = makeOrder(orderId, uid);
    base.createdAt = svTs;
    const items = {};
    for (let i = 0; i < itemCount; i++) {
      items[`item_${i}`] = {
        foodId: "food_001",
        foodName: "Pizza Margherita",
        imagePath: "file:///android_asset/food/margherita.jpg",
        unitPriceVnd: 89000,
        quantity: 1,
        note: `Ghi chú dòng ${i}`,
        lineTotalVnd: 89000,
      };
    }
    base.items = items;
    base.subtotal = itemCount * 89000;
    base.shippingFee = base.subtotal >= 150000 ? 0 : 15000;
    base.totalAmount = base.subtotal + base.shippingFee;
    return base;
  };

  const orderHappy = "aaaaaaaa-1111-4111-8111-111111111111";
  const orderCancel = "bbbbbbbb-2222-4222-8222-222222222222";
  const orderReject = "cccccccc-3333-4333-8333-333333333333";
  const orderFail = "dddddddd-4444-4444-8444-444444444444";

  // P2-01: Creating an order with forged non-server createdAt MUST be rejected (401)
  assert.equal(
    (
      await req(`/Orders/${orderHappy}`, "PUT", {
        token: custAJwt,
        body: { ...makeOrderWithSv(orderHappy, "cust_t7_a"), createdAt: 1 },
      })
    ).status,
    401,
  );

  for (const id of [orderHappy, orderCancel, orderReject, orderFail]) {
    assert.equal(
      (
        await req(`/Orders/${id}`, "PUT", {
          token: custAJwt,
          body: makeOrderWithSv(id, "cust_t7_a"),
        })
      ).status,
      200,
    );
  }

  // 1. Full-node PUT on existing order is ALWAYS rejected (401) so items/totals/history are strictly immutable
  const fullPutAttempt = {
    ...makeOrderWithSv(orderHappy, "cust_t7_a"),
    status: "CONFIRMED",
    statusHistory: {
      ...makeOrderWithSv(orderHappy, "cust_t7_a").statusHistory,
      evt_confirmed: {
        eventId: "evt_confirmed",
        status: "CONFIRMED",
        timestamp: svTs,
        actorUid: "admin_t7",
        actorRole: "ADMIN",
        reason: "",
      },
    },
  };
  assert.equal(
    (
      await req(`/Orders/${orderHappy}`, "PUT", {
        token: adminJwt,
        body: fullPutAttempt,
      })
    ).status,
    401,
  );

  // Valid atomic multi-path PATCH PENDING -> CONFIRMED succeeds (200)
  assert.equal(
    (
      await req(`/Orders/${orderHappy}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "CONFIRMED",
          "statusHistory/evt_confirmed": {
            eventId: "evt_confirmed",
            status: "CONFIRMED",
            fromStatus: "PENDING",
            timestamp: svTs,
            actorUid: "admin_t7",
            actorRole: "ADMIN",
            reason: "",
          },
        },
      })
    ).status,
    200,
  );

  // TC12: Customer cancelling after CONFIRMED MUST be rejected (401)
  assert.equal(
    (
      await req(`/Orders/${orderHappy}`, "PATCH", {
        token: custAJwt,
        body: {
          status: "CANCELLED",
          "statusHistory/evt_cancelled": {
            eventId: "evt_cancelled",
            status: "CANCELLED",
            fromStatus: "CONFIRMED",
            timestamp: svTs,
            actorUid: "cust_t7_a",
            actorRole: "CUSTOMER",
            reason: "Muộn rồi",
          },
        },
      })
    ).status,
    401,
  );

  // P2-01: Forged event timestamp (timestamp: 1) MUST be rejected (401)
  assert.equal(
    (
      await req(`/Orders/${orderHappy}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "PREPARING",
          "statusHistory/evt_preparing": {
            eventId: "evt_preparing",
            status: "PREPARING",
            fromStatus: "CONFIRMED",
            timestamp: 1,
            actorUid: "admin_t7",
            actorRole: "ADMIN",
            reason: "",
          },
        },
      })
    ).status,
    401,
  );

  // CONFIRMED -> PREPARING
  assert.equal(
    (
      await req(`/Orders/${orderHappy}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "PREPARING",
          "statusHistory/evt_preparing": {
            eventId: "evt_preparing",
            status: "PREPARING",
            fromStatus: "CONFIRMED",
            timestamp: svTs,
            actorUid: "admin_t7",
            actorRole: "ADMIN",
            reason: "",
          },
        },
      })
    ).status,
    200,
  );

  // Task 7.2 P2-01: Stale Admin CANCELLED carrying fromStatus="CONFIRMED" after server moved to
  // PREPARING (or omitting fromStatus) MUST be rejected atomically with 401!
  assert.equal(
    (
      await req(`/Orders/${orderHappy}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "CANCELLED",
          "statusHistory/evt_cancelled": {
            eventId: "evt_cancelled",
            status: "CANCELLED",
            fromStatus: "CONFIRMED",
            timestamp: svTs,
            actorUid: "admin_t7",
            actorRole: "ADMIN",
            reason: "Hủy từ trạng thái cũ",
          },
        },
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req(`/Orders/${orderHappy}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "CANCELLED",
          "statusHistory/evt_cancelled": {
            eventId: "evt_cancelled",
            status: "CANCELLED",
            timestamp: svTs,
            actorUid: "admin_t7",
            actorRole: "ADMIN",
            reason: "Thiếu fromStatus",
          },
        },
      })
    ).status,
    401,
  );

  // PREPARING -> DELIVERING
  assert.equal(
    (
      await req(`/Orders/${orderHappy}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "DELIVERING",
          "statusHistory/evt_delivering": {
            eventId: "evt_delivering",
            status: "DELIVERING",
            fromStatus: "PREPARING",
            timestamp: svTs,
            actorUid: "admin_t7",
            actorRole: "ADMIN",
            reason: "",
          },
        },
      })
    ).status,
    200,
  );

  // P2-01: COMPLETED with forged paidAt/completedAt (1, 2) or without PAID MUST be rejected (401)
  assert.equal(
    (
      await req(`/Orders/${orderHappy}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "COMPLETED",
          paymentStatus: "PAID",
          paidAt: 1,
          completedAt: 2,
          "statusHistory/evt_completed": {
            eventId: "evt_completed",
            status: "COMPLETED",
            fromStatus: "DELIVERING",
            timestamp: svTs,
            actorUid: "admin_t7",
            actorRole: "ADMIN",
            reason: "",
          },
        },
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req(`/Orders/${orderHappy}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "COMPLETED",
          "statusHistory/evt_completed": {
            eventId: "evt_completed",
            status: "COMPLETED",
            fromStatus: "DELIVERING",
            timestamp: svTs,
            actorUid: "admin_t7",
            actorRole: "ADMIN",
            reason: "",
          },
        },
      })
    ).status,
    401,
  );

  // Valid COMPLETED + PAID + ServerValue.TIMESTAMP succeeds with paidAt === completedAt === evt_completed.timestamp
  assert.equal(
    (
      await req(`/Orders/${orderHappy}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "COMPLETED",
          paymentStatus: "PAID",
          paidAt: svTs,
          completedAt: svTs,
          "statusHistory/evt_completed": {
            eventId: "evt_completed",
            status: "COMPLETED",
            fromStatus: "DELIVERING",
            timestamp: svTs,
            actorUid: "admin_t7",
            actorRole: "ADMIN",
            reason: "",
          },
        },
      })
    ).status,
    200,
  );
  const happyAfter = await req(`/Orders/${orderHappy}`, "GET", {
    token: adminJwt,
  });
  assert.equal(happyAfter.data.paidAt, happyAfter.data.completedAt);
  assert.equal(
    happyAfter.data.paidAt,
    happyAfter.data.statusHistory.evt_completed.timestamp,
  );
  assert.ok(happyAfter.data.paidAt >= happyAfter.data.createdAt);

  // Terminal state COMPLETED is permanently locked
  assert.equal(
    (await req(`/Orders/${orderHappy}`, "DELETE", { token: adminJwt })).status,
    401,
  );
  assert.equal(
    (
      await req(`/Orders/${orderHappy}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "CANCELLED",
          "statusHistory/evt_cancelled": {
            eventId: "evt_cancelled",
            status: "CANCELLED",
            fromStatus: "COMPLETED",
            timestamp: svTs,
            actorUid: "admin_t7",
            actorRole: "ADMIN",
            reason: "Không thể hủy",
          },
        },
      })
    ).status,
    401,
  );

  // 2. P3-01 (Task 7.1 + 7.2): Blank/ASCII/Unicode whitespace/overlong reasons MUST be rejected (401)
  for (const badReason of [
    "",
    "   ",
    "\t\n  \r",
    "\u00a0",
    "\u3000",
    "\u00a0\u3000 \t\r\n",
    "a".repeat(301),
  ]) {
    assert.equal(
      (
        await req(`/Orders/${orderCancel}`, "PATCH", {
          token: custAJwt,
          body: {
            status: "CANCELLED",
            "statusHistory/evt_cancelled": {
              eventId: "evt_cancelled",
              status: "CANCELLED",
              fromStatus: "PENDING",
              timestamp: svTs,
              actorUid: "cust_t7_a",
              actorRole: "CUSTOMER",
              reason: badReason,
            },
          },
        })
      ).status,
      401,
    );
  }

  // Other customer B cannot cancel A's order; A cancelling with valid Vietnamese reason succeeds
  assert.equal(
    (
      await req(`/Orders/${orderCancel}`, "PATCH", {
        token: custBJwt,
        body: {
          status: "CANCELLED",
          "statusHistory/evt_cancelled": {
            eventId: "evt_cancelled",
            status: "CANCELLED",
            fromStatus: "PENDING",
            timestamp: svTs,
            actorUid: "cust_t7_b",
            actorRole: "CUSTOMER",
            reason: "Đặt nhầm món",
          },
        },
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req(`/Orders/${orderCancel}`, "PATCH", {
        token: custAJwt,
        body: {
          status: "CANCELLED",
          "statusHistory/evt_cancelled": {
            eventId: "evt_cancelled",
            status: "CANCELLED",
            fromStatus: "PENDING",
            timestamp: svTs,
            actorUid: "cust_t7_a",
            actorRole: "CUSTOMER",
            reason: "Đặt nhầm món\nMuốn đổi địa chỉ",
          },
        },
      })
    ).status,
    200,
  );

  // 3. Admin REJECTED & DELIVERY_FAILED reject ASCII & Unicode whitespace reasons and accept valid Vietnamese reasons
  for (const badReject of ["   \t\n ", "\u00a0", "\u3000"]) {
    assert.equal(
      (
        await req(`/Orders/${orderReject}`, "PATCH", {
          token: adminJwt,
          body: {
            status: "REJECTED",
            "statusHistory/evt_rejected": {
              eventId: "evt_rejected",
              status: "REJECTED",
              fromStatus: "PENDING",
              timestamp: svTs,
              actorUid: "admin_t7",
              actorRole: "ADMIN",
              reason: badReject,
            },
          },
        })
      ).status,
      401,
    );
  }
  assert.equal(
    (
      await req(`/Orders/${orderReject}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "REJECTED",
          "statusHistory/evt_rejected": {
            eventId: "evt_rejected",
            status: "REJECTED",
            fromStatus: "PENDING",
            timestamp: svTs,
            actorUid: "admin_t7",
            actorRole: "ADMIN",
            reason: "Quán quá tải",
          },
        },
      })
    ).status,
    200,
  );

  // 3b. P1-01: 19, 20, and 21-line orders — items are 100% immutable for both Customer & Admin
  for (const [idx, count] of [19, 20, 21].entries()) {
    const longId = `eeeeeeee-000${idx}-4000-8000-0000000000${count}`;
    assert.equal(
      (
        await req(`/Orders/${longId}`, "PUT", {
          token: custAJwt,
          body: makeOrderWithSv(longId, "cust_t7_a", count),
        })
      ).status,
      200,
    );
    const lastKey = `item_${count - 1}`;
    assert.equal(
      (
        await req(`/Orders/${longId}`, "PATCH", {
          token: custAJwt,
          body: {
            status: "CANCELLED",
            [`items/${lastKey}`]: null,
            "statusHistory/evt_cancelled": {
              eventId: "evt_cancelled",
              status: "CANCELLED",
              fromStatus: "PENDING",
              timestamp: svTs,
              actorUid: "cust_t7_a",
              actorRole: "CUSTOMER",
              reason: "Thử xóa dòng cuối",
            },
          },
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req(`/Orders/${longId}/items/${lastKey}`, "DELETE", {
          token: adminJwt,
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req(`/Orders/${longId}`, "PATCH", {
          token: adminJwt,
          body: {
            status: "CONFIRMED",
            [`items/item_${count}`]: makeOrderWithSv(longId, "cust_t7_a", 1)
              .items.item_0,
            "statusHistory/evt_confirmed": {
              eventId: "evt_confirmed",
              status: "CONFIRMED",
              fromStatus: "PENDING",
              timestamp: svTs,
              actorUid: "admin_t7",
              actorRole: "ADMIN",
              reason: "",
            },
          },
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req(`/Orders/${longId}`, "PATCH", {
          token: custAJwt,
          body: {
            status: "CANCELLED",
            "statusHistory/evt_cancelled": {
              eventId: "evt_cancelled",
              status: "CANCELLED",
              fromStatus: "PENDING",
              timestamp: svTs,
              actorUid: "cust_t7_a",
              actorRole: "CUSTOMER",
              reason: "Hủy đơn hợp lệ",
            },
          },
        })
      ).status,
      200,
    );
    const afterLong = await req(`/Orders/${longId}`, "GET", {
      token: custAJwt,
    });
    assert.equal(Object.keys(afterLong.data.items).length, count);
    assert.equal(afterLong.data.totalAmount, count * 89000);
  }

  // 3c. TC11: 10x concurrent race between Customer CANCELLED and Admin CONFIRMED -> exactly 1 wins
  for (let r = 0; r < 10; r++) {
    const raceId = `ffffffff-000${r}-4000-8000-00000000000${r}`;
    assert.equal(
      (
        await req(`/Orders/${raceId}`, "PUT", {
          token: custAJwt,
          body: makeOrderWithSv(raceId, "cust_t7_a", 1),
        })
      ).status,
      200,
    );
    const [adminRes, custRes] = await Promise.all([
      req(`/Orders/${raceId}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "CONFIRMED",
          "statusHistory/evt_confirmed": {
            eventId: "evt_confirmed",
            status: "CONFIRMED",
            fromStatus: "PENDING",
            timestamp: svTs,
            actorUid: "admin_t7",
            actorRole: "ADMIN",
            reason: "",
          },
        },
      }),
      req(`/Orders/${raceId}`, "PATCH", {
        token: custAJwt,
        body: {
          status: "CANCELLED",
          "statusHistory/evt_cancelled": {
            eventId: "evt_cancelled",
            status: "CANCELLED",
            fromStatus: "PENDING",
            timestamp: svTs,
            actorUid: "cust_t7_a",
            actorRole: "CUSTOMER",
            reason: "Đổi ý kịp lúc",
          },
        },
      }),
    ]);
    const codes = [adminRes.status, custRes.status].sort((a, b) => a - b);
    assert.deepEqual(codes, [200, 401]);
  }

  // 3b. Task 7.3 P3-01: Exact 31-codepoint blank/control/Unicode whitespace table rejected across
  // CANCELLED, REJECTED, and DELIVERY_FAILED, while valid Vietnamese multiline & 300-char succeed
  const sharedBlankCodePoints = [
    0x0009, 0x000a, 0x000b, 0x000c, 0x000d, 0x001c, 0x001d, 0x001e, 0x001f,
    0x0020, 0x0085, 0x00a0, 0x1680, 0x2000, 0x2001, 0x2002, 0x2003, 0x2004,
    0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200a, 0x200b, 0x2028, 0x2029,
    0x202f, 0x205f, 0x3000, 0xfeff,
  ];
  const orderReasonCancel = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbb01";
  const orderReasonReject = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbb02";
  const orderReasonFail = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbb03";
  assert.equal(
    (
      await req(`/Orders/${orderReasonCancel}`, "PUT", {
        token: custAJwt,
        body: makeOrderWithSv(orderReasonCancel, "cust_t7_a"),
      })
    ).status,
    200,
  );
  assert.equal(
    (
      await req(`/Orders/${orderReasonReject}`, "PUT", {
        token: custAJwt,
        body: makeOrderWithSv(orderReasonReject, "cust_t7_a"),
      })
    ).status,
    200,
  );
  assert.equal(
    (
      await req(`/Orders/${orderReasonFail}`, "PUT", {
        token: custAJwt,
        body: makeOrderWithSv(orderReasonFail, "cust_t7_a"),
      })
    ).status,
    200,
  );
  // Advance orderReasonFail to DELIVERING
  for (const [fromSt, toSt] of [
    ["PENDING", "CONFIRMED"],
    ["CONFIRMED", "PREPARING"],
    ["PREPARING", "DELIVERING"],
  ]) {
    assert.equal(
      (
        await req(`/Orders/${orderReasonFail}`, "PATCH", {
          token: adminJwt,
          body: {
            status: toSt,
            [`statusHistory/evt_${toSt.toLowerCase()}`]: {
              eventId: `evt_${toSt.toLowerCase()}`,
              status: toSt,
              fromStatus: fromSt,
              timestamp: svTs,
              actorUid: "admin_t7",
              actorRole: "ADMIN",
              reason: "",
            },
          },
        })
      ).status,
      200,
    );
  }
  for (const cp of sharedBlankCodePoints) {
    const ch = String.fromCodePoint(cp);
    assert.equal(
      (
        await req(`/Orders/${orderReasonCancel}`, "PATCH", {
          token: custAJwt,
          body: {
            status: "CANCELLED",
            "statusHistory/evt_cancelled": {
              eventId: "evt_cancelled",
              status: "CANCELLED",
              fromStatus: "PENDING",
              timestamp: svTs,
              actorUid: "cust_t7_a",
              actorRole: "CUSTOMER",
              reason: ch,
            },
          },
        })
      ).status,
      401,
      `CANCELLED must reject U+${cp.toString(16)}`,
    );
    assert.equal(
      (
        await req(`/Orders/${orderReasonReject}`, "PATCH", {
          token: adminJwt,
          body: {
            status: "REJECTED",
            "statusHistory/evt_rejected": {
              eventId: "evt_rejected",
              status: "REJECTED",
              fromStatus: "PENDING",
              timestamp: svTs,
              actorUid: "admin_t7",
              actorRole: "ADMIN",
              reason: ch,
            },
          },
        })
      ).status,
      401,
      `REJECTED must reject U+${cp.toString(16)}`,
    );
    assert.equal(
      (
        await req(`/Orders/${orderReasonFail}`, "PATCH", {
          token: adminJwt,
          body: {
            status: "DELIVERY_FAILED",
            "statusHistory/evt_delivery_failed": {
              eventId: "evt_delivery_failed",
              status: "DELIVERY_FAILED",
              fromStatus: "DELIVERING",
              timestamp: svTs,
              actorUid: "admin_t7",
              actorRole: "ADMIN",
              reason: ch,
            },
          },
        })
      ).status,
      401,
      `DELIVERY_FAILED must reject U+${cp.toString(16)}`,
    );
  }
  // 301-char rejected, multiline Vietnamese & exact 300-char accepted
  assert.equal(
    (
      await req(`/Orders/${orderReasonCancel}`, "PATCH", {
        token: custAJwt,
        body: {
          status: "CANCELLED",
          "statusHistory/evt_cancelled": {
            eventId: "evt_cancelled",
            status: "CANCELLED",
            fromStatus: "PENDING",
            timestamp: svTs,
            actorUid: "cust_t7_a",
            actorRole: "CUSTOMER",
            reason: "a".repeat(301),
          },
        },
      })
    ).status,
    401,
  );
  assert.equal(
    (
      await req(`/Orders/${orderReasonCancel}`, "PATCH", {
        token: custAJwt,
        body: {
          status: "CANCELLED",
          "statusHistory/evt_cancelled": {
            eventId: "evt_cancelled",
            status: "CANCELLED",
            fromStatus: "PENDING",
            timestamp: svTs,
            actorUid: "cust_t7_a",
            actorRole: "CUSTOMER",
            reason: "Khách bận đột xuất\nHẹn đặt lại vào buổi tối",
          },
        },
      })
    ).status,
    200,
  );
  assert.equal(
    (
      await req(`/Orders/${orderReasonReject}`, "PATCH", {
        token: adminJwt,
        body: {
          status: "REJECTED",
          "statusHistory/evt_rejected": {
            eventId: "evt_rejected",
            status: "REJECTED",
            fromStatus: "PENDING",
            timestamp: svTs,
            actorUid: "admin_t7",
            actorRole: "ADMIN",
            reason: "ă".repeat(300),
          },
        },
      })
    ).status,
    200,
  );

  // 4. NotificationReads/{uid}/{orderId}/{eventId}: strict owner-only read/write, leaf must be boolean true
  assert.equal(
    (
      await req(
        `/NotificationReads/cust_t7_a/${orderHappy}/evt_confirmed`,
        "PUT",
        { token: custAJwt, body: true },
      )
    ).status,
    200,
  );
  assert.equal(
    (
      await req(
        `/NotificationReads/cust_t7_a/${orderHappy}/evt_confirmed`,
        "GET",
        { token: custAJwt },
      )
    ).data,
    true,
  );
  assert.equal(
    (
      await req(
        `/NotificationReads/cust_t7_a/${orderHappy}/evt_confirmed`,
        "PUT",
        { token: custAJwt, body: "yes" },
      )
    ).status,
    401,
  );
  assert.equal(
    (
      await req(
        `/NotificationReads/cust_t7_a/${orderHappy}/evt_confirmed`,
        "GET",
        { token: custBJwt },
      )
    ).status,
    401,
  );
  assert.equal(
    (
      await req(
        `/NotificationReads/cust_t7_a/${orderHappy}/evt_confirmed`,
        "PUT",
        { token: custBJwt, body: true },
      )
    ).status,
    401,
  );
  assert.equal(
    (
      await req(
        `/NotificationReads/cust_t7_a/${orderHappy}/evt_confirmed`,
        "GET",
      )
    ).status,
    401,
  );

  // Cleanup
  await adminRequest(RULES_TEST_NAMESPACE, "/Orders", "DELETE");
  await adminRequest(RULES_TEST_NAMESPACE, "/NotificationReads", "DELETE");
  await adminRequest(RULES_TEST_NAMESPACE, "/Roles/admin_t7", "DELETE");
  await adminRequest(RULES_TEST_NAMESPACE, "/Roles/cust_t7_a", "DELETE");
  await adminRequest(RULES_TEST_NAMESPACE, "/Roles/cust_t7_b", "DELETE");
});

test("TASK-8: Category, Foods, and StoreSettings .validate rules enforce schema, FK integrity, immutable createdAt, safe imagePath, and HH:mm hours", async () => {
  await ensureEmulatorAvailable();
  await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: RULES_TEST_NAMESPACE,
  });

  await adminRequest(RULES_TEST_NAMESPACE, "/Roles/admin_t8", "PUT", "ADMIN");
  await adminRequest(RULES_TEST_NAMESPACE, "/Roles/cust_t8", "PUT", "CUSTOMER");

  const adminJwt = makeEmulatorJwt("admin_t8");
  const custJwt = makeEmulatorJwt("cust_t8");

  const req = async (nodePath, method = "GET", { token = null, body } = {}) => {
    const authParam = token ? `&auth=${encodeURIComponent(token)}` : "";
    const opts = { method, redirect: "manual" };
    if (body !== undefined) {
      opts.headers = { "Content-Type": "application/json" };
      opts.body = JSON.stringify(body);
    }
    const res = await fetch(
      `${TEST_EMULATOR_URL}${nodePath}.json?${nsQuery}${authParam}`,
      opts,
    );
    return { status: res.status, data: await res.json().catch(() => null) };
  };

  try {
    // 1. Valid Admin Category create & update
    assert.equal(
      (
        await req("/Category/cat_t8_ok", "PUT", {
          token: adminJwt,
          body: {
            id: "cat_t8_ok",
            name: "Đồ Nướng",
            imagePath: "file:///android_asset/category/cat_001_pizza.png",
          },
        })
      ).status,
      200,
    );

    // Invalid Category: mismatched id, empty name, insecure http:// imagePath, extra unknown field
    assert.equal(
      (
        await req("/Category/cat_t8_bad1", "PUT", {
          token: adminJwt,
          body: {
            id: "wrong_id",
            name: "Bad",
            imagePath: "https://cdn.example.com/a.png",
          },
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/Category/cat_t8_bad2", "PUT", {
          token: adminJwt,
          body: {
            id: "cat_t8_bad2",
            name: "Bad",
            imagePath: "http://cdn.example.com/a.png",
          },
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/Category/cat_t8_bad3", "PUT", {
          token: adminJwt,
          body: {
            id: "cat_t8_bad3",
            name: "Bad",
            imagePath: "https://cdn.example.com/a.png",
            unexpected: true,
          },
        })
      ).status,
      401,
    );

    // Customer & Guest cannot write Category/Foods/StoreSettings
    assert.equal(
      (
        await req("/Category/cat_t8_ok/name", "PUT", {
          token: custJwt,
          body: "Hacked",
        })
      ).status,
      401,
    );

    // 2. Valid Admin Food create with ServerValue.TIMESTAMP
    const svTs = { ".sv": "timestamp" };
    assert.equal(
      (
        await req("/Foods/food_t8_ok", "PUT", {
          token: adminJwt,
          body: {
            id: "food_t8_ok",
            categoryId: "cat_t8_ok",
            name: "Sườn Nướng Mật Ong",
            description: "Nướng than hoa thơm lừng",
            priceVnd: 95000,
            imagePath: "file:///android_asset/food/food_001.jpg",
            preparationTimeMinutes: 20,
            calories: 650,
            rating: 4.9,
            isFeatured: true,
            isAvailable: true,
            isActive: true,
            createdAt: svTs,
            updatedAt: svTs,
          },
        })
      ).status,
      200,
    );

    const createdFood = (await req("/Foods/food_t8_ok", "GET")).data;
    assert.ok(
      typeof createdFood.createdAt === "number" && createdFood.createdAt > 0,
    );

    // Invalid Food: non-existent categoryId FK -> 401
    assert.equal(
      (
        await req("/Foods/food_t8_bad_fk", "PUT", {
          token: adminJwt,
          body: {
            id: "food_t8_bad_fk",
            categoryId: "cat_does_not_exist",
            name: "Món Lỗi FK",
            description: "Mô tả",
            priceVnd: 50000,
            imagePath: "https://cdn.example.com/a.jpg",
            preparationTimeMinutes: 10,
            isFeatured: false,
            isAvailable: true,
            isActive: true,
            createdAt: svTs,
            updatedAt: svTs,
          },
        })
      ).status,
      401,
    );

    // Invalid Food: fractional or zero priceVnd -> 401
    assert.equal(
      (
        await req("/Foods/food_t8_ok/priceVnd", "PUT", {
          token: adminJwt,
          body: 50000.5,
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/Foods/food_t8_ok/priceVnd", "PUT", {
          token: adminJwt,
          body: 0,
        })
      ).status,
      401,
    );

    // Invalid Food: mutating createdAt on existing food -> 401
    assert.equal(
      (
        await req("/Foods/food_t8_ok/createdAt", "PUT", {
          token: adminJwt,
          body: createdFood.createdAt - 1000,
        })
      ).status,
      401,
    );

    // Invalid Food: path traversal in imagePath -> 401
    assert.equal(
      (
        await req("/Foods/food_t8_ok/imagePath", "PUT", {
          token: adminJwt,
          body: "file:///android_asset/food/../secret.jpg",
        })
      ).status,
      401,
    );

    // 3. StoreSettings valid & invalid payloads
    assert.equal(
      (
        await req("/StoreSettings", "PATCH", {
          token: adminJwt,
          body: {
            storeName: "Bếp Nhà LoveFood T8",
            address: "123 Lê Lợi, Q1",
            phone: "0901234567",
            openingTime: "07:30",
            closingTime: "22:30",
            timezone: "Asia/Ho_Chi_Minh",
            isAcceptingOrders: false,
            shippingFeeVnd: 20000,
            freeShippingThresholdVnd: 200000,
            minimumOrderVnd: 40000,
            estimatedPreparationMinutes: 25,
            updatedAt: svTs,
          },
        })
      ).status,
      200,
    );

    // Invalid StoreSettings: bad HH:mm, negative shippingFeeVnd, unknown field -> 401
    assert.equal(
      (
        await req("/StoreSettings/openingTime", "PUT", {
          token: adminJwt,
          body: "25:99",
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/StoreSettings/shippingFeeVnd", "PUT", {
          token: adminJwt,
          body: -1000,
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/StoreSettings/rogueField", "PUT", {
          token: adminJwt,
          body: "nope",
        })
      ).status,
      401,
    );
  } finally {
    await adminRequest(RULES_TEST_NAMESPACE, "/Foods/food_t8_ok", "DELETE");
    await adminRequest(RULES_TEST_NAMESPACE, "/Category/cat_t8_ok", "DELETE");
    await adminRequest(RULES_TEST_NAMESPACE, "/Roles/admin_t8", "DELETE");
    await adminRequest(RULES_TEST_NAMESPACE, "/Roles/cust_t8", "DELETE");
  }
});

test("TASK-8.1 (P2-01, P2-03, P3-01): Block physical deletion, enforce validation parity, and enforce server-side checkout guards", async () => {
  await ensureEmulatorAvailable();
  await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: RULES_TEST_NAMESPACE,
  });

  const adminUid = "admin_t81";
  const custUid = "cust_t81";
  await adminRequest(
    RULES_TEST_NAMESPACE,
    `/Roles/${adminUid}`,
    "PUT",
    "ADMIN",
  );
  await adminRequest(
    RULES_TEST_NAMESPACE,
    `/Roles/${custUid}`,
    "PUT",
    "CUSTOMER",
  );

  const adminJwt = makeEmulatorJwt(adminUid);
  const custJwt = makeEmulatorJwt(custUid);
  const svTs = { ".sv": "timestamp" };

  const req = async (nodePath, method = "GET", { token = null, body } = {}) => {
    const authParam = token ? `&auth=${encodeURIComponent(token)}` : "";
    const opts = { method, redirect: "manual" };
    if (body !== undefined) {
      opts.headers = { "Content-Type": "application/json" };
      opts.body = JSON.stringify(body);
    }
    const res = await fetch(
      `${TEST_EMULATOR_URL}${nodePath}.json?${nsQuery}${authParam}`,
      opts,
    );
    const text = await res.text();
    let data = null;
    try {
      data = JSON.parse(text);
    } catch {
      data = text;
    }
    return { status: res.status, data };
  };

  try {
    // --- P2-03: Block ALL physical deletion by ADMIN (DELETE, PUT null, PATCH null, parent overwrite) ---
    assert.equal(
      (await req("/Category/cat_001", "DELETE", { token: adminJwt })).status,
      401,
    );
    assert.equal(
      (await req("/Category/cat_001", "PUT", { token: adminJwt, body: null }))
        .status,
      401,
    );
    assert.equal(
      (await req("/Category", "DELETE", { token: adminJwt })).status,
      401,
    );
    assert.equal(
      (await req("/Category", "PUT", { token: adminJwt, body: {} })).status,
      401,
    );
    assert.equal(
      (
        await req("/Category", "PATCH", {
          token: adminJwt,
          body: { cat_001: null },
        })
      ).status,
      401,
    );

    assert.equal(
      (await req("/Foods/food_001", "DELETE", { token: adminJwt })).status,
      401,
    );
    assert.equal(
      (await req("/Foods/food_001", "PUT", { token: adminJwt, body: null }))
        .status,
      401,
    );
    assert.equal(
      (await req("/Foods", "DELETE", { token: adminJwt })).status,
      401,
    );
    assert.equal(
      (await req("/Foods", "PUT", { token: adminJwt, body: {} })).status,
      401,
    );
    assert.equal(
      (
        await req("/Foods", "PATCH", {
          token: adminJwt,
          body: { food_001: null },
        })
      ).status,
      401,
    );

    assert.equal(
      (await req("/StoreSettings", "DELETE", { token: adminJwt })).status,
      401,
    );
    assert.equal(
      (await req("/StoreSettings", "PUT", { token: adminJwt, body: null }))
        .status,
      401,
    );

    // Multi-location root PATCH trying to delete linked category or food -> 401
    assert.equal(
      (
        await req("/", "PATCH", {
          token: adminJwt,
          body: { "Category/cat_001": null, "Foods/food_001/name": "Tampered" },
        })
      ).status,
      401,
    );

    // Verify all records still exist intact after deletion attempts
    assert.equal((await req("/Category/cat_001/id", "GET")).data, "cat_001");
    assert.equal(
      (await req("/Foods/food_001/categoryId", "GET")).data,
      "cat_001",
    );
    assert.equal(
      (await req("/StoreSettings/isAcceptingOrders", "GET")).data,
      true,
    );

    // --- P3-01: Validation parity (imagePath, opening==closing, phone, timezone) ---
    for (const badImg of [
      "https://",
      "https:///only-path.png",
      "https://user:pass@example.com/a.jpg",
      "https://example.com/has space.jpg",
      "file:///android_asset/",
      "file:///android_asset/food/",
      "file:///android_asset/food/../secret.png",
      "file:///android_asset/food/./a.png",
      "file:///android_asset/food/a.png?v=1",
      "http://example.com/insecure.jpg",
    ]) {
      assert.equal(
        (
          await req("/Foods/food_001/imagePath", "PUT", {
            token: adminJwt,
            body: badImg,
          })
        ).status,
        401,
        `Expected 401 for bad food imagePath: ${badImg}`,
      );
      assert.equal(
        (
          await req("/Category/cat_001/imagePath", "PUT", {
            token: adminJwt,
            body: badImg,
          })
        ).status,
        401,
        `Expected 401 for bad category imagePath: ${badImg}`,
      );
    }
    assert.equal(
      (
        await req("/Foods/food_001/imagePath", "PUT", {
          token: adminJwt,
          body: "https://cdn.example.com:8443/menu/pizza-1.jpg",
        })
      ).status,
      200,
    );

    // openingTime === closingTime -> 401
    assert.equal(
      (
        await req("/StoreSettings/closingTime", "PUT", {
          token: adminJwt,
          body: "08:00",
        })
      ).status,
      401,
    );
    // Phone with only dashes/spaces or too few digits -> 401
    assert.equal(
      (
        await req("/StoreSettings/phone", "PUT", {
          token: adminJwt,
          body: "--------",
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/StoreSettings/phone", "PUT", {
          token: adminJwt,
          body: "12345",
        })
      ).status,
      401,
    );
    // Blank or invalid timezone -> 401
    assert.equal(
      (
        await req("/StoreSettings/timezone", "PUT", {
          token: adminJwt,
          body: "   ",
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/StoreSettings/timezone", "PUT", {
          token: adminJwt,
          body: "Asia/Ho Chi Minh",
        })
      ).status,
      401,
    );

    // --- P2-01: Server-side Order creation guards ---
    const makeOrderPayload = (
      orderId,
      { unitPrice = 89000, qty = 1, shippingFee = 15000 } = {},
    ) => {
      const subtotal = unitPrice * qty;
      return {
        orderId,
        userId: custUid,
        paymentMethod: "COD",
        paymentStatus: "UNPAID",
        status: "PENDING",
        subtotal,
        shippingFee,
        totalAmount: subtotal + shippingFee,
        note: "Test P2-01",
        createdAt: svTs,
        deliveryAddress: {
          addressId: "addr_1",
          recipientName: "Khách T81",
          phone: "0901234567",
          addressLine: "123 Lê Lợi, Q1",
          note: "",
        },
        items: {
          item_0: {
            foodId: "food_001",
            foodName: "Pizza Margherita",
            imagePath: "file:///android_asset/food/margherita.jpg",
            unitPriceVnd: unitPrice,
            quantity: qty,
            note: "",
            lineTotalVnd: subtotal,
          },
        },
        statusHistory: {
          evt_created: {
            eventId: "evt_created",
            status: "PENDING",
            timestamp: svTs,
            actorUid: custUid,
            actorRole: "CUSTOMER",
            reason: "",
          },
        },
      };
    };

    // 1. Store paused -> creating order MUST be rejected (401)
    assert.equal(
      (
        await req("/StoreSettings/isAcceptingOrders", "PUT", {
          token: adminJwt,
          body: false,
        })
      ).status,
      200,
    );
    const pausedOrderId = "11111111-8100-4111-8111-111111111111";
    assert.equal(
      (
        await req(`/Orders/${pausedOrderId}`, "PUT", {
          token: custJwt,
          body: makeOrderPayload(pausedOrderId),
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/StoreSettings/isAcceptingOrders", "PUT", {
          token: adminJwt,
          body: true,
        })
      ).status,
      200,
    );

    // 2. Wrong shipping fee (0 when subtotal 89000 < 150000) -> 401
    const badShipOrderId = "22222222-8100-4111-8111-222222222222";
    assert.equal(
      (
        await req(`/Orders/${badShipOrderId}`, "PUT", {
          token: custJwt,
          body: makeOrderPayload(badShipOrderId, { shippingFee: 0 }),
        })
      ).status,
      401,
    );

    // 3. Hidden food (isActive=false) -> 401
    assert.equal(
      (
        await req("/Foods/food_001/isActive", "PUT", {
          token: adminJwt,
          body: false,
        })
      ).status,
      200,
    );
    const hiddenFoodOrderId = "33333333-8100-4111-8111-333333333333";
    assert.equal(
      (
        await req(`/Orders/${hiddenFoodOrderId}`, "PUT", {
          token: custJwt,
          body: makeOrderPayload(hiddenFoodOrderId),
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/Foods/food_001/isActive", "PUT", {
          token: adminJwt,
          body: true,
        })
      ).status,
      200,
    );

    // 4. Below minimum order (minimumOrderVnd raised to 100000 > 89000) -> 401
    assert.equal(
      (
        await req("/StoreSettings/minimumOrderVnd", "PUT", {
          token: adminJwt,
          body: 100000,
        })
      ).status,
      200,
    );
    const belowMinOrderId = "44444444-8100-4111-8111-444444444444";
    assert.equal(
      (
        await req(`/Orders/${belowMinOrderId}`, "PUT", {
          token: custJwt,
          body: makeOrderPayload(belowMinOrderId),
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/StoreSettings/minimumOrderVnd", "PUT", {
          token: adminJwt,
          body: 30000,
        })
      ).status,
      200,
    );

    // 5. Out-of-stock food -> 401
    assert.equal(
      (
        await req("/Foods/food_001/isAvailable", "PUT", {
          token: adminJwt,
          body: false,
        })
      ).status,
      200,
    );
    const oosOrderId = "55555555-8100-4111-8111-555555555555";
    assert.equal(
      (
        await req(`/Orders/${oosOrderId}`, "PUT", {
          token: custJwt,
          body: makeOrderPayload(oosOrderId),
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/Foods/food_001/isAvailable", "PUT", {
          token: adminJwt,
          body: true,
        })
      ).status,
      200,
    );

    // 6. Valid order succeeds (200), and subsequent price/pause changes do NOT break existing order transition
    const validOrderId = "66666666-8100-4111-8111-666666666666";
    assert.equal(
      (
        await req(`/Orders/${validOrderId}`, "PUT", {
          token: custJwt,
          body: makeOrderPayload(validOrderId),
        })
      ).status,
      200,
    );
    assert.equal(
      (
        await req("/StoreSettings/isAcceptingOrders", "PUT", {
          token: adminJwt,
          body: false,
        })
      ).status,
      200,
    );
    assert.equal(
      (
        await req("/Foods/food_001/priceVnd", "PUT", {
          token: adminJwt,
          body: 99000,
        })
      ).status,
      200,
    );
    assert.equal(
      (
        await req(`/Orders/${validOrderId}`, "PATCH", {
          token: adminJwt,
          body: {
            status: "CONFIRMED",
            "statusHistory/evt_confirmed": {
              eventId: "evt_confirmed",
              fromStatus: "PENDING",
              status: "CONFIRMED",
              timestamp: svTs,
              actorUid: adminUid,
              actorRole: "ADMIN",
            },
          },
        })
      ).status,
      200,
    );
  } finally {
    await adminRequest(
      RULES_TEST_NAMESPACE,
      "/Orders/66666666-8100-4111-8111-666666666666",
      "DELETE",
    );
    await adminRequest(RULES_TEST_NAMESPACE, `/Roles/${adminUid}`, "DELETE");
    await adminRequest(RULES_TEST_NAMESPACE, `/Roles/${custUid}`, "DELETE");
  }
});

test("Task 9 (FAV-01..FAV-12): Favorites owner-only isolation, ServerValue.TIMESTAMP, hidden food guard, delete after hide, and PublicStats/BestSelling rules", async () => {
  await ensureEmulatorAvailable();
  await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: RULES_TEST_NAMESPACE,
  });

  const adminUid = "t9_admin_fav";
  const custAUid = "t9_cust_fav_a";
  const custBUid = "t9_cust_fav_b";
  await adminRequest(
    RULES_TEST_NAMESPACE,
    `/Roles/${adminUid}`,
    "PUT",
    "ADMIN",
  );
  await adminRequest(
    RULES_TEST_NAMESPACE,
    `/Roles/${custAUid}`,
    "PUT",
    "CUSTOMER",
  );
  await adminRequest(
    RULES_TEST_NAMESPACE,
    `/Roles/${custBUid}`,
    "PUT",
    "CUSTOMER",
  );

  const adminJwt = makeEmulatorJwt(adminUid, "t9-admin@example.com");
  const custAJwt = makeEmulatorJwt(custAUid, "t9-a@example.com");
  const custBJwt = makeEmulatorJwt(custBUid, "t9-b@example.com");
  const svTs = { ".sv": "timestamp" };

  const req = async (
    nodePath,
    method,
    { token = null, body = undefined } = {},
  ) => {
    const authPart = token ? `&auth=${encodeURIComponent(token)}` : "";
    const res = await fetch(
      `${TEST_EMULATOR_URL}${nodePath}.json?${nsQuery}${authPart}`,
      {
        method,
        headers:
          body !== undefined
            ? { "Content-Type": "application/json; charset=utf-8" }
            : undefined,
        body: body !== undefined ? JSON.stringify(body) : undefined,
      },
    );
    const text = await res.text();
    let data = null;
    try {
      data = JSON.parse(text);
    } catch {
      data = text;
    }
    return { status: res.status, data };
  };

  try {
    // 1. Guest denied read/write on Favorites root and child
    assert.equal((await req("/Favorites", "GET")).status, 401);
    assert.equal((await req(`/Favorites/${custAUid}`, "GET")).status, 401);
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_001`, "PUT", {
          body: { foodId: "food_001", createdAt: svTs },
        })
      ).status,
      401,
    );

    // 2. Customer A can add active food with ServerValue.TIMESTAMP
    const addRes = await req(`/Favorites/${custAUid}/food_001`, "PUT", {
      token: custAJwt,
      body: { foodId: "food_001", createdAt: svTs },
    });
    assert.equal(addRes.status, 200);
    const savedFav = (
      await req(`/Favorites/${custAUid}/food_001`, "GET", { token: custAJwt })
    ).data;
    assert.equal(savedFav.foodId, "food_001");
    assert.equal(typeof savedFav.createdAt, "number");

    // 3. Idempotent re-write preserving exact createdAt succeeds
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_001`, "PUT", {
          token: custAJwt,
          body: { foodId: "food_001", createdAt: savedFav.createdAt },
        })
      ).status,
      200,
    );

    // 4. Overwriting existing createdAt fails (immutable)
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_001`, "PUT", {
          token: custAJwt,
          body: { foodId: "food_001", createdAt: savedFav.createdAt - 1000 },
        })
      ).status,
      401,
    );

    // 5. Spoofed client timestamp on create fails
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_002`, "PUT", {
          token: custAJwt,
          body: { foodId: "food_002", createdAt: 1700000000000 },
        })
      ).status,
      401,
    );

    // 6. Extra field or mismatched foodId rejected
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_002`, "PUT", {
          token: custAJwt,
          body: { foodId: "food_002", createdAt: svTs, extra: true },
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_002`, "PUT", {
          token: custAJwt,
          body: { foodId: "food_003", createdAt: svTs },
        })
      ).status,
      401,
    );

    // 7. Non-existent or hidden (isActive=false) food cannot be added to Favorites
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_does_not_exist`, "PUT", {
          token: custAJwt,
          body: { foodId: "food_does_not_exist", createdAt: svTs },
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/Foods/food_002/isActive", "PUT", {
          token: adminJwt,
          body: false,
        })
      ).status,
      200,
    );
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_002`, "PUT", {
          token: custAJwt,
          body: { foodId: "food_002", createdAt: svTs },
        })
      ).status,
      401,
    );

    // 8. Customer B and Admin cannot read/write/delete Customer A's Favorites
    assert.equal(
      (await req(`/Favorites/${custAUid}`, "GET", { token: custBJwt })).status,
      401,
    );
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_003`, "PUT", {
          token: custBJwt,
          body: { foodId: "food_003", createdAt: svTs },
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_001`, "DELETE", {
          token: custBJwt,
        })
      ).status,
      401,
    );
    assert.equal(
      (await req(`/Favorites/${custAUid}`, "GET", { token: adminJwt })).status,
      401,
    );
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_001`, "DELETE", {
          token: adminJwt,
        })
      ).status,
      401,
    );

    // 8b. Task 9.1 P3-01: Favorites/$uid/.validate requires object children — reject scalar writes
    for (const scalarValue of ["invalid list", 123, true]) {
      assert.equal(
        (
          await req(`/Favorites/${custAUid}`, "PUT", {
            token: custAJwt,
            body: scalarValue,
          })
        ).status,
        401,
      );
    }
    // Invalid child scalar under Favorites/$uid via PATCH rejected
    assert.equal(
      (
        await req(`/Favorites/${custAUid}`, "PATCH", {
          token: custAJwt,
          body: { food_003: "not an object" },
        })
      ).status,
      401,
    );
    // Multi-location root PATCH attempting to overwrite Favorites/$uid with a scalar is rejected
    assert.equal(
      (
        await req("/", "PATCH", {
          token: custAJwt,
          body: { [`Favorites/${custAUid}`]: "corrupt scalar" },
        })
      ).status,
      401,
    );
    // Cross-account scalar or map write to Favorites/$uid is rejected
    assert.equal(
      (
        await req(`/Favorites/${custAUid}`, "PUT", {
          token: custBJwt,
          body: "hijack",
        })
      ).status,
      401,
    );
    // Readback confirms Favorites/$uid remained an intact object map
    const readbackA = await req(`/Favorites/${custAUid}`, "GET", {
      token: custAJwt,
    });
    assert.equal(readbackA.status, 200);
    assert.equal(typeof readbackA.data, "object");
    assert.equal(readbackA.data?.food_001?.foodId, "food_001");

    // 9. Owner CAN delete last remaining favorite even after Admin hides that food (isActive=false)
    assert.equal(
      (
        await req("/Foods/food_001/isActive", "PUT", {
          token: adminJwt,
          body: false,
        })
      ).status,
      200,
    );
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_001`, "DELETE", {
          token: custAJwt,
        })
      ).status,
      200,
    );
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_001`, "GET", {
          token: custAJwt,
        })
      ).data,
      null,
    );
    // Owner can also re-add a valid item and DELETE entire Favorites/$uid node
    assert.equal(
      (
        await req(`/Favorites/${custAUid}/food_003`, "PUT", {
          token: custAJwt,
          body: { foodId: "food_003", createdAt: svTs },
        })
      ).status,
      200,
    );
    assert.equal(
      (
        await req(`/Favorites/${custAUid}`, "DELETE", {
          token: custAJwt,
        })
      ).status,
      200,
    );
    assert.equal(
      (
        await req(`/Favorites/${custAUid}`, "GET", {
          token: custAJwt,
        })
      ).data,
      null,
    );

    // 10. PublicStats/BestSelling: Guest & Customer can read, only Admin can write valid {foodId: {soldCount}}
    assert.equal(
      (
        await req("/PublicStats/BestSelling", "PUT", {
          token: adminJwt,
          body: { food_003: { soldCount: 42 } },
        })
      ).status,
      200,
    );
    const guestStats = await req("/PublicStats/BestSelling", "GET");
    assert.equal(guestStats.status, 200);
    assert.deepEqual(guestStats.data, { food_003: { soldCount: 42 } });
    assert.equal(
      (
        await req("/PublicStats/BestSelling", "PUT", {
          token: custAJwt,
          body: { food_003: { soldCount: 999 } },
        })
      ).status,
      401,
    );
  } finally {
    await adminRequest(
      RULES_TEST_NAMESPACE,
      `/Favorites/${custAUid}`,
      "DELETE",
    );
    await adminRequest(
      RULES_TEST_NAMESPACE,
      `/Favorites/${custBUid}`,
      "DELETE",
    );
    await adminRequest(
      RULES_TEST_NAMESPACE,
      "/PublicStats/BestSelling",
      "DELETE",
    );
    await adminRequest(
      RULES_TEST_NAMESPACE,
      "/Foods/food_001/isActive",
      "PUT",
      true,
    );
    await adminRequest(
      RULES_TEST_NAMESPACE,
      "/Foods/food_002/isActive",
      "PUT",
      true,
    );
    await adminRequest(RULES_TEST_NAMESPACE, `/Roles/${adminUid}`, "DELETE");
    await adminRequest(RULES_TEST_NAMESPACE, `/Roles/${custAUid}`, "DELETE");
    await adminRequest(RULES_TEST_NAMESPACE, `/Roles/${custBUid}`, "DELETE");
  }
});

test("TASK10-RULES: PublicStats/BestSelling enforces strict {foodId: {soldCount: Int >= 1}}, blocks Guest/Customer/revoked Admin writes, blocks PII/malformed payloads, and allows Admin full replacement & empty clear", async () => {
  await ensureEmulatorAvailable();
  await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: RULES_TEST_NAMESPACE,
  });

  const adminUid = "task10_rules_admin";
  const custUid = "task10_rules_customer";
  const adminJwt = makeEmulatorJwt(adminUid);
  const custJwt = makeEmulatorJwt(custUid);

  const req = async (
    subPath,
    method = "GET",
    { token = null, body = undefined } = {},
  ) => {
    const authParam = token ? `&auth=${encodeURIComponent(token)}` : "";
    const url = `${TEST_EMULATOR_URL}${subPath}.json?${nsQuery}${authParam}`;
    const init = { method, headers: {} };
    if (body !== undefined) {
      init.headers["Content-Type"] = "application/json";
      init.body = JSON.stringify(body);
    }
    const res = await fetch(url, init);
    const text = await res.text();
    let data = null;
    try {
      data = JSON.parse(text);
    } catch {
      data = text;
    }
    return { status: res.status, data };
  };

  try {
    await adminRequest(
      RULES_TEST_NAMESPACE,
      `/Roles/${adminUid}`,
      "PUT",
      "ADMIN",
    );
    await adminRequest(
      RULES_TEST_NAMESPACE,
      `/Roles/${custUid}`,
      "PUT",
      "CUSTOMER",
    );

    // 1. Admin writes valid full BestSelling map
    assert.equal(
      (
        await req("/PublicStats/BestSelling", "PUT", {
          token: adminJwt,
          body: {
            food_001: { soldCount: 15 },
            food_002: { soldCount: 7 },
          },
        })
      ).status,
      200,
    );

    // 2. Guest and Customer can read PublicStats/BestSelling
    const guestRead = await req("/PublicStats/BestSelling", "GET");
    assert.equal(guestRead.status, 200);
    assert.deepEqual(guestRead.data, {
      food_001: { soldCount: 15 },
      food_002: { soldCount: 7 },
    });
    const custRead = await req("/PublicStats/BestSelling", "GET", {
      token: custJwt,
    });
    assert.equal(custRead.status, 200);
    assert.deepEqual(custRead.data, guestRead.data);

    // 3. Guest and Customer cannot write, patch, or delete PublicStats/BestSelling
    assert.equal(
      (
        await req("/PublicStats/BestSelling", "PUT", {
          body: { food_001: { soldCount: 99 } },
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/PublicStats/BestSelling", "PUT", {
          token: custJwt,
          body: { food_001: { soldCount: 99 } },
        })
      ).status,
      401,
    );
    assert.equal(
      (
        await req("/PublicStats/BestSelling", "DELETE", {
          token: custJwt,
        })
      ).status,
      401,
    );

    // 4. Admin cannot write invalid schemas (scalar root, direct number, 0, negative, float, string, missing soldCount, extra PII field)
    const invalidPayloads = [
      "scalar_string",
      42,
      { food_001: 10 },
      { food_001: { soldCount: 0 } },
      { food_001: { soldCount: -3 } },
      { food_001: { soldCount: 4.5 } },
      { food_001: { soldCount: "5" } },
      { food_001: { count: 5 } },
      { food_001: { soldCount: 5, userId: "leak_uid" } },
      { food_001: { soldCount: 5, phone: "0901234567" } },
      { food_001: { soldCount: 1000000001 } },
    ];
    for (const payload of invalidPayloads) {
      const res = await req("/PublicStats/BestSelling", "PUT", {
        token: adminJwt,
        body: payload,
      });
      assert.equal(
        res.status,
        401,
        `Expected 401 for malformed PublicStats/BestSelling payload: ${JSON.stringify(payload)}`,
      );
    }

    // Previous valid data must remain intact after all rejected writes
    assert.deepEqual((await req("/PublicStats/BestSelling", "GET")).data, {
      food_001: { soldCount: 15 },
      food_002: { soldCount: 7 },
    });

    // 5. Admin full replacement removes foods that dropped off the ranking
    assert.equal(
      (
        await req("/PublicStats/BestSelling", "PUT", {
          token: adminJwt,
          body: { food_004: { soldCount: 3 } },
        })
      ).status,
      200,
    );
    assert.deepEqual((await req("/PublicStats/BestSelling", "GET")).data, {
      food_004: { soldCount: 3 },
    });

    // 6. Admin can clear the table with DELETE (equivalent to setValue(null)) when server confirms empty eligible set
    assert.equal(
      (
        await req("/PublicStats/BestSelling", "DELETE", {
          token: adminJwt,
        })
      ).status,
      200,
    );
    assert.equal((await req("/PublicStats/BestSelling", "GET")).data, null);

    // 7. Revoking Admin role immediately blocks subsequent writes
    await adminRequest(
      RULES_TEST_NAMESPACE,
      `/Roles/${adminUid}`,
      "PUT",
      "CUSTOMER",
    );
    assert.equal(
      (
        await req("/PublicStats/BestSelling", "PUT", {
          token: adminJwt,
          body: { food_001: { soldCount: 1 } },
        })
      ).status,
      401,
    );
  } finally {
    await adminRequest(
      RULES_TEST_NAMESPACE,
      "/PublicStats/BestSelling",
      "DELETE",
    );
    await adminRequest(RULES_TEST_NAMESPACE, `/Roles/${adminUid}`, "DELETE");
    await adminRequest(RULES_TEST_NAMESPACE, `/Roles/${custUid}`, "DELETE");
  }
});

test("Task 10.5 ZaloPay Sandbox Rules: OrderRefunds read-only, SandboxPayments private, ZALOPAY order protected", async () => {
  const nsQuery = `ns=${encodeURIComponent(RULES_TEST_NAMESPACE)}`;
  const custA = "zlp_cust_a_rules";
  const custB = "zlp_cust_b_rules";
  const adminUid = "zlp_admin_rules";
  const oid = "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d";

  const custAJwt = makeEmulatorJwt(custA);
  const custBJwt = makeEmulatorJwt(custB);
  const adminJwt = makeEmulatorJwt(adminUid);

  const req = async (nodePath, method = "GET", { token = null, body } = {}) => {
    const authParam = token ? `&auth=${encodeURIComponent(token)}` : "";
    const res = await fetch(
      `${TEST_EMULATOR_URL}${nodePath}.json?${nsQuery}${authParam}`,
      {
        method,
        headers: body !== undefined ? { "Content-Type": "application/json" } : {},
        body: body !== undefined ? JSON.stringify(body) : undefined,
      },
    );
    let data = null;
    try {
      data = await res.json();
    } catch {
      /* ignore */
    }
    return { status: res.status, data };
  };

  await adminRequest(RULES_TEST_NAMESPACE, `/Roles/${custA}`, "PUT", "CUSTOMER");
  await adminRequest(RULES_TEST_NAMESPACE, `/Roles/${custB}`, "PUT", "CUSTOMER");
  await adminRequest(RULES_TEST_NAMESPACE, `/Roles/${adminUid}`, "PUT", "ADMIN");

  try {
    const now = Date.now();
    await adminRequest(RULES_TEST_NAMESPACE, `/Orders/${oid}`, "PUT", {
      orderId: oid,
      userId: custA,
      paymentMethod: "ZALOPAY",
      paymentStatus: "PAID",
      status: "REJECTED",
      subtotal: 89000,
      shippingFee: 15000,
      totalAmount: 104000,
      createdAt: now,
      paidAt: now,
      deliveryAddress: {
        recipientName: "Nguyen Van A",
        phone: "0901234567",
        addressLine: "123 Le Loi, Q1",
      },
      items: {
        item_0: {
          foodId: "food_001",
          foodName: "Pizza",
          imagePath: "file:///android_asset/food/margherita.jpg",
          unitPriceVnd: 89000,
          quantity: 1,
          lineTotalVnd: 89000,
        },
      },
      statusHistory: {
        evt_created: {
          eventId: "evt_created",
          status: "PENDING",
          timestamp: now,
          actorUid: custA,
          actorRole: "CUSTOMER",
        },
        evt_rejected: {
          eventId: "evt_rejected",
          status: "REJECTED",
          fromStatus: "PENDING",
          timestamp: now + 1000,
          actorUid: adminUid,
          actorRole: "ADMIN",
          reason: "Het mon",
        },
      },
    });
    await adminRequest(RULES_TEST_NAMESPACE, `/OrderRefunds/${oid}`, "PUT", {
      orderId: oid,
      status: "PROCESSING",
      amountVnd: 104000,
      mRefundId: "261230_2554_aabbccddeeff",
      refundId: "",
      returnCode: 3,
      subReturnCode: 0,
      message: "Processing",
      requestedByUid: adminUid,
      requestedAt: now + 2000,
      updatedAt: now + 2000,
    });
    await adminRequest(RULES_TEST_NAMESPACE, `/SandboxPayments/${oid}`, "PUT", {
      state: "PAID",
      tx: "261230_11112222333344445555666677778888",
    });

    // 1. OrderRefunds: owner & Admin can read; other customer & guest denied; ALL client writes denied
    assert.equal((await req(`/OrderRefunds/${oid}`, "GET", { token: custAJwt })).status, 200);
    assert.equal((await req(`/OrderRefunds/${oid}`, "GET", { token: adminJwt })).status, 200);
    assert.equal((await req(`/OrderRefunds/${oid}`, "GET", { token: custBJwt })).status, 401);
    assert.equal((await req(`/OrderRefunds/${oid}`, "GET")).status, 401);
    assert.equal((await req("/OrderRefunds", "GET", { token: adminJwt })).status, 401);
    assert.equal(
      (await req(`/OrderRefunds/${oid}`, "PUT", { token: custAJwt, body: { status: "REFUNDED" } })).status,
      401,
    );
    assert.equal(
      (await req(`/OrderRefunds/${oid}`, "PUT", { token: adminJwt, body: { status: "REFUNDED" } })).status,
      401,
    );

    // 2. SandboxPayments & SandboxLatePayments strictly private from all clients
    assert.equal((await req(`/SandboxPayments/${oid}`, "GET", { token: custAJwt })).status, 401);
    assert.equal((await req(`/SandboxPayments/${oid}`, "GET", { token: adminJwt })).status, 401);
    assert.equal(
      (await req(`/SandboxPayments/${oid}`, "PUT", { token: adminJwt, body: { state: "PAID" } })).status,
      401,
    );
    const lateOid = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeee9";
    await adminRequest(RULES_TEST_NAMESPACE, `/SandboxPayments/${lateOid}`, "PUT", {
      state: "CANCELLED",
      tx: "261231_99998888777766665555444433332222",
      reference: "900123456789",
      latePayment: {
        orderId: lateOid,
        status: "REFUND_REQUIRED",
        reference: "900123456789",
      },
    });
    await adminRequest(RULES_TEST_NAMESPACE, `/SandboxLatePayments/${lateOid}`, "PUT", {
      orderId: lateOid,
      status: "REFUND_REQUIRED",
      reference: "900123456789",
    });
    assert.equal((await req(`/SandboxLatePayments/${lateOid}`, "GET", { token: custAJwt })).status, 401);
    assert.equal((await req(`/SandboxLatePayments/${lateOid}`, "GET", { token: custBJwt })).status, 401);
    assert.equal((await req(`/SandboxLatePayments/${lateOid}`, "GET", { token: adminJwt })).status, 401);
    assert.equal((await req(`/SandboxLatePayments/${lateOid}`, "GET")).status, 401);
    assert.equal(
      (
        await req(`/SandboxLatePayments/${lateOid}`, "PUT", {
          token: adminJwt,
          body: { status: "REFUNDED" },
        })
      ).status,
      401,
    );
    // Customer cannot create a new COD order reusing an orderId flagged with latePayment
    assert.equal(
      (
        await req(`/Orders/${lateOid}`, "PUT", {
          token: custAJwt,
          body: {
            orderId: lateOid,
            userId: custA,
            paymentMethod: "COD",
            paymentStatus: "UNPAID",
            status: "PENDING",
            subtotal: 89000,
            shippingFee: 15000,
            totalAmount: 104000,
            createdAt: { ".sv": "timestamp" },
            deliveryAddress: {
              recipientName: "Customer A",
              phone: "0901234567",
              addressLine: "125 NTMK",
            },
            items: {
              item_0: {
                foodId: "food_001",
                foodName: "Pizza phô mai Margherita",
                imagePath: "file:///android_asset/food/margherita.jpg",
                unitPriceVnd: 89000,
                quantity: 1,
                lineTotalVnd: 89000,
              },
            },
            statusHistory: {
              evt_created: {
                eventId: "evt_created",
                status: "PENDING",
                timestamp: { ".sv": "timestamp" },
                actorUid: custA,
                actorRole: "CUSTOMER",
                reason: "",
              },
            },
          },
        })
      ).status,
      401,
    );
  } finally {
    await adminRequest(RULES_TEST_NAMESPACE, `/Orders/${oid}`, "DELETE");
    await adminRequest(RULES_TEST_NAMESPACE, `/OrderRefunds/${oid}`, "DELETE");
    await adminRequest(RULES_TEST_NAMESPACE, `/SandboxPayments/${oid}`, "DELETE");
    await adminRequest(
      RULES_TEST_NAMESPACE,
      `/SandboxPayments/aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeee9`,
      "DELETE",
    );
    await adminRequest(
      RULES_TEST_NAMESPACE,
      `/SandboxLatePayments/aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeee9`,
      "DELETE",
    );
    await adminRequest(RULES_TEST_NAMESPACE, `/Roles/${custA}`, "DELETE");
    await adminRequest(RULES_TEST_NAMESPACE, `/Roles/${custB}`, "DELETE");
    await adminRequest(RULES_TEST_NAMESPACE, `/Roles/${adminUid}`, "DELETE");
  }
});
