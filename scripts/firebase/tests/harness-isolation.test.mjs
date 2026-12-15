import assert from "node:assert/strict";
import { EventEmitter } from "node:events";
import fs from "node:fs";
import http from "node:http";
import { createRequire, syncBuiltinESMExports } from "node:module";
import net from "node:net";
import test from "node:test";
const WRITE_METHODS = new Set(["PUT", "PATCH", "POST", "DELETE"]);
const nodeRequire = createRequire(import.meta.url);
const cjsChildProcess = nodeRequire("node:child_process");

// Arm the OS-kill boundary guard BEFORE dynamically loading harness-lifecycle.mjs or
// verify-review-findings.mjs so NO real taskkill / kill / process.kill can ever execute
// during module evaluation or mock tests. Only explicit real-Emulator lifecycle tests
// temporarily enable real OS termination via `withRealOsKillAllowedForRealEmulator(...)`.
const origSpawn = cjsChildProcess.spawn;
const origSpawnSync = cjsChildProcess.spawnSync;
const origProcessKill = process.kill;
let activeOsGuard = { mode: "throw", attempts: null, sim: null };

cjsChildProcess.spawn = function boundaryGuardedSpawn(command, args, options) {
  if (activeOsGuard.sim) {
    if (typeof activeOsGuard.sim.onSpawn === "function") {
      return activeOsGuard.sim.onSpawn(command, args, options);
    }
    throw new Error(`UNEXPECTED_OS_COMMAND_IN_SIMULATION: Blocked spawn(${String(command)})`);
  }
  return origSpawn.call(this, command, args, options);
};

cjsChildProcess.spawnSync = function boundaryGuardedSpawnSync(command, args, options) {
  const cmd = String(command || "").toLowerCase();
  if (activeOsGuard.sim) {
    if (typeof activeOsGuard.sim.onSpawnSync === "function") {
      return activeOsGuard.sim.onSpawnSync(command, args, options);
    }
    throw new Error(
      `UNEXPECTED_OS_COMMAND_IN_SIMULATION: Blocked spawnSync(${String(command)}, ${JSON.stringify(args || [])})`
    );
  }
  if (cmd.includes("taskkill") || cmd === "kill") {
    if (activeOsGuard.mode === "allow_real_emulator_test") {
      return origSpawnSync.call(this, command, args, options);
    }
    const attempt = {
      boundary: "child_process.spawnSync",
      command: String(command),
      args: Array.isArray(args) ? [...args] : [],
    };
    if (activeOsGuard.attempts) activeOsGuard.attempts.push(attempt);
    if (activeOsGuard.mode === "record_only") {
      return { status: 0, signal: null, error: undefined, stdout: "", stderr: "", pid: 0 };
    }
    throw new Error(`OS_KILL_BOUNDARY_VIOLATION: Blocked real spawnSync(${JSON.stringify(attempt)})`);
  }
  return origSpawnSync.call(this, command, args, options);
};
syncBuiltinESMExports();

process.kill = function boundaryGuardedProcessKill(pid, signal) {
  if (activeOsGuard.sim) {
    if (typeof activeOsGuard.sim.onPosixKill === "function") {
      return activeOsGuard.sim.onPosixKill(pid, signal);
    }
    throw new Error(`UNEXPECTED_OS_COMMAND_IN_SIMULATION: Blocked process.kill(${pid}, ${String(signal)})`);
  }
  if (activeOsGuard.mode === "allow_real_emulator_test") {
    return origProcessKill.call(this, pid, signal);
  }
  const attempt = { boundary: "process.kill", pid, signal };
  if (activeOsGuard.attempts) activeOsGuard.attempts.push(attempt);
  if (activeOsGuard.mode === "record_only") {
    return true;
  }
  throw new Error(`OS_KILL_BOUNDARY_VIOLATION: Blocked real process.kill(${JSON.stringify(attempt)})`);
};

const { DEFAULT_PROJECT_ID, DEFAULT_RULES_PATH, ImportError, verifyFirebaseEmulator } = await import(
  "../emulator-safety.mjs"
);
const {
  allocateDistinctLoopbackPorts,
  captureProcessIdentity,
  DEFAULT_PROCESS_ADAPTER,
  isOwnedProcessAlive,
  isProcessIdentityMatch,
  killProcessTree,
  queryProcessIdentity,
  resolveProcessAdapter,
  startOwnedIsolatedEmulator,
  verifyOwnedProcessState,
  withOwnedIsolatedEmulator,
} = await import("../harness-lifecycle.mjs");
const { runVerificationHarness } = await import("../verify-review-findings.mjs");

function createFakeProcess(pid) {
  const proc = new EventEmitter();
  proc.pid = pid;
  proc.stdout = new EventEmitter();
  proc.stderr = new EventEmitter();
  return proc;
}

/**
 * Creates a coupled fake process adapter (`{ spawn, killProcessTree }`) with spies recording every
 * spawned fake process and every cleanup termination call so fake PIDs NEVER reach real OS calls.
 */
function createFakeProcessAdapter(onSpawn) {
  const spawned = [];
  const killedCalls = [];
  const processAdapter = {
    spawn(tmpDir, cfgPath, projectId, ports) {
      const proc = onSpawn(tmpDir, cfgPath, projectId, ports);
      spawned.push({ pid: proc.pid, proc, tmpDir, ports });
      return proc;
    },
    killProcessTree(pid, proc) {
      killedCalls.push({ pid, proc });
    },
  };
  return { processAdapter, spawned, killedCalls };
}

/**
 * Scopes the pre-armed OS-kill boundary guard for a mock test, counting every attempted real OS
 * termination call (`taskkill`, `kill`, `process.kill`) and throwing by default so mock tests
 * prove 0 real OS termination calls on both Windows and POSIX paths.
 */
async function withOsKillBoundaryGuard(fn, { allowAndRecordOnly = false } = {}) {
  const prevGuard = activeOsGuard;
  const osKillAttempts = [];
  activeOsGuard = {
    mode: allowAndRecordOnly ? "record_only" : "throw",
    attempts: osKillAttempts,
  };
  try {
    return await fn({ osKillAttempts });
  } finally {
    activeOsGuard = prevGuard;
  }
}

/**
 * Temporarily unlocks real OS process termination ONLY for tests that start and stop a genuine
 * Firebase RTDB Emulator owned by the current test session.
 */
async function withRealOsKillAllowedForRealEmulator(fn) {
  const prevGuard = activeOsGuard;
  activeOsGuard = { mode: "allow_real_emulator_test", attempts: null };
  try {
    return await fn();
  } finally {
    activeOsGuard = prevGuard;
  }
}

function isRealOsProcessRunning(pid) {
  if (!Number.isInteger(pid) || pid <= 0) return false;
  if (process.platform === "win32") {
    const res = cjsChildProcess.spawnSync(
      "powershell",
      [
        "-NoProfile",
        "-Command",
        `if (Get-Process -Id ${pid} -ErrorAction SilentlyContinue) { Write-Output 'ALIVE' } else { Write-Output 'GONE' }`,
      ],
      { encoding: "utf8" }
    );
    return res.status === 0 && res.stdout.trim() === "ALIVE";
  }
  const res = cjsChildProcess.spawnSync("ps", ["-p", String(pid), "-o", "pid="], { encoding: "utf8" });
  return res.status === 0 && res.stdout.trim().length > 0;
}

async function assertPortBindable(port) {
  const srv = net.createServer();
  try {
    await new Promise((resolve, reject) => {
      srv.once("error", reject);
      srv.listen(port, "127.0.0.1", resolve);
    });
  } finally {
    await new Promise((resolve) => srv.close(() => resolve()));
  }
}

/**
 * Starts a local simulated pre-existing RTDB + Hub server pair on ephemeral ports,
 * recording every HTTP request so we can assert ZERO writes reach the pre-existing server.
 */
async function withPreExistingSimulatedInstance(
  { devData = null, rulesText = '{"rules":{".read":false,".write":false}}' },
  fn
) {
  const dbRequests = [];
  const hubRequests = [];
  let currentDevData = structuredClone(devData);
  let currentRulesText = rulesText;

  const dbServer = http.createServer((req, res) => {
    const method = req.method.toUpperCase();
    const u = new URL(req.url, "http://127.0.0.1");
    dbRequests.push({ method, pathname: u.pathname, ns: u.searchParams.get("ns") });

    if (method === "GET" && u.pathname === "/.inspect/databases.json") {
      res.writeHead(200, {
        "Content-Type": "application/json; charset=utf-8",
        "x-firebase-project-id": "fake-server",
        "x-firebase-uuid": "preexisting-instance-uuid",
      });
      res.end(JSON.stringify([{ name: "demo-uilovefoodapp-default-rtdb" }]));
      return;
    }
    if (method === "GET" && u.pathname === "/.settings/rules.json") {
      res.writeHead(200, { "Content-Type": "application/json; charset=utf-8" });
      res.end(currentRulesText);
      return;
    }
    if (method === "GET" && u.pathname === "/.json") {
      res.writeHead(200, { "Content-Type": "application/json; charset=utf-8" });
      res.end(JSON.stringify(currentDevData));
      return;
    }
    let body = "";
    req.on("data", (d) => {
      body += d.toString();
    });
    req.on("end", () => {
      if (u.pathname === "/.settings/rules.json") currentRulesText = body;
      else currentDevData = { corruptedByHarness: true };
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ ok: true }));
    });
  });

  const hubServer = http.createServer((req, res) => {
    hubRequests.push({ method: req.method.toUpperCase(), url: req.url });
    res.writeHead(200, { "Content-Type": "application/json; charset=utf-8" });
    res.end(
      JSON.stringify({
        hub: { host: "127.0.0.1", port: hubServer.address().port },
        database: { host: "127.0.0.1", port: dbServer.address().port, pid: 999991 },
      })
    );
  });

  await new Promise((r) => dbServer.listen(0, "127.0.0.1", r));
  await new Promise((r) => hubServer.listen(0, "127.0.0.1", r));
  const dbPort = dbServer.address().port;
  const hubPort = hubServer.address().port;

  try {
    return await fn({
      dbPort,
      hubPort,
      dbRequests,
      hubRequests,
      getDevData: () => currentDevData,
      getRulesText: () => currentRulesText,
    });
  } finally {
    await new Promise((r) => dbServer.close(() => r()));
    await new Promise((r) => hubServer.close(() => r()));
  }
}

test("A1-01 & A1-02: Pre-existing RTDB (both empty dev DB and populated dev DB) receives ZERO write requests when spawned Emulator fails startup or hits port conflict", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    for (const scenario of [
      {
        label: "empty dev DB + port conflict",
        devData: null,
        makeStderr: (p) => `Error: Port ${p} is not open on 127.0.0.1`,
        expectedCode: "HARNESS_PORT_CONFLICT_ERROR",
      },
      {
        label: "populated dev DB + early exit",
        devData: { Task311IsolationProbe: { existing: "must survive" }, Users: { u1: { name: "Alice" } } },
        makeStderr: () => "Fatal JVM startup error",
        expectedCode: "HARNESS_STARTUP_ERROR",
      },
    ]) {
      await withPreExistingSimulatedInstance(
        { devData: scenario.devData },
        async ({ dbPort, hubPort, dbRequests, getDevData, getRulesText }) => {
          const initialRules = getRulesText();
          let spawnedTmpDir = null;
          const { processAdapter, killedCalls } = createFakeProcessAdapter((tmpDir) => {
            spawnedTmpDir = tmpDir;
            const proc = createFakeProcess(55501);
            setTimeout(() => {
              proc.stderr.emit("data", Buffer.from(scenario.makeStderr(dbPort)));
              proc.emit("exit", 1, null);
            }, 30);
            return proc;
          });

          await assert.rejects(
            () =>
              startOwnedIsolatedEmulator({
                ports: { dbPort, hubPort, loggingPort: hubPort + 100 },
                maxPortRetries: 0,
                startupTimeoutMs: 3000,
                pollIntervalMs: 50,
                processAdapter,
              }),
            (err) => err instanceof ImportError && err.code === scenario.expectedCode,
            `Failed for ${scenario.label}`
          );

          const writes = dbRequests.filter((r) => WRITE_METHODS.has(r.method));
          assert.equal(
            writes.length,
            0,
            `${scenario.label}: pre-existing RTDB must receive 0 write requests`
          );
          assert.deepEqual(
            getDevData(),
            scenario.devData,
            `${scenario.label}: pre-existing dev data must remain identical`
          );
          assert.equal(
            getRulesText(),
            initialRules,
            `${scenario.label}: pre-existing Rules must remain identical`
          );
          assert.equal(
            killedCalls.length,
            0,
            `${scenario.label}: already-exited fake child must not be killed again`
          );
          assert.equal(
            fs.existsSync(spawnedTmpDir),
            false,
            `${scenario.label}: temporary directory must be cleaned up`
          );
        }
      );
    }
    assert.equal(osKillAttempts.length, 0, "Mock startup-failure tests must make 0 real OS kill calls");
  });
});

