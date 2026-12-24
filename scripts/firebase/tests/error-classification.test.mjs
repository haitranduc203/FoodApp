import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import {
  AUTHORIZED_ADMIN_WRITE_EXPRESSIONS,
  ImportError,
  importSeedToEmulator,
} from "../import-seed-emulator.mjs";
import {
  adminRequest,
  ensureEmulatorAvailable,
  TEST_EMULATOR_URL,
  withTempDirAsync,
} from "./test-helpers.mjs";

const ERR_TEST_NAMESPACE = "demo-uilovefoodapp-test-errors-rtdb";
const VALID_ADMIN_EXPR = [...AUTHORIZED_ADMIN_WRITE_EXPRESSIONS][0];

test("ERR-01: Connection lost before PATCH (at Emulator probe) returns CONNECTION_ERROR with seedWriteState=not_attempted", async () => {
  const failingFetch = async () => {
    throw new TypeError("ECONNREFUSED simulated before PATCH");
  };
  await assert.rejects(
    () =>
      importSeedToEmulator({
        emulatorUrl: TEST_EMULATOR_URL,
        namespace: ERR_TEST_NAMESPACE,
        fetchImpl: failingFetch,
      }),
    (err) =>
      err instanceof ImportError &&
      err.code === "CONNECTION_ERROR" &&
      err.details?.stage === "emulator_probe" &&
      err.details?.seedWriteState === "not_attempted" &&
      err.details?.rulesState === "not_attempted",
  );
});

test("ERR-02 & ERR-12: Rules rejection returns RULES_ERROR and Rules connection drop returns RULES_CONNECTION_ERROR (distinguished from seed write)", async () => {
  await ensureEmulatorAvailable();

  // ERR-02: Real Emulator rejects invalid `.validate` syntax -> RULES_ERROR, seedWriteState=not_attempted
  await withTempDirAsync("foodapp-err02-", async (tmpDir) => {
    const badRulesPath = path.join(tmpDir, "bad-validate.rules.json");
    fs.writeFileSync(
      badRulesPath,
      JSON.stringify({
        rules: {
          ".read": false,
          ".write": false,
          Category: {
            ".read": true,
            ".write": VALID_ADMIN_EXPR,
            ".validate": "broken(((",
          },
          Foods: { ".read": true, ".write": VALID_ADMIN_EXPR },
          StoreSettings: { ".read": true, ".write": VALID_ADMIN_EXPR },
        },
      }),
      "utf8",
    );

    await assert.rejects(
      () =>
        importSeedToEmulator({
          emulatorUrl: TEST_EMULATOR_URL,
          namespace: ERR_TEST_NAMESPACE,
          rulesPath: badRulesPath,
        }),
      (err) =>
        err instanceof ImportError &&
        err.code === "RULES_ERROR" &&
        err.details?.stage === "rules_apply" &&
        err.details?.seedWriteState === "not_attempted" &&
        err.details?.rulesState === "rejected",
    );
  });

  // ERR-12: Real Emulator probe passes, then connection drops during PUT /.settings/rules.json
  const dropRulesFetch = async (url, options = {}) => {
    if (
      String(url).includes("/.settings/rules.json") &&
      options.method === "PUT"
    ) {
      throw new TypeError("socket hang up during rules PUT");
    }
    return fetch(url, options);
  };
  await assert.rejects(
    () =>
      importSeedToEmulator({
        emulatorUrl: TEST_EMULATOR_URL,
        namespace: ERR_TEST_NAMESPACE,
        fetchImpl: dropRulesFetch,
      }),
    (err) =>
      err instanceof ImportError &&
      err.code === "RULES_CONNECTION_ERROR" &&
      err.details?.stage === "rules_apply" &&
      err.details?.seedWriteState === "not_attempted" &&
      err.details?.rulesState === "uncertain",
  );
});

