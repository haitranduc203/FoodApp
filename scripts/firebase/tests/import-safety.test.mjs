import assert from "node:assert/strict";
import { spawn, spawnSync } from "node:child_process";
import fs from "node:fs";
import http from "node:http";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import {
  assertSafeEmulatorTarget,
  assertSafeTestNamespace,
  deepEqualNormalized,
  DEFAULT_EMULATOR_URL,
  DEFAULT_NAMESPACE,
  DEFAULT_TEST_NAMESPACE,
  ImportError,
  importSeedToEmulator,
  parseCliArgs,
  safeEmulatorFetch,
} from "../import-seed-emulator.mjs";
import { parseArgs as parseAcceptanceArgs, runSuite } from "../verify-emulator-acceptance.mjs";
import { DEFAULT_SEED_PATH } from "../validate-seed.mjs";
import {
  adminRequest,
  ensureEmulatorAvailable,
  NON_SEED_FIXTURE,
  readDevelopmentNamespaceSnapshotReadOnly,
  readNamespaceRulesReadOnly,
  readNonSeedSnapshot,
  TEST_EMULATOR_URL,
} from "./test-helpers.mjs";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ACCEPTANCE_SCRIPT_PATH = path.resolve(__dirname, "..", "verify-emulator-acceptance.mjs");
const officialSeed = JSON.parse(fs.readFileSync(DEFAULT_SEED_PATH, "utf8"));

test("P1-01 & P2-01 (DEV-01..DEV-04, DEV-06): Import #1, Import #2, --reset, and Acceptance Suite preserve 100% of test non-seed nodes and perform ZERO writes or Rules updates to development namespace", async () => {
  await ensureEmulatorAvailable();

  const testNamespace = DEFAULT_TEST_NAMESPACE;

  // Read-only snapshot of development namespace & Rules BEFORE running any test work (ZERO writes to dev!)
  const devDataBefore = await readDevelopmentNamespaceSnapshotReadOnly();
  const devRulesBefore = await readNamespaceRulesReadOnly(DEFAULT_NAMESPACE);

  // Instrument fetch to verify ZERO write/Rules requests ever target DEFAULT_NAMESPACE
  const devRequests = [];
  const spyFetch = async (url, options) => {
    const u = new URL(String(url));
    const method = (options?.method ?? "GET").toUpperCase();
    if (u.searchParams.get("ns") === DEFAULT_NAMESPACE) {
      devRequests.push({ method, pathname: u.pathname });
    }
    return fetch(url, options);
  };

  // Seed all non-seed fixture nodes STRICTLY inside the isolated test namespace
  for (const [nodeKey, nodeVal] of Object.entries(NON_SEED_FIXTURE)) {
    const writeRes = await adminRequest(testNamespace, `/${nodeKey}`, "PUT", nodeVal, {
      fetchImpl: spyFetch,
    });
    assert.equal(writeRes.ok, true, `Failed to write non-seed node ${nodeKey}: HTTP ${writeRes.status}`);
  }
  await adminRequest(
    testNamespace,
    "/Category/cat_stale_999",
    "PUT",
    { id: "cat_stale_999", name: "Stale" },
    { fetchImpl: spyFetch }
  );
  await adminRequest(
    testNamespace,
    "/Foods/food_stale_999",
    "PUT",
    { id: "food_stale_999", name: "Stale Dish" },
    { fetchImpl: spyFetch }
  );

  const snapshotBefore = await readNonSeedSnapshot(testNamespace);
  assert.equal(deepEqualNormalized(NON_SEED_FIXTURE, snapshotBefore).equal, true);

  // Import #1, Import #2, --reset, and full Acceptance Suite on isolated test namespace
  const imp1 = await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: testNamespace,
    reset: false,
    fetchImpl: spyFetch,
  });
  assert.equal(imp1.writeRequestCount, 1);

  const imp2 = await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: testNamespace,
    reset: false,
    fetchImpl: spyFetch,
  });
  assert.equal(imp2.readBackCounts.categories, 9);
  assert.equal(imp2.readBackCounts.foods, 64);

  const impReset = await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: testNamespace,
    reset: true,
    fetchImpl: spyFetch,
  });
  assert.equal(impReset.scopedResetRequested, true);

  const acceptanceResults = await runSuite({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: testNamespace,
    fetchImpl: spyFetch,
  });
  assert.equal(acceptanceResults.length, 18);
  assert.deepEqual(
    acceptanceResults.filter((r) => r.status !== "PASS"),
    []
  );

  // Verify 100% deep equality of ALL 8 non-seed nodes in test namespace & stale menu cleanup
  const snapshotAfter = await readNonSeedSnapshot(testNamespace);
  assert.equal(deepEqualNormalized(snapshotBefore, snapshotAfter).equal, true);
  assert.deepEqual(snapshotAfter.ReviewProbe, { preserved: true });
  assert.equal((await adminRequest(testNamespace, "/Category/cat_stale_999", "GET")).data, null);
  assert.equal((await adminRequest(testNamespace, "/Foods/food_stale_999", "GET")).data, null);

  // Verify ZERO requests (and ZERO writes/Rules updates) targeted development namespace during the test flow
  assert.equal(
    devRequests.length,
    0,
    `Unexpected requests targeting development namespace: ${JSON.stringify(devRequests)}`
  );

  // Verify development namespace data & Rules are 100% identical before vs after (read-only verification)
  const devDataAfter = await readDevelopmentNamespaceSnapshotReadOnly();
  const devRulesAfter = await readNamespaceRulesReadOnly(DEFAULT_NAMESPACE);
  assert.equal(devDataAfter.sha256, devDataBefore.sha256, "Development namespace digest changed!");
  assert.equal(
    deepEqualNormalized(devDataBefore.data, devDataAfter.data).equal,
    true,
    "Development namespace data mutated!"
  );
  assert.equal(devRulesAfter.raw, devRulesBefore.raw, "Development namespace Security Rules mutated!");
});