test("A1-03 & A1-04: Foreign Hub PID ownership mismatch and startup timeout abort immediately with ZERO writes, invoke fake cleanup spy once, and clean up temp dir", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    // A1-03: Hub reports PID 999991 which is NOT owned by our spawned process 55502
    await withPreExistingSimulatedInstance(
      { devData: { Users: { kept: true } } },
      async ({ dbPort, hubPort, dbRequests, getDevData }) => {
        let spawnedTmpDir = null;
        let fakeProc = null;
        const { processAdapter, killedCalls } = createFakeProcessAdapter((tmpDir) => {
          spawnedTmpDir = tmpDir;
          fakeProc = createFakeProcess(55502);
          setTimeout(
            () => fakeProc.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort}`)),
            20
          );
          return fakeProc;
        });

        await assert.rejects(
          () =>
            startOwnedIsolatedEmulator({
              ports: { dbPort, hubPort, loggingPort: hubPort + 101 },
              maxPortRetries: 0,
              startupTimeoutMs: 2000,
              pollIntervalMs: 40,
              checkPidDescendantImpl: async () => false,
              processAdapter,
            }),
          (err) => err instanceof ImportError && err.code === "HARNESS_OWNERSHIP_ERROR"
        );

        assert.equal(dbRequests.filter((r) => WRITE_METHODS.has(r.method)).length, 0);
        assert.deepEqual(getDevData(), { Users: { kept: true } });
        assert.equal(killedCalls.length, 1, "Alive fake child must be stopped via fake cleanup spy once");
        assert.equal(killedCalls[0].pid, 55502);
        assert.equal(killedCalls[0].proc, fakeProc);
        assert.equal(fs.existsSync(spawnedTmpDir), false);
      }
    );

    // A1-04: Process hangs and never prints readiness -> HARNESS_STARTUP_TIMEOUT_ERROR, 0 writes
    await withPreExistingSimulatedInstance({ devData: null }, async ({ dbPort, hubPort, dbRequests }) => {
      let spawnedTmpDir = null;
      let fakeProc = null;
      const { processAdapter, killedCalls } = createFakeProcessAdapter((tmpDir) => {
        spawnedTmpDir = tmpDir;
        fakeProc = createFakeProcess(55503);
        return fakeProc;
      });

      await assert.rejects(
        () =>
          startOwnedIsolatedEmulator({
            ports: { dbPort, hubPort, loggingPort: hubPort + 102 },
            maxPortRetries: 0,
            startupTimeoutMs: 250,
            pollIntervalMs: 40,
            processAdapter,
          }),
        (err) => err instanceof ImportError && err.code === "HARNESS_STARTUP_TIMEOUT_ERROR"
      );

      assert.equal(dbRequests.filter((r) => WRITE_METHODS.has(r.method)).length, 0);
      assert.equal(killedCalls.length, 1, "Timed-out alive fake child must be stopped via fake spy once");
      assert.equal(killedCalls[0].pid, 55503);
      assert.equal(killedCalls[0].proc, fakeProc);
      assert.equal(fs.existsSync(spawnedTmpDir), false);
    });

    assert.equal(osKillAttempts.length, 0, "A1-03 & A1-04 must make 0 real OS kill calls");
  });
});

test("A1-05 & A1-06: Dynamic port allocation picks distinct ports, retries port-bind race, verifies owned startup, and aborts on mid-run process exit without killing already-exited proc", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    const [p1, p2, p3] = await allocateDistinctLoopbackPorts(3);
    assert.equal(new Set([p1, p2, p3]).size, 3, "Allocated ports must be distinct");

    await withPreExistingSimulatedInstance({ devData: null }, async ({ dbPort, hubPort }) => {
      let procRef = null;
      const { processAdapter, killedCalls } = createFakeProcessAdapter(() => {
        procRef = createFakeProcess(55504);
        setTimeout(
          () => procRef.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort}`)),
          25
        );
        return procRef;
      });

      const handle = await startOwnedIsolatedEmulator({
        ports: { dbPort, hubPort, loggingPort: hubPort + 103 },
        maxPortRetries: 0,
        startupTimeoutMs: 3000,
        pollIntervalMs: 40,
        checkPidDescendantImpl: async (childPid, ancestorPid) => childPid === 999991 && ancestorPid === 55504,
        processAdapter,
      });

      try {
        assert.equal(handle.dbPort, dbPort);
        assert.equal(handle.hubPort, hubPort);
        assert.equal(handle.dbPid, 999991);
        await handle.assertStillOwned();

        // Simulate mid-run process crash -> assertStillOwned MUST immediately throw HARNESS_OWNERSHIP_ERROR
        procRef.emit("exit", 137, null);
        await assert.rejects(
          () => handle.assertStillOwned(),
          (err) => err instanceof ImportError && err.code === "HARNESS_OWNERSHIP_ERROR"
        );
      } finally {
        await handle.stop();
      }
      assert.equal(killedCalls.length, 0, "Already-exited child must not trigger killProcessTree");
      assert.equal(fs.existsSync(handle.tmpDir), false);
    });

    // Also verify retry on dynamic port-bind race allocates fresh ports on attempt 2
    const seenDbPorts = [];
    let retryAttempts = 0;
    const { processAdapter: retryAdapter, killedCalls: retryKilled } = createFakeProcessAdapter(
      (_tmpDir, _cfgPath, _projectId, allocatedPorts) => {
        retryAttempts++;
        seenDbPorts.push(allocatedPorts.dbPort);
        const proc = createFakeProcess(55510 + retryAttempts);
        setTimeout(() => {
          proc.stderr.emit(
            "data",
            Buffer.from(`Error: Port ${allocatedPorts.dbPort} is not open on 127.0.0.1`)
          );
          proc.emit("exit", 1, null);
        }, 20);
        return proc;
      }
    );

    await assert.rejects(
      () =>
        startOwnedIsolatedEmulator({
          maxPortRetries: 1,
          startupTimeoutMs: 2000,
          pollIntervalMs: 30,
          processAdapter: retryAdapter,
        }),
      (err) => err instanceof ImportError && err.code === "HARNESS_PORT_CONFLICT_ERROR"
    );
    assert.equal(retryAttempts, 2, "Port-bind race should retry once with freshly allocated ports");
    assert.notEqual(seenDbPorts[0], seenDbPorts[1], "Retry attempt must allocate a distinct fresh port");
    assert.equal(retryKilled.length, 0);
    assert.equal(osKillAttempts.length, 0, "A1-05 & A1-06 must make 0 real OS kill calls");
  });
});

/**
 * Starts a controllable simulated RTDB + Hub server pair that supports mutating Hub/DB
 * ownership state mid-session AFTER startup succeeds, while tracking every HTTP write request.
 */
async function withControllableSimulatedEmulator(fn) {
  const dbRequests = [];
  const hubRequests = [];
  const state = {
    hubMode: "healthy", // "healthy" | "missing_database" | "http_500" | "closed"
    reportedDbPid: 999991,
    devData: null,
    rulesByNs: new Map(),
  };

  const dbServer = http.createServer((req, res) => {
    const method = req.method.toUpperCase();
    const u = new URL(req.url, "http://127.0.0.1");
    const ns = u.searchParams.get("ns") || "demo-uilovefoodapp-default-rtdb";
    dbRequests.push({ method, pathname: u.pathname, ns });

    if (method === "GET" && u.pathname === "/.inspect/databases.json") {
      res.writeHead(200, {
        "Content-Type": "application/json; charset=utf-8",
        "x-firebase-project-id": "demo-uilovefoodapp",
        "x-firebase-uuid": "controllable-sim-uuid",
      });
      res.end(JSON.stringify([{ name: ns }]));
      return;
    }
    if (method === "GET" && u.pathname === "/.settings/rules.json") {
      res.writeHead(200, { "Content-Type": "application/json; charset=utf-8" });
      res.end(state.rulesByNs.get(ns) || '{"rules":{".read":false,".write":false}}');
      return;
    }
    if (method === "GET" && u.pathname === "/.json") {
      res.writeHead(200, { "Content-Type": "application/json; charset=utf-8" });
      res.end(JSON.stringify(state.devData));
      return;
    }

    let body = "";
    req.on("data", (d) => {
      body += d.toString();
    });
    req.on("end", () => {
      if (u.pathname === "/.settings/rules.json") {
        state.rulesByNs.set(ns, body);
      } else if (u.pathname === "/.json" && ns === "demo-uilovefoodapp-default-rtdb") {
        state.devData = body ? JSON.parse(body) : null;
      }
      res.writeHead(200, { "Content-Type": "application/json; charset=utf-8" });
      res.end(body || "null");
    });
  });

  const hubServer = http.createServer((req, res) => {
    hubRequests.push({ method: req.method.toUpperCase(), url: req.url });
    if (state.hubMode === "http_500") {
      res.writeHead(500, { "Content-Type": "text/plain" });
      res.end("Hub error");
      return;
    }
    if (state.hubMode === "missing_database") {
      res.writeHead(200, { "Content-Type": "application/json; charset=utf-8" });
      res.end(
        JSON.stringify({
          hub: { host: "127.0.0.1", port: hubServer.address().port },
        })
      );
      return;
    }
    res.writeHead(200, { "Content-Type": "application/json; charset=utf-8" });
    res.end(
      JSON.stringify({
        hub: { host: "127.0.0.1", port: hubServer.address().port },
        database: { host: "127.0.0.1", port: dbServer.address().port, pid: state.reportedDbPid },
      })
    );
  });

  await new Promise((r) => dbServer.listen(0, "127.0.0.1", r));
  await new Promise((r) => hubServer.listen(0, "127.0.0.1", r));
  const dbPort = dbServer.address().port;
  const hubPort = hubServer.address().port;
  let hubClosed = false;

  const closeHubNow = async () => {
    if (hubClosed) return;
    hubClosed = true;
    state.hubMode = "closed";
    await new Promise((r) => hubServer.close(() => r()));
  };

  try {
    return await fn({
      dbPort,
      hubPort,
      state,
      dbRequests,
      hubRequests,
      closeHubNow,
    });
  } finally {
    await new Promise((r) => dbServer.close(() => r()));
    await closeHubNow();
  }
}

test("P3-03-01: Default assertStillOwned() always re-verifies Hub, PID, and process ancestry even while CLI stays alive", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state, hubRequests }) => {
      let owned = true;
      let fakeProc = null;
      const { processAdapter, killedCalls } = createFakeProcessAdapter(() => {
        fakeProc = createFakeProcess(55601);
        setTimeout(
          () => fakeProc.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort}`)),
          20
        );
        return fakeProc;
      });

      const handle = await startOwnedIsolatedEmulator({
        ports: { dbPort, hubPort, loggingPort: hubPort + 110 },
        maxPortRetries: 0,
        startupTimeoutMs: 3000,
        pollIntervalMs: 30,
        checkPidDescendantImpl: async () => owned,
        processAdapter,
      });

      try {
        const hubCallsAfterStartup = hubRequests.length;
        await handle.assertStillOwned();
        assert.ok(
          hubRequests.length > hubCallsAfterStartup,
          "Default assertStillOwned() must query Emulator Hub"
        );

        state.reportedDbPid = 888888;
        await assert.rejects(
          () => handle.assertStillOwned(),
          (err) => err instanceof ImportError && err.code === "HARNESS_OWNERSHIP_ERROR"
        );

        state.reportedDbPid = 999991;
        owned = false;
        await assert.rejects(
          () => handle.assertStillOwned(),
          (err) => err instanceof ImportError && err.code === "HARNESS_OWNERSHIP_ERROR"
        );
      } finally {
        await handle.stop();
        await handle.stop(); // second stop() must be idempotent
      }

      assert.equal(killedCalls.length, 1, "stop() called twice must invoke cleanup spy exactly once");
      assert.equal(killedCalls[0].pid, 55601);
      assert.equal(killedCalls[0].proc, fakeProc);
      assert.equal(fs.existsSync(handle.tmpDir), false);
    });
    assert.equal(osKillAttempts.length, 0);
  });
});

test("P3-03-02: Real harness write path aborts with ZERO writes to replacement DB when DB PID changes before root PUT fixture", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state, dbRequests }) => {
      let spawnedTmpDir = null;
      let fakeProc = null;
      let writesAfterOwnershipLoss = [];
      let ownershipLost = false;
      let childSpawnsAfterLoss = 0;

      const { processAdapter, killedCalls } = createFakeProcessAdapter((tmpDir) => {
        spawnedTmpDir = tmpDir;
        fakeProc = createFakeProcess(55602);
        setTimeout(
          () => fakeProc.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort}`)),
          20
        );
        return fakeProc;
      });

      await assert.rejects(
        () =>
          runVerificationHarness({
            logOutput: false,
            startEmulatorImpl: (opts) =>
              startOwnedIsolatedEmulator({
                ...opts,
                ports: { dbPort, hubPort, loggingPort: hubPort + 111 },
                maxPortRetries: 0,
                startupTimeoutMs: 3000,
                pollIntervalMs: 30,
                checkPidDescendantImpl: async (childPid, ancestorPid) =>
                  childPid === 999991 && ancestorPid === 55602,
                processAdapter,
              }),
            runChildImpl: async () => {
              if (ownershipLost) childSpawnsAfterLoss++;
              return { status: 0, stdout: "", stderr: "" };
            },
            onPhaseStart: async (phase) => {
              if (phase === "REVIEW-01") {
                dbRequests.length = 0;
                ownershipLost = true;
                state.reportedDbPid = 777777;
              }
            },
          }),
        (err) => err instanceof ImportError && err.code === "HARNESS_OWNERSHIP_ERROR"
      );

      writesAfterOwnershipLoss = dbRequests.filter((r) => WRITE_METHODS.has(r.method));
      assert.equal(
        writesAfterOwnershipLoss.length,
        0,
        `Expected 0 write requests (including PUT /) after DB PID swap, got: ${JSON.stringify(writesAfterOwnershipLoss)}`
      );
      assert.equal(childSpawnsAfterLoss, 0, "No dependent child steps may spawn after ownership loss");
      assert.equal(state.devData, null, "Replacement dev DB must remain completely untouched");
      assert.equal(killedCalls.length, 1);
      assert.equal(killedCalls[0].pid, 55602);
      assert.equal(killedCalls[0].proc, fakeProc);
      assert.equal(fs.existsSync(spawnedTmpDir), false, "Harness must clean up temp dir on ownership abort");
    });
    assert.equal(osKillAttempts.length, 0);
  });
});

test("P3-03-03: Real harness write path blocks PUT /.settings/rules with ZERO writes when DB ancestry is lost mid-session", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state, dbRequests }) => {
      let owned = true;
      let spawnedTmpDir = null;
      let fakeProc = null;
      let writesAfterLoss = [];
      let ownershipLost = false;
      let childSpawnsAfterLoss = 0;

      const { processAdapter, killedCalls } = createFakeProcessAdapter((tmpDir) => {
        spawnedTmpDir = tmpDir;
        fakeProc = createFakeProcess(55603);
        setTimeout(
          () => fakeProc.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort}`)),
          20
        );
        return fakeProc;
      });

      await assert.rejects(
        () =>
          runVerificationHarness({
            logOutput: false,
            startEmulatorImpl: (opts) =>
              startOwnedIsolatedEmulator({
                ...opts,
                ports: { dbPort, hubPort, loggingPort: hubPort + 112 },
                maxPortRetries: 0,
                startupTimeoutMs: 3000,
                pollIntervalMs: 30,
                checkPidDescendantImpl: async () => owned,
                processAdapter,
              }),
            runChildImpl: async (_cmd, args) => {
              if (ownershipLost) childSpawnsAfterLoss++;
              if (args.includes("--namespace") && args.includes("demo-uilovefoodapp-default-rtdb")) {
                return { status: 1, stdout: "", stderr: "TEST_NAMESPACE_GUARD_ERROR" };
              }
              return { status: 0, stdout: "", stderr: "" };
            },
            onPhaseStart: async (phase) => {
              if (phase === "REVIEW-03") {
                dbRequests.length = 0;
                ownershipLost = true;
                owned = false;
              }
            },
          }),
        (err) => err instanceof ImportError && err.code === "HARNESS_OWNERSHIP_ERROR"
      );

      writesAfterLoss = dbRequests.filter((r) => WRITE_METHODS.has(r.method));
      assert.equal(
        writesAfterLoss.length,
        0,
        `Expected 0 write requests (including PUT /.settings/rules) after ancestry loss, got: ${JSON.stringify(writesAfterLoss)}`
      );
      assert.equal(childSpawnsAfterLoss, 0);
      assert.equal(state.rulesByNs.has("demo-uilovefoodapp-test-vulnproof-rtdb"), false);
      assert.equal(killedCalls.length, 1);
      assert.equal(killedCalls[0].pid, 55603);
      assert.equal(killedCalls[0].proc, fakeProc);
      assert.equal(fs.existsSync(spawnedTmpDir), false);
    });
    assert.equal(osKillAttempts.length, 0);
  });
});

test("P3-03-04: Real harness blocks write-capable subprocess handoff when Hub disconnects or drops database entry mid-session", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    for (const failureMode of ["hub_closed", "missing_database"]) {
      await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state, dbRequests, closeHubNow }) => {
        let spawnedTmpDir = null;
        let fakeProc = null;
        let childSpawnCount = 0;
        const { processAdapter, killedCalls } = createFakeProcessAdapter((tmpDir) => {
          spawnedTmpDir = tmpDir;
          fakeProc = createFakeProcess(55604);
          setTimeout(
            () => fakeProc.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort}`)),
            20
          );
          return fakeProc;
        });

        await assert.rejects(
          () =>
            runVerificationHarness({
              logOutput: false,
              startEmulatorImpl: (opts) =>
                startOwnedIsolatedEmulator({
                  ...opts,
                  ports: { dbPort, hubPort, loggingPort: hubPort + 113 },
                  maxPortRetries: 0,
                  startupTimeoutMs: 3000,
                  pollIntervalMs: 30,
                  checkPidDescendantImpl: async () => true,
                  processAdapter,
                }),
              runChildImpl: async () => {
                childSpawnCount++;
                return { status: 0, stdout: "", stderr: "" };
              },
              onPhaseStart: async (phase) => {
                if (phase === "DEV-01") {
                  dbRequests.length = 0;
                  if (failureMode === "hub_closed") {
                    await closeHubNow();
                  } else {
                    state.hubMode = "missing_database";
                  }
                }
              },
            }),
          (err) => err instanceof ImportError && err.code === "HARNESS_OWNERSHIP_ERROR",
          `Expected HARNESS_OWNERSHIP_ERROR for mode=${failureMode}`
        );

        const writes = dbRequests.filter((r) => WRITE_METHODS.has(r.method));
        assert.equal(writes.length, 0, `${failureMode}: Expected 0 write requests to replacement DB`);
        assert.equal(
          childSpawnCount,
          0,
          `${failureMode}: Must NOT hand off endpoint to write-capable subprocess`
        );
        assert.equal(killedCalls.length, 1, `${failureMode}: Fake spy must be invoked exactly once`);
        assert.equal(killedCalls[0].pid, 55604);
        assert.equal(killedCalls[0].proc, fakeProc);
        assert.equal(fs.existsSync(spawnedTmpDir), false, `${failureMode}: Temp dir must be cleaned up`);
      });
    }
    assert.equal(osKillAttempts.length, 0);
  });
});