test("ERR-03 & ERR-04: Rejected PATCH returns WRITE_ERROR; connection drop during PATCH probes DB and returns UNCERTAIN_WRITE_ERROR", async () => {
  await ensureEmulatorAvailable();

  // ERR-03: Real probe & Rules succeed, PATCH returns HTTP 400 -> WRITE_ERROR
  const rejectPatchFetch = async (url, options = {}) => {
    if (options.method === "PATCH") {
      return new Response(JSON.stringify({ error: "Invalid key" }), {
        status: 400,
      });
    }
    return fetch(url, options);
  };
  await assert.rejects(
    () =>
      importSeedToEmulator({
        emulatorUrl: TEST_EMULATOR_URL,
        namespace: ERR_TEST_NAMESPACE,
        fetchImpl: rejectPatchFetch,
      }),
    (err) =>
      err instanceof ImportError &&
      err.code === "WRITE_ERROR" &&
      err.details?.stage === "seed_patch" &&
      err.details?.seedWriteState === "rejected_not_committed" &&
      err.details?.rulesState === "applied",
  );

  // ERR-04: Connection drop during PATCH -> probes live Emulator state and reports UNCERTAIN_WRITE_ERROR
  // First mutate a known marker so DB does not match seed
  await adminRequest(
    ERR_TEST_NAMESPACE,
    "/Foods/food_001/priceVnd",
    "PUT",
    12345,
  );
  let probeExecuted = false;
  const dropPatchFetch = async (url, options = {}) => {
    if (options.method === "PATCH") {
      throw new TypeError("socket reset during PATCH");
    }
    if (
      String(url).includes("/Foods.json") &&
      (!options.method || options.method === "GET")
    ) {
      probeExecuted = true;
    }
    return fetch(url, options);
  };
  await assert.rejects(
    () =>
      importSeedToEmulator({
        emulatorUrl: TEST_EMULATOR_URL,
        namespace: ERR_TEST_NAMESPACE,
        fetchImpl: dropPatchFetch,
      }),
    (err) =>
      err instanceof ImportError &&
      err.code === "UNCERTAIN_WRITE_ERROR" &&
      err.details?.stage === "seed_patch" &&
      err.details?.seedWriteState === "uncertain" &&
      err.details?.rulesState === "applied" &&
      err.details?.observedState === "not_matching_seed",
  );
  assert.equal(
    probeExecuted,
    true,
    "Post-failure DB state probe must run after uncertain PATCH",
  );
});

test("ERR-05, ERR-06 & ERR-07: After real PATCH succeeds on Emulator, read-back connection drop on Category/Foods/StoreSettings returns READBACK_CONNECTION_ERROR and independent GET proves DB was updated", async () => {
  await ensureEmulatorAvailable();

  for (const [errId, failNode] of [
    ["ERR-05", "Category"],
    ["ERR-06", "Foods"],
    ["ERR-07", "StoreSettings"],
  ]) {
    // Set an old sentinel price in real Emulator so we can independently prove real PATCH committed the seed
    await adminRequest(
      ERR_TEST_NAMESPACE,
      "/Foods/food_001/priceVnd",
      "PUT",
      11111,
    );

    const faultFetch = async (url, options = {}) => {
      const method = (options.method ?? "GET").toUpperCase();
      if (method === "GET" && String(url).includes(`/${failNode}.json`)) {
        throw new TypeError(`Simulated connection reset reading ${failNode}`);
      }
      return fetch(url, options);
    };

    await assert.rejects(
      () =>
        importSeedToEmulator({
          emulatorUrl: TEST_EMULATOR_URL,
          namespace: ERR_TEST_NAMESPACE,
          fetchImpl: faultFetch,
        }),
      (err) =>
        err instanceof ImportError &&
        err.code === "READBACK_CONNECTION_ERROR" &&
        err.details?.stage === "readback" &&
        err.details?.seedWriteState === "committed_patch_succeeded" &&
        err.details?.rulesState === "applied" &&
        err.details?.failedNode === failNode &&
        /PATCH succeeded/i.test(err.message),
      `${errId} failed for node ${failNode}`,
    );

    // Independent verification against real Emulator: prove PATCH actually updated Foods/food_001/priceVnd to 89000!
    const independentRead = await adminRequest(
      ERR_TEST_NAMESPACE,
      "/Foods/food_001/priceVnd",
      "GET",
    );
    assert.equal(
      independentRead.data,
      89000,
      `${errId}: Independent GET must confirm real DB was updated by PATCH`,
    );
  }
});