test("P2-01 (DEV-05 & DEV-06): Mid-test exception leaves development namespace untouched and test write helpers strictly refuse writing to development namespace", async () => {
  await ensureEmulatorAvailable();

  const devBefore = await readDevelopmentNamespaceSnapshotReadOnly();
  const devRulesBefore = await readNamespaceRulesReadOnly(DEFAULT_NAMESPACE);

  // Centralized write guard in adminRequest MUST block PUT/PATCH/POST/DELETE to DEFAULT_NAMESPACE with 0 network calls
  let writeFetchCalls = 0;
  const spyFetch = async (...args) => {
    writeFetchCalls++;
    return fetch(...args);
  };
  for (const method of ["PUT", "PATCH", "POST", "DELETE"]) {
    await assert.rejects(
      () =>
        adminRequest(
          DEFAULT_NAMESPACE,
          "/Task311IsolationProbe",
          method,
          { bad: true },
          { fetchImpl: spyFetch }
        ),
      (err) => err instanceof ImportError && err.code === "TEST_NAMESPACE_GUARD_ERROR"
    );
  }
  assert.equal(writeFetchCalls, 0, "Blocked dev write attempts must send zero network requests");

  // Simulate mid-test failure after partial test-namespace work (NO finally cleanup touching dev)
  await assert.rejects(async () => {
    await importSeedToEmulator({
      emulatorUrl: TEST_EMULATOR_URL,
      namespace: "demo-uilovefoodapp-test-dev05-rtdb",
    });
    throw new Error("Simulated abrupt mid-test crash");
  }, /Simulated abrupt mid-test crash/);

  const devAfter = await readDevelopmentNamespaceSnapshotReadOnly();
  const devRulesAfter = await readNamespaceRulesReadOnly(DEFAULT_NAMESPACE);
  assert.equal(devAfter.sha256, devBefore.sha256);
  assert.equal(deepEqualNormalized(devBefore.data, devAfter.data).equal, true);
  assert.equal(devRulesAfter.raw, devRulesBefore.raw);
});