test("P2-01-01: Fail-closed config guard rejects fake spawn without matching fake cleanup BEFORE spawning or invoking OS kill", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    let spawnCount = 0;
    const fakeSpawn = () => {
      spawnCount++;
      return createFakeProcess(55701);
    };

    // 1. Custom spawnImpl without killProcessTreeImpl
    await assert.rejects(
      () => startOwnedIsolatedEmulator({ spawnImpl: fakeSpawn, startupTimeoutMs: 200 }),
      (err) => err instanceof ImportError && err.code === "HARNESS_CLEANUP_CONFIG_ERROR"
    );

    // 2. Custom spawnImpl explicitly paired with real OS killProcessTree
    await assert.rejects(
      () =>
        startOwnedIsolatedEmulator({
          spawnImpl: fakeSpawn,
          killProcessTreeImpl: killProcessTree,
          startupTimeoutMs: 200,
        }),
      (err) => err instanceof ImportError && err.code === "HARNESS_CLEANUP_CONFIG_ERROR"
    );

    // 3. processAdapter missing killProcessTree
    assert.throws(
      () => resolveProcessAdapter({ processAdapter: { spawn: fakeSpawn } }),
      (err) => err instanceof ImportError && err.code === "HARNESS_CLEANUP_CONFIG_ERROR"
    );

    // 4. processAdapter pairing fake spawn with real OS killProcessTree
    assert.throws(
      () =>
        resolveProcessAdapter({
          processAdapter: { spawn: fakeSpawn, killProcessTree },
        }),
      (err) => err instanceof ImportError && err.code === "HARNESS_CLEANUP_CONFIG_ERROR"
    );

    assert.equal(spawnCount, 0, "Fail-closed guard must reject BEFORE calling spawn()");
    assert.equal(osKillAttempts.length, 0, "Fail-closed guard must trigger 0 OS kill calls");
  });
});

test("P2-01-02: Fake cleanup spy covers normal stop, double stop, already-exited child, mid-session exception, and propagates spy errors without swallowing", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    // Case A: Mid-session exception during usage -> finally stop() cleans up spy once & removes tmpDir
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort }) => {
      let fakeProc = null;
      const { processAdapter, killedCalls } = createFakeProcessAdapter(() => {
        fakeProc = createFakeProcess(55702);
        setTimeout(
          () => fakeProc.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort}`)),
          20
        );
        return fakeProc;
      });
      const handle = await startOwnedIsolatedEmulator({
        ports: { dbPort, hubPort, loggingPort: hubPort + 120 },
        maxPortRetries: 0,
        startupTimeoutMs: 2000,
        pollIntervalMs: 30,
        checkPidDescendantImpl: async () => true,
        processAdapter,
      });

      await assert.rejects(async () => {
        try {
          throw new Error("Simulated mid-session consumer exception");
        } finally {
          await handle.stop();
          await handle.stop(); // idempotent second call
        }
      }, /Simulated mid-session consumer exception/);

      assert.equal(killedCalls.length, 1);
      assert.equal(killedCalls[0].pid, 55702);
      assert.equal(killedCalls[0].proc, fakeProc);
      assert.equal(fs.existsSync(handle.tmpDir), false);
    });

    // Case B: Cleanup spy throws on first attempt -> stop() MUST propagate it (never swallow),
    // keep isStopped() === false and preserve tmpDir until a retry stop() actually succeeds
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort }) => {
      let fakeProc = null;
      let shouldFailKill = true;
      let killAttempts = 0;
      const handle = await startOwnedIsolatedEmulator({
        ports: { dbPort, hubPort, loggingPort: hubPort + 121 },
        maxPortRetries: 0,
        startupTimeoutMs: 2000,
        pollIntervalMs: 30,
        checkPidDescendantImpl: async () => true,
        processAdapter: {
          spawn: () => {
            fakeProc = createFakeProcess(55703);
            setTimeout(
              () => fakeProc.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort}`)),
              20
            );
            return fakeProc;
          },
          killProcessTree: () => {
            killAttempts++;
            if (shouldFailKill) {
              throw new Error("Simulated cleanup spy failure");
            }
          },
        },
      });

      await assert.rejects(() => handle.stop(), /Simulated cleanup spy failure/);
      assert.equal(handle.isStopped(), false, "Must NOT mark stopped when cleanup fails");
      assert.equal(
        fs.existsSync(handle.tmpDir),
        true,
        "tmpDir must be preserved for diagnostics when termination fails"
      );

      shouldFailKill = false;
      await handle.stop();
      assert.equal(killAttempts, 2, "Retry stop() must actually retry termination");
      assert.equal(handle.isStopped(), true);
      assert.equal(fs.existsSync(handle.tmpDir), false, "tmpDir must be deleted once stop succeeds");
    });

    assert.equal(osKillAttempts.length, 0);
  });
});

test("P2-01-03: OS-boundary tripwire detects real killProcessTree on both Windows and POSIX while mock lifecycle executes 0 OS kills", async () => {
  // 1. Tripwire self-check: prove OS-boundary guard catches BOTH Windows (taskkill) and POSIX (process.kill)
  await withOsKillBoundaryGuard(
    async ({ osKillAttempts }) => {
      killProcessTree(55801, { platform: "win32" });
      killProcessTree(55802, { platform: "linux" });

      assert.equal(osKillAttempts.length, 2, "Tripwire must intercept both Windows and POSIX paths");
      assert.equal(osKillAttempts[0].boundary, "child_process.spawnSync");
      assert.equal(osKillAttempts[0].command, "taskkill");
      assert.deepEqual(osKillAttempts[0].args, ["/PID", "55801", "/T", "/F"]);
      assert.equal(osKillAttempts[1].boundary, "process.kill");
      assert.equal(osKillAttempts[1].pid, 55802);
      assert.equal(osKillAttempts[1].signal, "SIGTERM");
    },
    { allowAndRecordOnly: true }
  );

  // 2. Prove strict throwing guard immediately fails if real killProcessTree is ever wired back
  await withOsKillBoundaryGuard(async () => {
    assert.throws(() => killProcessTree(55803, { platform: "win32" }), /OS_KILL_BOUNDARY_VIOLATION/);
    assert.throws(() => killProcessTree(55804, { platform: "linux" }), /OS_KILL_BOUNDARY_VIOLATION/);
  });

  // 3. Prove mock harness lifecycle triggers 0 OS kills under strict throwing guard
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort }) => {
      const { processAdapter, killedCalls } = createFakeProcessAdapter(() => createFakeProcess(55805));
      await assert.rejects(
        () =>
          startOwnedIsolatedEmulator({
            ports: { dbPort, hubPort, loggingPort: hubPort + 125 },
            maxPortRetries: 0,
            startupTimeoutMs: 150,
            pollIntervalMs: 30,
            processAdapter,
          }),
        (err) => err instanceof ImportError && err.code === "HARNESS_STARTUP_TIMEOUT_ERROR"
      );
      assert.equal(killedCalls.length, 1);
      assert.equal(killedCalls[0].pid, 55805);
    });
    assert.equal(osKillAttempts.length, 0);
  });
});

test("P2-01-04: Real Firebase RTDB Emulator lifecycle with default adapter guarantees cleanup via withOwnedIsolatedEmulator, stops only its own process, releases ports/tmpDir, and preserves external Emulator", async () => {
  assert.equal(typeof DEFAULT_PROCESS_ADAPTER.spawn, "function");
  assert.equal(typeof DEFAULT_PROCESS_ADAPTER.killProcessTree, "function");

  await withRealOsKillAllowedForRealEmulator(async () => {
    let captured = null;
    await withOwnedIsolatedEmulator(
      {
        rulesPath: DEFAULT_RULES_PATH,
        projectId: DEFAULT_PROJECT_ID,
      },
      async (handle) => {
        const { dbPort, hubPort, dbPid, ownerPid, tmpDir } = handle;
        captured = { dbPort, hubPort, dbPid, ownerPid, tmpDir };
        assert.ok(Number.isInteger(ownerPid) && ownerPid > 0, "Expected valid spawned ownerPid");
        assert.ok(Number.isInteger(dbPid) && dbPid > 0, "Expected valid Hub-reported dbPid");
        assert.equal(fs.existsSync(tmpDir), true, "Temp dir must exist while owned Emulator is running");
        assert.equal(
          isRealOsProcessRunning(dbPid),
          true,
          `Owned RTDB PID ${dbPid} must be alive before stop()`
        );

        // Verify live Hub + PID ownership before stop
        await handle.assertStillOwned();
        await handle.stop();
        await handle.stop(); // idempotent second stop()
        assert.equal(handle.isStopped(), true);
      }
    );

    assert.equal(
      isRealOsProcessRunning(captured.dbPid),
      false,
      `Owned RTDB PID ${captured.dbPid} must already be terminated after stop() verifies exit`
    );
    assert.equal(fs.existsSync(captured.tmpDir), false, "Temp dir must be removed after stop()");
    await assertPortBindable(captured.dbPort);
    await assertPortBindable(captured.hubPort);

    // If a separate external test Emulator is configured, verify it was NOT disturbed
    if (process.env.FOODAPP_TEST_EMULATOR_URL) {
      await verifyFirebaseEmulator(process.env.FOODAPP_TEST_EMULATOR_URL, DEFAULT_PROJECT_ID);
    }
  });
});

test("P3-01-01: withOwnedIsolatedEmulator always executes cleanup on post-startup ownership/assertion failure and preserves original error if cleanup also fails", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    // Subcase A: assertStillOwned() fails after startup -> cleanup runs once, tmpDir removed, original error preserved
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state }) => {
      let fakeProc = null;
      let stopCalls = 0;
      let capturedTmpDir = null;
      const { processAdapter, killedCalls } = createFakeProcessAdapter(() => {
        fakeProc = createFakeProcess(55901);
        setTimeout(
          () => fakeProc.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort}`)),
          20
        );
        return fakeProc;
      });

      await assert.rejects(
        () =>
          withOwnedIsolatedEmulator(
            {
              ports: { dbPort, hubPort, loggingPort: hubPort + 130 },
              maxPortRetries: 0,
              startupTimeoutMs: 2000,
              pollIntervalMs: 30,
              checkPidDescendantImpl: async () => true,
              processAdapter,
            },
            async (handle) => {
              capturedTmpDir = handle.tmpDir;
              const origStop = handle.stop;
              handle.stop = async () => {
                stopCalls++;
                return origStop();
              };
              // Force assertStillOwned() to fail right after startup
              state.hubMode = "missing_database";
              await handle.assertStillOwned();
            }
          ),
        (err) => err instanceof ImportError && err.code === "HARNESS_OWNERSHIP_ERROR"
      );

      assert.equal(stopCalls, 1, "Cleanup stop() must run exactly once on ownership failure");
      assert.equal(killedCalls.length, 1);
      assert.equal(killedCalls[0].pid, 55901);
      assert.equal(killedCalls[0].proc, fakeProc);
      assert.equal(fs.existsSync(capturedTmpDir), false, "tmpDir must be deleted after cleanup");
    });

    // Subcase B: Post-startup assertion fails AND cleanup ALSO fails -> original assertion error preserved with cleanupError attached
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort }) => {
      let fakeProc = null;
      let stopCalls = 0;
      let capturedHandle = null;
      let failKill = true;

      const errCaught = await withOwnedIsolatedEmulator(
        {
          ports: { dbPort, hubPort, loggingPort: hubPort + 131 },
          maxPortRetries: 0,
          startupTimeoutMs: 2000,
          pollIntervalMs: 30,
          checkPidDescendantImpl: async () => true,
          processAdapter: {
            spawn: () => {
              fakeProc = createFakeProcess(55902);
              setTimeout(
                () => fakeProc.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort}`)),
                20
              );
              return fakeProc;
            },
            killProcessTree: () => {
              if (failKill) {
                throw new ImportError("HARNESS_CLEANUP_ERROR", "Simulated secondary cleanup failure", {
                  stage: "harness_cleanup",
                });
              }
            },
          },
        },
        async (handle) => {
          capturedHandle = handle;
          const origStop = handle.stop;
          handle.stop = async () => {
            stopCalls++;
            return origStop();
          };
          assert.equal(1, 2, "Primary post-startup assertion failure");
        }
      ).catch((e) => e);

      assert.equal(errCaught.code, "ERR_ASSERTION", "Primary assertion error must NOT be masked");
      assert.match(errCaught.message, /Primary post-startup assertion failure/);
      assert.equal(errCaught.cleanupError?.code, "HARNESS_CLEANUP_ERROR");
      assert.equal(stopCalls, 1);
      assert.equal(capturedHandle.isStopped(), false);
      assert.equal(fs.existsSync(capturedHandle.tmpDir), true);

      // Clean up temporary directory by retrying once kill succeeds
      failKill = false;
      await capturedHandle.stop();
      assert.equal(fs.existsSync(capturedHandle.tmpDir), false);
    });

    assert.equal(osKillAttempts.length, 0);
  });
});

