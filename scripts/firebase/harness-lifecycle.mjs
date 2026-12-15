import { spawn, spawnSync } from "node:child_process";
import crypto from "node:crypto";
import fs from "node:fs";
import net from "node:net";
import os from "node:os";
import path from "node:path";
import {
  DEFAULT_PROJECT_ID,
  DEFAULT_RULES_PATH,
  ImportError,
  safeEmulatorFetch,
  verifyFirebaseEmulator,
} from "./emulator-safety.mjs";

export function buildEnvWithJava(extra = {}) {
  const env = { ...process.env, ...extra };
  const jbrHome = env.JAVA_HOME || "C:\\Program Files\\Android\\Android Studio\\jbr";
  if (fs.existsSync(path.join(jbrHome, "bin", "java.exe"))) {
    env.JAVA_HOME = jbrHome;
    env.Path = `${path.join(jbrHome, "bin")};${env.Path || env.PATH || ""}`;
  }
  return env;
}

/**
 * Allocates `count` distinct ephemeral loopback ports on 127.0.0.1 by keeping all
 * sockets bound simultaneously until all ports are assigned, then closing them cleanly.
 */
export async function allocateDistinctLoopbackPorts(count = 3) {
  const servers = [];
  const ports = [];
  try {
    for (let i = 0; i < count; i++) {
      const server = net.createServer();
      await new Promise((resolve, reject) => {
        server.once("error", reject);
        server.listen(0, "127.0.0.1", resolve);
      });
      servers.push(server);
      ports.push(server.address().port);
    }
    return ports;
  } finally {
    await Promise.all(
      servers.map(
        (srv) =>
          new Promise((resolve) => {
            srv.close(() => resolve());
          })
      )
    );
  }
}

const DEFAULT_OS_COMMAND_TIMEOUT_MS = 5000;

function sanitizePositiveTimeoutMs(timeoutMs, fallbackMs = DEFAULT_OS_COMMAND_TIMEOUT_MS) {
  if (typeof timeoutMs === "number" && Number.isFinite(timeoutMs) && timeoutMs > 0) {
    return Math.max(1, Math.floor(timeoutMs));
  }
  return Math.max(1, Math.floor(fallbackMs));
}

/**
 * Verifies whether `childPid` equals `ancestorPid` or is a descendant of `ancestorPid`
 * in the OS process tree. Used to prove that the RTDB Emulator PID reported by the
 * Emulator Hub actually belongs to the child process spawned by this harness.
 */
export async function isProcessDescendantOf(
  childPid,
  ancestorPid,
  { platform = process.platform, spawnSyncImpl = spawnSync, timeoutMs = DEFAULT_OS_COMMAND_TIMEOUT_MS } = {}
) {
  if (!Number.isInteger(childPid) || !Number.isInteger(ancestorPid) || childPid <= 0 || ancestorPid <= 0) {
    return false;
  }
  if (childPid === ancestorPid) return true;
  const effectiveTimeoutMs = sanitizePositiveTimeoutMs(timeoutMs);

  if (platform === "win32") {
    const psScript = `
      $map = @{}
      Get-CimInstance Win32_Process | ForEach-Object { $map[[int]$_.ProcessId] = [int]$_.ParentProcessId }
      $cur = ${childPid}
      $seen = New-Object 'System.Collections.Generic.HashSet[int]'
      while ($cur -gt 0 -and $seen.Add($cur)) {
        if ($cur -eq ${ancestorPid}) { Write-Output 'TRUE'; exit 0 }
        if ($map.ContainsKey($cur)) { $cur = $map[$cur] } else { break }
      }
      Write-Output 'FALSE'
    `;
    const res = spawnSyncImpl("powershell", ["-NoProfile", "-Command", psScript], {
      encoding: "utf8",
      timeout: effectiveTimeoutMs,
      killSignal: "SIGKILL",
    });
    return Boolean(
      res && !res.error && !res.signal && res.status === 0 && String(res.stdout || "").trim() === "TRUE"
    );
  }

  // POSIX ancestry traversal via `ps -o ppid= -p <pid>`
  let cur = childPid;
  const seen = new Set();
  while (cur > 0 && !seen.has(cur)) {
    if (cur === ancestorPid) return true;
    seen.add(cur);
    const res = spawnSyncImpl("ps", ["-o", "ppid=", "-p", String(cur)], {
      encoding: "utf8",
      timeout: effectiveTimeoutMs,
      killSignal: "SIGKILL",
    });
    if (!res || res.error || res.signal || res.status !== 0) break;
    const parent = Number.parseInt(String(res.stdout || "").trim(), 10);
    if (!Number.isInteger(parent) || parent <= 0) break;
    cur = parent;
  }
  return false;
}

