#!/usr/bin/env node
/**
 * Independent integration verification harness for Task 3.1.2 / 3.2 Part A / 3.2.1 P3-03
 * (REVIEW-01..REVIEW-05, DEV-01..DEV-06, NS-12).
 *
 * Allocates fresh ephemeral loopback ports dynamically and verifies strict process
 * ownership (child liveness + own stdout readiness + Hub port/DB presence + initial DB PID
 * match + OS process-tree ancestry + RTDB header/schema verification) at startup AND before
 * EVERY direct fixture/Rules write or write-capable endpoint handoff.
 */
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import fs from "node:fs";
import http from "node:http";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  deepEqualNormalized,
  DEFAULT_NAMESPACE,
  DEFAULT_PROJECT_ID,
  DEFAULT_RULES_PATH,
} from "./import-seed-emulator.mjs";
import { startOwnedIsolatedEmulator } from "./harness-lifecycle.mjs";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const PROJECT_ROOT = path.resolve(__dirname, "..", "..");
const IMPORT_SCRIPT = path.join(__dirname, "import-seed-emulator.mjs");
const ACCEPTANCE_SCRIPT = path.join(__dirname, "verify-emulator-acceptance.mjs");
const TEST_GLOB_DIR = path.join(__dirname, "tests");

const WRITE_METHODS = new Set(["PUT", "PATCH", "POST", "DELETE"]);

export function startRecordingProxy(targetPort) {
  const log = [];
  const faultState = {
    dropGetCategoryOnce: false,
  };

  const server = http.createServer((clientReq, clientRes) => {
    const parsed = new URL(clientReq.url, "http://127.0.0.1");
    const entry = {
      method: clientReq.method.toUpperCase(),
      pathname: parsed.pathname,
      ns: parsed.searchParams.get("ns"),
      status: null,
      faultInjected: false,
    };
    log.push(entry);

    if (faultState.dropGetCategoryOnce && entry.method === "GET" && entry.pathname === "/Category.json") {
      faultState.dropGetCategoryOnce = false;
      entry.faultInjected = true;
      clientReq.socket.destroy();
      return;
    }

    const proxyReq = http.request(
      {
        hostname: "127.0.0.1",
        port: targetPort,
        path: clientReq.url,
        method: clientReq.method,
        headers: clientReq.headers,
      },
      (proxyRes) => {
        entry.status = proxyRes.statusCode;
        clientRes.writeHead(proxyRes.statusCode, proxyRes.headers);
        proxyRes.pipe(clientRes, { end: true });
      }
    );

    proxyReq.on("error", (err) => {
      entry.status = 0;
      if (!clientRes.headersSent) {
        clientRes.writeHead(502, { "Content-Type": "text/plain" });
      }
      clientRes.end(`Proxy error: ${err.message}`);
    });

    clientReq.pipe(proxyReq, { end: true });
  });

  server.keepAliveTimeout = 60_000;
  server.headersTimeout = 65_000;

  return new Promise((resolve, reject) => {
    server.once("error", reject);
    server.listen(0, "127.0.0.1", () => {
      const { port } = server.address();
      resolve({
        origin: `http://127.0.0.1:${port}`,
        log,
        faultState,
        clearLog: () => {
          log.length = 0;
        },
        close: () => new Promise((done) => server.close(() => done())),
      });
    });
  });
}

function summarizeDevRequests(log) {
  const devOnly = log.filter((r) => r.ns === DEFAULT_NAMESPACE);
  const count = (m) => devOnly.filter((r) => r.method === m).length;
  const rulesWrites = devOnly.filter(
    (r) => r.pathname === "/.settings/rules.json" && WRITE_METHODS.has(r.method)
  ).length;
  return {
    total: devOnly.length,
    GET: count("GET"),
    PUT: count("PUT"),
    PATCH: count("PATCH"),
    POST: count("POST"),
    DELETE: count("DELETE"),
    rulesWrites,
  };
}