test("ERR-08, ERR-09, ERR-11 & ERR-10: Read-back malformed JSON (READBACK_PARSE_ERROR), data mismatch (READBACK_MISMATCH_ERROR), read-back redirect (REDIRECT_BLOCKED_ERROR with committed state), and full success", async () => {
  await ensureEmulatorAvailable();

  // ERR-08: Real PATCH succeeds, then read-back returns HTML/invalid JSON -> READBACK_PARSE_ERROR (never raw SyntaxError)
  await adminRequest(
    ERR_TEST_NAMESPACE,
    "/Foods/food_001/priceVnd",
    "PUT",
    22222,
  );
  const badJsonReadbackFetch = async (url, options = {}) => {
    const method = (options.method ?? "GET").toUpperCase();
    if (method === "GET" && String(url).includes("/Foods.json")) {
      return new Response("<html>502 Bad Gateway</html>", {
        status: 200,
        headers: { "content-type": "text/html" },
      });
    }
    return fetch(url, options);
  };
  await assert.rejects(
    () =>
      importSeedToEmulator({
        emulatorUrl: TEST_EMULATOR_URL,
        namespace: ERR_TEST_NAMESPACE,
        fetchImpl: badJsonReadbackFetch,
      }),
    (err) =>
      err instanceof ImportError &&
      err.code === "READBACK_PARSE_ERROR" &&
      err.details?.stage === "readback" &&
      err.details?.seedWriteState === "committed_patch_succeeded" &&
      err.details?.failedNode === "Foods",
  );
  assert.equal(
    (await adminRequest(ERR_TEST_NAMESPACE, "/Foods/food_001/priceVnd", "GET"))
      .data,
    89000,
  );

  // ERR-09: Real PATCH succeeds, read-back returns drifted data -> READBACK_MISMATCH_ERROR
  const mismatchReadbackFetch = async (url, options = {}) => {
    const res = await fetch(url, options);
    const method = (options.method ?? "GET").toUpperCase();
    if (method === "GET" && String(url).includes("/StoreSettings.json")) {
      const data = await res.json();
      data.shippingFeeVnd = 99999;
      return new Response(JSON.stringify(data), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    }
    return res;
  };
  await assert.rejects(
    () =>
      importSeedToEmulator({
        emulatorUrl: TEST_EMULATOR_URL,
        namespace: ERR_TEST_NAMESPACE,
        fetchImpl: mismatchReadbackFetch,
      }),
    (err) =>
      err instanceof ImportError &&
      err.code === "READBACK_MISMATCH_ERROR" &&
      err.details?.stage === "readback" &&
      err.details?.seedWriteState === "committed_mismatch",
  );

  // ERR-11: Real PATCH succeeds, then read-back hits HTTP 302 redirect -> REDIRECT_BLOCKED_ERROR reporting committed_patch_succeeded
  await adminRequest(
    ERR_TEST_NAMESPACE,
    "/Foods/food_001/priceVnd",
    "PUT",
    33333,
  );
  const readbackRedirectFetch = async (url, options = {}) => {
    const method = (options.method ?? "GET").toUpperCase();
    if (method === "GET" && String(url).includes("/StoreSettings.json")) {
      return new Response(null, {
        status: 302,
        headers: { location: "https://evil.example/steal" },
      });
    }
    return fetch(url, options);
  };
  await assert.rejects(
    () =>
      importSeedToEmulator({
        emulatorUrl: TEST_EMULATOR_URL,
        namespace: ERR_TEST_NAMESPACE,
        fetchImpl: readbackRedirectFetch,
      }),
    (err) =>
      err instanceof ImportError &&
      err.code === "REDIRECT_BLOCKED_ERROR" &&
      err.details?.stage === "readback" &&
      err.details?.seedWriteState === "committed_patch_succeeded" &&
      /PATCH already succeeded/i.test(err.message),
  );
  assert.equal(
    (await adminRequest(ERR_TEST_NAMESPACE, "/Foods/food_001/priceVnd", "GET"))
      .data,
    89000,
  );

  // ERR-10: Full clean import succeeds on real Emulator
  const ok = await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: ERR_TEST_NAMESPACE,
  });
  assert.equal(ok.writeRequestCount, 1);
  assert.equal(ok.readBackCounts.categories, 9);
  assert.equal(ok.readBackCounts.foods, 64);
});

import http from "node:http";
import { readNamespaceRulesReadOnly } from "./test-helpers.mjs";