test("P3-01-02: Real Firebase RTDB Emulator cleans up PID, ports, and tmpDir when post-startup assertion fails inside withOwnedIsolatedEmulator", async () => {
  await withRealOsKillAllowedForRealEmulator(async () => {
    let captured = null;
    let stopCalls = 0;

    await assert.rejects(
      () =>
        withOwnedIsolatedEmulator(
          {
            rulesPath: DEFAULT_RULES_PATH,
            projectId: DEFAULT_PROJECT_ID,
          },
          async (handle) => {
            captured = {
              dbPort: handle.dbPort,
              hubPort: handle.hubPort,
              dbPid: handle.dbPid,
              ownerPid: handle.ownerPid,
              tmpDir: handle.tmpDir,
            };
            const origStop = handle.stop;
            handle.stop = async () => {
              stopCalls++;
              return origStop();
            };

            assert.equal(isRealOsProcessRunning(handle.dbPid), true);
            await handle.assertStillOwned();
            // Intentionally trigger post-startup ownership/assertion failure
            throw new ImportError("SIMULATED_POST_STARTUP_ASSERTION_FAILURE", "Simulated ownership failure", {
              stage: "test_injected_failure",
            });
          }
        ),
      (err) => err instanceof ImportError && err.code === "SIMULATED_POST_STARTUP_ASSERTION_FAILURE"
    );

    assert.equal(stopCalls, 1, "Real Emulator cleanup stop() must run exactly once on failure");
    assert.equal(
      isRealOsProcessRunning(captured.dbPid),
      false,
      `Real owned RTDB PID ${captured.dbPid} must have exited after failure cleanup`
    );
    assert.equal(fs.existsSync(captured.tmpDir), false, "Real Emulator tmpDir must be deleted");
    await assertPortBindable(captured.dbPort);
    await assertPortBindable(captured.hubPort);

    if (process.env.FOODAPP_TEST_EMULATOR_URL) {
      await verifyFirebaseEmulator(process.env.FOODAPP_TEST_EMULATOR_URL, DEFAULT_PROJECT_ID);
    }
  });
});

test("P3-02-01: killProcessTree checks error/status/signal and distinguishes already-exited child from real failure on Windows and POSIX with 0 OS calls", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    // 1. Windows: taskkill returns EACCES + status 1
    assert.throws(
      () =>
        killProcessTree(56001, {
          platform: "win32",
          spawnSyncImpl: () => ({
            status: 1,
            signal: null,
            error: Object.assign(new Error("spawnSync taskkill EACCES"), { code: "EACCES" }),
            stdout: "",
            stderr: "",
          }),
        }),
      (err) =>
        err instanceof ImportError &&
        err.code === "HARNESS_CLEANUP_ERROR" &&
        err.details?.errorCode === "EACCES" &&
        err.details?.status === 1
    );

    // 2. Windows: taskkill returns status 1 ("Access is denied")
    assert.throws(
      () =>
        killProcessTree(56002, {
          platform: "win32",
          spawnSyncImpl: () => ({
            status: 1,
            signal: null,
            error: undefined,
            stdout: "",
            stderr: "ERROR: Access is denied.",
          }),
          isProcessAliveImpl: () => true,
        }),
      (err) =>
        err instanceof ImportError &&
        err.code === "HARNESS_CLEANUP_ERROR" &&
        err.details?.status === 1 &&
        err.details?.stillAlive === true
    );

    // 3. Windows: taskkill returns bare status 1 (empty stderr) -> MUST fail
    assert.throws(
      () =>
        killProcessTree(56003, {
          platform: "win32",
          spawnSyncImpl: () => ({ status: 1, signal: null, stdout: "", stderr: "" }),
          isProcessAliveImpl: () => false,
        }),
      (err) => err instanceof ImportError && err.code === "HARNESS_CLEANUP_ERROR" && err.details?.status === 1
    );

    // 4. Windows: taskkill terminated by signal
    assert.throws(
      () =>
        killProcessTree(56004, {
          platform: "win32",
          spawnSyncImpl: () => ({ status: null, signal: "SIGKILL", stdout: "", stderr: "" }),
        }),
      (err) =>
        err instanceof ImportError &&
        err.code === "HARNESS_CLEANUP_ERROR" &&
        err.details?.signal === "SIGKILL"
    );

    // 5. Windows: child already exited (status 128 + not found + confirmed not alive) -> succeeds cleanly
    const winAlreadyExited = killProcessTree(56005, {
      platform: "win32",
      spawnSyncImpl: () => ({
        status: 128,
        signal: null,
        stdout: "",
        stderr: 'ERROR: The process "56005" not found.',
      }),
      isProcessAliveImpl: () => false,
    });
    assert.equal(winAlreadyExited.terminated, true);
    assert.equal(winAlreadyExited.alreadyExited, true);

    // 6. Windows: status 128 but process STILL alive -> MUST fail
    assert.throws(
      () =>
        killProcessTree(56006, {
          platform: "win32",
          spawnSyncImpl: () => ({
            status: 128,
            signal: null,
            stdout: "",
            stderr: 'ERROR: The process "56006" not found.',
          }),
          isProcessAliveImpl: () => true,
        }),
      (err) => err instanceof ImportError && err.code === "HARNESS_CLEANUP_ERROR"
    );

    // 7. POSIX: ESRCH means child already exited -> succeeds cleanly
    const posixExited = killProcessTree(56007, {
      platform: "linux",
      processKillImpl: () => {
        throw Object.assign(new Error("kill ESRCH"), { code: "ESRCH" });
      },
    });
    assert.equal(posixExited.terminated, true);
    assert.equal(posixExited.alreadyExited, true);

    // 8. POSIX: EPERM / EACCES -> MUST fail with HARNESS_CLEANUP_ERROR
    assert.throws(
      () =>
        killProcessTree(56008, {
          platform: "linux",
          processKillImpl: () => {
            throw Object.assign(new Error("kill EPERM"), { code: "EPERM" });
          },
        }),
      (err) =>
        err instanceof ImportError &&
        err.code === "HARNESS_CLEANUP_ERROR" &&
        err.details?.errorCode === "EPERM"
    );

    // 9. Invalid PID rejected
    assert.throws(
      () => killProcessTree(-1, { platform: "win32", spawnSyncImpl: () => ({ status: 0 }) }),
      (err) => err instanceof ImportError && err.code === "HARNESS_CLEANUP_ERROR"
    );

    assert.equal(osKillAttempts.length, 0);
  });
});