test("P2-02 (NS-01..NS-11): Acceptance namespace guard accepts only demo-uilovefoodapp-test-* and blocks development/production/malformed namespaces and bad CLI args with zero network calls", async () => {
  // NS-01 & NS-02: Default and custom valid test namespaces allowed
  assert.equal(assertSafeTestNamespace(DEFAULT_TEST_NAMESPACE), DEFAULT_TEST_NAMESPACE);
  assert.equal(
    assertSafeTestNamespace("demo-uilovefoodapp-test-custom-01"),
    "demo-uilovefoodapp-test-custom-01"
  );
  const parsedCustom = parseAcceptanceArgs(["--namespace", "demo-uilovefoodapp-test-custom-01"]);
  assert.equal(parsedCustom.namespace, "demo-uilovefoodapp-test-custom-01");

  // NS-03..NS-06: Rejected namespaces
  const rejectedNamespaces = [
    DEFAULT_NAMESPACE, // NS-03: development namespace
    "demo-uilovefoodapp", // NS-04: non-test demo namespace
    "demo-other-project-default-rtdb", // NS-04: other demo project
    "demo-uilovefoodapp-testing", // NS-04: prefix spoofing
    "demo-uilovefoodapp-test", // NS-04: missing suffix
    "demo-uilovefoodapp-test-", // NS-04: trailing hyphen
    "foodapp-6ac14-default-rtdb", // NS-05: production namespace
    "", // NS-06: empty
    "   ", // NS-06: whitespace
    "demo-uilovefoodapp-test-UPPER", // NS-06: uppercase
    "demo-uilovefoodapp-test-a/b", // NS-06: slash
    "demo-uilovefoodapp-test-a&ns=demo-uilovefoodapp-default-rtdb", // NS-06: query injection
    null, // NS-06: non-string
  ];

  let networkCalls = 0;
  const zeroNetworkSpy = async () => {
    networkCalls++;
    throw new Error("Network must NEVER be called for invalid test namespaces");
  };

  for (const ns of rejectedNamespaces) {
    assert.throws(
      () => assertSafeTestNamespace(ns),
      (err) => err instanceof ImportError && err.code === "TEST_NAMESPACE_GUARD_ERROR",
      `Expected namespace ${JSON.stringify(ns)} to be rejected`
    );
    // NS-08 & NS-11: Direct runSuite() rejects with 0 network requests
    await assert.rejects(
      () => runSuite({ emulatorUrl: TEST_EMULATOR_URL, namespace: ns, fetchImpl: zeroNetworkSpy }),
      (err) => err instanceof ImportError && err.code === "TEST_NAMESPACE_GUARD_ERROR"
    );
  }
  assert.equal(networkCalls, 0, "All rejected namespace attempts must make zero network requests");

  // NS-07 & A3: Real CLI invocation passing explicit --emulator-url TEST_EMULATOR_URL + development namespace exits non-zero
  const devCliArgs = [
    ACCEPTANCE_SCRIPT_PATH,
    "--emulator-url",
    TEST_EMULATOR_URL,
    "--namespace",
    DEFAULT_NAMESPACE,
  ];
  assert.equal(devCliArgs[1], "--emulator-url");
  assert.equal(devCliArgs[2], TEST_EMULATOR_URL);
  const cliDev = spawnSync(process.execPath, devCliArgs, { encoding: "utf8" });
  assert.notEqual(
    cliDev.status,
    0,
    "CLI acceptance with development namespace must return non-zero exit code"
  );
  assert.match(cliDev.stderr, /TEST_NAMESPACE_GUARD_ERROR/);

  // NS-09 & NS-10: Unknown CLI option and missing values rejected (never falls back to DEFAULT_NAMESPACE)
  for (const badCli of [
    ["--unknown"],
    ["--reset"],
    ["--skip-validation"],
    ["--namespace"],
    ["--namespace="],
    ["--emulator-url"],
    ["--seed"],
  ]) {
    assert.throws(
      () => parseAcceptanceArgs(badCli),
      (err) => err instanceof ImportError && err.code === "CLI_ARGUMENT_ERROR",
      `Expected acceptance CLI args ${JSON.stringify(badCli)} to fail`
    );
  }
  const badFlagArgs = [ACCEPTANCE_SCRIPT_PATH, "--emulator-url", TEST_EMULATOR_URL, "--unknown-flag"];
  const cliBadFlag = spawnSync(process.execPath, badFlagArgs, { encoding: "utf8" });
  assert.equal(cliBadFlag.status, 2);
  assert.match(cliBadFlag.stderr, /CLI_ARGUMENT_ERROR/);
});