async function withFaultProxyToRealEmulator(faultConfig, fn) {
  const realTarget = new URL(TEST_EMULATOR_URL);
  const server = http.createServer((clientReq, clientRes) => {
    const method = clientReq.method.toUpperCase();
    const parsed = new URL(clientReq.url, "http://127.0.0.1");
    const isTargetReq =
      method === faultConfig.method && parsed.pathname === faultConfig.pathname;

    // Mode "before": return gateway error WITHOUT forwarding to real Emulator
    if (isTargetReq && faultConfig.timing === "before") {
      clientReq.resume();
      clientReq.on("end", () => {
        clientRes.writeHead(faultConfig.status, {
          "Content-Type": "text/plain",
        });
        clientRes.end(`Proxy ${faultConfig.status} before forwarding`);
      });
      return;
    }

    const proxyReq = http.request(
      {
        hostname: realTarget.hostname,
        port: Number(realTarget.port),
        path: clientReq.url,
        method: clientReq.method,
        headers: clientReq.headers,
      },
      (proxyRes) => {
        // Mode "after": wait until real Emulator commits & finishes responding, THEN return gateway error to client
        if (isTargetReq && faultConfig.timing === "after") {
          proxyRes.resume();
          proxyRes.on("end", () => {
            clientRes.writeHead(faultConfig.status, {
              "Content-Type": "text/plain",
            });
            clientRes.end(
              `Proxy ${faultConfig.status} after real Emulator commit`,
            );
          });
          return;
        }
        clientRes.writeHead(proxyRes.statusCode, proxyRes.headers);
        proxyRes.pipe(clientRes, { end: true });
      },
    );
    proxyReq.on("error", (err) => {
      if (!clientRes.headersSent)
        clientRes.writeHead(502, { "Content-Type": "text/plain" });
      clientRes.end(err.message);
    });
    clientReq.pipe(proxyReq, { end: true });
  });

  await new Promise((r) => server.listen(0, "127.0.0.1", r));
  const proxyOrigin = `http://127.0.0.1:${server.address().port}`;
  try {
    return await fn(proxyOrigin);
  } finally {
    await new Promise((r) => server.close(() => r()));
  }
}