const SENSITIVE_TEXT_PATTERNS = [
  /(Bearer\s+)[^\s"']+/gi,
  /(access_token=)[^&\s"']+/gi,
  /(--token(?:=|\s+))[^\s"']+/gi,
  /(FIREBASE_TOKEN=)[^\s"']+/gi,
];

function redactSensitiveText(value) {
  if (value === null || value === undefined) return "";
  let text = String(value);
  for (const pattern of SENSITIVE_TEXT_PATTERNS) {
    text = text.replace(pattern, "$1[REDACTED]");
  }
  return text;
}

function sanitizeQueryDiagnostic(queryResult) {
  if (!queryResult || typeof queryResult !== "object") return null;
  return {
    state: queryResult.state ?? "unknown",
    reason: queryResult.reason ?? null,
    errorCode: queryResult.errorCode ?? null,
    errorMessage: queryResult.errorMessage ? redactSensitiveText(queryResult.errorMessage) : null,
    status: queryResult.status ?? null,
    signal: queryResult.signal ?? null,
    stdout: queryResult.stdout ? redactSensitiveText(queryResult.stdout).slice(0, 240) : "",
    stderr: queryResult.stderr ? redactSensitiveText(queryResult.stderr).slice(0, 240) : "",
  };
}

function parseWindowsProcessIdentityOutput(expectedPid, stdout, stderr) {
  const trimmed = String(stdout || "").trim();
  const trimmedErr = String(stderr || "").trim();
  if ((trimmed === "NOT_FOUND" || trimmed === "NONE") && !trimmedErr) {
    return { state: "not_found", pid: expectedPid };
  }
  if (!trimmed) {
    return {
      state: "unknown",
      pid: expectedPid,
      reason: "empty_query_output",
      stdout: "",
      stderr: redactSensitiveText(trimmedErr),
    };
  }
  let parsed;
  try {
    parsed = JSON.parse(trimmed);
  } catch {
    return {
      state: "unknown",
      pid: expectedPid,
      reason: "corrupted_query_output",
      stdout: redactSensitiveText(trimmed),
      stderr: redactSensitiveText(trimmedErr),
    };
  }
  const missingFields = [];
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    return {
      state: "unknown",
      pid: expectedPid,
      reason: "corrupted_query_output",
      stdout: redactSensitiveText(trimmed),
      stderr: redactSensitiveText(trimmedErr),
    };
  }
  if (!Number.isInteger(parsed.pid) || parsed.pid !== expectedPid) {
    missingFields.push("pid");
  }
  if (typeof parsed.name !== "string" || parsed.name.trim().length === 0) {
    missingFields.push("name");
  }
  if (typeof parsed.creationDate !== "string" || parsed.creationDate.trim().length === 0) {
    missingFields.push("creationDate");
  }
  if (typeof parsed.commandLine !== "string" || parsed.commandLine.trim().length === 0) {
    missingFields.push("commandLine");
  }
  if (missingFields.length > 0) {
    return {
      state: "unknown",
      pid: expectedPid,
      reason: "missing_identity_fields",
      missingFields,
      stdout: redactSensitiveText(trimmed),
      stderr: redactSensitiveText(trimmedErr),
    };
  }
  return {
    state: "alive",
    identity: {
      pid: parsed.pid,
      parentPid: Number.isInteger(parsed.parentPid) ? parsed.parentPid : null,
      name: parsed.name.trim(),
      creationDate: parsed.creationDate.trim(),
      commandLine: parsed.commandLine.trim(),
    },
  };
}

function parsePosixProcessIdentityOutput(expectedPid, stdout, stderr) {
  const line = String(stdout || "").trim();
  const trimmedErr = String(stderr || "").trim();
  if (!line && !trimmedErr) {
    return { state: "not_found", pid: expectedPid };
  }
  const match = line.match(
    /^(\d+)\s+(\d+)\s+([A-Za-z]{3}\s+[A-Za-z]{3}\s+\d+\s+\d{2}:\d{2}:\d{2}\s+\d{4})\s+(.+)$/
  );
  if (!match || Number.parseInt(match[1], 10) !== expectedPid) {
    return {
      state: "unknown",
      pid: expectedPid,
      reason: "missing_identity_fields",
      stdout: redactSensitiveText(line),
      stderr: redactSensitiveText(trimmedErr),
    };
  }
  const creationDate = match[3].trim();
  const commandLine = match[4].trim();
  if (!creationDate || !commandLine) {
    return {
      state: "unknown",
      pid: expectedPid,
      reason: "missing_identity_fields",
      stdout: redactSensitiveText(line),
      stderr: redactSensitiveText(trimmedErr),
    };
  }
  return {
    state: "alive",
    identity: {
      pid: expectedPid,
      parentPid: Number.parseInt(match[2], 10),
      creationDate,
      commandLine,
    },
  };
}

/**
 * Queries OS process identity without conflating "PID not found" with permission errors,
 * tool/timeout failures, corrupted output, or missing identity fields.
 *
 * Returns `{ state: "alive", identity }`, `{ state: "not_found", pid }`, or
 * `{ state: "unknown", pid, reason, ... }`.
 */
export function queryProcessIdentity(
  pid,
  { platform = process.platform, spawnSyncImpl = spawnSync, timeoutMs = DEFAULT_OS_COMMAND_TIMEOUT_MS } = {}
) {
  if (!Number.isInteger(pid) || pid <= 0) {
    return { state: "unknown", pid, reason: "invalid_pid" };
  }
  const effectiveTimeoutMs = sanitizePositiveTimeoutMs(timeoutMs);

  if (platform === "win32") {
    const psScript = `
      $ErrorActionPreference = 'Stop'
      try {
        $p = Get-CimInstance Win32_Process -Filter "ProcessId = ${pid}" -ErrorAction Stop
        if ($null -eq $p) {
          Write-Output 'NOT_FOUND'
          exit 0
        }
        [pscustomobject]@{
          pid = [int]$p.ProcessId
          parentPid = if ($null -ne $p.ParentProcessId) { [int]$p.ParentProcessId } else { $null }
          name = if ($null -ne $p.Name) { [string]$p.Name } else { $null }
          creationDate = if ($null -ne $p.CreationDate) { $p.CreationDate.ToUniversalTime().ToString('o') } else { $null }
          commandLine = if ($null -ne $p.CommandLine) { [string]$p.CommandLine } else { $null }
        } | ConvertTo-Json -Compress
        exit 0
      } catch {
        [Console]::Error.WriteLine($_.Exception.Message)
        exit 2
      }
    `;
    const res = spawnSyncImpl("powershell", ["-NoProfile", "-Command", psScript], {
      encoding: "utf8",
      timeout: effectiveTimeoutMs,
      killSignal: "SIGKILL",
    });
    if (!res || typeof res !== "object") {
      return { state: "unknown", pid, reason: "invalid_query_result" };
    }
    const stdout = typeof res.stdout === "string" ? res.stdout.trim() : "";
    const stderr = typeof res.stderr === "string" ? res.stderr.trim() : "";
    if (res.error) {
      const errorCode = res.error?.code ?? null;
      return {
        state: "unknown",
        pid,
        reason: errorCode === "ETIMEDOUT" ? "query_timeout" : "query_exec_error",
        errorCode,
        errorMessage: redactSensitiveText(res.error?.message || String(res.error)),
        status: res.status ?? null,
        signal: res.signal ?? null,
        stdout: redactSensitiveText(stdout),
        stderr: redactSensitiveText(stderr),
      };
    }
    if (res.signal) {
      return {
        state: "unknown",
        pid,
        reason: "query_signaled",
        status: res.status ?? null,
        signal: res.signal,
        stdout: redactSensitiveText(stdout),
        stderr: redactSensitiveText(stderr),
      };
    }
    if (res.status !== 0) {
      return {
        state: "unknown",
        pid,
        reason: "query_nonzero_exit",
        status: res.status ?? null,
        stdout: redactSensitiveText(stdout),
        stderr: redactSensitiveText(stderr),
      };
    }
    return parseWindowsProcessIdentityOutput(pid, stdout, stderr);
  }

  const res = spawnSyncImpl("ps", ["-p", String(pid), "-o", "pid=,ppid=,lstart=,args="], {
    encoding: "utf8",
    timeout: effectiveTimeoutMs,
    killSignal: "SIGKILL",
  });
  if (!res || typeof res !== "object") {
    return { state: "unknown", pid, reason: "invalid_query_result" };
  }
  const stdout = typeof res.stdout === "string" ? res.stdout.trim() : "";
  const stderr = typeof res.stderr === "string" ? res.stderr.trim() : "";
  if (res.error) {
    const errorCode = res.error?.code ?? null;
    return {
      state: "unknown",
      pid,
      reason: errorCode === "ETIMEDOUT" ? "query_timeout" : "query_exec_error",
      errorCode,
      errorMessage: redactSensitiveText(res.error?.message || String(res.error)),
      status: res.status ?? null,
      signal: res.signal ?? null,
      stdout: redactSensitiveText(stdout),
      stderr: redactSensitiveText(stderr),
    };
  }
  if (res.signal) {
    return {
      state: "unknown",
      pid,
      reason: "query_signaled",
      status: res.status ?? null,
      signal: res.signal,
      stdout: redactSensitiveText(stdout),
      stderr: redactSensitiveText(stderr),
    };
  }
  if ((res.status === 1 || res.status === 0) && !stdout && !stderr) {
    return { state: "not_found", pid };
  }
  if (res.status !== 0) {
    return {
      state: "unknown",
      pid,
      reason: "query_nonzero_exit",
      status: res.status ?? null,
      stdout: redactSensitiveText(stdout),
      stderr: redactSensitiveText(stderr),
    };
  }
  return parsePosixProcessIdentityOutput(pid, stdout, stderr);
}

export function captureProcessIdentity(
  pid,
  { platform = process.platform, spawnSyncImpl = spawnSync, timeoutMs = DEFAULT_OS_COMMAND_TIMEOUT_MS } = {}
) {
  const result = queryProcessIdentity(pid, { platform, spawnSyncImpl, timeoutMs });
  if (result.state === "alive") return result.identity;
  if (result.state === "not_found") return null;
  throw new ImportError(
    "HARNESS_CLEANUP_ERROR",
    `Failed to query process identity for PID ${pid} (${result.reason || "unknown"}).`,
    {
      stage: "harness_process_query",
      pid,
      platform,
      queryFailure: sanitizeQueryDiagnostic(result),
    }
  );
}

function hasRequiredIdentityFields(identity, { requireName = false } = {}) {
  if (!identity || typeof identity !== "object") return false;
  if (!Number.isInteger(identity.pid) || identity.pid <= 0) return false;
  if (typeof identity.creationDate !== "string" || identity.creationDate.trim().length === 0) {
    return false;
  }
  if (typeof identity.commandLine !== "string" || identity.commandLine.trim().length === 0) {
    return false;
  }
  if (requireName && (typeof identity.name !== "string" || identity.name.trim().length === 0)) {
    return false;
  }
  return true;
}

/**
 * Compares stable process identity fields (`pid`, `creationDate`, `commandLine`, and `name`
 * when present). Intentionally ignores mutable `parentPid` so reparented POSIX children
 * (e.g. `ppid -> 1` after parent exits) are still recognized as owned processes during cleanup.
 */
export function isProcessIdentityMatch(currentIdentity, expectedIdentity) {
  const requireName = expectedIdentity?.name !== undefined;
  if (!hasRequiredIdentityFields(expectedIdentity, { requireName })) return false;
  if (!hasRequiredIdentityFields(currentIdentity, { requireName })) return false;
  if (currentIdentity.pid !== expectedIdentity.pid) return false;
  if (currentIdentity.creationDate.trim() !== expectedIdentity.creationDate.trim()) return false;
  if (currentIdentity.commandLine.trim() !== expectedIdentity.commandLine.trim()) return false;
  if (requireName && currentIdentity.name.trim() !== expectedIdentity.name.trim()) return false;
  return true;
}

/**
 * Classifies an owned PID against its immutable startup baseline identity into one of four states:
 *  - `"alive_owned"`: running and matches baseline identity
 *  - `"exited_confirmed"`: OS query proved PID no longer exists
 *  - `"reused_foreign"`: PID exists with complete identity fields that belong to a different process (must NOT be killed)
 *  - `"unknown"`: baseline missing/incomplete or OS query failed/corrupted/missing required fields (must NOT assume exited or kill blindly)
 */
export function verifyOwnedProcessState(
  pid,
  expectedIdentity,
  {
    platform = process.platform,
    spawnSyncImpl = spawnSync,
    queryProcessIdentityImpl = queryProcessIdentity,
    timeoutMs = DEFAULT_OS_COMMAND_TIMEOUT_MS,
  } = {}
) {
  if (!Number.isInteger(pid) || pid <= 0) {
    return { status: "unknown", reason: "invalid_pid", query: null };
  }
  const requireName = expectedIdentity?.name !== undefined;
  if (!hasRequiredIdentityFields(expectedIdentity, { requireName })) {
    return { status: "unknown", reason: "missing_baseline_identity", query: null };
  }
  const query = queryProcessIdentityImpl(pid, { platform, spawnSyncImpl, timeoutMs });
  if (!query || typeof query !== "object") {
    return { status: "unknown", reason: "invalid_query_result", query: null };
  }
  if (query.state === "not_found") {
    return { status: "exited_confirmed", query };
  }
  if (query.state === "alive") {
    if (!hasRequiredIdentityFields(query.identity, { requireName })) {
      return {
        status: "unknown",
        reason: "missing_identity_fields",
        query,
      };
    }
    if (isProcessIdentityMatch(query.identity, expectedIdentity)) {
      return { status: "alive_owned", identity: query.identity, query };
    }
    return {
      status: "reused_foreign",
      observedPid: query.identity?.pid ?? pid,
      observedName: query.identity?.name ?? null,
      observedCreationDate: query.identity?.creationDate ?? null,
      query,
    };
  }
  return {
    status: "unknown",
    reason: query.reason || "query_failed",
    query,
  };
}

export function isOwnedProcessAlive(
  pid,
  expectedIdentity = null,
  {
    platform = process.platform,
    spawnSyncImpl = spawnSync,
    processKillImpl = process.kill,
    timeoutMs = DEFAULT_OS_COMMAND_TIMEOUT_MS,
  } = {}
) {
  if (!Number.isInteger(pid) || pid <= 0) return false;
  if (expectedIdentity) {
    const check = verifyOwnedProcessState(pid, expectedIdentity, { platform, spawnSyncImpl, timeoutMs });
    if (check.status === "alive_owned") return true;
    if (check.status === "exited_confirmed" || check.status === "reused_foreign") return false;
    throw new ImportError(
      "HARNESS_CLEANUP_ERROR",
      `Cannot verify whether owned PID ${pid} is alive (${check.reason}).`,
      {
        stage: "harness_cleanup_verify",
        pid,
        platform,
        queryFailure: sanitizeQueryDiagnostic(check.query),
      }
    );
  }
  if (platform === "win32") {
    const query = queryProcessIdentity(pid, { platform, spawnSyncImpl, timeoutMs });
    if (query.state === "alive") return true;
    if (query.state === "not_found") return false;
    throw new ImportError(
      "HARNESS_CLEANUP_ERROR",
      `Cannot verify whether PID ${pid} is alive (${query.reason}).`,
      {
        stage: "harness_cleanup_verify",
        pid,
        platform,
        queryFailure: sanitizeQueryDiagnostic(query),
      }
    );
  }
  try {
    processKillImpl(pid, 0);
    return true;
  } catch (err) {
    if (err?.code === "ESRCH") return false;
    if (err?.code === "EPERM") return true;
    throw err;
  }
}

function normalizeKillProcessTreeArgs(procOrOptions, maybeOptions) {
  if (maybeOptions !== undefined) {
    return maybeOptions && typeof maybeOptions === "object" ? maybeOptions : {};
  }
  if (!procOrOptions || typeof procOrOptions !== "object") {
    return {};
  }
  const looksLikeChildProcess =
    typeof procOrOptions.once === "function" ||
    typeof procOrOptions.kill === "function" ||
    ("stdout" in procOrOptions && "stderr" in procOrOptions);
  return looksLikeChildProcess ? {} : procOrOptions;
}

export function killProcessTree(pid, procOrOptions = {}, maybeOptions = undefined) {
  const {
    platform = process.platform,
    spawnSyncImpl = spawnSync,
    processKillImpl = process.kill,
    isProcessAliveImpl = null,
    queryProcessIdentityImpl = queryProcessIdentity,
    childExited = false,
    expectedIdentity = null,
    ownerContext = null,
    timeoutMs = DEFAULT_OS_COMMAND_TIMEOUT_MS,
    deadlineMs = null,
    nowImpl = Date.now,
  } = normalizeKillProcessTreeArgs(procOrOptions, maybeOptions);
  const stage = ownerContext?.stage || "harness_cleanup_kill";
  const { cleanupStartedAt: ownerCleanupStartedAt, ...publicOwnerContext } = ownerContext || {};
  const safeOwnerContext = ownerContext ? { ...publicOwnerContext, stage } : { stage };
  const startedAt = ownerCleanupStartedAt ?? nowImpl();
  const configuredBudgetMs =
    typeof ownerContext?.cleanupTimeoutMs === "number" && Number.isFinite(ownerContext.cleanupTimeoutMs)
      ? ownerContext.cleanupTimeoutMs
      : sanitizePositiveTimeoutMs(timeoutMs);
  const effectiveDeadlineMs =
    typeof deadlineMs === "number" && Number.isFinite(deadlineMs)
      ? deadlineMs
      : nowImpl() + sanitizePositiveTimeoutMs(timeoutMs);

  const buildKillTimeoutError = (stageName = stage, extraDetails = {}) => {
    const elapsedMs = Math.max(0, nowImpl() - startedAt);
    const remainingMs = Math.max(0, effectiveDeadlineMs - nowImpl());
    const targetRole = safeOwnerContext.targetRole || "process";
    return new ImportError(
      "HARNESS_CLEANUP_TIMEOUT_ERROR",
      `Cleanup timed out while terminating ${targetRole} PID ${pid} at stage=${stageName} (elapsed=${elapsedMs}ms, budget=${configuredBudgetMs}ms).`,
      {
        pid,
        platform,
        targetRole,
        targetPid: safeOwnerContext.targetPid ?? pid,
        cleanupTimeoutMs: configuredBudgetMs,
        elapsedMs,
        remainingMs,
        childExited,
        ...safeOwnerContext,
        stage: stageName,
        ...extraDetails,
      }
    );
  };

  if (!Number.isInteger(pid) || pid <= 0) {
    throw new ImportError("HARNESS_CLEANUP_ERROR", `Refusing to terminate invalid PID "${pid}".`, {
      pid,
      platform,
      ...safeOwnerContext,
    });
  }

  const remainingBeforeKill = effectiveDeadlineMs - nowImpl();
  if (remainingBeforeKill <= 0) {
    throw buildKillTimeoutError(stage, { remainingMs: 0 });
  }
  const killCommandTimeoutMs = Math.max(1, Math.floor(remainingBeforeKill));

  if (platform === "win32") {
    const res = spawnSyncImpl("taskkill", ["/PID", String(pid), "/T", "/F"], {
      encoding: "utf8",
      stdio: ["ignore", "pipe", "pipe"],
      timeout: killCommandTimeoutMs,
      killSignal: "SIGKILL",
    });
    if (!res || typeof res !== "object") {
      throw new ImportError(
        "HARNESS_CLEANUP_ERROR",
        `taskkill returned an invalid result while terminating PID ${pid}.`,
        { pid, platform, ...safeOwnerContext }
      );
    }

    const stdout = redactSensitiveText(typeof res.stdout === "string" ? res.stdout.trim() : "");
    const stderr = redactSensitiveText(typeof res.stderr === "string" ? res.stderr.trim() : "");
    const combinedOutput = [stderr, stdout].filter(Boolean).join("\n");

    if (res.error) {
      const errorCode = res.error?.code ?? null;
      const errorMessage = redactSensitiveText(res.error?.message || String(res.error));
      if (errorCode === "ETIMEDOUT") {
        throw buildKillTimeoutError(stage, {
          errorCode,
          errorMessage,
          status: res.status ?? null,
          signal: res.signal ?? null,
          stdout,
          stderr,
        });
      }
      throw new ImportError(
        "HARNESS_CLEANUP_ERROR",
        `Failed to execute taskkill for PID ${pid}: ${errorCode ? `${errorCode} - ` : ""}${errorMessage}`,
        {
          pid,
          platform,
          errorCode,
          errorMessage,
          status: res.status ?? null,
          signal: res.signal ?? null,
          childExited,
          stdout,
          stderr,
          ...safeOwnerContext,
        }
      );
    }

    if (res.signal) {
      if (nowImpl() >= effectiveDeadlineMs) {
        throw buildKillTimeoutError(stage, {
          status: res.status ?? null,
          signal: res.signal,
          stdout,
          stderr,
        });
      }
      throw new ImportError(
        "HARNESS_CLEANUP_ERROR",
        `taskkill for PID ${pid} was terminated by signal ${res.signal}.`,
        {
          pid,
          platform,
          status: res.status ?? null,
          signal: res.signal,
          childExited,
          stdout,
          stderr,
          ...safeOwnerContext,
        }
      );
    }

    if (res.status !== 0) {
      const hasAccessDenied = /access\s+is\s+denied|EACCES|EPERM/i.test(combinedOutput);
      const isNotFoundMessage = /not\s+found|no\s+running\s+instance/i.test(combinedOutput);
      const remainingForProbe = effectiveDeadlineMs - nowImpl();
      if (remainingForProbe <= 0) {
        throw buildKillTimeoutError("harness_cleanup_kill_probe", {
          status: res.status,
          stdout,
          stderr,
          remainingMs: 0,
        });
      }
      const probeTimeoutMs = Math.max(1, Math.floor(remainingForProbe));
      let stillAlive = null;
      let probeFailure = null;
      let probeTimedOut = false;
      if (typeof isProcessAliveImpl === "function") {
        try {
          stillAlive = Boolean(isProcessAliveImpl(pid, { timeoutMs: probeTimeoutMs }));
        } catch (probeErr) {
          probeFailure = redactSensitiveText(probeErr?.message || String(probeErr));
          if (probeErr?.code === "ETIMEDOUT" || probeErr?.code === "HARNESS_CLEANUP_TIMEOUT_ERROR") {
            probeTimedOut = true;
          }
        }
      } else if (expectedIdentity) {
        const verifyRes = verifyOwnedProcessState(pid, expectedIdentity, {
          platform,
          spawnSyncImpl,
          queryProcessIdentityImpl,
          timeoutMs: probeTimeoutMs,
        });
        if (verifyRes.status === "alive_owned") {
          stillAlive = true;
        } else if (verifyRes.status === "exited_confirmed" || verifyRes.status === "reused_foreign") {
          stillAlive = false;
        } else {
          probeFailure = sanitizeQueryDiagnostic(verifyRes.query) || { reason: verifyRes.reason };
          if (verifyRes.query?.errorCode === "ETIMEDOUT" || verifyRes.reason === "query_timeout") {
            probeTimedOut = true;
          }
        }
      } else {
        const queryRes = queryProcessIdentityImpl(pid, {
          platform,
          spawnSyncImpl,
          timeoutMs: probeTimeoutMs,
        });
        if (queryRes.state === "alive") {
          stillAlive = true;
        } else if (queryRes.state === "not_found") {
          stillAlive = false;
        } else {
          probeFailure = sanitizeQueryDiagnostic(queryRes);
          if (queryRes.errorCode === "ETIMEDOUT" || queryRes.reason === "query_timeout") {
            probeTimedOut = true;
          }
        }
      }

      if (probeTimedOut || nowImpl() >= effectiveDeadlineMs) {
        throw buildKillTimeoutError("harness_cleanup_kill_probe", {
          status: res.status,
          stillAlive,
          probeFailure,
          stdout,
          stderr,
        });
      }

      const confirmedAlreadyExited =
        !hasAccessDenied &&
        res.status === 128 &&
        stillAlive === false &&
        probeFailure === null &&
        (isNotFoundMessage || childExited);

      if (confirmedAlreadyExited) {
        return {
          terminated: true,
          alreadyExited: true,
          status: res.status,
          signal: null,
          stdout,
          stderr,
        };
      }

      throw new ImportError(
        "HARNESS_CLEANUP_ERROR",
        `taskkill failed for PID ${pid} (status=${res.status}, signal=${res.signal ?? "none"})${combinedOutput ? `: ${combinedOutput}` : ""}`,
        {
          pid,
          platform,
          status: res.status,
          signal: res.signal ?? null,
          stillAlive,
          probeFailure,
          childExited,
          stdout,
          stderr,
          ...safeOwnerContext,
        }
      );
    }

    if (nowImpl() >= effectiveDeadlineMs) {
      throw buildKillTimeoutError(stage, {
        status: 0,
        stdout,
        stderr,
        lateStatusZero: true,
      });
    }

    return {
      terminated: true,
      alreadyExited: false,
      status: 0,
      signal: null,
      stdout,
      stderr,
    };
  }

  try {
    processKillImpl(pid, "SIGTERM");
    if (nowImpl() >= effectiveDeadlineMs) {
      throw buildKillTimeoutError(stage, {
        status: 0,
        signal: "SIGTERM",
        lateStatusZero: true,
      });
    }
    return {
      terminated: true,
      alreadyExited: false,
      status: 0,
      signal: "SIGTERM",
    };
  } catch (err) {
    if (err instanceof ImportError && err.code === "HARNESS_CLEANUP_TIMEOUT_ERROR") {
      throw err;
    }
    if (err?.code === "ESRCH") {
      if (nowImpl() >= effectiveDeadlineMs) {
        throw buildKillTimeoutError(stage, {
          status: 0,
          signal: "SIGTERM",
          alreadyExited: true,
          lateStatusZero: true,
        });
      }
      return {
        terminated: true,
        alreadyExited: true,
        status: 0,
        signal: "SIGTERM",
      };
    }
    if (String(err?.message || "").includes("OS_KILL_BOUNDARY_VIOLATION")) {
      throw err;
    }
    const errorCode = err?.code ?? null;
    const errorMessage = redactSensitiveText(err?.message || String(err));
    throw new ImportError(
      "HARNESS_CLEANUP_ERROR",
      `Failed to send SIGTERM to PID ${pid}: ${errorCode ? `${errorCode} - ` : ""}${errorMessage}`,
      {
        pid,
        platform,
        errorCode,
        errorMessage,
        childExited,
        ...safeOwnerContext,
      }
    );
  }
}

const WRITE_METHODS = new Set(["PUT", "PATCH", "POST", "DELETE"]);

async function queryHubOwnership(
  hubOrigin,
  expectedDbPort,
  expectedHubPort,
  ownerPid,
  { expectedDbPid = null, fetchImpl, checkPidDescendantImpl }
) {
  let res;
  try {
    res = await safeEmulatorFetch(
      `${hubOrigin}/emulators`,
      { method: "GET", headers: { Accept: "application/json" } },
      { expectedOrigin: hubOrigin, fetchImpl, timeoutMs: 2000, stage: "harness_hub_probe" }
    );
  } catch {
    return { ready: false, reason: "hub_unreachable" };
  }
  if (res.status !== 200) {
    return { ready: false, reason: `hub_http_${res.status}` };
  }
  let hubJson;
  try {
    hubJson = await res.json();
  } catch {
    return { ready: false, reason: "hub_invalid_json" };
  }

  const dbInfo = hubJson?.database;
  const hubInfo = hubJson?.hub;
  if (!hubInfo || hubInfo.port !== expectedHubPort) {
    return {
      ready: false,
      fatalOwnershipMismatch: true,
      reason: `Hub reported mismatched hub port (hub=${hubInfo?.port}; expected hub=${expectedHubPort})`,
    };
  }
  if (!dbInfo) {
    return {
      ready: false,
      fatalOwnershipMismatch: true,
      reason: `Hub at port ${expectedHubPort} no longer reports a database emulator entry`,
    };
  }
  if (dbInfo.port !== expectedDbPort) {
    return {
      ready: false,
      fatalOwnershipMismatch: true,
      reason: `Hub reported mismatched database port (db=${dbInfo.port}; expected db=${expectedDbPort})`,
    };
  }

  const dbPid = dbInfo.pid;
  if (!Number.isInteger(dbPid) || dbPid <= 0) {
    return { ready: false, reason: "hub_missing_db_pid" };
  }
  if (expectedDbPid !== null && dbPid !== expectedDbPid) {
    return {
      ready: false,
      fatalOwnershipMismatch: true,
      dbPid,
      reason: `RTDB PID changed from ${expectedDbPid} to ${dbPid} on port ${expectedDbPort}`,
    };
  }

  const owned = await checkPidDescendantImpl(dbPid, ownerPid);
  if (!owned) {
    return {
      ready: false,
      fatalOwnershipMismatch: true,
      dbPid,
      reason: `RTDB PID ${dbPid} on port ${expectedDbPort} is NOT owned by harness process ${ownerPid}`,
    };
  }

  return { ready: true, dbPid, hubJson };
}

function defaultSpawnEmulator(
  tmpDir,
  tmpFirebaseConfigPath,
  projectId,
  _ports = null,
  { platform = process.platform } = {}
) {
  const emuCmd = platform === "win32" ? "cmd.exe" : "firebase";
  const emuArgs =
    platform === "win32"
      ? [
          "/c",
          "firebase.cmd",
          "emulators:start",
          "--only",
          "database",
          "--project",
          projectId,
          "--config",
          tmpFirebaseConfigPath,
        ]
      : ["emulators:start", "--only", "database", "--project", projectId, "--config", tmpFirebaseConfigPath];
  return spawn(emuCmd, emuArgs, {
    cwd: tmpDir,
    env: buildEnvWithJava(),
    stdio: ["ignore", "pipe", "pipe"],
  });
}

function isPortBindFailureOutput(outputText) {
  return /port\s+(?:\d+\s+)?is\s+not\s+open|could\s+not\s+start|EADDRINUSE|address\s+already\s+in\s+use|already\s+taken/i.test(
    outputText
  );
}

/**
 * Starts a strictly owned, isolated Firebase RTDB Emulator instance on freshly allocated
 * loopback ports (unless explicit `ports` are provided for testing).
 *
 * Ownership is proven ONLY when ALL four conditions hold simultaneously:
 *  1. The spawned child process is alive (`!exited && !spawnError`).
 *  2. The spawned process itself emitted readiness on stdout/stderr mentioning the allocated DB port.
 *  3. The Emulator Hub at `127.0.0.1:<hubPort>/emulators` reports `database.port === dbPort`
 *     AND `database.pid` is verified to be a descendant of our spawned `emuProc.pid`.
 *  4. `verifyFirebaseEmulator(dbOrigin)` verifies authentic Firebase RTDB headers & schema.
 *
 * Never falls back to an existing Emulator, never kills processes it did not spawn,
 * and cleans up its own child process tree + temp directory on every failure path.
 */
export const DEFAULT_PROCESS_ADAPTER = Object.freeze({
  spawn: defaultSpawnEmulator,
  killProcessTree,
});

/**
 * Resolves a coupled `{ spawn, killProcessTree }` adapter and fails closed whenever a custom/fake
 * `spawn` is supplied without a matching custom/fake `killProcessTree`, guaranteeing that fake
 * test PIDs can never reach real OS `taskkill` or `process.kill`.
 */
export function resolveProcessAdapter({
  processAdapter = null,
  spawnImpl = null,
  killProcessTreeImpl = null,
} = {}) {
  const hasProcessAdapter = processAdapter !== null && processAdapter !== undefined;
  const hasSpawnArg = spawnImpl !== null && spawnImpl !== undefined;
  const hasKillArg = killProcessTreeImpl !== null && killProcessTreeImpl !== undefined;

  if (hasProcessAdapter && (hasSpawnArg || hasKillArg)) {
    throw new ImportError(
      "HARNESS_CLEANUP_CONFIG_ERROR",
      "Contradictory adapter configuration: pass either processAdapter OR (spawnImpl + killProcessTreeImpl), not both.",
      { stage: "harness_config" }
    );
  }

  if (hasProcessAdapter) {
    if (typeof processAdapter !== "object" || Array.isArray(processAdapter)) {
      throw new ImportError(
        "HARNESS_CLEANUP_CONFIG_ERROR",
        "processAdapter must be a plain object providing both spawn() and killProcessTree() functions.",
        { stage: "harness_config" }
      );
    }
    if (typeof processAdapter.spawn !== "function" || typeof processAdapter.killProcessTree !== "function") {
      throw new ImportError(
        "HARNESS_CLEANUP_CONFIG_ERROR",
        "Custom processAdapter must provide both spawn() and killProcessTree() functions so fake processes can never invoke real OS process termination.",
        { stage: "harness_config" }
      );
    }
    if (
      processAdapter.isProcessAlive !== undefined &&
      processAdapter.isProcessAlive !== null &&
      typeof processAdapter.isProcessAlive !== "function"
    ) {
      throw new ImportError(
        "HARNESS_CLEANUP_CONFIG_ERROR",
        "processAdapter.isProcessAlive must be a function when provided.",
        { stage: "harness_config" }
      );
    }
    const isDefaultSpawn = processAdapter.spawn === defaultSpawnEmulator;
    const isDefaultKill = processAdapter.killProcessTree === killProcessTree;
    if (isDefaultSpawn !== isDefaultKill) {
      throw new ImportError(
        "HARNESS_CLEANUP_CONFIG_ERROR",
        isDefaultSpawn
          ? "Refusing to pair the default OS spawn with a custom/fake killProcessTree(). Provide a matching processAdapter."
          : "Refusing to pair a custom/fake processAdapter.spawn with the real OS killProcessTree(). Provide a matching fake killProcessTree().",
        { stage: "harness_config" }
      );
    }
    return {
      spawn: processAdapter.spawn,
      killProcessTree: processAdapter.killProcessTree,
      isProcessAlive: processAdapter.isProcessAlive ?? null,
      isDefault: isDefaultSpawn && isDefaultKill,
    };
  }

  if (!hasSpawnArg && !hasKillArg) {
    return {
      spawn: defaultSpawnEmulator,
      killProcessTree,
      isProcessAlive: null,
      isDefault: true,
    };
  }

  if (hasSpawnArg && typeof spawnImpl !== "function") {
    throw new ImportError("HARNESS_CLEANUP_CONFIG_ERROR", "spawnImpl must be a function when provided.", {
      stage: "harness_config",
    });
  }
  if (hasKillArg && typeof killProcessTreeImpl !== "function") {
    throw new ImportError(
      "HARNESS_CLEANUP_CONFIG_ERROR",
      "killProcessTreeImpl must be a function when provided.",
      { stage: "harness_config" }
    );
  }
  if (hasSpawnArg !== hasKillArg) {
    throw new ImportError(
      "HARNESS_CLEANUP_CONFIG_ERROR",
      hasSpawnArg
        ? "Custom spawnImpl was provided without a matching killProcessTreeImpl (or processAdapter). Refusing to start so fake PIDs can never reach real OS taskkill/process.kill."
        : "killProcessTreeImpl was provided without a matching spawnImpl (or processAdapter). Refusing to pair default OS spawn with custom cleanup.",
      { stage: "harness_config" }
    );
  }

  const isDefaultSpawn = spawnImpl === defaultSpawnEmulator;
  const isDefaultKill = killProcessTreeImpl === killProcessTree;
  if (isDefaultSpawn !== isDefaultKill) {
    throw new ImportError(
      "HARNESS_CLEANUP_CONFIG_ERROR",
      isDefaultSpawn
        ? "Refusing to pair the default OS spawn with a custom/fake killProcessTreeImpl."
        : "Refusing to pair a custom/fake spawnImpl with the real OS killProcessTree().",
      { stage: "harness_config" }
    );
  }

  return {
    spawn: spawnImpl,
    killProcessTree: killProcessTreeImpl,
    isProcessAlive: null,
    isDefault: isDefaultSpawn && isDefaultKill,
  };
}

export async function startOwnedIsolatedEmulator({
  rulesPath = DEFAULT_RULES_PATH,
  projectId = DEFAULT_PROJECT_ID,
  ports = null,
  maxPortRetries = ports ? 0 : 2,
  startupTimeoutMs = 30000,
  pollIntervalMs = 300,
  cleanupTimeoutMs = 5000,
  cleanupPollIntervalMs = 50,
  platform = process.platform,
  nowImpl = Date.now,
  sleepImpl = (ms) => new Promise((r) => setTimeout(r, ms)),
  processAdapter = null,
  spawnImpl = null,
  killProcessTreeImpl = null,
  checkPidDescendantImpl = null,
  queryProcessIdentityImpl = queryProcessIdentity,
  fetchImpl = globalThis.fetch,
} = {}) {
  const activeCheckPidDescendant =
    typeof checkPidDescendantImpl === "function"
      ? checkPidDescendantImpl
      : (childPid, ancestorPid) => isProcessDescendantOf(childPid, ancestorPid, { platform });
  const {
    spawn: activeSpawn,
    killProcessTree: activeKillProcessTree,
    isProcessAlive: activeIsProcessAlive,
    isDefault: isDefaultAdapter,
  } = resolveProcessAdapter({
    processAdapter,
    spawnImpl,
    killProcessTreeImpl,
  });
  let lastError = null;

  for (let attempt = 0; attempt <= maxPortRetries; attempt++) {
    const [dbPort, hubPort, loggingPort] = ports
      ? [ports.dbPort, ports.hubPort, ports.loggingPort]
      : await allocateDistinctLoopbackPorts(3);

    const dbOrigin = `http://127.0.0.1:${dbPort}`;
    const hubOrigin = `http://127.0.0.1:${hubPort}`;
    const runId = crypto.randomBytes(4).toString("hex");
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), `foodapp-owned-emu-${runId}-`));
    const tmpRulesPath = path.join(tmpDir, "database.rules.json");
    const tmpFirebaseConfigPath = path.join(tmpDir, "firebase.json");

    fs.copyFileSync(rulesPath, tmpRulesPath);
    fs.writeFileSync(
      tmpFirebaseConfigPath,
      JSON.stringify(
        {
          database: { rules: tmpRulesPath },
          emulators: {
            database: { host: "127.0.0.1", port: dbPort },
            hub: { host: "127.0.0.1", port: hubPort },
            logging: { host: "127.0.0.1", port: loggingPort },
            ui: { enabled: false },
            singleProjectMode: true,
          },
        },
        null,
        2
      ),
      "utf8"
    );

    let emuProc;
    try {
      emuProc = isDefaultAdapter
        ? activeSpawn(
            tmpDir,
            tmpFirebaseConfigPath,
            projectId,
            { dbPort, hubPort, loggingPort },
            { platform }
          )
        : activeSpawn(tmpDir, tmpFirebaseConfigPath, projectId, { dbPort, hubPort, loggingPort });
    } catch (err) {
      fs.rmSync(tmpDir, { recursive: true, force: true });
      throw new ImportError(
        "HARNESS_STARTUP_ERROR",
        `Failed to spawn Firebase Emulator process: ${err.message}`,
        {
          stage: "harness_spawn",
          dbPort,
          hubPort,
        }
      );
    }

    let output = "";
    let processReadySignal = false;
    let spawnError = null;
    let exited = false;
    let exitCode = null;
    let exitSignal = null;
    let verifiedDbPid = null;
    let verifiedDbIdentity = null;
    let ownerIdentity = null;
    let ownerStartupExitedConfirmed = false;
    let ownerStartupQueryFailure = null;
    let stopped = false;
    let activeStopPromise = null;

    if (isDefaultAdapter && Number.isInteger(emuProc?.pid) && emuProc.pid > 0) {
      const initialOwnerQuery = queryProcessIdentityImpl(emuProc.pid, { platform });
      if (initialOwnerQuery?.state === "alive") {
        ownerIdentity = Object.freeze({ ...initialOwnerQuery.identity });
      } else if (initialOwnerQuery?.state === "not_found") {
        ownerStartupExitedConfirmed = true;
      } else {
        ownerStartupQueryFailure = initialOwnerQuery;
      }
    }

    const onOutput = (chunk) => {
      const text = chunk.toString();
      output += text;
      if (
        /All emulators ready!/i.test(output) ||
        (output.includes(`127.0.0.1:${dbPort}`) && /Emulator Hub/i.test(output))
      ) {
        processReadySignal = true;
      }
    };

    emuProc.stdout?.on("data", onOutput);
    emuProc.stderr?.on("data", onOutput);
    emuProc.once("error", (err) => {
      spawnError = err;
      exited = true;
    });
    emuProc.once("exit", (code, signal) => {
      exited = true;
      exitCode = code;
      exitSignal = signal;
    });
    emuProc.once("close", (code, signal) => {
      exited = true;
      if (exitCode === null) exitCode = code;
      if (exitSignal === null) exitSignal = signal;
    });

    const cleanupAttempt = async () => {
      if (stopped) return;
      if (activeStopPromise) return activeStopPromise;

      activeStopPromise = (async () => {
        const ownerPid = emuProc?.pid ?? null;
        const cleanupStartedAt = nowImpl();
        const effectiveCleanupTimeoutMs = sanitizePositiveTimeoutMs(cleanupTimeoutMs, 5000);
        const cleanupDeadline = cleanupStartedAt + effectiveCleanupTimeoutMs;
        const cleanupMeta = {
          ownerPid,
          dbPid: verifiedDbPid,
          dbPort,
          hubPort,
          tmpDir,
          cleanupTimeoutMs: effectiveCleanupTimeoutMs,
          cleanupStartedAt,
        };
        const publicCleanupMeta = {
          ownerPid,
          dbPid: verifiedDbPid,
          dbPort,
          hubPort,
          tmpDir,
          cleanupTimeoutMs: effectiveCleanupTimeoutMs,
        };

        const computeRemainingMs = () => cleanupDeadline - nowImpl();

        const buildTimeoutError = ({
          stage,
          targetRole,
          targetPid,
          remainingPids,
          queryFailure = null,
          extra = {},
        }) => {
          const elapsedMs = Math.max(0, nowImpl() - cleanupStartedAt);
          const remainingMs = Math.max(0, cleanupDeadline - nowImpl());
          const pidListText =
            Array.isArray(remainingPids) && remainingPids.length > 0
              ? remainingPids.join(", ")
              : String(targetPid ?? ownerPid ?? "unknown");
          return new ImportError(
            "HARNESS_CLEANUP_TIMEOUT_ERROR",
            `Cleanup timed out for ${targetRole} PID(s) [${pidListText}] on dbPort=${dbPort}/hubPort=${hubPort} at stage=${stage} (elapsed=${elapsedMs}ms, budget=${effectiveCleanupTimeoutMs}ms). Preserving tmpDir (${tmpDir}) for safe retry.`,
            {
              stage,
              targetRole,
              targetPid: targetPid ?? null,
              ...publicCleanupMeta,
              remainingPids: Array.isArray(remainingPids) ? [...remainingPids] : [],
              elapsedMs,
              remainingMs,
              ...(queryFailure ? { queryFailure: sanitizeQueryDiagnostic(queryFailure) } : {}),
              ...extra,
            }
          );
        };

        const isQueryTimeout = (checkOrQuery) => {
          const q = checkOrQuery?.query ?? checkOrQuery;
          return (
            q?.errorCode === "ETIMEDOUT" ||
            q?.reason === "query_timeout" ||
            checkOrQuery?.reason === "query_timeout"
          );
        };

        if (isDefaultAdapter) {
          let ownerConfirmedGone = Boolean(exited || ownerStartupExitedConfirmed || !ownerPid);
          let ownerKilledThisAttempt = false;
          const hasDistinctDbPid = Boolean(verifiedDbPid && verifiedDbPid !== ownerPid);
          let dbConfirmedGone = !hasDistinctDbPid;
          let dbKilledThisAttempt = false;

          const currentRemainingPids = () => {
            const list = [];
            if (!ownerConfirmedGone && ownerPid) list.push(ownerPid);
            if (!dbConfirmedGone && verifiedDbPid && !list.includes(verifiedDbPid)) {
              list.push(verifiedDbPid);
            }
            return list;
          };

          const requireStepBudgetMs = ({ stage, targetRole, targetPid }) => {
            const rem = computeRemainingMs();
            if (rem <= 0) {
              throw buildTimeoutError({
                stage,
                targetRole,
                targetPid,
                remainingPids: currentRemainingPids(),
              });
            }
            return Math.max(1, Math.floor(rem));
          };

          const assertWithinDeadline = ({
            stage,
            targetRole,
            targetPid,
            allowExactEnd = false,
            queryFailure = null,
          }) => {
            const now = nowImpl();
            const expired = allowExactEnd ? now > cleanupDeadline : now >= cleanupDeadline;
            if (expired) {
              throw buildTimeoutError({
                stage,
                targetRole,
                targetPid,
                remainingPids: currentRemainingPids(),
                queryFailure,
              });
            }
          };

          // 1. Pre-kill identity verification on root owner PID BEFORE every termination attempt
          //    (never rely solely on `exited`, numeric PID, process name, or port; never replace baseline identity).
          if (!ownerConfirmedGone) {
            if (!ownerIdentity) {
              throw new ImportError(
                "HARNESS_CLEANUP_ERROR",
                `Refusing to terminate Emulator owner PID ${ownerPid}: baseline process identity could not be verified at startup.`,
                {
                  stage: "harness_cleanup_precheck",
                  targetRole: "owner",
                  targetPid: ownerPid,
                  ...publicCleanupMeta,
                  queryFailure: sanitizeQueryDiagnostic(ownerStartupQueryFailure),
                }
              );
            }

            const ownerPreBudgetMs = requireStepBudgetMs({
              stage: "harness_cleanup_precheck",
              targetRole: "owner",
              targetPid: ownerPid,
            });
            const ownerPreCheck = verifyOwnedProcessState(ownerPid, ownerIdentity, {
              platform,
              queryProcessIdentityImpl,
              timeoutMs: ownerPreBudgetMs,
            });
            if (
              ownerPreCheck.status === "unknown" &&
              (isQueryTimeout(ownerPreCheck) || computeRemainingMs() <= 0)
            ) {
              throw buildTimeoutError({
                stage: "harness_cleanup_precheck",
                targetRole: "owner",
                targetPid: ownerPid,
                remainingPids: currentRemainingPids(),
                queryFailure: ownerPreCheck.query,
              });
            }
            if (ownerPreCheck.status === "alive_owned") {
              requireStepBudgetMs({
                stage: "harness_cleanup_kill",
                targetRole: "owner",
                targetPid: ownerPid,
              });
              await activeKillProcessTree(ownerPid, emuProc, {
                platform,
                childExited: exited,
                expectedIdentity: ownerIdentity,
                deadlineMs: cleanupDeadline,
                nowImpl,
                queryProcessIdentityImpl,
                ownerContext: {
                  ...cleanupMeta,
                  stage: "harness_cleanup_kill",
                  targetRole: "owner",
                  targetPid: ownerPid,
                },
              });
              ownerKilledThisAttempt = true;
              assertWithinDeadline({
                stage: "harness_cleanup_kill",
                targetRole: "owner",
                targetPid: ownerPid,
              });
            } else if (
              ownerPreCheck.status === "exited_confirmed" ||
              ownerPreCheck.status === "reused_foreign"
            ) {
              // Confirmed exited or PID reassigned to another process -> 0 kill calls to ownerPid.
              ownerConfirmedGone = true;
              assertWithinDeadline({
                stage: "harness_cleanup_precheck",
                targetRole: "owner",
                targetPid: ownerPid,
                allowExactEnd: dbConfirmedGone,
              });
            } else {
              throw new ImportError(
                "HARNESS_CLEANUP_ERROR",
                `Refusing to terminate Emulator owner PID ${ownerPid}: process identity pre-check failed (${ownerPreCheck.reason}). Preserving tmpDir (${tmpDir}) for safe retry.`,
                {
                  stage: "harness_cleanup_precheck",
                  targetRole: "owner",
                  targetPid: ownerPid,
                  ...publicCleanupMeta,
                  queryFailure: sanitizeQueryDiagnostic(ownerPreCheck.query),
                }
              );
            }
          }

          // 2. Independent pre-kill identity verification on DB child PID whenever it is distinct
          //    from ownerPid and was not already covered by a tree kill on ownerPid in this attempt.
          if (hasDistinctDbPid && !ownerKilledThisAttempt) {
            if (!verifiedDbIdentity) {
              throw new ImportError(
                "HARNESS_CLEANUP_ERROR",
                `Refusing to terminate Emulator DB PID ${verifiedDbPid}: baseline DB process identity was not recorded.`,
                {
                  stage: "harness_cleanup_precheck",
                  targetRole: "database",
                  targetPid: verifiedDbPid,
                  ...publicCleanupMeta,
                }
              );
            }

            const dbPreBudgetMs = requireStepBudgetMs({
              stage: "harness_cleanup_precheck",
              targetRole: "database",
              targetPid: verifiedDbPid,
            });
            const dbPreCheck = verifyOwnedProcessState(verifiedDbPid, verifiedDbIdentity, {
              platform,
              queryProcessIdentityImpl,
              timeoutMs: dbPreBudgetMs,
            });
            if (
              dbPreCheck.status === "unknown" &&
              (isQueryTimeout(dbPreCheck) || computeRemainingMs() <= 0)
            ) {
              throw buildTimeoutError({
                stage: "harness_cleanup_precheck",
                targetRole: "database",
                targetPid: verifiedDbPid,
                remainingPids: currentRemainingPids(),
                queryFailure: dbPreCheck.query,
              });
            }
            if (dbPreCheck.status === "alive_owned") {
              requireStepBudgetMs({
                stage: "harness_cleanup_kill",
                targetRole: "database",
                targetPid: verifiedDbPid,
              });
              await activeKillProcessTree(verifiedDbPid, emuProc, {
                platform,
                childExited: false,
                expectedIdentity: verifiedDbIdentity,
                deadlineMs: cleanupDeadline,
                nowImpl,
                queryProcessIdentityImpl,
                ownerContext: {
                  ...cleanupMeta,
                  stage: "harness_cleanup_kill",
                  targetRole: "database",
                  targetPid: verifiedDbPid,
                },
              });
              dbKilledThisAttempt = true;
              assertWithinDeadline({
                stage: "harness_cleanup_kill",
                targetRole: "database",
                targetPid: verifiedDbPid,
              });
            } else if (dbPreCheck.status === "exited_confirmed" || dbPreCheck.status === "reused_foreign") {
              dbConfirmedGone = true;
              assertWithinDeadline({
                stage: "harness_cleanup_precheck",
                targetRole: "database",
                targetPid: verifiedDbPid,
                allowExactEnd: ownerConfirmedGone,
              });
            } else {
              throw new ImportError(
                "HARNESS_CLEANUP_ERROR",
                `Refusing to terminate Emulator DB PID ${verifiedDbPid}: process identity pre-check failed (${dbPreCheck.reason}). Preserving tmpDir (${tmpDir}) for safe retry.`,
                {
                  stage: "harness_cleanup_precheck",
                  targetRole: "database",
                  targetPid: verifiedDbPid,
                  ...publicCleanupMeta,
                  queryFailure: sanitizeQueryDiagnostic(dbPreCheck.query),
                }
              );
            }
          }

          // 3. Post-kill verification within the SAME single cleanupDeadline started before step 1:
          //    distinguish confirmed exit / PID reuse from still-alive (timeout) and query errors.
          while (!ownerConfirmedGone || !dbConfirmedGone) {
            if (computeRemainingMs() <= 0) {
              break;
            }
            if (!ownerConfirmedGone) {
              if (exited) {
                ownerConfirmedGone = true;
              } else {
                const ownerPostBudgetMs = requireStepBudgetMs({
                  stage: "harness_cleanup_verify",
                  targetRole: "owner",
                  targetPid: ownerPid,
                });
                const ownerPost = verifyOwnedProcessState(ownerPid, ownerIdentity, {
                  platform,
                  queryProcessIdentityImpl,
                  timeoutMs: ownerPostBudgetMs,
                });
                if (ownerPost.status === "exited_confirmed" || ownerPost.status === "reused_foreign") {
                  ownerConfirmedGone = true;
                  assertWithinDeadline({
                    stage: "harness_cleanup_verify",
                    targetRole: "owner",
                    targetPid: ownerPid,
                    allowExactEnd: dbConfirmedGone,
                  });
                } else if (ownerPost.status === "unknown") {
                  if (isQueryTimeout(ownerPost) || computeRemainingMs() <= 0) {
                    throw buildTimeoutError({
                      stage: "harness_cleanup_verify",
                      targetRole: "owner",
                      targetPid: ownerPid,
                      remainingPids: currentRemainingPids(),
                      queryFailure: ownerPost.query,
                    });
                  }
                  if (exited) {
                    ownerConfirmedGone = true;
                  } else {
                    throw new ImportError(
                      "HARNESS_CLEANUP_ERROR",
                      `Cannot confirm Emulator owner PID ${ownerPid} exited after kill (${ownerPost.reason}). Preserving tmpDir (${tmpDir}) for retry.`,
                      {
                        stage: "harness_cleanup_verify",
                        targetRole: "owner",
                        targetPid: ownerPid,
                        ...publicCleanupMeta,
                        queryFailure: sanitizeQueryDiagnostic(ownerPost.query),
                      }
                    );
                  }
                }
              }
            }

            if (!dbConfirmedGone) {
              if (!verifiedDbIdentity) {
                throw new ImportError(
                  "HARNESS_CLEANUP_ERROR",
                  `Cannot verify Emulator DB PID ${verifiedDbPid} exit without baseline DB process identity.`,
                  {
                    stage: "harness_cleanup_verify",
                    targetRole: "database",
                    targetPid: verifiedDbPid,
                    ...publicCleanupMeta,
                  }
                );
              }
              const dbPostBudgetMs = requireStepBudgetMs({
                stage: "harness_cleanup_verify",
                targetRole: "database",
                targetPid: verifiedDbPid,
              });
              const dbPost = verifyOwnedProcessState(verifiedDbPid, verifiedDbIdentity, {
                platform,
                queryProcessIdentityImpl,
                timeoutMs: dbPostBudgetMs,
              });
              if (dbPost.status === "exited_confirmed" || dbPost.status === "reused_foreign") {
                dbConfirmedGone = true;
                assertWithinDeadline({
                  stage: "harness_cleanup_verify",
                  targetRole: "database",
                  targetPid: verifiedDbPid,
                  allowExactEnd: ownerConfirmedGone,
                });
              } else if (dbPost.status === "unknown") {
                if (isQueryTimeout(dbPost) || computeRemainingMs() <= 0) {
                  throw buildTimeoutError({
                    stage: "harness_cleanup_verify",
                    targetRole: "database",
                    targetPid: verifiedDbPid,
                    remainingPids: currentRemainingPids(),
                    queryFailure: dbPost.query,
                  });
                }
                throw new ImportError(
                  "HARNESS_CLEANUP_ERROR",
                  `Cannot confirm Emulator DB PID ${verifiedDbPid} exited (${dbPost.reason}). Preserving tmpDir (${tmpDir}) for retry.`,
                  {
                    stage: "harness_cleanup_verify",
                    targetRole: "database",
                    targetPid: verifiedDbPid,
                    ...publicCleanupMeta,
                    queryFailure: sanitizeQueryDiagnostic(dbPost.query),
                  }
                );
              } else if (dbPost.status === "alive_owned" && ownerConfirmedGone && !dbKilledThisAttempt) {
                // DB child survived root termination (e.g. reparented to ppid=1 on POSIX);
                // its stable identity was just verified immediately above -> stop DB now.
                requireStepBudgetMs({
                  stage: "harness_cleanup_kill",
                  targetRole: "database",
                  targetPid: verifiedDbPid,
                });
                await activeKillProcessTree(verifiedDbPid, emuProc, {
                  platform,
                  childExited: false,
                  expectedIdentity: verifiedDbIdentity,
                  deadlineMs: cleanupDeadline,
                  nowImpl,
                  queryProcessIdentityImpl,
                  ownerContext: {
                    ...cleanupMeta,
                    stage: "harness_cleanup_kill",
                    targetRole: "database",
                    targetPid: verifiedDbPid,
                  },
                });
                dbKilledThisAttempt = true;
                assertWithinDeadline({
                  stage: "harness_cleanup_kill",
                  targetRole: "database",
                  targetPid: verifiedDbPid,
                });
                continue;
              }
            }

            if (ownerConfirmedGone && dbConfirmedGone) {
              break;
            }
            const remBeforeSleep = computeRemainingMs();
            if (remBeforeSleep <= 0) {
              break;
            }
            await sleepImpl(Math.min(cleanupPollIntervalMs, remBeforeSleep));
          }

          if (!ownerConfirmedGone || !dbConfirmedGone) {
            const remainingPids = currentRemainingPids();
            const targetRole =
              !ownerConfirmedGone && !dbConfirmedGone
                ? "owner_and_database"
                : !ownerConfirmedGone
                  ? "owner"
                  : "database";
            const targetPid = !ownerConfirmedGone ? ownerPid : verifiedDbPid;
            throw buildTimeoutError({
              stage: "harness_cleanup_timeout",
              targetRole,
              targetPid,
              remainingPids,
            });
          }
          if (nowImpl() > cleanupDeadline) {
            throw buildTimeoutError({
              stage: "harness_cleanup_timeout",
              targetRole: hasDistinctDbPid ? "owner_and_database" : "owner",
              targetPid: ownerPid,
              remainingPids: [],
            });
          }
        } else {
          // Custom test processAdapter path — shares the SAME single deadline from before first step
          const checkCustomAlive = (targetPid) => {
            if (!targetPid) return false;
            if (targetPid === ownerPid && exited) return false;
            if (typeof activeIsProcessAlive === "function") {
              return Boolean(activeIsProcessAlive(targetPid, emuProc));
            }
            return false;
          };

          if (!exited && ownerPid) {
            if (computeRemainingMs() <= 0) {
              throw buildTimeoutError({
                stage: "harness_cleanup_kill",
                targetRole: "owner",
                targetPid: ownerPid,
                remainingPids: [ownerPid],
              });
            }
            await activeKillProcessTree(ownerPid, emuProc, {
              platform,
              childExited: exited,
              deadlineMs: cleanupDeadline,
              nowImpl,
              ownerContext: {
                ...cleanupMeta,
                stage: "harness_cleanup_kill",
                targetRole: "owner",
                targetPid: ownerPid,
              },
            });
            if (nowImpl() >= cleanupDeadline) {
              throw buildTimeoutError({
                stage: "harness_cleanup_kill",
                targetRole: "owner",
                targetPid: ownerPid,
                remainingPids: [ownerPid],
              });
            }
          }

          if (exited && verifiedDbPid && verifiedDbPid !== ownerPid && checkCustomAlive(verifiedDbPid)) {
            if (computeRemainingMs() <= 0) {
              throw buildTimeoutError({
                stage: "harness_cleanup_kill",
                targetRole: "database",
                targetPid: verifiedDbPid,
                remainingPids: [verifiedDbPid],
              });
            }
            await activeKillProcessTree(verifiedDbPid, emuProc, {
              platform,
              childExited: false,
              deadlineMs: cleanupDeadline,
              nowImpl,
              ownerContext: {
                ...cleanupMeta,
                stage: "harness_cleanup_kill",
                targetRole: "database",
                targetPid: verifiedDbPid,
              },
            });
            if (nowImpl() >= cleanupDeadline) {
              throw buildTimeoutError({
                stage: "harness_cleanup_kill",
                targetRole: "database",
                targetPid: verifiedDbPid,
                remainingPids: [verifiedDbPid],
              });
            }
          }

          if (typeof activeIsProcessAlive === "function") {
            let ownerStillAlive = checkCustomAlive(ownerPid);
            let dbStillAlive =
              verifiedDbPid && verifiedDbPid !== ownerPid ? checkCustomAlive(verifiedDbPid) : false;

            while ((ownerStillAlive || dbStillAlive) && computeRemainingMs() > 0) {
              const remBeforeSleep = computeRemainingMs();
              if (remBeforeSleep <= 0) break;
              await sleepImpl(Math.min(cleanupPollIntervalMs, remBeforeSleep));
              ownerStillAlive = checkCustomAlive(ownerPid);
              dbStillAlive =
                verifiedDbPid && verifiedDbPid !== ownerPid ? checkCustomAlive(verifiedDbPid) : false;
            }

            if (ownerStillAlive || dbStillAlive) {
              const remainingPids = [];
              if (ownerStillAlive && ownerPid) remainingPids.push(ownerPid);
              if (dbStillAlive && verifiedDbPid && !remainingPids.includes(verifiedDbPid)) {
                remainingPids.push(verifiedDbPid);
              }
              const targetRole =
                ownerStillAlive && dbStillAlive
                  ? "owner_and_database"
                  : ownerStillAlive
                    ? "owner"
                    : "database";
              throw buildTimeoutError({
                stage: "harness_cleanup_timeout",
                targetRole,
                targetPid: ownerStillAlive ? ownerPid : verifiedDbPid,
                remainingPids,
              });
            }
          }
        }

        // 4. Only remove tmpDir and mark stopped AFTER exit verification completes within deadline
        fs.rmSync(tmpDir, { recursive: true, force: true });
        stopped = true;
      })();

      try {
        await activeStopPromise;
      } finally {
        activeStopPromise = null;
      }
    };

    const deadline = nowImpl() + startupTimeoutMs;
    try {
      while (nowImpl() < deadline) {
        if (spawnError) {
          throw new ImportError(
            "HARNESS_STARTUP_ERROR",
            `Spawned Firebase Emulator emitted process error before ready: ${spawnError.message}`,
            { stage: "harness_startup", dbPort, hubPort }
          );
        }
        if (exited) {
          const isPortConflict = isPortBindFailureOutput(output);
          throw new ImportError(
            isPortConflict ? "HARNESS_PORT_CONFLICT_ERROR" : "HARNESS_STARTUP_ERROR",
            `Spawned Firebase Emulator exited early (code=${exitCode}, signal=${exitSignal}) before readiness on dbPort=${dbPort}, hubPort=${hubPort}. Refusing to attach to any pre-existing service.`,
            {
              stage: "harness_startup",
              dbPort,
              hubPort,
              exitCode,
              exitSignal,
              isPortConflict,
              outputTail: output.slice(-800),
            }
          );
        }

        if (processReadySignal) {
          const hubCheck = await queryHubOwnership(hubOrigin, dbPort, hubPort, emuProc.pid, {
            fetchImpl,
            checkPidDescendantImpl: activeCheckPidDescendant,
          });
          if (hubCheck.fatalOwnershipMismatch) {
            throw new ImportError(
              "HARNESS_OWNERSHIP_ERROR",
              `Ownership verification failed: ${hubCheck.reason}`,
              {
                stage: "harness_ownership",
                dbPort,
                hubPort,
              }
            );
          }
          if (hubCheck.ready) {
            // Confirm RTDB endpoint responds with genuine Firebase RTDB Emulator headers & schema
            await verifyFirebaseEmulator(dbOrigin, projectId, { fetchImpl, timeoutMs: 2500 });
            if (exited || spawnError) {
              throw new ImportError(
                "HARNESS_OWNERSHIP_ERROR",
                `Spawned Firebase Emulator exited during ownership verification (code=${exitCode}).`,
                { stage: "harness_ownership", dbPort, hubPort, exitCode }
              );
            }
            verifiedDbPid = hubCheck.dbPid;
            if (isDefaultAdapter) {
              if (!ownerIdentity && Number.isInteger(emuProc?.pid) && emuProc.pid > 0) {
                const retryOwnerQuery = queryProcessIdentityImpl(emuProc.pid, { platform });
                if (retryOwnerQuery?.state === "alive") {
                  ownerIdentity = Object.freeze({ ...retryOwnerQuery.identity });
                } else {
                  ownerStartupQueryFailure = retryOwnerQuery;
                }
              }
              if (!ownerIdentity) {
                throw new ImportError(
                  "HARNESS_OWNERSHIP_ERROR",
                  `Failed to capture baseline process identity for Emulator owner PID ${emuProc?.pid}.`,
                  {
                    stage: "harness_ownership",
                    ownerPid: emuProc?.pid ?? null,
                    dbPid: verifiedDbPid,
                    dbPort,
                    hubPort,
                    tmpDir,
                    queryFailure: sanitizeQueryDiagnostic(ownerStartupQueryFailure),
                  }
                );
              }
              if (verifiedDbPid === emuProc.pid) {
                verifiedDbIdentity = ownerIdentity;
              } else {
                const dbIdentityQuery = queryProcessIdentityImpl(verifiedDbPid, { platform });
                if (dbIdentityQuery?.state !== "alive") {
                  throw new ImportError(
                    "HARNESS_OWNERSHIP_ERROR",
                    `Failed to capture baseline process identity for Emulator DB PID ${verifiedDbPid} (${dbIdentityQuery?.reason || dbIdentityQuery?.state || "unknown"}).`,
                    {
                      stage: "harness_ownership",
                      ownerPid: emuProc.pid,
                      dbPid: verifiedDbPid,
                      dbPort,
                      hubPort,
                      tmpDir,
                      queryFailure: sanitizeQueryDiagnostic(dbIdentityQuery),
                    }
                  );
                }
                verifiedDbIdentity = Object.freeze({ ...dbIdentityQuery.identity });
              }
            }
            break;
          }
        }

        await sleepImpl(pollIntervalMs);
      }

      if (!verifiedDbPid) {
        throw new ImportError(
          "HARNESS_STARTUP_TIMEOUT_ERROR",
          `Timed out after ${startupTimeoutMs}ms waiting for owned Firebase Emulator readiness & PID ownership on dbPort=${dbPort}, hubPort=${hubPort} (processReadySignal=${processReadySignal}).`,
          { stage: "harness_startup", dbPort, hubPort, processReadySignal, outputTail: output.slice(-800) }
        );
      }

      const assertStillOwned = async () => {
        if (stopped || exited || spawnError) {
          throw new ImportError(
            "HARNESS_OWNERSHIP_ERROR",
            `Owned Firebase Emulator (pid=${emuProc.pid}, dbPid=${verifiedDbPid}, dbPort=${dbPort}) is no longer alive (stopped=${stopped}, exited=${exited}, exitCode=${exitCode}). Aborting dependent steps.`,
            {
              stage: "harness_ownership_recheck",
              dbPort,
              hubPort,
              expectedDbPid: verifiedDbPid,
              exitCode,
            }
          );
        }
        const hubCheck = await queryHubOwnership(hubOrigin, dbPort, hubPort, emuProc.pid, {
          expectedDbPid: verifiedDbPid,
          fetchImpl,
          checkPidDescendantImpl: activeCheckPidDescendant,
        });
        if (!hubCheck.ready || hubCheck.dbPid !== verifiedDbPid) {
          throw new ImportError(
            "HARNESS_OWNERSHIP_ERROR",
            `Owned Firebase Emulator lost Hub/PID ownership on port ${dbPort} (expected dbPid=${verifiedDbPid}, observed dbPid=${hubCheck.dbPid ?? "none"}, reason=${hubCheck.reason ?? "pid_changed"}).`,
            {
              stage: "harness_ownership_recheck",
              dbPort,
              hubPort,
              expectedDbPid: verifiedDbPid,
              observedDbPid: hubCheck.dbPid ?? null,
              reason: hubCheck.reason ?? "pid_changed",
            }
          );
        }
        if (stopped || exited || spawnError) {
          throw new ImportError(
            "HARNESS_OWNERSHIP_ERROR",
            `Owned Firebase Emulator exited during ownership re-check on port ${dbPort} (exitCode=${exitCode}).`,
            {
              stage: "harness_ownership_recheck",
              dbPort,
              hubPort,
              expectedDbPid: verifiedDbPid,
              exitCode,
            }
          );
        }
      };

      const getVerifiedWriteEndpoint = async () => {
        await assertStillOwned();
        return {
          dbOrigin,
          dbPort,
          hubPort,
          dbPid: verifiedDbPid,
          ownerPid: emuProc.pid,
        };
      };

      const guardedDbRequest = async (
        ns,
        nodePath,
        method = "GET",
        body = undefined,
        { auth = "owner", timeoutMs = 5000 } = {}
      ) => {
        const upperMethod = String(method).toUpperCase();
        if (WRITE_METHODS.has(upperMethod)) {
          await assertStillOwned();
        }
        const headers = {};
        if (auth === "owner") headers.Authorization = "Bearer owner";
        if (body !== undefined) headers["Content-Type"] = "application/json; charset=utf-8";
        const res = await safeEmulatorFetch(
          `${dbOrigin}${nodePath}.json?ns=${encodeURIComponent(ns)}`,
          {
            method: upperMethod,
            headers,
            body: body !== undefined ? JSON.stringify(body) : undefined,
          },
          {
            expectedOrigin: dbOrigin,
            fetchImpl,
            timeoutMs,
            stage: WRITE_METHODS.has(upperMethod) ? "harness_guarded_write" : "harness_guarded_read",
          }
        );
        const text = await res.text();
        let json = null;
        try {
          json = text ? JSON.parse(text) : null;
        } catch {
          json = text;
        }
        return { status: res.status, ok: res.ok, data: json, raw: text };
      };

      return {
        dbPort,
        hubPort,
        loggingPort,
        dbOrigin,
        hubOrigin,
        ownerPid: emuProc.pid,
        dbPid: verifiedDbPid,
        tmpDir,
        getOutput: () => output,
        isStopped: () => stopped,
        assertStillOwned,
        getVerifiedWriteEndpoint,
        guardedDbRequest,
        stop: cleanupAttempt,
      };
    } catch (err) {
      let cleanupErr = null;
      try {
        await cleanupAttempt();
      } catch (cErr) {
        cleanupErr = cErr;
      }
      if (cleanupErr) {
        err.cleanupError = cleanupErr;
        throw err;
      }
      lastError = err;
      const retryablePortRace =
        !ports &&
        attempt < maxPortRetries &&
        err instanceof ImportError &&
        (err.code === "HARNESS_PORT_CONFLICT_ERROR" || err.details?.isPortConflict);
      if (retryablePortRace) {
        continue;
      }
      throw err;
    }
  }

  throw lastError;
}

/**
 * Starts an owned isolated Emulator and guarantees cleanup via `try/finally` immediately after
 * handle creation. Preserves the original error if both the callback and cleanup throw, attaching
 * the cleanup failure on `originalError.cleanupError`.
 */
export async function withOwnedIsolatedEmulator(
  options,
  fn,
  { startEmulatorImpl = startOwnedIsolatedEmulator } = {}
) {
  const handle = await startEmulatorImpl(options);
  let primaryError = null;
  try {
    return await fn(handle);
  } catch (err) {
    primaryError = err;
    throw err;
  } finally {
    try {
      await handle.stop();
    } catch (cleanupErr) {
      if (primaryError) {
        primaryError.cleanupError = cleanupErr;
      } else {
        throw cleanupErr;
      }
    }
  }
}