export function runChildAsync(command, args, { cwd = PROJECT_ROOT, env = process.env } = {}) {
  return new Promise((resolve, reject) => {
    const child = spawn(command, args, { cwd, env, stdio: ["ignore", "pipe", "pipe"] });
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
}

export async function runVerificationHarness({
  startEmulatorImpl = startOwnedIsolatedEmulator,
  startProxyImpl = startRecordingProxy,
  runChildImpl = runChildAsync,
  rulesPath = DEFAULT_RULES_PATH,
  projectId = DEFAULT_PROJECT_ID,
  onPhaseStart = null,
  logOutput = true,
} = {}) {
  const fixtureDir = fs.mkdtempSync(path.join(os.tmpdir(), "foodapp-harness-fixtures-"));
  let emulator = null;
  let proxy = null;
  let primaryError = null;
  const summary = [];

  try {
    emulator = await startEmulatorImpl({
      rulesPath,
      projectId,
    });
    proxy = await startProxyImpl(emulator.dbPort);

    // Centralized guard before EVERY write-capable child invocation
    const runGuardedChild = async (command, args, opts = {}) => {
      await emulator.getVerifiedWriteEndpoint();
      return runChildImpl(command, args, opts);
    };

    const runGuardedNodeTests = async (emulatorOrigin) => {
      await emulator.getVerifiedWriteEndpoint();
      const testFiles = fs
        .readdirSync(TEST_GLOB_DIR)
        .filter((f) => f.endsWith(".test.mjs"))
        .sort()
        .map((f) => path.join(TEST_GLOB_DIR, f));

      return runChildImpl(process.execPath, ["--test", ...testFiles], {
        cwd: PROJECT_ROOT,
        env: { ...process.env, FOODAPP_TEST_EMULATOR_URL: emulatorOrigin },
      });
    };

    // -----------------------------------------------------------------------
    // DEV-01: Empty development namespace stays empty after full regression suite
    // -----------------------------------------------------------------------
    if (onPhaseStart) await onPhaseStart("DEV-01");
    await emulator.assertStillOwned();
    const devEmptyBefore = (await emulator.guardedDbRequest(DEFAULT_NAMESPACE, "/")).data;
    assert.equal(devEmptyBefore, null, "Fresh isolated Emulator dev namespace must start empty");
    proxy.clearLog();
    const runEmpty = await runGuardedNodeTests(proxy.origin);
    assert.equal(
      runEmpty.status,
      0,
      `Regression suite failed on empty dev DB:\n${runEmpty.stdout}\n${runEmpty.stderr}`
    );
    const devEmptyAfter = (await emulator.guardedDbRequest(DEFAULT_NAMESPACE, "/")).data;
    assert.equal(devEmptyAfter, null, "DEV-01: Empty development namespace must stay null");
    const devStatsEmpty = summarizeDevRequests(proxy.log);
    assert.equal(
      devStatsEmpty.PUT +
        devStatsEmpty.PATCH +
        devStatsEmpty.POST +
        devStatsEmpty.DELETE +
        devStatsEmpty.rulesWrites,
      0
    );
    summary.push({
      id: "DEV-01",
      status: "PASS",
      detail: `Empty dev DB stayed null; devRequests=${JSON.stringify(devStatsEmpty)}`,
    });

    // -----------------------------------------------------------------------
    // REVIEW-01 / DEV-02: Development namespace pre-populated with Task311IsolationProbe
    // -----------------------------------------------------------------------
    if (onPhaseStart) await onPhaseStart("REVIEW-01");
    const probeSeed = { Task311IsolationProbe: { existing: "must survive" } };
    await emulator.guardedDbRequest(DEFAULT_NAMESPACE, "/", "PUT", probeSeed);
    const rulesBeforeR1 = (await emulator.guardedDbRequest(DEFAULT_NAMESPACE, "/.settings/rules")).raw;
    proxy.clearLog();

    const accRun = await runGuardedChild(
      process.execPath,
      [ACCEPTANCE_SCRIPT, "--emulator-url", proxy.origin],
      { cwd: PROJECT_ROOT }
    );
    assert.equal(accRun.status, 0, `Acceptance failed:\n${accRun.stdout}\n${accRun.stderr}`);

    const regRun1 = await runGuardedNodeTests(proxy.origin);
    assert.equal(regRun1.status, 0, `Regression failed:\n${regRun1.stdout}\n${regRun1.stderr}`);

    const devAfterR1 = (await emulator.guardedDbRequest(DEFAULT_NAMESPACE, "/")).data;
    const rulesAfterR1 = (await emulator.guardedDbRequest(DEFAULT_NAMESPACE, "/.settings/rules")).raw;
    assert.equal(
      deepEqualNormalized(probeSeed, devAfterR1).equal,
      true,
      "REVIEW-01: Task311IsolationProbe was mutated/deleted!"
    );
    assert.equal(rulesAfterR1, rulesBeforeR1, "REVIEW-01: Development Rules changed!");
    const devStatsR1 = summarizeDevRequests(proxy.log);
    assert.equal(
      devStatsR1.PUT + devStatsR1.PATCH + devStatsR1.POST + devStatsR1.DELETE + devStatsR1.rulesWrites,
      0
    );
    summary.push({
      id: "REVIEW-01 (DEV-02)",
      status: "PASS",
      detail: `Task311IsolationProbe survived untouched; devRequests=${JSON.stringify(devStatsR1)}`,
    });

    // -----------------------------------------------------------------------
    // DEV-03 & DEV-04: Rich development data (Users, Roles, Orders, custom) survives 2 consecutive runs
    // -----------------------------------------------------------------------
    if (onPhaseStart) await onPhaseStart("DEV-03");
    const richDevSeed = {
      Task311IsolationProbe: { existing: "must survive" },
      Users: { dev_user_01: { name: "Demo Dev User" } },
      Roles: { dev_user_01: "CUSTOMER" },
      Orders: { dev_order_01: { status: "CONFIRMED", totalVnd: 150000 } },
      Category: { dev_cat_01: { id: "dev_cat_01", name: "Custom Dev Category" } },
      CustomConfig: { featureFlag: true, revision: 7 },
    };
    await emulator.guardedDbRequest(DEFAULT_NAMESPACE, "/", "PUT", richDevSeed);
    proxy.clearLog();

    const repeat1 = await runGuardedNodeTests(proxy.origin);
    const repeat2 = await runGuardedNodeTests(proxy.origin);
    assert.equal(repeat1.status, 0, `Repeat run #1 failed:\n${repeat1.stdout}\n${repeat1.stderr}`);
    assert.equal(repeat2.status, 0, `Repeat run #2 failed:\n${repeat2.stdout}\n${repeat2.stderr}`);

    const devAfterRich = (await emulator.guardedDbRequest(DEFAULT_NAMESPACE, "/")).data;
    assert.equal(
      deepEqualNormalized(richDevSeed, devAfterRich).equal,
      true,
      "DEV-03/04: Rich dev data mutated!"
    );
    const devStatsRich = summarizeDevRequests(proxy.log);
    assert.equal(
      devStatsRich.PUT +
        devStatsRich.PATCH +
        devStatsRich.POST +
        devStatsRich.DELETE +
        devStatsRich.rulesWrites,
      0
    );
    summary.push({
      id: "DEV-03 & DEV-04",
      status: "PASS",
      detail: `All 6 dev root nodes survived 2 consecutive full runs; devRequests=${JSON.stringify(devStatsRich)}`,
    });

    // -----------------------------------------------------------------------
    // REVIEW-02: Acceptance CLI given development namespace -> rejected BEFORE any network request
    // -----------------------------------------------------------------------
    if (onPhaseStart) await onPhaseStart("REVIEW-02");
    proxy.clearLog();
    const accDevCli = await runGuardedChild(
      process.execPath,
      [ACCEPTANCE_SCRIPT, "--emulator-url", proxy.origin, "--namespace", DEFAULT_NAMESPACE],
      { cwd: PROJECT_ROOT }
    );
    assert.notEqual(accDevCli.status, 0, "REVIEW-02: Acceptance CLI must fail for development namespace");
    assert.match(accDevCli.stderr, /TEST_NAMESPACE_GUARD_ERROR/);
    assert.equal(proxy.log.length, 0, `REVIEW-02: Expected 0 proxy requests, got ${proxy.log.length}`);
    const devAfterR2 = (await emulator.guardedDbRequest(DEFAULT_NAMESPACE, "/")).data;
    assert.equal(deepEqualNormalized(richDevSeed, devAfterR2).equal, true);
    summary.push({
      id: "REVIEW-02",
      status: "PASS",
      detail: `CLI exit=${accDevCli.status} (TEST_NAMESPACE_GUARD_ERROR), proxyRequests=0, dev data 100% intact`,
    });

    // -----------------------------------------------------------------------
    // REVIEW-03: Rules containing string `.write: "true"` rejected BEFORE modifying target namespace
    // -----------------------------------------------------------------------
    if (onPhaseStart) await onPhaseStart("REVIEW-03");
    const review03Ns = "demo-uilovefoodapp-test-review03-rtdb";
    const vulnProofNs = "demo-uilovefoodapp-test-vulnproof-rtdb";
    const stringTrueRules = {
      rules: {
        ".read": false,
        ".write": false,
        Category: { ".read": true, ".write": "true" },
        Foods: { ".read": true, ".write": "true" },
        StoreSettings: { ".read": true, ".write": "true" },
      },
    };
    const badRulesFile = path.join(fixtureDir, "string-true.rules.json");
    fs.writeFileSync(badRulesFile, JSON.stringify(stringTrueRules, null, 2), "utf8");

    const rawRulesPut = await emulator.guardedDbRequest(
      vulnProofNs,
      "/.settings/rules",
      "PUT",
      stringTrueRules
    );
    assert.equal(rawRulesPut.status, 200);
    const guestProofWrite = await emulator.guardedDbRequest(
      vulnProofNs,
      "/Foods/food_001/priceVnd",
      "PUT",
      1,
      { auth: null }
    );
    assert.equal(
      guestProofWrite.status,
      200,
      "Confirmed Firebase Emulator accepts string '.write':'true' as public write"
    );

    const { dbOrigin: verifiedDbOriginR3 } = await emulator.getVerifiedWriteEndpoint();
    const setupR3 = await runGuardedChild(
      process.execPath,
      [IMPORT_SCRIPT, "--emulator-url", verifiedDbOriginR3, "--namespace", review03Ns],
      { cwd: PROJECT_ROOT }
    );
    assert.equal(setupR3.status, 0);
    const r3RulesBefore = (await emulator.guardedDbRequest(review03Ns, "/.settings/rules")).raw;
    proxy.clearLog();

    const blockedR3 = await runGuardedChild(
      process.execPath,
      [IMPORT_SCRIPT, "--emulator-url", proxy.origin, "--namespace", review03Ns, "--rules", badRulesFile],
      { cwd: PROJECT_ROOT }
    );
    assert.equal(blockedR3.status, 1, "REVIEW-03: Importer must reject string '.write':'true' rules");
    assert.match(blockedR3.stderr, /RULES_ERROR/);
    assert.equal(
      proxy.log.length,
      0,
      "REVIEW-03: Expected 0 requests to Emulator when unsafe Rules are rejected"
    );
    const r3RulesAfter = (await emulator.guardedDbRequest(review03Ns, "/.settings/rules")).raw;
    assert.equal(r3RulesAfter, r3RulesBefore, "REVIEW-03: Target namespace Rules must remain unchanged");
    const guestCheckR3 = await emulator.guardedDbRequest(review03Ns, "/Foods/food_001/priceVnd", "PUT", 1, {
      auth: null,
    });
    assert.equal(
      guestCheckR3.status,
      401,
      "REVIEW-03: Guest write on target namespace remains blocked (401)"
    );
    summary.push({
      id: "REVIEW-03",
      status: "PASS",
      detail: `Confirmed Emulator honors string ".write":"true" (guest PUT=200 on proof ns), while importer rejected exit=1 (RULES_ERROR) with 0 requests and target guest PUT stayed 401`,
    });

    // -----------------------------------------------------------------------
    // REVIEW-04: Fake local HTTP server returning HTML 200 -> rejected with ZERO write requests
    // -----------------------------------------------------------------------
    if (onPhaseStart) await onPhaseStart("REVIEW-04");
    await emulator.assertStillOwned();
    const htmlLog = [];
    const htmlServer = http.createServer((req, res) => {
      htmlLog.push({ method: req.method.toUpperCase(), url: req.url });
      res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" });
      res.end("<!doctype html><html><body>Fake Local Service</body></html>");
    });
    await new Promise((resolve) => htmlServer.listen(0, "127.0.0.1", resolve));
    const htmlPort = htmlServer.address().port;
    try {
      const r4 = await runGuardedChild(
        process.execPath,
        [
          IMPORT_SCRIPT,
          "--emulator-url",
          `http://127.0.0.1:${htmlPort}`,
          "--namespace",
          "demo-uilovefoodapp-test-review04-rtdb",
        ],
        { cwd: PROJECT_ROOT }
      );
      assert.equal(r4.status, 1);
      assert.match(r4.stderr, /EMULATOR_VERIFICATION_ERROR/);
      const writeReqs = htmlLog.filter((r) => WRITE_METHODS.has(r.method));
      assert.equal(
        writeReqs.length,
        0,
        `REVIEW-04: Fake HTML server received write requests: ${JSON.stringify(writeReqs)}`
      );
      assert.equal(htmlLog.length, 1);
      assert.equal(htmlLog[0].method, "GET");
      summary.push({
        id: "REVIEW-04",
        status: "PASS",
        detail: `Fake HTML 200 rejected exit=1 (EMULATOR_VERIFICATION_ERROR); totalRequests=1 (GET only), writeRequests=0`,
      });
    } finally {
      await new Promise((resolve) => htmlServer.close(() => resolve()));
    }

    // -----------------------------------------------------------------------
    // REVIEW-05: PATCH succeeds on real Emulator, then GET /Category.json drops TCP socket
    // -----------------------------------------------------------------------
    if (onPhaseStart) await onPhaseStart("REVIEW-05");
    const review05Ns = "demo-uilovefoodapp-test-review05-rtdb";
    await emulator.guardedDbRequest(review05Ns, "/Foods/food_001/priceVnd", "PUT", 77777);
    proxy.clearLog();
    proxy.faultState.dropGetCategoryOnce = true;

    const r5 = await runGuardedChild(
      process.execPath,
      [IMPORT_SCRIPT, "--emulator-url", proxy.origin, "--namespace", review05Ns],
      { cwd: PROJECT_ROOT }
    );
    assert.equal(r5.status, 1);
    assert.match(r5.stderr, /READBACK_CONNECTION_ERROR/);
    assert.match(r5.stderr, /seedWriteState=committed_patch_succeeded/);

    const independentPrice = (await emulator.guardedDbRequest(review05Ns, "/Foods/food_001/priceVnd")).data;
    assert.equal(
      independentPrice,
      89000,
      "REVIEW-05: Independent GET must prove PATCH actually committed Foods to Emulator"
    );
    const patchEntry = proxy.log.find((e) => e.method === "PATCH" && e.pathname === "/.json");
    const droppedGetEntry = proxy.log.find(
      (e) => e.method === "GET" && e.pathname === "/Category.json" && e.faultInjected
    );
    assert.equal(patchEntry?.status, 200);
    assert.ok(droppedGetEntry, "Expected proxy fault injection on GET /Category.json");
    summary.push({
      id: "REVIEW-05",
      status: "PASS",
      detail: `Proxy observed PATCH=200 then dropped GET /Category.json; CLI exit=1 (READBACK_CONNECTION_ERROR, seedWriteState=committed_patch_succeeded); independent GET confirmed Foods.food_001.priceVnd=89000`,
    });

    // -----------------------------------------------------------------------
    // NS-12 (LIVE): Deliberate developer import to development namespace on owned isolated Emulator
    // -----------------------------------------------------------------------
    if (onPhaseStart) await onPhaseStart("NS-12");
    const { dbOrigin: verifiedDbOriginNs12 } = await emulator.getVerifiedWriteEndpoint();
    const devImportCli = await runGuardedChild(
      process.execPath,
      [IMPORT_SCRIPT, "--emulator-url", verifiedDbOriginNs12, "--namespace", DEFAULT_NAMESPACE],
      { cwd: PROJECT_ROOT }
    );
    assert.equal(
      devImportCli.status,
      0,
      `NS-12 live import failed:\n${devImportCli.stdout}\n${devImportCli.stderr}`
    );
    const devFoodCount = Object.keys(
      (await emulator.guardedDbRequest(DEFAULT_NAMESPACE, "/Foods")).data || {}
    ).length;
    const devProbePreserved = (await emulator.guardedDbRequest(DEFAULT_NAMESPACE, "/Task311IsolationProbe"))
      .data;
    assert.equal(devFoodCount, 64);
    assert.deepEqual(devProbePreserved, { existing: "must survive" });
    summary.push({
      id: "NS-12 (LIVE)",
      status: "PASS",
      detail: `Standard importer deliberately imported 64 foods into ${DEFAULT_NAMESPACE} on owned dbPort=${emulator.dbPort} (exit=0) while preserving Task311IsolationProbe`,
    });

    if (logOutput) {
      console.log(
        `=== INDEPENDENT VERIFICATION HARNESS RESULTS (OWNED EMULATOR dbPort=${emulator.dbPort}, hubPort=${emulator.hubPort}, dbPid=${emulator.dbPid}) ===`
      );
      for (const s of summary) {
        console.log(`[${s.status}] ${s.id} => ${s.detail}`);
      }
      console.log(`\nTOTAL: ${summary.length} | PASS: ${summary.length} | FAIL: 0`);
    }
    return {
      summary,
      dbPort: emulator.dbPort,
      hubPort: emulator.hubPort,
      dbPid: emulator.dbPid,
      fixtureDir,
    };
  } catch (err) {
    primaryError = err;
    if (logOutput) {
      const emuOut = emulator?.getOutput?.();
      if (emuOut) {
        console.error("--- Isolated Emulator Output Tail ---\n" + emuOut.slice(-1500));
      }
    }
    throw err;
  } finally {
    const cleanupErrors = [];
    if (proxy) {
      try {
        await proxy.close();
      } catch (proxyErr) {
        cleanupErrors.push(proxyErr);
      }
    }
    if (emulator) {
      try {
        await emulator.stop();
      } catch (stopErr) {
        cleanupErrors.push(stopErr);
      }
    }
    try {
      fs.rmSync(fixtureDir, { recursive: true, force: true });
    } catch (rmErr) {
      cleanupErrors.push(rmErr);
    }
    if (cleanupErrors.length > 0) {
      if (primaryError) {
        primaryError.cleanupErrors = cleanupErrors;
      } else {
        throw cleanupErrors[0];
      }
    }
  }
}

const isMainModule = process.argv[1] && path.resolve(process.argv[1]) === path.resolve(__filename);

if (isMainModule) {
  runVerificationHarness().catch((err) => {
    console.error("[INDEPENDENT VERIFICATION FAILED]", err);
    process.exitCode = 1;
  });
}