test("A2 (P3): HTTP 502/503/504 on PATCH seed and PUT Rules report uncertain state (both BEFORE forwarding and AFTER real Emulator commit) and match independent DB/Rules verification", async () => {
  await ensureEmulatorAvailable();

  for (const statusCode of [502, 503, 504]) {
    // 1A. PATCH gateway error BEFORE forwarding -> UNCERTAIN_WRITE_ERROR, real DB stays at 777
    await adminRequest(
      ERR_TEST_NAMESPACE,
      "/Foods/food_001/priceVnd",
      "PUT",
      777,
    );
    await withFaultProxyToRealEmulator(
      {
        method: "PATCH",
        pathname: "/.json",
        status: statusCode,
        timing: "before",
      },
      async (proxyOrigin) => {
        await assert.rejects(
          () =>
            importSeedToEmulator({
              emulatorUrl: proxyOrigin,
              namespace: ERR_TEST_NAMESPACE,
            }),
          (err) =>
            err instanceof ImportError &&
            err.code === "UNCERTAIN_WRITE_ERROR" &&
            err.details?.seedWriteState === "uncertain" &&
            err.details?.status === statusCode &&
            err.details?.observedState === "not_matching_seed",
        );
      },
    );
    assert.equal(
      (
        await adminRequest(
          ERR_TEST_NAMESPACE,
          "/Foods/food_001/priceVnd",
          "GET",
        )
      ).data,
      777,
    );

    // 1B. PATCH gateway error AFTER real Emulator committed -> UNCERTAIN_WRITE_ERROR (NEVER rejected_not_committed!), real DB updated to 89000
    await adminRequest(
      ERR_TEST_NAMESPACE,
      "/Foods/food_001/priceVnd",
      "PUT",
      777,
    );
    await withFaultProxyToRealEmulator(
      {
        method: "PATCH",
        pathname: "/.json",
        status: statusCode,
        timing: "after",
      },
      async (proxyOrigin) => {
        await assert.rejects(
          () =>
            importSeedToEmulator({
              emulatorUrl: proxyOrigin,
              namespace: ERR_TEST_NAMESPACE,
            }),
          (err) =>
            err instanceof ImportError &&
            err.code === "UNCERTAIN_WRITE_ERROR" &&
            err.details?.seedWriteState === "uncertain" &&
            err.details?.status === statusCode &&
            err.details?.observedState === "current_matches_seed" &&
            /not proof that this request committed/i.test(err.message),
        );
      },
    );
    assert.equal(
      (
        await adminRequest(
          ERR_TEST_NAMESPACE,
          "/Foods/food_001/priceVnd",
          "GET",
        )
      ).data,
      89000,
    );

    // 2A. PUT Rules gateway error BEFORE forwarding -> RULES_UNCERTAIN_ERROR, rulesState=uncertain, seed NOT sent, old Rules untouched
    await adminRequest(
      ERR_TEST_NAMESPACE,
      "/Foods/food_001/priceVnd",
      "PUT",
      888,
    );
    await withTempDirAsync("foodapp-a2-rules-", async (tmpDir) => {
      // Seed distinct valid rules first (Category.write = false)
      const prevRules = {
        rules: {
          ".read": false,
          ".write": false,
          Category: { ".read": true, ".write": false },
          Foods: { ".read": true, ".write": VALID_ADMIN_EXPR },
          StoreSettings: { ".read": true, ".write": VALID_ADMIN_EXPR },
        },
      };
      await fetch(
        `${TEST_EMULATOR_URL}/.settings/rules.json?ns=${encodeURIComponent(ERR_TEST_NAMESPACE)}`,
        {
          method: "PUT",
          headers: {
            Authorization: "Bearer owner",
            "Content-Type": "application/json",
          },
          body: JSON.stringify(prevRules),
        },
      );

      await withFaultProxyToRealEmulator(
        {
          method: "PUT",
          pathname: "/.settings/rules.json",
          status: statusCode,
          timing: "before",
        },
        async (proxyOrigin) => {
          await assert.rejects(
            () =>
              importSeedToEmulator({
                emulatorUrl: proxyOrigin,
                namespace: ERR_TEST_NAMESPACE,
              }),
            (err) =>
              err instanceof ImportError &&
              err.code === "RULES_UNCERTAIN_ERROR" &&
              err.details?.rulesState === "uncertain" &&
              err.details?.seedWriteState === "not_attempted" &&
              err.details?.status === statusCode &&
              err.details?.observedRulesState ===
                "current_differs_from_input_rules",
          );
        },
      );
      // Seed PATCH was NOT sent (price still 888) and Rules stayed prevRules
      assert.equal(
        (
          await adminRequest(
            ERR_TEST_NAMESPACE,
            "/Foods/food_001/priceVnd",
            "GET",
          )
        ).data,
        888,
      );
      const rulesBeforeCheck =
        await readNamespaceRulesReadOnly(ERR_TEST_NAMESPACE);
      assert.equal(rulesBeforeCheck.parsed.rules.Category[".write"], false);

      // 2B. PUT Rules gateway error AFTER real Emulator applied official rules -> RULES_UNCERTAIN_ERROR, seed NOT sent, real Rules actually updated!
      await withFaultProxyToRealEmulator(
        {
          method: "PUT",
          pathname: "/.settings/rules.json",
          status: statusCode,
          timing: "after",
        },
        async (proxyOrigin) => {
          await assert.rejects(
            () =>
              importSeedToEmulator({
                emulatorUrl: proxyOrigin,
                namespace: ERR_TEST_NAMESPACE,
              }),
            (err) =>
              err instanceof ImportError &&
              err.code === "RULES_UNCERTAIN_ERROR" &&
              err.details?.rulesState === "uncertain" &&
              err.details?.seedWriteState === "not_attempted" &&
              err.details?.status === statusCode &&
              err.details?.observedRulesState === "current_matches_input_rules",
          );
        },
      );
      // Seed PATCH was still NOT sent (price still 888), while real Emulator Rules actually updated to VALID_ADMIN_EXPR
      assert.equal(
        (
          await adminRequest(
            ERR_TEST_NAMESPACE,
            "/Foods/food_001/priceVnd",
            "GET",
          )
        ).data,
        888,
      );
      const rulesAfterCheck =
        await readNamespaceRulesReadOnly(ERR_TEST_NAMESPACE);
      assert.equal(rulesAfterCheck.parsed.rules.Category[".write"], false);
      assert.equal(
        rulesAfterCheck.parsed.rules.Category.$categoryId[".write"],
        `${VALID_ADMIN_EXPR} && newData.exists()`,
      );
      assert.ok(tmpDir);
    });
  }
});