test("A3 (P3): Acceptance CLI subprocess honors explicit --emulator-url and FOODAPP_TEST_EMULATOR_URL on non-9000 proxy port and still blocks development namespace with 0 proxy requests", async () => {
  await ensureEmulatorAvailable();

  const realTarget = new URL(TEST_EMULATOR_URL);
  const observed = [];
  const proxyServer = http.createServer((clientReq, clientRes) => {
    const parsed = new URL(clientReq.url, "http://127.0.0.1");
    observed.push({
      method: clientReq.method.toUpperCase(),
      pathname: parsed.pathname,
      ns: parsed.searchParams.get("ns"),
    });
    const proxyReq = http.request(
      {
        hostname: realTarget.hostname,
        port: Number(realTarget.port),
        path: clientReq.url,
        method: clientReq.method,
        headers: clientReq.headers,
      },
      (proxyRes) => {
        clientRes.writeHead(proxyRes.statusCode, proxyRes.headers);
        proxyRes.pipe(clientRes, { end: true });
      }
    );
    proxyReq.on("error", (err) => {
      if (!clientRes.headersSent) clientRes.writeHead(502);
      clientRes.end(err.message);
    });
    clientReq.pipe(proxyReq, { end: true });
  });

  await new Promise((r) => proxyServer.listen(0, "127.0.0.1", r));
  const proxyPort = proxyServer.address().port;
  assert.notEqual(proxyPort, 9000, "Proxy port must differ from default 9000");
  const proxyOrigin = `http://127.0.0.1:${proxyPort}`;

  const runAsync = (args, env = process.env) =>
    new Promise((resolve, reject) => {
      const child = spawn(process.execPath, args, { env, stdio: ["ignore", "pipe", "pipe"] });
      let stdout = "";
      let stderr = "";
      child.stdout.on("data", (d) => {
        stdout += d.toString();
      });
      child.stderr.on("data", (d) => {
        stderr += d.toString();
      });
      child.once("error", reject);
      child.once("close", (status) => resolve({ status, stdout, stderr }));
    });

  try {
    // 1. Valid CLI with explicit --emulator-url <proxyOrigin> -> proxy MUST observe real requests!
    observed.length = 0;
    const explicitArgs = [
      ACCEPTANCE_SCRIPT_PATH,
      "--emulator-url",
      proxyOrigin,
      "--namespace",
      "demo-uilovefoodapp-test-a3-cli-rtdb",
    ];
    assert.deepEqual(explicitArgs.slice(1, 3), ["--emulator-url", proxyOrigin]);
    const okExplicit = await runAsync(explicitArgs);
    assert.equal(
      okExplicit.status,
      0,
      `Acceptance via explicit non-9000 proxy failed:\n${okExplicit.stdout}\n${okExplicit.stderr}`
    );
    assert.ok(
      observed.some((r) => r.method === "PATCH" && r.ns === "demo-uilovefoodapp-test-a3-cli-rtdb"),
      "Proxy must observe actual PATCH from CLI subprocess"
    );

    // 2. Valid CLI inheriting FOODAPP_TEST_EMULATOR_URL=<proxyOrigin> without --emulator-url flag -> proxy MUST observe requests!
    observed.length = 0;
    const okEnv = await runAsync(
      [ACCEPTANCE_SCRIPT_PATH, "--namespace", "demo-uilovefoodapp-test-a3-env-rtdb"],
      { ...process.env, FOODAPP_TEST_EMULATOR_URL: proxyOrigin }
    );
    assert.equal(
      okEnv.status,
      0,
      `Acceptance via FOODAPP_TEST_EMULATOR_URL failed:\n${okEnv.stdout}\n${okEnv.stderr}`
    );
    assert.ok(
      observed.some((r) => r.method === "PATCH" && r.ns === "demo-uilovefoodapp-test-a3-env-rtdb"),
      "Proxy must observe actual PATCH when inheriting FOODAPP_TEST_EMULATOR_URL"
    );

    // 3. Blocked CLI with development namespace via non-9000 proxy -> exit 1, TEST_NAMESPACE_GUARD_ERROR, 0 proxy requests
    observed.length = 0;
    const blockedDev = await runAsync([
      ACCEPTANCE_SCRIPT_PATH,
      "--emulator-url",
      proxyOrigin,
      "--namespace",
      DEFAULT_NAMESPACE,
    ]);
    assert.notEqual(blockedDev.status, 0);
    assert.match(blockedDev.stderr, /TEST_NAMESPACE_GUARD_ERROR/);
    assert.equal(observed.length, 0, "Blocked development namespace must send 0 requests to proxy");
  } finally {
    await new Promise((r) => proxyServer.close(() => r()));
  }
});