test("P3-02-02: stop() rejects on EACCES/status 1 and timeout, preserves tmpDir, deduplicates concurrent stop(), retries safely, and guards against PID reuse with 0 OS calls", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    // Subcase A: Simulated taskkill returns status 1 + EACCES (reviewer's exact scenario)
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort }) => {
      let fakeProc = null;
      let alive = true;
      let taskkillMode = "eacces";
      let killCalls = 0;

      const handle = await startOwnedIsolatedEmulator({
        ports: { dbPort, hubPort, loggingPort: hubPort + 140 },
        maxPortRetries: 0,
        startupTimeoutMs: 2000,
        pollIntervalMs: 30,
        cleanupTimeoutMs: 250,
        cleanupPollIntervalMs: 20,
        checkPidDescendantImpl: async () => true,
        processAdapter: {
          spawn: () => {
            fakeProc = createFakeProcess(56101);
            setTimeout(
              () => fakeProc.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort}`)),
              20
            );
            return fakeProc;
          },
          killProcessTree: (pid, proc, ctx) => {
            killCalls++;
            if (taskkillMode === "eacces") {
              return killProcessTree(pid, {
                platform: "win32",
                spawnSyncImpl: () => ({
                  status: 1,
                  signal: null,
                  error: Object.assign(new Error("spawnSync taskkill EACCES"), { code: "EACCES" }),
                  stdout: "",
                  stderr: "",
                }),
                ownerContext: ctx?.ownerContext,
              });
            }
            alive = false;
            proc.emit("exit", 0, null);
            return { terminated: true, alreadyExited: false, status: 0, signal: null };
          },
          isProcessAlive: () => alive,
        },
      });

      // First stop() MUST reject, keep isStopped()=false and preserve tmpDir
      await assert.rejects(
        () => handle.stop(),
        (err) =>
          err instanceof ImportError &&
          err.code === "HARNESS_CLEANUP_ERROR" &&
          err.details?.errorCode === "EACCES" &&
          err.details?.tmpDir === handle.tmpDir
      );
      assert.equal(handle.isStopped(), false);
      assert.equal(fs.existsSync(handle.tmpDir), true, "tmpDir must stay intact when stop() fails");

      // Second stop() MUST ALSO reject (never resolve silently while process still alive!)
      await assert.rejects(
        () => handle.stop(),
        (err) => err instanceof ImportError && err.code === "HARNESS_CLEANUP_ERROR"
      );
      assert.equal(killCalls, 2);
      assert.equal(handle.isStopped(), false);
      assert.equal(fs.existsSync(handle.tmpDir), true);

      // Third stop() after failure clears -> succeeds, deletes tmpDir, marks stopped
      taskkillMode = "ok";
      await handle.stop();
      assert.equal(killCalls, 3);
      assert.equal(handle.isStopped(), true);
      assert.equal(fs.existsSync(handle.tmpDir), false);

      // Fourth stop() -> idempotent no-op (does NOT invoke kill again)
      await handle.stop();
      assert.equal(killCalls, 3);
    });

    // Subcase B: Process does NOT exit within cleanupTimeoutMs -> HARNESS_CLEANUP_TIMEOUT_ERROR,
    // preserves tmpDir; once child emits exit later, retry stop() cleans tmpDir WITHOUT killing reused PID
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort }) => {
      let fakeProc = null;
      let alive = true;
      let killCalls = 0;

      const handle = await startOwnedIsolatedEmulator({
        ports: { dbPort, hubPort, loggingPort: hubPort + 141 },
        maxPortRetries: 0,
        startupTimeoutMs: 2000,
        pollIntervalMs: 30,
        cleanupTimeoutMs: 120,
        cleanupPollIntervalMs: 20,
        checkPidDescendantImpl: async () => true,
        processAdapter: {
          spawn: () => {
            fakeProc = createFakeProcess(56102);
            setTimeout(
              () => fakeProc.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort}`)),
              20
            );
            return fakeProc;
          },
          killProcessTree: () => {
            killCalls++;
            // Simulate kill command returning 0 while process stubbornly stays alive
            return { terminated: true, alreadyExited: false, status: 0, signal: null };
          },
          isProcessAlive: () => alive,
        },
      });

      await assert.rejects(
        () => handle.stop(),
        (err) =>
          err instanceof ImportError &&
          err.code === "HARNESS_CLEANUP_TIMEOUT_ERROR" &&
          Array.isArray(err.details?.remainingPids) &&
          err.details.remainingPids.includes(56102) &&
          err.details.tmpDir === handle.tmpDir
      );
      assert.equal(killCalls, 1);
      assert.equal(handle.isStopped(), false);
      assert.equal(fs.existsSync(handle.tmpDir), true);

      // Now child actually exits (PID could be reused by OS!) -> retry stop() must NOT call kill again
      alive = false;
      fakeProc.emit("exit", 0, null);
      await handle.stop();
      assert.equal(killCalls, 1, "Must NOT re-kill an already-exited PID that could be reused");
      assert.equal(handle.isStopped(), true);
      assert.equal(fs.existsSync(handle.tmpDir), false);
    });

    // Subcase C: Concurrent stop() calls share the same in-flight cleanup promise (single kill call)
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort }) => {
      let fakeProc = null;
      let alive = true;
      let killCalls = 0;

      const handle = await startOwnedIsolatedEmulator({
        ports: { dbPort, hubPort, loggingPort: hubPort + 142 },
        maxPortRetries: 0,
        startupTimeoutMs: 2000,
        pollIntervalMs: 30,
        cleanupTimeoutMs: 1000,
        cleanupPollIntervalMs: 20,
        checkPidDescendantImpl: async () => true,
        processAdapter: {
          spawn: () => {
            fakeProc = createFakeProcess(56103);
            setTimeout(
              () => fakeProc.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort}`)),
              20
            );
            return fakeProc;
          },
          killProcessTree: async (_pid, proc) => {
            killCalls++;
            await new Promise((r) => setTimeout(r, 60));
            alive = false;
            proc.emit("exit", 0, null);
          },
          isProcessAlive: () => alive,
        },
      });

      await Promise.all([handle.stop(), handle.stop(), handle.stop()]);
      assert.equal(killCalls, 1, "Concurrent stop() calls must deduplicate into a single kill call");
      assert.equal(handle.isStopped(), true);
      assert.equal(fs.existsSync(handle.tmpDir), false);
    });

    // Subcase D: PID identity verification rejects reused PID with different CreationDate/CommandLine
    const originalIdentity = {
      pid: 56104,
      parentPid: 100,
      name: "java.exe",
      creationDate: "2026-12-14T08:00:00.0000000Z",
      commandLine: "java -jar firebase-database-emulator.jar --port 59999",
    };
    const reusedIdentity = {
      pid: 56104,
      parentPid: 200,
      name: "notepad.exe",
      creationDate: "2026-12-14T08:05:00.0000000Z",
      commandLine: "notepad.exe",
    };
    assert.equal(isProcessIdentityMatch(originalIdentity, originalIdentity), true);
    assert.equal(isProcessIdentityMatch(reusedIdentity, originalIdentity), false);
    assert.equal(
      isOwnedProcessAlive(56104, originalIdentity, {
        platform: "win32",
        spawnSyncImpl: () => ({ status: 0, stdout: JSON.stringify(reusedIdentity), stderr: "" }),
      }),
      false,
      "Reused PID with different identity must NOT be treated as our owned process"
    );

    assert.equal(osKillAttempts.length, 0);
  });
});

test("P3-02-03: resolveProcessAdapter rejects missing, wrong-type, contradictory, and mismatched default/fake adapter configs BEFORE allocating resources or spawning", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    let spawnCount = 0;
    const fakeSpawn = () => {
      spawnCount++;
      return createFakeProcess(56201);
    };
    const fakeKill = () => {};

    const invalidConfigs = [
      { label: "fake spawnImpl alone", cfg: { spawnImpl: fakeSpawn } },
      {
        label: "fake killProcessTreeImpl alone (default spawn + fake kill)",
        cfg: { killProcessTreeImpl: fakeKill },
      },
      { label: "default spawnImpl alone", cfg: { spawnImpl: DEFAULT_PROCESS_ADAPTER.spawn } },
      { label: "default killProcessTreeImpl alone", cfg: { killProcessTreeImpl: killProcessTree } },
      {
        label: "fake spawnImpl + real killProcessTreeImpl",
        cfg: { spawnImpl: fakeSpawn, killProcessTreeImpl: killProcessTree },
      },
      {
        label: "default spawnImpl + fake killProcessTreeImpl",
        cfg: { spawnImpl: DEFAULT_PROCESS_ADAPTER.spawn, killProcessTreeImpl: fakeKill },
      },
      { label: "non-function spawnImpl", cfg: { spawnImpl: "bad", killProcessTreeImpl: fakeKill } },
      { label: "non-function killProcessTreeImpl", cfg: { spawnImpl: fakeSpawn, killProcessTreeImpl: 123 } },
      { label: "string processAdapter", cfg: { processAdapter: "invalid" } },
      { label: "number processAdapter", cfg: { processAdapter: 42 } },
      { label: "array processAdapter", cfg: { processAdapter: [] } },
      { label: "empty processAdapter", cfg: { processAdapter: {} } },
      { label: "processAdapter missing killProcessTree", cfg: { processAdapter: { spawn: fakeSpawn } } },
      { label: "processAdapter missing spawn", cfg: { processAdapter: { killProcessTree: fakeKill } } },
      {
        label: "processAdapter default spawn + fake kill",
        cfg: { processAdapter: { spawn: DEFAULT_PROCESS_ADAPTER.spawn, killProcessTree: fakeKill } },
      },
      {
        label: "processAdapter fake spawn + real kill",
        cfg: { processAdapter: { spawn: fakeSpawn, killProcessTree } },
      },
      {
        label: "processAdapter wrong isProcessAlive type",
        cfg: { processAdapter: { spawn: fakeSpawn, killProcessTree: fakeKill, isProcessAlive: "nope" } },
      },
      {
        label: "contradictory processAdapter + spawnImpl",
        cfg: { processAdapter: DEFAULT_PROCESS_ADAPTER, spawnImpl: fakeSpawn },
      },
      {
        label: "contradictory processAdapter + killProcessTreeImpl",
        cfg: {
          processAdapter: { spawn: fakeSpawn, killProcessTree: fakeKill },
          killProcessTreeImpl: fakeKill,
        },
      },
    ];

    for (const { label, cfg } of invalidConfigs) {
      assert.throws(
        () => resolveProcessAdapter(cfg),
        (err) => err instanceof ImportError && err.code === "HARNESS_CLEANUP_CONFIG_ERROR",
        `Expected HARNESS_CLEANUP_CONFIG_ERROR for ${label}`
      );
      await assert.rejects(
        () => startOwnedIsolatedEmulator({ ...cfg, startupTimeoutMs: 200 }),
        (err) => err instanceof ImportError && err.code === "HARNESS_CLEANUP_CONFIG_ERROR",
        `startOwnedIsolatedEmulator must reject ${label}`
      );
    }

    // Valid default configs still resolve cleanly
    const resolvedDefault1 = resolveProcessAdapter({});
    assert.equal(resolvedDefault1.isDefault, true);
    assert.equal(resolvedDefault1.spawn, DEFAULT_PROCESS_ADAPTER.spawn);
    assert.equal(resolvedDefault1.killProcessTree, killProcessTree);

    const resolvedDefault2 = resolveProcessAdapter({ processAdapter: DEFAULT_PROCESS_ADAPTER });
    assert.equal(resolvedDefault2.isDefault, true);

    const resolvedDefault3 = resolveProcessAdapter({
      spawnImpl: DEFAULT_PROCESS_ADAPTER.spawn,
      killProcessTreeImpl: killProcessTree,
    });
    assert.equal(resolvedDefault3.isDefault, true);

    const resolvedFake = resolveProcessAdapter({ spawnImpl: fakeSpawn, killProcessTreeImpl: fakeKill });
    assert.equal(resolvedFake.isDefault, false);

    assert.equal(spawnCount, 0, "Invalid adapter configs must trigger 0 spawns");
    assert.equal(osKillAttempts.length, 0, "Invalid adapter configs must trigger 0 OS kills");
  });
});

/**
 * Runs a platform-faithful simulated OS process table at the pre-loaded `node:child_process`
 * and `process.kill` boundaries so `startOwnedIsolatedEmulator` + `handle.stop()` execute 100%
 * through `DEFAULT_PROCESS_ADAPTER` (`isDefault === true`) on either `"win32"` (PowerShell CIM
 * + `taskkill`) or `"linux"` (simulated POSIX `ps -o ppid=`, `ps -o pid=,ppid=,lstart=,args=`,
 * and `SIGTERM` with kernel init reparenting) while making 0 real OS spawns and 0 real OS kills.
 * Unexpected OS commands for the active platform are strictly rejected.
 */
async function withDefaultAdapterOsSimulation(
  {
    platform = process.platform,
    ownerPid = 55789,
    dbPid = 52525,
    dbPort,
    cascadeDbOnOwnerKill = true,
    overrideProcessPlatform = true,
  },
  fn
) {
  const prevGuard = activeOsGuard;
  const origPlatformDescriptor = Object.getOwnPropertyDescriptor(process, "platform");
  const osKillAttempts = [];
  const events = [];
  const recordedOsCalls = [];
  const killCountsByPid = new Map();
  let recordingEvents = false;
  let spawnedProc = null;
  const isWin = platform === "win32";

  const processTable = new Map([
    [
      ownerPid,
      {
        pid: ownerPid,
        parentPid: 1000,
        name: isWin ? "cmd.exe" : "firebase",
        creationDate: "2026-12-15T01:00:00.0000000Z",
        posixLstart: "Tue Dec 15 01:00:00 2026",
        commandLine: isWin
          ? `cmd.exe /c firebase.cmd emulators:start --only database --port ${dbPort}`
          : `firebase emulators:start --only database --port ${dbPort}`,
      },
    ],
    [
      dbPid,
      {
        pid: dbPid,
        parentPid: ownerPid,
        name: isWin ? "java.exe" : "java",
        creationDate: "2026-12-15T01:00:01.0000000Z",
        posixLstart: "Tue Dec 15 01:00:01 2026",
        commandLine: `java -jar firebase-database-emulator.jar --port ${dbPort}`,
      },
    ],
  ]);

  let queryHook = null;
  let killHook = null;

  const recordKillCount = (pid) => {
    killCountsByPid.set(pid, (killCountsByPid.get(pid) || 0) + 1);
  };

  const formatPosixEntry = (entry) => {
    const lstart = entry.posixLstart || entry.creationDate;
    return `${entry.pid} ${entry.parentPid} ${lstart} ${entry.commandLine}\n`;
  };

  const sim = {
    onSpawn(command, args) {
      if (isWin) {
        if (command !== "cmd.exe" || !Array.isArray(args) || args[0] !== "/c" || args[1] !== "firebase.cmd") {
          throw new Error(
            `UNEXPECTED_OS_COMMAND_IN_SIMULATION: Unexpected win32 spawn(${String(command)}, ${JSON.stringify(args)})`
          );
        }
      } else {
        if (command !== "firebase" || !Array.isArray(args) || args[0] !== "emulators:start") {
          throw new Error(
            `UNEXPECTED_OS_COMMAND_IN_SIMULATION: Unexpected posix spawn(${String(command)}, ${JSON.stringify(args)})`
          );
        }
      }
      spawnedProc = createFakeProcess(ownerPid);
      setTimeout(() => {
        spawnedProc.stdout.emit("data", Buffer.from(`All emulators ready! 127.0.0.1:${dbPort} Emulator Hub`));
      }, 15);
      return spawnedProc;
    },
    onSpawnSync(command, args, options) {
      const cmd = String(command || "");
      const cmdLower = cmd.toLowerCase();
      const argList = Array.isArray(args) ? args : [];

      if (isWin) {
        if (cmdLower === "powershell") {
          const joined = argList.join(" ");
          if (joined.includes("$map = @{}")) {
            const childMatch = joined.match(/\$cur\s*=\s*(\d+)/);
            const ancMatch = joined.match(/\$cur\s*-eq\s*(\d+)/);
            const child = childMatch ? Number(childMatch[1]) : -1;
            const anc = ancMatch ? Number(ancMatch[1]) : -2;
            let cur = child;
            let isDesc = false;
            const seen = new Set();
            while (cur > 0 && !seen.has(cur)) {
              if (cur === anc) {
                isDesc = true;
                break;
              }
              seen.add(cur);
              const entry = processTable.get(cur);
              cur = entry && Number.isInteger(entry.parentPid) ? entry.parentPid : 0;
            }
            return { status: 0, signal: null, stdout: isDesc ? "TRUE\n" : "FALSE\n", stderr: "" };
          }
          const winMatch = joined.match(/ProcessId\s*=\s*(\d+)/);
          if (!winMatch) {
            throw new Error(`UNEXPECTED_OS_COMMAND_IN_SIMULATION: Unexpected powershell script`);
          }
          const pid = Number(winMatch[1]);
          if (recordingEvents) {
            events.push(`identity_check:${pid}`);
            recordedOsCalls.push({
              op: "identity_check",
              platform,
              command: cmd,
              pid,
              timeout: options?.timeout,
            });
          }
          if (typeof queryHook === "function") {
            const hooked = queryHook(pid, { processTable, events, options, platform });
            if (hooked !== undefined) return hooked;
          }
          const procInfo = processTable.get(pid);
          if (!procInfo) {
            return { status: 0, signal: null, stdout: "NOT_FOUND\n", stderr: "" };
          }
          return {
            status: 0,
            signal: null,
            stdout: JSON.stringify({
              pid: procInfo.pid,
              parentPid: procInfo.parentPid,
              name: procInfo.name,
              creationDate: procInfo.creationDate,
              commandLine: procInfo.commandLine,
            }),
            stderr: "",
          };
        }

        if (cmdLower === "taskkill") {
          const pidIdx = argList.indexOf("/PID");
          if (pidIdx < 0 || !argList[pidIdx + 1]) {
            throw new Error(
              `UNEXPECTED_OS_COMMAND_IN_SIMULATION: Malformed taskkill args ${JSON.stringify(argList)}`
            );
          }
          const pid = Number(argList[pidIdx + 1]);
          if (recordingEvents) {
            events.push(`kill:${pid}`);
            recordedOsCalls.push({ op: "kill", platform, command: cmd, pid, timeout: options?.timeout });
          }
          recordKillCount(pid);
          if (typeof killHook === "function") {
            const hooked = killHook(pid, { processTable, spawnedProc, events, options, platform });
            if (hooked !== undefined) return hooked;
          }
          if (pid === ownerPid) {
            processTable.delete(ownerPid);
            if (cascadeDbOnOwnerKill) {
              const dbEntry = processTable.get(dbPid);
              if (dbEntry && dbEntry.parentPid === ownerPid) {
                processTable.delete(dbPid);
              }
            }
          } else {
            processTable.delete(pid);
          }
          return { status: 0, signal: null, stdout: `SUCCESS: Terminated PID ${pid}.`, stderr: "" };
        }

        throw new Error(
          `UNEXPECTED_OS_COMMAND_IN_SIMULATION: Unexpected win32 spawnSync(${cmd}, ${JSON.stringify(argList)})`
        );
      }

      // Simulated POSIX (`linux` / `darwin`) protocol
      if (cmdLower === "ps") {
        // 1. Ancestry check: `ps -o ppid= -p <pid>`
        if (argList.length === 4 && argList[0] === "-o" && argList[1] === "ppid=" && argList[2] === "-p") {
          const pid = Number(argList[3]);
          const entry = processTable.get(pid);
          if (!entry) {
            return { status: 1, signal: null, stdout: "", stderr: "" };
          }
          return { status: 0, signal: null, stdout: `${entry.parentPid}\n`, stderr: "" };
        }
        // 2. Identity check: `ps -p <pid> -o pid=,ppid=,lstart=,args=`
        if (
          argList.length === 4 &&
          argList[0] === "-p" &&
          argList[2] === "-o" &&
          argList[3] === "pid=,ppid=,lstart=,args="
        ) {
          const pid = Number(argList[1]);
          if (recordingEvents) {
            events.push(`identity_check:${pid}`);
            recordedOsCalls.push({
              op: "identity_check",
              platform,
              command: cmd,
              pid,
              timeout: options?.timeout,
            });
          }
          if (typeof queryHook === "function") {
            const hooked = queryHook(pid, { processTable, events, options, platform });
            if (hooked !== undefined) return hooked;
          }
          const entry = processTable.get(pid);
          if (!entry) {
            return { status: 1, signal: null, stdout: "", stderr: "" };
          }
          return { status: 0, signal: null, stdout: formatPosixEntry(entry), stderr: "" };
        }
        throw new Error(`UNEXPECTED_OS_COMMAND_IN_SIMULATION: Unexpected ps args ${JSON.stringify(argList)}`);
      }

      throw new Error(
        `UNEXPECTED_OS_COMMAND_IN_SIMULATION: Unexpected posix spawnSync(${cmd}, ${JSON.stringify(argList)})`
      );
    },
    onPosixKill(pid, signal) {
      if (isWin) {
        throw new Error(
          `UNEXPECTED_OS_COMMAND_IN_SIMULATION: process.kill(${pid}, ${String(signal)}) must not be called on win32`
        );
      }
      if (signal === 0) {
        if (!processTable.has(pid)) {
          throw Object.assign(new Error("kill ESRCH"), { code: "ESRCH" });
        }
        return true;
      }
      if (signal !== "SIGTERM") {
        throw new Error(`UNEXPECTED_OS_COMMAND_IN_SIMULATION: Unexpected POSIX signal ${String(signal)}`);
      }
      if (recordingEvents) {
        events.push(`kill:${pid}`);
        recordedOsCalls.push({ op: "kill", platform, command: "process.kill", pid, signal, timeout: null });
      }
      recordKillCount(pid);
      if (typeof killHook === "function") {
        const hooked = killHook(pid, { processTable, spawnedProc, events, signal, platform });
        if (hooked !== undefined) return hooked;
      }
      if (!processTable.has(pid)) {
        throw Object.assign(new Error("kill ESRCH"), { code: "ESRCH" });
      }
      if (pid === ownerPid) {
        processTable.delete(ownerPid);
        const dbEntry = processTable.get(dbPid);
        if (dbEntry && dbEntry.parentPid === ownerPid) {
          if (cascadeDbOnOwnerKill) {
            processTable.delete(dbPid);
          } else {
            // Authentic POSIX kernel reparenting to init (PID 1) when parent exits and child survives
            dbEntry.parentPid = 1;
          }
        }
      } else {
        processTable.delete(pid);
      }
      return true;
    },
  };

  activeOsGuard = { mode: "throw", attempts: osKillAttempts, sim };
  if (overrideProcessPlatform) {
    Object.defineProperty(process, "platform", { value: platform, configurable: true });
  }
  try {
    return await fn({
      platform,
      processTable,
      events,
      recordedOsCalls,
      killCountsByPid,
      getSpawnedProc: () => spawnedProc,
      startRecordingEvents: () => {
        events.length = 0;
        recordedOsCalls.length = 0;
        recordingEvents = true;
      },
      clearEvents: () => {
        events.length = 0;
        recordedOsCalls.length = 0;
      },
      setQueryHook: (fnHook) => {
        queryHook = fnHook;
      },
      setKillHook: (fnHook) => {
        killHook = fnHook;
      },
      osKillAttempts,
    });
  } finally {
    activeOsGuard = prevGuard;
    if (overrideProcessPlatform && origPlatformDescriptor) {
      Object.defineProperty(process, "platform", origPlatformDescriptor);
    }
  }
}

async function runTask324P201SuiteForPlatform(simPlatform) {
  const isWin = simPlatform === "win32";
  const makeKillEaccesResult = () => {
    if (isWin) {
      return {
        status: 1,
        signal: null,
        error: Object.assign(new Error("spawnSync taskkill EACCES"), { code: "EACCES" }),
        stdout: "",
        stderr: "Access is denied.",
      };
    }
    throw Object.assign(new Error("kill EACCES"), { code: "EACCES" });
  };

  // Subcase 1: Reviewer's exact repro — 1st stop() hits EACCES on owner 55789, then 55789 is
  // reassigned to a foreign process BEFORE retry while child 'exit' callback has NOT fired,
  // and owned DB child 52525 is STILL alive (even reparented to ppid=1 on POSIX) ->
  // retry MUST NOT kill 55789 and MUST verify + kill 52525!
  await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state }) => {
    state.reportedDbPid = 52525;
    await withDefaultAdapterOsSimulation(
      { platform: simPlatform, ownerPid: 55789, dbPid: 52525, dbPort },
      async ({
        processTable,
        events,
        killCountsByPid,
        startRecordingEvents,
        clearEvents,
        setKillHook,
        osKillAttempts,
      }) => {
        const handle = await startOwnedIsolatedEmulator({
          ports: { dbPort, hubPort, loggingPort: hubPort + 160 },
          maxPortRetries: 0,
          startupTimeoutMs: 2000,
          pollIntervalMs: 20,
          cleanupTimeoutMs: 250,
          cleanupPollIntervalMs: 20,
        });

        startRecordingEvents();
        setKillHook((pid) => {
          if (pid === 55789) {
            return makeKillEaccesResult();
          }
          return undefined;
        });

        await assert.rejects(
          () => handle.stop(),
          (err) =>
            err instanceof ImportError &&
            err.code === "HARNESS_CLEANUP_ERROR" &&
            err.details?.stage === "harness_cleanup_kill" &&
            err.details?.ownerPid === 55789 &&
            err.details?.dbPid === 52525 &&
            err.details?.dbPort === dbPort &&
            err.details?.hubPort === hubPort &&
            err.details?.tmpDir === handle.tmpDir &&
            err.details?.childExited === false
        );
        assert.deepEqual(events, ["identity_check:55789", "kill:55789"]);
        assert.equal(handle.isStopped(), false);
        assert.equal(fs.existsSync(handle.tmpDir), true);

        // Before retry: original 55789 dies WITHOUT emitting Node 'exit', OS reuses PID 55789,
        // and DB 52525 survives (reparented to ppid=1 on POSIX).
        processTable.set(55789, {
          pid: 55789,
          parentPid: 400,
          name: isWin ? "notepad.exe" : "vim",
          creationDate: "2026-12-15T01:02:00.0000000Z",
          posixLstart: "Tue Dec 15 01:02:00 2026",
          commandLine: isWin ? "notepad.exe C:\\notes.txt" : "vim /tmp/notes.txt",
        });
        if (!isWin) {
          processTable.get(52525).parentPid = 1;
        }
        setKillHook(null);
        clearEvents();

        await handle.stop();
        assert.deepEqual(
          events,
          ["identity_check:55789", "identity_check:52525", "kill:52525", "identity_check:52525"],
          `[${simPlatform}] Retry must check 55789 identity BEFORE kill, skip reused 55789, and independently verify + stop owned DB 52525`
        );
        assert.equal(
          killCountsByPid.get(55789),
          1,
          `[${simPlatform}] Replacement process on PID 55789 must receive 0 kill calls on retry`
        );
        assert.equal(
          killCountsByPid.get(52525),
          1,
          `[${simPlatform}] Owned surviving DB PID 52525 must be stopped once`
        );
        assert.equal(
          processTable.get(55789)?.name,
          isWin ? "notepad.exe" : "vim",
          `[${simPlatform}] Replacement process 55789 must survive`
        );
        assert.equal(processTable.has(52525), false);
        assert.equal(handle.isStopped(), true);
        assert.equal(fs.existsSync(handle.tmpDir), false);
        assert.equal(osKillAttempts.length, 0);
      }
    );
  });

  // Subcase 2: Both owner PID (55789) AND DB child PID (52525) are reused by foreign processes
  // BEFORE the very first handle.stop() while Node 'exit' callback has NOT fired -> 0 kills total!
  await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state }) => {
    state.reportedDbPid = 52525;
    await withDefaultAdapterOsSimulation(
      { platform: simPlatform, ownerPid: 55789, dbPid: 52525, dbPort },
      async ({ processTable, events, killCountsByPid, startRecordingEvents, osKillAttempts }) => {
        const handle = await startOwnedIsolatedEmulator({
          ports: { dbPort, hubPort, loggingPort: hubPort + 161 },
          maxPortRetries: 0,
          startupTimeoutMs: 2000,
          pollIntervalMs: 20,
          cleanupTimeoutMs: 250,
          cleanupPollIntervalMs: 20,
        });

        processTable.set(55789, {
          pid: 55789,
          parentPid: 400,
          name: isWin ? "cmd.exe" : "firebase",
          creationDate: "2026-12-15T01:03:00.0000000Z",
          posixLstart: "Tue Dec 15 01:03:00 2026",
          commandLine: isWin ? "cmd.exe /c echo other_job" : "firebase login",
        });
        processTable.set(52525, {
          pid: 52525,
          parentPid: 500,
          name: isWin ? "java.exe" : "java",
          creationDate: "2026-12-15T01:03:01.0000000Z",
          posixLstart: "Tue Dec 15 01:03:01 2026",
          commandLine: "java -jar unrelated-service.jar",
        });

        startRecordingEvents();
        await handle.stop();

        assert.deepEqual(events, ["identity_check:55789", "identity_check:52525"]);
        assert.equal(killCountsByPid.get(55789) || 0, 0);
        assert.equal(killCountsByPid.get(52525) || 0, 0);
        assert.equal(handle.isStopped(), true);
        assert.equal(fs.existsSync(handle.tmpDir), false);
        assert.equal(osKillAttempts.length, 0);
      }
    );
  });

  // Subcase 3: Valid retry when baseline identity STILL matches after EACCES clears
  await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state }) => {
    state.reportedDbPid = 52525;
    await withDefaultAdapterOsSimulation(
      { platform: simPlatform, ownerPid: 55789, dbPid: 52525, dbPort },
      async ({ events, killCountsByPid, startRecordingEvents, clearEvents, setKillHook, osKillAttempts }) => {
        const handle = await startOwnedIsolatedEmulator({
          ports: { dbPort, hubPort, loggingPort: hubPort + 162 },
          maxPortRetries: 0,
          startupTimeoutMs: 2000,
          pollIntervalMs: 20,
          cleanupTimeoutMs: 250,
          cleanupPollIntervalMs: 20,
        });

        startRecordingEvents();
        setKillHook(() => makeKillEaccesResult());

        await assert.rejects(() => handle.stop(), /HARNESS_CLEANUP_ERROR|EACCES/);
        assert.deepEqual(events, ["identity_check:55789", "kill:55789"]);
        assert.equal(handle.isStopped(), false);
        assert.equal(fs.existsSync(handle.tmpDir), true);

        setKillHook(null);
        clearEvents();
        await handle.stop();

        assert.deepEqual(events, [
          "identity_check:55789",
          "kill:55789",
          "identity_check:55789",
          "identity_check:52525",
        ]);
        assert.equal(killCountsByPid.get(55789), 2);
        assert.equal(handle.isStopped(), true);
        assert.equal(fs.existsSync(handle.tmpDir), false);
        assert.equal(osKillAttempts.length, 0);
      }
    );
  });
}

async function runTask324P302HandleStopSuiteForPlatform(simPlatform) {
  const isWin = simPlatform === "win32";
  const makeQueryEaccesResult = () => ({
    status: 1,
    signal: null,
    error: Object.assign(new Error(`spawnSync ${isWin ? "powershell" : "ps"} EACCES`), { code: "EACCES" }),
    stdout: "",
    stderr: "",
  });

  await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state }) => {
    state.reportedDbPid = 52525;
    await withDefaultAdapterOsSimulation(
      { platform: simPlatform, ownerPid: 55789, dbPid: 52525, dbPort },
      async ({
        events,
        killCountsByPid,
        startRecordingEvents,
        clearEvents,
        setQueryHook,
        osKillAttempts,
      }) => {
        const handle = await startOwnedIsolatedEmulator({
          ports: { dbPort, hubPort, loggingPort: hubPort + 163 },
          maxPortRetries: 0,
          startupTimeoutMs: 2000,
          pollIntervalMs: 20,
          cleanupTimeoutMs: 250,
          cleanupPollIntervalMs: 20,
        });

        // (a) Pre-kill query EACCES -> 0 kill requests!
        startRecordingEvents();
        setQueryHook(() => makeQueryEaccesResult());
        await assert.rejects(
          () => handle.stop(),
          (err) =>
            err instanceof ImportError &&
            err.code === "HARNESS_CLEANUP_ERROR" &&
            err.details?.stage === "harness_cleanup_precheck" &&
            err.details?.ownerPid === 55789 &&
            err.details?.dbPid === 52525 &&
            err.details?.dbPort === dbPort &&
            err.details?.hubPort === hubPort &&
            err.details?.tmpDir === handle.tmpDir
        );
        assert.deepEqual(events, ["identity_check:55789"]);
        assert.equal(killCountsByPid.get(55789) || 0, 0);
        assert.equal(handle.isStopped(), false);
        assert.equal(fs.existsSync(handle.tmpDir), true);

        // (b) Pre-kill query succeeds, kill returns status 0 (removing 55789 & 52525),
        //     but post-kill query fails with EACCES -> MUST reject, isStopped()=false, tmpDir intact!
        let queryCallInAttempt = 0;
        setQueryHook(() => {
          queryCallInAttempt++;
          if (queryCallInAttempt === 1) {
            return undefined;
          }
          return makeQueryEaccesResult();
        });
        clearEvents();

        await assert.rejects(
          () => handle.stop(),
          (err) =>
            err instanceof ImportError &&
            err.code === "HARNESS_CLEANUP_ERROR" &&
            err.details?.stage === "harness_cleanup_verify" &&
            err.details?.ownerPid === 55789 &&
            err.details?.dbPid === 52525 &&
            err.details?.tmpDir === handle.tmpDir
        );
        assert.deepEqual(events, ["identity_check:55789", "kill:55789", "identity_check:55789"]);
        assert.equal(handle.isStopped(), false);
        assert.equal(fs.existsSync(handle.tmpDir), true);

        // (c) Query recovers -> confirms both 55789 & 52525 are gone -> 0 extra kills, cleans tmpDir!
        setQueryHook(null);
        clearEvents();
        await handle.stop();
        assert.deepEqual(events, ["identity_check:55789", "identity_check:52525"]);
        assert.equal(killCountsByPid.get(55789), 1);
        assert.equal(handle.isStopped(), true);
        assert.equal(fs.existsSync(handle.tmpDir), false);
        assert.equal(osKillAttempts.length, 0);
      }
    );
  });
}

test("Task 3.2.4 P2-01 [win32]: Default adapter handle.stop() verifies immutable startup PID identity BEFORE initial stop and every retry with 0 kill requests to replacement PIDs and 0 real OS calls", async () => {
  await runTask324P201SuiteForPlatform("win32");
});

test("Task 3.2.4 P2-01 [linux simulated]: Default adapter handle.stop() verifies immutable startup PID identity across POSIX ps/SIGTERM protocols with 0 kill requests to replacement PIDs and 0 real OS calls", async () => {
  await runTask324P201SuiteForPlatform("linux");
});

test("Task 3.2.4 P3-02 [win32]: Process identity queries distinguish confirmed exit from EACCES/tool/corrupt errors before & after kill, preserve tmpDir & isStopped()=false, and carry sanitized metadata", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    const baseWinIdentity = {
      pid: 57001,
      parentPid: 100,
      name: "java.exe",
      creationDate: "2026-12-15T01:00:00.0000000Z",
      commandLine: "java -jar firebase-database-emulator.jar",
    };

    // 1. Unit matrix for queryProcessIdentity & verifyOwnedProcessState (Windows & POSIX)
    assert.equal(
      verifyOwnedProcessState(57001, baseWinIdentity, {
        platform: "win32",
        spawnSyncImpl: () => ({ status: 0, stdout: "NOT_FOUND\n", stderr: "" }),
      }).status,
      "exited_confirmed"
    );
    assert.equal(
      verifyOwnedProcessState(57001, baseWinIdentity, {
        platform: "win32",
        spawnSyncImpl: () => ({
          status: 0,
          stdout: "",
          stderr: "",
          error: Object.assign(new Error("spawnSync powershell EACCES"), { code: "EACCES" }),
        }),
      }).status,
      "unknown"
    );
    assert.equal(
      verifyOwnedProcessState(57001, baseWinIdentity, {
        platform: "win32",
        spawnSyncImpl: () => ({ status: 2, stdout: "", stderr: "Get-CimInstance : Access denied" }),
      }).status,
      "unknown"
    );
    assert.equal(
      verifyOwnedProcessState(57001, baseWinIdentity, {
        platform: "win32",
        spawnSyncImpl: () => ({ status: null, signal: "SIGKILL", stdout: "", stderr: "" }),
      }).status,
      "unknown"
    );
    assert.equal(
      verifyOwnedProcessState(57001, baseWinIdentity, {
        platform: "win32",
        spawnSyncImpl: () => ({ status: 0, stdout: "{corrupted json", stderr: "" }),
      }).status,
      "unknown"
    );
    assert.equal(
      verifyOwnedProcessState(57001, baseWinIdentity, {
        platform: "win32",
        spawnSyncImpl: () => ({
          status: 0,
          stdout: JSON.stringify({ pid: 57001, name: "java.exe", creationDate: "", commandLine: "java" }),
          stderr: "",
        }),
      }).status,
      "unknown"
    );
    assert.equal(
      verifyOwnedProcessState(57001, null, {
        platform: "win32",
        spawnSyncImpl: () => ({ status: 0, stdout: JSON.stringify(baseWinIdentity), stderr: "" }),
      }).status,
      "unknown"
    );

    // POSIX query classification
    const posixLine = "57002 100 Mon Dec 15 08:00:00 2026 java -jar firebase-database-emulator.jar";
    const posixAlive = queryProcessIdentity(57002, {
      platform: "linux",
      spawnSyncImpl: () => ({ status: 0, stdout: posixLine, stderr: "" }),
    });
    assert.equal(posixAlive.state, "alive");
    assert.equal(
      verifyOwnedProcessState(57002, posixAlive.identity, {
        platform: "linux",
        spawnSyncImpl: () => ({ status: 1, stdout: "", stderr: "" }),
      }).status,
      "exited_confirmed"
    );
    assert.equal(
      verifyOwnedProcessState(57002, posixAlive.identity, {
        platform: "linux",
        spawnSyncImpl: () => ({ status: 1, stdout: "", stderr: "ps: permission denied" }),
      }).status,
      "unknown"
    );
    assert.equal(
      verifyOwnedProcessState(57002, posixAlive.identity, {
        platform: "linux",
        spawnSyncImpl: () => ({ status: 0, stdout: "57002 incomplete_fields", stderr: "" }),
      }).status,
      "unknown"
    );
    assert.throws(
      () =>
        captureProcessIdentity(57001, {
          platform: "win32",
          spawnSyncImpl: () => ({ status: 2, stdout: "", stderr: "CIM failure" }),
        }),
      (err) => err instanceof ImportError && err.code === "HARNESS_CLEANUP_ERROR"
    );

    // 2. Adapter 3-arg signature `(pid, emuProc, options)` preserves childExited & ownerContext
    //    and redacts sensitive tokens in error metadata!
    const fakeChild = createFakeProcess(57003);
    const sampleMeta = {
      ownerPid: 57003,
      dbPid: 57004,
      dbPort: 49100,
      hubPort: 49101,
      tmpDir: "C:\\temp\\foodapp-emu-meta",
    };
    const alreadyExitedVia3Args = killProcessTree(57003, fakeChild, {
      platform: "win32",
      childExited: true,
      spawnSyncImpl: (cmd) => {
        if (String(cmd).toLowerCase().includes("taskkill")) {
          return { status: 128, signal: null, stdout: "", stderr: "" };
        }
        return { status: 0, signal: null, stdout: "NOT_FOUND", stderr: "" };
      },
      ownerContext: sampleMeta,
    });
    assert.equal(alreadyExitedVia3Args.terminated, true);
    assert.equal(alreadyExitedVia3Args.alreadyExited, true);

    assert.throws(
      () =>
        killProcessTree(57003, fakeChild, {
          platform: "win32",
          childExited: false,
          spawnSyncImpl: () => ({
            status: 1,
            signal: null,
            stdout: "",
            stderr:
              "Failed with Bearer super_secret_jwt and access_token=my_secret_tok --token cli_tok FIREBASE_TOKEN=env_tok",
          }),
          isProcessAliveImpl: () => true,
          ownerContext: sampleMeta,
        }),
      (err) => {
        const serialized = JSON.stringify(err.details);
        return (
          err instanceof ImportError &&
          err.code === "HARNESS_CLEANUP_ERROR" &&
          err.details?.stage === "harness_cleanup_kill" &&
          err.details?.ownerPid === 57003 &&
          err.details?.dbPid === 57004 &&
          err.details?.dbPort === 49100 &&
          err.details?.hubPort === 49101 &&
          err.details?.tmpDir === "C:\\temp\\foodapp-emu-meta" &&
          err.details?.childExited === false &&
          !serialized.includes("super_secret_jwt") &&
          !serialized.includes("my_secret_tok") &&
          !serialized.includes("cli_tok") &&
          !serialized.includes("env_tok") &&
          serialized.includes("[REDACTED]")
        );
      }
    );

    assert.equal(osKillAttempts.length, 0);
  });

  await runTask324P302HandleStopSuiteForPlatform("win32");

  // 4. Mandatory cleanup failure propagates non-zero/rejection from withOwnedIsolatedEmulator
  await assert.rejects(
    () =>
      withOwnedIsolatedEmulator({}, async () => "body_ok", {
        startEmulatorImpl: async () => ({
          stop: async () => {
            throw new ImportError("HARNESS_CLEANUP_ERROR", "Post-kill verification failed", {
              stage: "harness_cleanup_verify",
            });
          },
        }),
      }),
    (err) => err instanceof ImportError && err.code === "HARNESS_CLEANUP_ERROR"
  );
});

test("Task 3.2.4 P3-02 [linux simulated]: Default adapter handle.stop() distinguishes confirmed exit from ps EACCES before & after SIGTERM and preserves tmpDir", async () => {
  await runTask324P302HandleStopSuiteForPlatform("linux");
});

test("Task 4.0 A1 (P2-01) [win32]: Missing/null/blank CIM CommandLine is classified as unknown (never reused_foreign) at baseline and cleanup, preserves tmpDir, and recovers safely on retry", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    const baseDb = {
      pid: 52525,
      parentPid: 55789,
      name: "java.exe",
      creationDate: "2026-12-15T01:00:01.0000000Z",
      commandLine: "java -jar firebase-database-emulator.jar --port 50000",
    };
    for (const badCmd of [null, "", "   "]) {
      const q = queryProcessIdentity(52525, {
        platform: "win32",
        spawnSyncImpl: () => ({
          status: 0,
          stdout: JSON.stringify({ ...baseDb, commandLine: badCmd }),
          stderr: "",
        }),
      });
      assert.equal(q.state, "unknown");
      assert.equal(q.reason, "missing_identity_fields");

      const v = verifyOwnedProcessState(52525, baseDb, {
        platform: "win32",
        spawnSyncImpl: () => ({
          status: 0,
          stdout: JSON.stringify({ ...baseDb, commandLine: badCmd }),
          stderr: "",
        }),
      });
      assert.equal(
        v.status,
        "unknown",
        `commandLine=${JSON.stringify(badCmd)} must be unknown, never reused_foreign`
      );
    }
    assert.equal(osKillAttempts.length, 0);
  });

  // 1. Baseline capture with CommandLine=null MUST fail startup cleanly (no incomplete baseline accepted)
  await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state }) => {
    state.reportedDbPid = 52525;
    await withDefaultAdapterOsSimulation(
      { platform: "win32", ownerPid: 55789, dbPid: 52525, dbPort },
      async ({ processTable, killCountsByPid, osKillAttempts }) => {
        processTable.get(52525).commandLine = null;
        let preservedMockTmpDir = null;
        try {
          await assert.rejects(
            () =>
              startOwnedIsolatedEmulator({
                ports: { dbPort, hubPort, loggingPort: hubPort + 170 },
                maxPortRetries: 0,
                startupTimeoutMs: 2000,
                pollIntervalMs: 20,
                cleanupTimeoutMs: 250,
                cleanupPollIntervalMs: 20,
              }),
            (err) => {
              preservedMockTmpDir = err?.details?.tmpDir ?? null;
              return err instanceof ImportError && err.code === "HARNESS_OWNERSHIP_ERROR";
            }
          );
          assert.ok(
            preservedMockTmpDir && fs.existsSync(preservedMockTmpDir),
            "Must preserve tmpDir when startup baseline identity failed"
          );
          assert.equal(
            killCountsByPid.get(52525) || 0,
            0,
            "Must never blindly kill DB when baseline identity failed"
          );
          assert.equal(osKillAttempts.length, 0);
        } finally {
          if (preservedMockTmpDir && fs.existsSync(preservedMockTmpDir)) {
            fs.rmSync(preservedMockTmpDir, { recursive: true, force: true });
          }
        }
      }
    );
  });

  // 2. Reviewer's exact Windows repro through handle.stop():
  //    Owner 55789 stops and exits, DB 52525 survives with CommandLine=null (or "") while keeping
  //    same PID/name/creationDate -> MUST reject HARNESS_CLEANUP_ERROR, 0 blind kills to 52525,
  //    isStopped()=false, tmpDir preserved. Then test 3 retry outcomes when CIM recovers:
  //    (a) DB still alive -> verified + killed + re-verified, (b) DB exited -> 0 extra kills,
  //    (c) DB replaced by foreign process -> 0 kills to replacement PID!
  for (const outcome of ["db_still_alive", "db_exited", "db_reused_foreign"]) {
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state }) => {
      state.reportedDbPid = 52525;
      await withDefaultAdapterOsSimulation(
        { platform: "win32", ownerPid: 55789, dbPid: 52525, dbPort, cascadeDbOnOwnerKill: false },
        async ({
          processTable,
          events,
          killCountsByPid,
          startRecordingEvents,
          clearEvents,
          setQueryHook,
          osKillAttempts,
        }) => {
          const handle = await startOwnedIsolatedEmulator({
            ports: { dbPort, hubPort, loggingPort: hubPort + 171 },
            maxPortRetries: 0,
            startupTimeoutMs: 2000,
            pollIntervalMs: 20,
            cleanupTimeoutMs: 300,
            cleanupPollIntervalMs: 20,
          });
          const originalDbCmd = processTable.get(52525).commandLine;

          // Pre-kill missing CommandLine on owner -> 0 kills, tmpDir preserved
          startRecordingEvents();
          setQueryHook((pid) => {
            if (pid === 55789) {
              return {
                status: 0,
                signal: null,
                stdout: JSON.stringify({ ...processTable.get(55789), commandLine: null }),
                stderr: "",
              };
            }
            return undefined;
          });
          await assert.rejects(
            () => handle.stop(),
            (err) =>
              err instanceof ImportError &&
              err.code === "HARNESS_CLEANUP_ERROR" &&
              err.details?.stage === "harness_cleanup_precheck" &&
              err.details?.targetRole === "owner" &&
              err.details?.targetPid === 55789
          );
          assert.equal(killCountsByPid.get(55789) || 0, 0);
          assert.equal(handle.isStopped(), false);
          assert.equal(fs.existsSync(handle.tmpDir), true);

          // Now owner stops cleanly, DB 52525 survives and loses CommandLine (null)
          setQueryHook((pid) => {
            if (pid === 52525) {
              return {
                status: 0,
                signal: null,
                stdout: JSON.stringify({ ...processTable.get(52525), commandLine: null }),
                stderr: "",
              };
            }
            return undefined;
          });
          clearEvents();
          await assert.rejects(
            () => handle.stop(),
            (err) =>
              err instanceof ImportError &&
              err.code === "HARNESS_CLEANUP_ERROR" &&
              err.details?.stage === "harness_cleanup_verify" &&
              err.details?.targetRole === "database" &&
              err.details?.targetPid === 52525 &&
              err.details?.ownerPid === 55789 &&
              err.details?.dbPid === 52525
          );
          assert.deepEqual(events, [
            "identity_check:55789",
            "kill:55789",
            "identity_check:55789",
            "identity_check:52525",
          ]);
          assert.equal(
            killCountsByPid.get(52525) || 0,
            0,
            "Must NOT blindly kill DB with missing CommandLine"
          );
          assert.equal(handle.isStopped(), false, "Must NOT report stopped when DB identity is unknown");
          assert.equal(
            fs.existsSync(handle.tmpDir),
            true,
            "Must preserve tmpDir when DB identity is unknown"
          );

          // CIM recovers for retry
          setQueryHook(null);
          if (outcome === "db_still_alive") {
            processTable.get(52525).commandLine = originalDbCmd;
          } else if (outcome === "db_exited") {
            processTable.delete(52525);
          } else {
            processTable.set(52525, {
              pid: 52525,
              parentPid: 900,
              name: "java.exe",
              creationDate: "2026-12-15T01:09:00.0000000Z",
              commandLine: "java -jar unrelated-replacement.jar",
            });
          }

          clearEvents();
          await handle.stop();
          if (outcome === "db_still_alive") {
            assert.deepEqual(events, [
              "identity_check:55789",
              "identity_check:52525",
              "kill:52525",
              "identity_check:52525",
            ]);
            assert.equal(killCountsByPid.get(52525), 1);
            assert.equal(processTable.has(52525), false);
          } else if (outcome === "db_exited") {
            assert.deepEqual(events, ["identity_check:55789", "identity_check:52525"]);
            assert.equal(killCountsByPid.get(52525) || 0, 0);
          } else {
            assert.deepEqual(events, ["identity_check:55789", "identity_check:52525"]);
            assert.equal(
              killCountsByPid.get(52525) || 0,
              0,
              "Replacement DB PID must receive 0 kill commands"
            );
            assert.equal(processTable.get(52525)?.commandLine, "java -jar unrelated-replacement.jar");
          }
          assert.equal(handle.isStopped(), true);
          assert.equal(fs.existsSync(handle.tmpDir), false);
          assert.equal(osKillAttempts.length, 0);
        }
      );
    });
  }
});

test("Task 4.0 A1 (P2-01) [linux simulated]: Reparented DB child (ppid 55789 -> 1) after owner exits stays alive_owned, is verified + stopped + re-verified via handle.stop(), while startup ancestry & replacement PID protection stay intact", async () => {
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    const basePosix = queryProcessIdentity(52525, {
      platform: "linux",
      spawnSyncImpl: () => ({
        status: 0,
        stdout: "52525 55789 Tue Dec 15 01:00:01 2026 java -jar firebase-database-emulator.jar --port 50000",
        stderr: "",
      }),
    });
    assert.equal(basePosix.state, "alive");
    const reparented = verifyOwnedProcessState(52525, basePosix.identity, {
      platform: "linux",
      spawnSyncImpl: () => ({
        status: 0,
        stdout: "52525 1 Tue Dec 15 01:00:01 2026 java -jar firebase-database-emulator.jar --port 50000",
        stderr: "",
      }),
    });
    assert.equal(reparented.status, "alive_owned", "Reparented ppid 55789 -> 1 must stay alive_owned");
    assert.equal(osKillAttempts.length, 0);
  });

  // 1. Reviewer's exact POSIX repro through DEFAULT_PROCESS_ADAPTER + handle.stop():
  //    Owner 55789 exits on SIGTERM, DB 52525 survives and is reparented to ppid=1 ->
  //    handle.stop() MUST recognize 52525 as alive_owned, SIGTERM 52525, re-verify exit, then remove tmpDir.
  //    Also verify concurrent stop() coalescing and safe repeat stop()!
  await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state }) => {
    state.reportedDbPid = 52525;
    await withDefaultAdapterOsSimulation(
      { platform: "linux", ownerPid: 55789, dbPid: 52525, dbPort, cascadeDbOnOwnerKill: false },
      async ({ processTable, events, killCountsByPid, startRecordingEvents, osKillAttempts }) => {
        const handle = await startOwnedIsolatedEmulator({
          ports: { dbPort, hubPort, loggingPort: hubPort + 172 },
          maxPortRetries: 0,
          startupTimeoutMs: 2000,
          pollIntervalMs: 20,
          cleanupTimeoutMs: 300,
          cleanupPollIntervalMs: 20,
        });

        // Startup ancestry check passed (52525 parentPid === 55789).
        assert.equal(processTable.get(52525).parentPid, 55789);
        await handle.assertStillOwned();

        startRecordingEvents();
        await Promise.all([handle.stop(), handle.stop()]);

        assert.deepEqual(
          events,
          [
            "identity_check:55789",
            "kill:55789",
            "identity_check:55789",
            "identity_check:52525",
            "kill:52525",
            "identity_check:52525",
          ],
          "Owner SIGTERM -> reparented DB (ppid=1) verified alive_owned -> DB SIGTERM -> DB exit verified"
        );
        assert.equal(killCountsByPid.get(55789), 1);
        assert.equal(killCountsByPid.get(52525), 1);
        assert.equal(processTable.has(55789), false);
        assert.equal(processTable.has(52525), false);
        assert.equal(handle.isStopped(), true);
        assert.equal(fs.existsSync(handle.tmpDir), false);

        // Idempotent repeat stop() does 0 extra work
        const prevLen = events.length;
        await handle.stop();
        assert.equal(events.length, prevLen);
        assert.equal(osKillAttempts.length, 0);
      }
    );
  });

  // 2. POSIX reparented PID that was ACTUALLY reused by a foreign process -> 0 SIGTERM to replacement!
  await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state }) => {
    state.reportedDbPid = 52525;
    await withDefaultAdapterOsSimulation(
      { platform: "linux", ownerPid: 55789, dbPid: 52525, dbPort, cascadeDbOnOwnerKill: false },
      async ({
        processTable,
        events,
        killCountsByPid,
        startRecordingEvents,
        setKillHook,
        osKillAttempts,
      }) => {
        const handle = await startOwnedIsolatedEmulator({
          ports: { dbPort, hubPort, loggingPort: hubPort + 173 },
          maxPortRetries: 0,
          startupTimeoutMs: 2000,
          pollIntervalMs: 20,
          cleanupTimeoutMs: 300,
          cleanupPollIntervalMs: 20,
        });

        startRecordingEvents();
        setKillHook((pid) => {
          if (pid === 55789) {
            processTable.delete(55789);
            // Simulate DB exiting and PID 52525 immediately reused by unrelated process with ppid=1
            processTable.set(52525, {
              pid: 52525,
              parentPid: 1,
              name: "sleep",
              creationDate: "2026-12-15T01:05:00.0000000Z",
              posixLstart: "Tue Dec 15 01:05:00 2026",
              commandLine: "/bin/sleep 3600",
            });
            return true;
          }
          return undefined;
        });

        await handle.stop();
        assert.deepEqual(events, [
          "identity_check:55789",
          "kill:55789",
          "identity_check:55789",
          "identity_check:52525",
        ]);
        assert.equal(
          killCountsByPid.get(52525) || 0,
          0,
          "0 SIGTERM calls to foreign replacement DB PID 52525"
        );
        assert.equal(processTable.get(52525)?.commandLine, "/bin/sleep 3600");
        assert.equal(handle.isStopped(), true);
        assert.equal(fs.existsSync(handle.tmpDir), false);
        assert.equal(osKillAttempts.length, 0);
      }
    );
  });

  // 3. POSIX reparented DB with corrupted/failed ps query after owner exits -> 0 kills to DB,
  //    isStopped()=false, tmpDir preserved, primary error + redacted cleanupError preserved, retry succeeds!
  await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state }) => {
    state.reportedDbPid = 52525;
    await withDefaultAdapterOsSimulation(
      { platform: "linux", ownerPid: 55789, dbPid: 52525, dbPort, cascadeDbOnOwnerKill: false },
      async ({
        processTable,
        events,
        killCountsByPid,
        startRecordingEvents,
        clearEvents,
        setQueryHook,
        osKillAttempts,
      }) => {
        let capturedHandle = null;
        await assert.rejects(
          () =>
            withOwnedIsolatedEmulator(
              {
                ports: { dbPort, hubPort, loggingPort: hubPort + 178 },
                maxPortRetries: 0,
                startupTimeoutMs: 2000,
                pollIntervalMs: 20,
                cleanupTimeoutMs: 300,
                cleanupPollIntervalMs: 20,
              },
              async (handle) => {
                capturedHandle = handle;
                startRecordingEvents();
                setQueryHook((pid) => {
                  if (pid === 52525) {
                    return {
                      status: 1,
                      signal: null,
                      stdout: "",
                      stderr: "ps: permission denied Bearer secret_posix_tok",
                    };
                  }
                  return undefined;
                });
                throw new Error("PRIMARY_POSIX_FAILURE");
              }
            ),
          (err) => {
            const cErr = err?.cleanupError;
            const serialized = JSON.stringify(cErr?.details || {});
            return (
              err?.message === "PRIMARY_POSIX_FAILURE" &&
              cErr instanceof ImportError &&
              cErr.code === "HARNESS_CLEANUP_ERROR" &&
              cErr.details?.stage === "harness_cleanup_verify" &&
              cErr.details?.targetRole === "database" &&
              cErr.details?.targetPid === 52525 &&
              !serialized.includes("secret_posix_tok") &&
              serialized.includes("[REDACTED]")
            );
          }
        );
        assert.equal(killCountsByPid.get(52525) || 0, 0, "Must not kill DB when ps query fails");
        assert.equal(capturedHandle.isStopped(), false);
        assert.equal(fs.existsSync(capturedHandle.tmpDir), true);

        // Retry once ps recovers -> detects reparented DB (ppid=1) as alive_owned and cleans up cleanly
        setQueryHook(null);
        clearEvents();
        await capturedHandle.stop();
        assert.deepEqual(events, [
          "identity_check:55789",
          "identity_check:52525",
          "kill:52525",
          "identity_check:52525",
        ]);
        assert.equal(processTable.has(52525), false);
        assert.equal(capturedHandle.isStopped(), true);
        assert.equal(fs.existsSync(capturedHandle.tmpDir), false);
        assert.equal(osKillAttempts.length, 0);
      }
    );
  });

  // 4. Startup/pre-write ancestry guard remains strictly enforced on POSIX (unrelated DB ppid fails!)
  await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state }) => {
    state.reportedDbPid = 52525;
    await withDefaultAdapterOsSimulation(
      { platform: "linux", ownerPid: 55789, dbPid: 52525, dbPort },
      async ({ processTable, osKillAttempts }) => {
        processTable.get(52525).parentPid = 1; // NOT a descendant of 55789 at startup!
        await assert.rejects(
          () =>
            startOwnedIsolatedEmulator({
              ports: { dbPort, hubPort, loggingPort: hubPort + 174 },
              maxPortRetries: 0,
              startupTimeoutMs: 1000,
              pollIntervalMs: 20,
              cleanupTimeoutMs: 250,
              cleanupPollIntervalMs: 20,
            }),
          (err) => err instanceof ImportError && err.code === "HARNESS_OWNERSHIP_ERROR"
        );
        assert.equal(osKillAttempts.length, 0);
      }
    );
  });
});

test("Task 4.0 A2 (P3-01): Single cleanup deadline bounds precheck, kill, non-zero probe, and post-verify with strictly decreasing OS budgets, fails on late status=0, preserves tmpDir, and grants fresh budget on retry", async () => {
  // 1. Decreasing budget passed to OS commands within cleanupTimeoutMs=100 (succeeds within budget on both win32 & linux)
  for (const simPlatform of ["win32", "linux"]) {
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state }) => {
      state.reportedDbPid = 52525;
      await withDefaultAdapterOsSimulation(
        { platform: simPlatform, ownerPid: 55789, dbPid: 52525, dbPort },
        async ({ recordedOsCalls, startRecordingEvents, setQueryHook, setKillHook, osKillAttempts }) => {
          let virtualNow = 10_000;
          let inCleanup = false;
          const handle = await startOwnedIsolatedEmulator({
            ports: { dbPort, hubPort, loggingPort: hubPort + 175 },
            maxPortRetries: 0,
            startupTimeoutMs: 2000,
            pollIntervalMs: 20,
            cleanupTimeoutMs: 100,
            cleanupPollIntervalMs: 20,
            nowImpl: () => (inCleanup ? virtualNow : Date.now()),
            sleepImpl: async (ms) => {
              if (!inCleanup) {
                await new Promise((r) => setTimeout(r, ms));
                return;
              }
              virtualNow += ms;
            },
          });

          inCleanup = true;
          startRecordingEvents();
          setQueryHook((_pid, { options }) => {
            assert.ok(options.timeout > 0, `OS query timeout must be > 0, got ${options.timeout}`);
            virtualNow += 15; // each OS query consumes 15ms of the single 100ms budget
            return undefined;
          });
          setKillHook((_pid, { options }) => {
            if (simPlatform === "win32") {
              assert.ok(options.timeout > 0, `OS kill timeout must be > 0, got ${options.timeout}`);
            }
            virtualNow += 30; // kill consumes 30ms
            return undefined;
          });

          await handle.stop();
          const spawnSyncTimeouts = recordedOsCalls.filter((c) => c.timeout !== null).map((c) => c.timeout);
          if (simPlatform === "win32") {
            // owner precheck (100) -> owner kill (85) -> owner postcheck (55) -> db postcheck (40)
            assert.deepEqual(spawnSyncTimeouts, [100, 85, 55, 40]);
          } else {
            // owner precheck ps (100) -> [SIGTERM consumes 30ms] -> owner postcheck ps (55) -> db postcheck ps (40)
            assert.deepEqual(spawnSyncTimeouts, [100, 55, 40]);
          }
          assert.equal(handle.isStopped(), true);
          assert.equal(fs.existsSync(handle.tmpDir), false);
          assert.equal(osKillAttempts.length, 0);
        }
      );
    });
  }

  // 2. Reviewer's exact repro across BOTH win32 and simulated linux:
  //    cleanupTimeoutMs=100, slow kill takes 250ms and returns status=0 at t=260ms ->
  //    MUST reject HARNESS_CLEANUP_TIMEOUT_ERROR, initiate 0 post-kill queries, keep isStopped()=false
  //    and tmpDir intact, include PID/role/port/stage/timing metadata, and allow clean retry with fresh 100ms budget!
  for (const simPlatform of ["win32", "linux"]) {
    await withControllableSimulatedEmulator(async ({ dbPort, hubPort, state }) => {
      state.reportedDbPid = 52525;
      await withDefaultAdapterOsSimulation(
        { platform: simPlatform, ownerPid: 55789, dbPid: 52525, dbPort },
        async ({
          events,
          recordedOsCalls,
          startRecordingEvents,
          clearEvents,
          setQueryHook,
          setKillHook,
          osKillAttempts,
        }) => {
          let virtualNow = 20_000;
          let inCleanup = false;
          const handle = await startOwnedIsolatedEmulator({
            ports: { dbPort, hubPort, loggingPort: hubPort + 176 },
            maxPortRetries: 0,
            startupTimeoutMs: 2000,
            pollIntervalMs: 20,
            cleanupTimeoutMs: 100,
            cleanupPollIntervalMs: 20,
            nowImpl: () => (inCleanup ? virtualNow : Date.now()),
            sleepImpl: async (ms) => {
              if (!inCleanup) {
                await new Promise((r) => setTimeout(r, ms));
                return;
              }
              virtualNow += ms;
            },
          });

          inCleanup = true;
          startRecordingEvents();
          setQueryHook(() => {
            virtualNow += 10;
            return undefined;
          });
          setKillHook(() => {
            virtualNow += 250; // slow kill blows the 100ms budget even though OS returns status 0!
            return undefined;
          });

          await assert.rejects(
            () => handle.stop(),
            (err) =>
              err instanceof ImportError &&
              err.code === "HARNESS_CLEANUP_TIMEOUT_ERROR" &&
              err.details?.stage === "harness_cleanup_kill" &&
              err.details?.targetRole === "owner" &&
              err.details?.targetPid === 55789 &&
              err.details?.ownerPid === 55789 &&
              err.details?.dbPid === 52525 &&
              err.details?.dbPort === dbPort &&
              err.details?.hubPort === hubPort &&
              err.details?.cleanupTimeoutMs === 100 &&
              err.details?.elapsedMs === 260 &&
              err.details?.remainingMs === 0 &&
              err.details?.lateStatusZero === true
          );
          // Zero post-kill operations started after deadline expired!
          assert.deepEqual(events, ["identity_check:55789", "kill:55789"]);
          if (simPlatform === "win32") {
            assert.deepEqual(
              recordedOsCalls.map((c) => c.timeout),
              [100, 90]
            );
          } else {
            assert.equal(recordedOsCalls[0].timeout, 100);
          }
          assert.equal(handle.isStopped(), false);
          assert.equal(fs.existsSync(handle.tmpDir), true);

          // Separate retry gets a brand-new 100ms deadline and completes cleanly (0 extra kills)
          setKillHook(null);
          setQueryHook(() => {
            virtualNow += 10;
            return undefined;
          });
          clearEvents();
          await handle.stop();
          assert.deepEqual(events, ["identity_check:55789", "identity_check:52525"]);
          assert.deepEqual(
            recordedOsCalls.map((c) => c.timeout),
            [100, 90],
            "Retry must receive a fresh 100ms budget that decreases across steps"
          );
          assert.equal(handle.isStopped(), true);
          assert.equal(fs.existsSync(handle.tmpDir), false);
          assert.equal(osKillAttempts.length, 0);
        }
      );
    });
  }

  // 3. Non-zero taskkill probe receives only remaining budget (and never starts if expired);
  //    ETIMEDOUT from OS returns HARNESS_CLEANUP_TIMEOUT_ERROR without ever passing timeout=0.
  await withOsKillBoundaryGuard(async ({ osKillAttempts }) => {
    let clock = 50_000;
    const seenCalls = [];
    assert.throws(
      () =>
        killProcessTree(
          57010,
          {},
          {
            platform: "win32",
            deadlineMs: clock + 100,
            nowImpl: () => clock,
            ownerContext: {
              ownerPid: 57010,
              dbPid: 57011,
              dbPort: 49200,
              hubPort: 49201,
              tmpDir: "C:\\temp\\budget",
              cleanupTimeoutMs: 100,
              cleanupStartedAt: clock,
              targetRole: "owner",
              targetPid: 57010,
            },
            spawnSyncImpl: (cmd, _args, opts) => {
              seenCalls.push({ cmd, timeout: opts?.timeout });
              if (cmd === "taskkill") {
                clock += 75; // leaves 25ms for non-zero status probe
                return { status: 1, signal: null, stdout: "", stderr: "ERROR: transient" };
              }
              clock += 30; // probe overruns remaining 25ms
              return {
                status: null,
                signal: "SIGKILL",
                error: Object.assign(new Error("ETIMEDOUT"), { code: "ETIMEDOUT" }),
                stdout: "",
                stderr: "",
              };
            },
          }
        ),
      (err) =>
        err instanceof ImportError &&
        err.code === "HARNESS_CLEANUP_TIMEOUT_ERROR" &&
        err.details?.stage === "harness_cleanup_kill_probe" &&
        err.details?.dbPort === 49200 &&
        err.details?.hubPort === 49201 &&
        err.details?.targetRole === "owner"
    );
    assert.deepEqual(seenCalls, [
      { cmd: "taskkill", timeout: 100 },
      { cmd: "powershell", timeout: 25 },
    ]);

    // When taskkill already exhausts full budget (105ms > 100ms), probe MUST NOT be called at all (0 probe calls!)
    clock = 60_000;
    const callsWhenExpired = [];
    assert.throws(
      () =>
        killProcessTree(
          57010,
          {},
          {
            platform: "win32",
            deadlineMs: clock + 100,
            nowImpl: () => clock,
            ownerContext: {
              ownerPid: 57010,
              dbPort: 49200,
              hubPort: 49201,
              cleanupTimeoutMs: 100,
              cleanupStartedAt: clock,
              targetRole: "owner",
            },
            spawnSyncImpl: (cmd, _args, opts) => {
              callsWhenExpired.push({ cmd, timeout: opts?.timeout });
              clock += 105;
              return { status: 1, signal: null, stdout: "", stderr: "ERROR: failed" };
            },
          }
        ),
      (err) =>
        err instanceof ImportError &&
        err.code === "HARNESS_CLEANUP_TIMEOUT_ERROR" &&
        err.details?.stage === "harness_cleanup_kill_probe"
    );
    assert.deepEqual(callsWhenExpired, [{ cmd: "taskkill", timeout: 100 }]);
    assert.equal(osKillAttempts.length, 0);
  });

  // 4. Mandatory cleanup timeout propagates non-zero/rejection through withOwnedIsolatedEmulator
  await assert.rejects(
    () =>
      withOwnedIsolatedEmulator({}, async () => "ok", {
        startEmulatorImpl: async () => ({
          stop: async () => {
            throw new ImportError("HARNESS_CLEANUP_TIMEOUT_ERROR", "Timed out stopping emulator", {
              stage: "harness_cleanup_timeout",
            });
          },
        }),
      }),
    (err) => err instanceof ImportError && err.code === "HARNESS_CLEANUP_TIMEOUT_ERROR"
  );
});

test("Task 4.0 A3 (P3-02): Simulation guard blocks unexpected OS commands per platform and restores process.platform cleanly in finally", async () => {
  const originalPlatform = process.platform;
  await assert.rejects(async () => {
    await withDefaultAdapterOsSimulation({ platform: "linux", dbPort: 50000 }, async () => {
      assert.equal(process.platform, "linux");
      // Calling Windows-only taskkill while simulating Linux MUST be blocked immediately
      cjsChildProcess.spawnSync("taskkill", ["/PID", "55789", "/T", "/F"], { encoding: "utf8" });
    });
  }, /UNEXPECTED_OS_COMMAND_IN_SIMULATION/);
  assert.equal(process.platform, originalPlatform, "process.platform must be restored after exception");

  await assert.rejects(async () => {
    await withDefaultAdapterOsSimulation({ platform: "win32", dbPort: 50000 }, async () => {
      assert.equal(process.platform, "win32");
      // Calling POSIX ps while simulating Windows MUST be blocked immediately
      cjsChildProcess.spawnSync("ps", ["-p", "55789", "-o", "pid=,ppid=,lstart=,args="], {
        encoding: "utf8",
      });
    });
  }, /UNEXPECTED_OS_COMMAND_IN_SIMULATION/);
  assert.equal(process.platform, originalPlatform, "process.platform must be restored after win32 sim");
});