test("P2-02 (NS-12): Standard importer still allows deliberate import to development namespace without mutating live dev Emulator", async () => {
  // Verify target guard & CLI default accept DEFAULT_NAMESPACE
  const target = assertSafeEmulatorTarget(DEFAULT_EMULATOR_URL, DEFAULT_NAMESPACE);
  assert.equal(target.namespace, DEFAULT_NAMESPACE);
  assert.equal(parseCliArgs([]).namespace, DEFAULT_NAMESPACE);

  // Verify full importSeedToEmulator pipeline succeeds for DEFAULT_NAMESPACE against a simulated in-memory Emulator transport
  // (keeps regression suite strictly zero-write against the real development Emulator — real Emulator NS-12 is also verified in the isolated harness!)
  let stored = null;
  const fakeDevEmulatorFetch = async (url, options = {}) => {
    const u = new URL(String(url));
    const method = (options.method ?? "GET").toUpperCase();
    if (u.pathname === "/.inspect/databases.json") {
      return new Response(JSON.stringify([{ name: DEFAULT_NAMESPACE }]), {
        status: 200,
        headers: {
          "content-type": "application/json; charset=utf-8",
          "x-firebase-project-id": "fake-server",
          "x-firebase-uuid": "ns12-test-uuid",
        },
      });
    }
    if (u.pathname === "/.settings/rules.json" && method === "PUT") {
      return new Response(JSON.stringify({ status: "ok" }), {
        status: 200,
        headers: { "content-type": "application/json; charset=utf-8" },
      });
    }
    if (u.pathname === "/.json" && method === "PATCH") {
      assert.equal(u.searchParams.get("ns"), DEFAULT_NAMESPACE);
      stored = JSON.parse(options.body);
      return new Response(JSON.stringify(stored), {
        status: 200,
        headers: { "content-type": "application/json; charset=utf-8" },
      });
    }
    if (method === "GET" && stored) {
      const node = u.pathname.replace(/^\//, "").replace(/\.json$/, "");
      return new Response(JSON.stringify(stored[node]), {
        status: 200,
        headers: { "content-type": "application/json; charset=utf-8" },
      });
    }
    return new Response("not found", { status: 404 });
  };

  const res = await importSeedToEmulator({
    emulatorUrl: DEFAULT_EMULATOR_URL,
    namespace: DEFAULT_NAMESPACE,
    fetchImpl: fakeDevEmulatorFetch,
  });
  assert.equal(res.namespace, DEFAULT_NAMESPACE);
  assert.equal(res.writeRequestCount, 1);
  assert.equal(res.readBackCounts.categories, Object.keys(officialSeed.Category).length);
  assert.equal(res.readBackCounts.foods, Object.keys(officialSeed.Foods).length);
});

test("SEED-16: TargetGuard rejects production URLs, HTTPS, remote IPs, missing ports, and non-demo namespaces BEFORE any fetch", async () => {
  const unsafeTargets = [
    {
      url: "https://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app",
      ns: "foodapp-6ac14-default-rtdb",
    },
    { url: "https://127.0.0.1:9000", ns: DEFAULT_TEST_NAMESPACE },
    {
      url: "http://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app:9000",
      ns: DEFAULT_TEST_NAMESPACE,
    },
    { url: "http://192.168.1.10:9000", ns: DEFAULT_TEST_NAMESPACE },
    { url: "http://127.0.0.1", ns: DEFAULT_TEST_NAMESPACE },
    { url: "http://127.0.0.1:9000", ns: "foodapp-6ac14-default-rtdb" },
  ];

  let fetchCalls = 0;
  const spyFetch = async () => {
    fetchCalls++;
    throw new Error("fetch must never be invoked for unsafe targets");
  };

  for (const target of unsafeTargets) {
    assert.throws(
      () => assertSafeEmulatorTarget(target.url, target.ns),
      (err) => err instanceof ImportError && err.code === "TARGET_GUARD_ERROR"
    );
    await assert.rejects(
      () => importSeedToEmulator({ emulatorUrl: target.url, namespace: target.ns, fetchImpl: spyFetch }),
      (err) => err instanceof ImportError && err.code === "TARGET_GUARD_ERROR"
    );
  }
  assert.equal(fetchCalls, 0, "No network call may be attempted before TargetGuard succeeds");
});

test("Import safety: HTTP 3xx redirects are strictly blocked by safeEmulatorFetch", async () => {
  const fakeRedirectFetch = async () =>
    new Response(null, {
      status: 302,
      headers: { location: "https://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app/.json" },
    });

  await assert.rejects(
    () =>
      safeEmulatorFetch(
        `${DEFAULT_EMULATOR_URL}/.json?ns=${DEFAULT_TEST_NAMESPACE}`,
        { method: "GET" },
        { expectedOrigin: DEFAULT_EMULATOR_URL, fetchImpl: fakeRedirectFetch, stage: "test_redirect" }
      ),
    (err) => err instanceof ImportError && err.code === "REDIRECT_BLOCKED_ERROR"
  );
});

test("Import safety: CLI parser rejects unknown options (including --skip-validation) and missing option values", () => {
  for (const badArgs of [
    ["--skip-validation"],
    ["--unknown-flag"],
    ["--namespace"],
    ["--emulator-url="],
    ["--rules", "--reset"],
  ]) {
    assert.throws(
      () => parseCliArgs(badArgs),
      (err) => err instanceof ImportError && err.code === "CLI_ARGUMENT_ERROR",
      `Expected CLI args ${JSON.stringify(badArgs)} to fail`
    );
  }

  const okOpts = parseCliArgs(["--namespace", DEFAULT_TEST_NAMESPACE, "--reset"]);
  assert.equal(okOpts.namespace, DEFAULT_TEST_NAMESPACE);
  assert.equal(okOpts.reset, true);
});
