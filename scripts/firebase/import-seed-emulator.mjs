#!/usr/bin/env node
import path from "node:path";
import { fileURLToPath } from "node:url";
import { DEFAULT_SEED_PATH, normalizeSeedForRtdb, validateSeedFile } from "./validate-seed.mjs";
import {
  assertSafeEmulatorTarget,
  assertSafeTestEmulatorTarget,
  assertSafeTestNamespace,
  AUTHORIZED_ADMIN_WRITE_EXPRESSIONS,
  DEFAULT_EMULATOR_URL,
  DEFAULT_NAMESPACE,
  DEFAULT_PROJECT_ID,
  DEFAULT_REQUEST_TIMEOUT_MS,
  DEFAULT_RULES_PATH,
  DEFAULT_TEST_NAMESPACE,
  IMPORT_NODES,
  ImportError,
  loadAndValidateRulesFile,
  safeEmulatorFetch,
  TEST_NAMESPACE_PREFIX,
  validateRulesPolicy,
  verifyFirebaseEmulator,
} from "./emulator-safety.mjs";

const __filename = fileURLToPath(import.meta.url);
const UNCERTAIN_GATEWAY_STATUSES = new Set([502, 503, 504]);

export {
  assertSafeEmulatorTarget,
  assertSafeTestEmulatorTarget,
  assertSafeTestNamespace,
  AUTHORIZED_ADMIN_WRITE_EXPRESSIONS,
  DEFAULT_EMULATOR_URL,
  DEFAULT_NAMESPACE,
  DEFAULT_PROJECT_ID,
  DEFAULT_REQUEST_TIMEOUT_MS,
  DEFAULT_RULES_PATH,
  DEFAULT_TEST_NAMESPACE,
  IMPORT_NODES,
  ImportError,
  loadAndValidateRulesFile,
  safeEmulatorFetch,
  TEST_NAMESPACE_PREFIX,
  validateRulesPolicy,
  verifyFirebaseEmulator,
};

export async function checkEmulatorReachable(
  origin,
  projectId = DEFAULT_PROJECT_ID,
  fetchImpl = globalThis.fetch,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS
) {
  return verifyFirebaseEmulator(origin, projectId, { fetchImpl, timeoutMs });
}

export function deepEqualNormalized(a, b, currentPath = "$") {
  if (Object.is(a, b)) return { equal: true };
  if (typeof a !== typeof b || a === null || b === null) {
    return { equal: false, mismatchPath: currentPath, expected: a, actual: b };
  }
  if (Array.isArray(a) || Array.isArray(b)) {
    if (!Array.isArray(a) || !Array.isArray(b) || a.length !== b.length) {
      return { equal: false, mismatchPath: currentPath, expected: a, actual: b };
    }
    for (let i = 0; i < a.length; i++) {
      const sub = deepEqualNormalized(a[i], b[i], `${currentPath}[${i}]`);
      if (!sub.equal) return sub;
    }
    return { equal: true };
  }
  if (typeof a === "object") {
    const keysA = Object.keys(a).sort();
    const keysB = Object.keys(b).sort();
    if (keysA.length !== keysB.length || keysA.some((k, idx) => k !== keysB[idx])) {
      return {
        equal: false,
        mismatchPath: currentPath,
        expected: keysA,
        actual: keysB,
      };
    }
    for (const k of keysA) {
      const sub = deepEqualNormalized(a[k], b[k], `${currentPath}.${k}`);
      if (!sub.equal) return sub;
    }
    return { equal: true };
  }
  return { equal: false, mismatchPath: currentPath, expected: a, actual: b };
}

async function readThreeNodes(
  origin,
  namespace,
  fetchImpl,
  {
    authHeader = undefined,
    timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS,
    stage = "readback",
    seedWriteState = "committed_patch_succeeded",
    rulesState = "applied",
  } = {}
) {
  const headers = { Accept: "application/json" };
  if (authHeader) headers.Authorization = authHeader;
  const readBack = {};

  for (const nodeName of IMPORT_NODES) {
    const getUrl = `${origin}/${nodeName}.json?ns=${encodeURIComponent(namespace)}`;
    let getRes;
    try {
      getRes = await safeEmulatorFetch(
        getUrl,
        { method: "GET", headers },
        {
          expectedOrigin: origin,
          fetchImpl,
          timeoutMs,
          stage,
          seedWriteState,
          rulesState,
        }
      );
    } catch (err) {
      if (err instanceof ImportError) {
        if (err.details && !err.details.failedNode) {
          err.details.failedNode = nodeName;
        }
        throw err;
      }
      throw new ImportError(
        "READBACK_CONNECTION_ERROR",
        `Atomic PATCH succeeded, but read-back of "${nodeName}" failed due to connection/timeout error (${err.message}). Database data may already be updated — verify Emulator state before retrying.`,
        {
          stage,
          seedWriteState,
          rulesState,
          failedNode: nodeName,
        }
      );
    }

    if (!getRes.ok) {
      let errBody = "";
      try {
        errBody = await getRes.text();
      } catch {
        errBody = "(unreadable response body)";
      }
      throw new ImportError(
        "READBACK_CONNECTION_ERROR",
        `Atomic PATCH succeeded, but read-back of "${nodeName}" returned HTTP ${getRes.status} (${errBody}). Database data may already be updated — verify Emulator state.`,
        {
          stage,
          seedWriteState,
          rulesState,
          failedNode: nodeName,
          status: getRes.status,
        }
      );
    }

    let rawBody;
    try {
      rawBody = await getRes.text();
    } catch (err) {
      throw new ImportError(
        "READBACK_CONNECTION_ERROR",
        `Atomic PATCH succeeded, but connection dropped while reading response body for "${nodeName}" (${err.message}). Database data may already be updated — verify Emulator state.`,
        {
          stage,
          seedWriteState,
          rulesState,
          failedNode: nodeName,
        }
      );
    }

    try {
      readBack[nodeName] = JSON.parse(rawBody);
    } catch (err) {
      throw new ImportError(
        "READBACK_PARSE_ERROR",
        `Atomic PATCH succeeded, but read-back response for "${nodeName}" was not valid JSON (${err.message}). Database data may already be updated — verify Emulator state.`,
        {
          stage,
          seedWriteState,
          rulesState,
          failedNode: nodeName,
        }
      );
    }
  }
  return readBack;
}

/**
 * Atomic, policy-verified, non-destructive seed importer for Firebase RTDB Emulator.
 * Pipeline:
 *  1. Target safety guard (loopback HTTP + explicit port + demo-* namespace)
 *  2. Seed file existence & JSON parse
 *  3. Schema/asset validation -> obtain single immutable normalized snapshot
 *  4. Security Rules existence, JSON parse & strict default-deny policy audit (no eval)
 *  5. Firebase RTDB Emulator service verification (status 200, JSON Content-Type,
 *     Firebase Emulator headers, valid database array schema; zero writes on failure)
 *  6. Apply Security Rules to target namespace (must succeed before seed PATCH)
 *  7. Single atomic multi-location PATCH at root (`/.json`) updating ONLY Category, Foods, StoreSettings
 *     (never DELETEs root; 100% preserves sibling non-seed nodes)
 *  8. Public read-back & deep-equal verification against the exact normalized snapshot
 */
export async function importSeedToEmulator({
  emulatorUrl = DEFAULT_EMULATOR_URL,
  namespace = DEFAULT_NAMESPACE,
  seedPath = DEFAULT_SEED_PATH,
  rulesPath = DEFAULT_RULES_PATH,
  reset = false,
  fetchImpl = globalThis.fetch,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS,
} = {}) {
  // 1. Target safety guard BEFORE any filesystem or network I/O
  const target = assertSafeEmulatorTarget(emulatorUrl, namespace);

  // 2 & 3. Validate seed file and reuse the EXACT validated & normalized snapshot (no second file read)
  const validation = validateSeedFile(seedPath);
  if (!validation.valid || !validation.normalizedData) {
    throw new ImportError(
      "VALIDATION_ERROR",
      `Seed validation failed with ${validation.errors.length} error(s):\n  - ${validation.errors.join("\n  - ")}`,
      {
        stage: "validation",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
        errors: validation.errors,
      }
    );
  }
  const normalizedPayload = {
    Category: validation.normalizedData.Category,
    Foods: validation.normalizedData.Foods,
    StoreSettings: validation.normalizedData.StoreSettings,
  };

  // 4. Mandatory Security Rules file & strict policy verification BEFORE touching Emulator
  const rulesArtifact = loadAndValidateRulesFile(rulesPath);

  // 5. Verify target is genuinely a Firebase RTDB Emulator (zero write requests if verification fails)
  const emulatorInfo = await verifyFirebaseEmulator(target.origin, DEFAULT_PROJECT_ID, {
    fetchImpl,
    timeoutMs,
  });

  const adminHeaders = {
    "Content-Type": "application/json; charset=utf-8",
    // "owner" is the official local-Emulator-only admin bypass token; never valid on production Firebase
    Authorization: "Bearer owner",
  };

  // 6. Apply Security Rules to target namespace (must succeed before any seed write)
  let rulesRes;
  try {
    rulesRes = await safeEmulatorFetch(
      `${target.origin}/.settings/rules.json?ns=${encodeURIComponent(target.namespace)}`,
      {
        method: "PUT",
        headers: adminHeaders,
        body: rulesArtifact.rawText,
      },
      {
        expectedOrigin: target.origin,
        fetchImpl,
        timeoutMs,
        stage: "rules_apply",
        seedWriteState: "not_attempted",
        rulesState: "uncertain",
      }
    );
  } catch (err) {
    if (err instanceof ImportError) throw err;
    throw new ImportError(
      "RULES_CONNECTION_ERROR",
      `Connection/timeout error while applying Security Rules to namespace "${target.namespace}" (${err.message}). Seed PATCH was NOT sent; Rules state on Emulator is uncertain.`,
      {
        stage: "rules_apply",
        seedWriteState: "not_attempted",
        rulesState: "uncertain",
      }
    );
  }
  if (!rulesRes.ok) {
    let errBody = "";
    try {
      errBody = await rulesRes.text();
    } catch {
      errBody = "(unreadable response body)";
    }
    if (UNCERTAIN_GATEWAY_STATUSES.has(rulesRes.status)) {
      let observedRulesState = "unreachable_after_failure";
      try {
        const probeRulesRes = await safeEmulatorFetch(
          `${target.origin}/.settings/rules.json?ns=${encodeURIComponent(target.namespace)}`,
          { method: "GET", headers: { Authorization: "Bearer owner", Accept: "application/json" } },
          {
            expectedOrigin: target.origin,
            fetchImpl,
            timeoutMs,
            stage: "post_rules_failure_probe",
            seedWriteState: "not_attempted",
            rulesState: "uncertain",
          }
        );
        if (probeRulesRes.ok) {
          const currentRulesJson = JSON.parse(await probeRulesRes.text());
          const cmpRules = deepEqualNormalized(rulesArtifact.parsed, currentRulesJson);
          observedRulesState = cmpRules.equal
            ? "current_matches_input_rules"
            : "current_differs_from_input_rules";
        }
      } catch {
        observedRulesState = "unreachable_after_failure";
      }
      throw new ImportError(
        "RULES_UNCERTAIN_ERROR",
        `Ambiguous gateway HTTP ${rulesRes.status} while applying Security Rules to namespace "${target.namespace}": ${errBody}. Rules commit status is uncertain (observedRulesState=${observedRulesState}; matching rules reflects current state only, not that this PUT committed). Seed PATCH was NOT sent.`,
        {
          stage: "rules_apply",
          seedWriteState: "not_attempted",
          rulesState: "uncertain",
          status: rulesRes.status,
          observedRulesState,
        }
      );
    }
    throw new ImportError(
      "RULES_ERROR",
      `Emulator rejected Security Rules for namespace "${target.namespace}" (HTTP ${rulesRes.status}): ${errBody}. Seed PATCH was NOT sent.`,
      {
        stage: "rules_apply",
        seedWriteState: "not_attempted",
        rulesState: "rejected",
        status: rulesRes.status,
      }
    );
  }

  // 7. Single atomic multi-location PATCH at root (`/.json`) replacing strictly the 3 seed nodes.
  //    Never calls DELETE at root so sibling non-seed nodes are always preserved (even with --reset).
  const probeObservedSeedState = async () => {
    try {
      const current = await readThreeNodes(target.origin, target.namespace, fetchImpl, {
        authHeader: "Bearer owner",
        timeoutMs,
        stage: "post_failure_probe",
        seedWriteState: "uncertain",
        rulesState: "applied",
      });
      const cmp = deepEqualNormalized(normalizedPayload, normalizeSeedForRtdb(current));
      return cmp.equal ? "current_matches_seed" : "not_matching_seed";
    } catch {
      return "unreachable_after_failure";
    }
  };

  const patchUrl = `${target.origin}/.json?ns=${encodeURIComponent(target.namespace)}`;
  let patchRes;
  try {
    patchRes = await safeEmulatorFetch(
      patchUrl,
      {
        method: "PATCH",
        headers: adminHeaders,
        body: JSON.stringify(normalizedPayload),
      },
      {
        expectedOrigin: target.origin,
        fetchImpl,
        timeoutMs,
        stage: "seed_patch",
        seedWriteState: "not_committed",
        rulesState: "applied",
      }
    );
  } catch (err) {
    if (err instanceof ImportError) throw err;
    const observedState = await probeObservedSeedState();
    throw new ImportError(
      "UNCERTAIN_WRITE_ERROR",
      `Connection/timeout error during atomic PATCH (${err.message}); commit status is uncertain (observedState=${observedState}; matching seed reflects current DB state only, not proof that this request committed). Rules were applied; verify DB state before retrying.`,
      {
        stage: "seed_patch",
        seedWriteState: "uncertain",
        rulesState: "applied",
        observedState,
      }
    );
  }

  if (!patchRes.ok) {
    let errBody = "";
    try {
      errBody = await patchRes.text();
    } catch {
      errBody = "(unreadable response body)";
    }
    if (UNCERTAIN_GATEWAY_STATUSES.has(patchRes.status)) {
      const observedState = await probeObservedSeedState();
      throw new ImportError(
        "UNCERTAIN_WRITE_ERROR",
        `Ambiguous gateway HTTP ${patchRes.status} during atomic PATCH for namespace "${target.namespace}": ${errBody}. Commit status is uncertain (observedState=${observedState}; matching seed reflects current DB state only, not proof that this request committed). Do not assume data is unchanged — verify Emulator state before retrying.`,
        {
          stage: "seed_patch",
          seedWriteState: "uncertain",
          rulesState: "applied",
          status: patchRes.status,
          observedState,
        }
      );
    }
    throw new ImportError(
      "WRITE_ERROR",
      `Atomic PATCH rejected by Emulator for namespace "${target.namespace}" (HTTP ${patchRes.status}): ${errBody}. Seed data was NOT partially updated.`,
      {
        stage: "seed_patch",
        seedWriteState: "rejected_not_committed",
        rulesState: "applied",
        status: patchRes.status,
      }
    );
  }

  // 8. Read back the 3 nodes via unauthenticated public GET and verify 100% deep equality
  const readBack = await readThreeNodes(target.origin, target.namespace, fetchImpl, {
    timeoutMs,
    stage: "readback",
    seedWriteState: "committed_patch_succeeded",
    rulesState: "applied",
  });
  const normalizedReadBack = normalizeSeedForRtdb(readBack);
  const cmp = deepEqualNormalized(normalizedPayload, normalizedReadBack);
  if (!cmp.equal) {
    throw new ImportError(
      "READBACK_MISMATCH_ERROR",
      `Atomic PATCH succeeded, but read-back differed from normalized seed at ${cmp.mismatchPath}: expected=${JSON.stringify(cmp.expected)} actual=${JSON.stringify(cmp.actual)}. Verify concurrent writers or re-run import.`,
      {
        stage: "readback",
        seedWriteState: "committed_mismatch",
        rulesState: "applied",
        mismatchPath: cmp.mismatchPath,
      }
    );
  }

  return {
    origin: target.origin,
    namespace: target.namespace,
    scopedResetRequested: Boolean(reset),
    writeRequestCount: 1,
    emulatorVerified: emulatorInfo.verified,
    summary: validation.summary,
    readBackCounts: {
      categories: Object.keys(readBack.Category).length,
      foods: Object.keys(readBack.Foods).length,
      storeSettingsKeys: Object.keys(readBack.StoreSettings).length,
    },
  };
}

export function parseCliArgs(argv) {
  const opts = {
    emulatorUrl: DEFAULT_EMULATOR_URL,
    namespace: DEFAULT_NAMESPACE,
    seedPath: DEFAULT_SEED_PATH,
    rulesPath: DEFAULT_RULES_PATH,
    reset: false,
    help: false,
  };

  const requireValue = (flag, idx) => {
    const val = argv[idx + 1];
    if (!val || val.startsWith("-")) {
      throw new ImportError("CLI_ARGUMENT_ERROR", `Option "${flag}" requires a value.`, {
        stage: "cli_parse",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      });
    }
    return val;
  };

  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--emulator-url") {
      opts.emulatorUrl = requireValue(arg, i);
      i++;
    } else if (arg.startsWith("--emulator-url=")) {
      const val = arg.slice("--emulator-url=".length);
      if (!val) {
        throw new ImportError("CLI_ARGUMENT_ERROR", 'Option "--emulator-url=" requires a non-empty value.', {
          stage: "cli_parse",
          seedWriteState: "not_attempted",
          rulesState: "not_attempted",
        });
      }
      opts.emulatorUrl = val;
    } else if (arg === "--namespace") {
      opts.namespace = requireValue(arg, i);
      i++;
    } else if (arg.startsWith("--namespace=")) {
      const val = arg.slice("--namespace=".length);
      if (!val) {
        throw new ImportError("CLI_ARGUMENT_ERROR", 'Option "--namespace=" requires a non-empty value.', {
          stage: "cli_parse",
          seedWriteState: "not_attempted",
          rulesState: "not_attempted",
        });
      }
      opts.namespace = val;
    } else if (arg === "--seed") {
      opts.seedPath = path.resolve(requireValue(arg, i));
      i++;
    } else if (arg.startsWith("--seed=")) {
      const val = arg.slice("--seed=".length);
      if (!val) {
        throw new ImportError("CLI_ARGUMENT_ERROR", 'Option "--seed=" requires a non-empty value.', {
          stage: "cli_parse",
          seedWriteState: "not_attempted",
          rulesState: "not_attempted",
        });
      }
      opts.seedPath = path.resolve(val);
    } else if (arg === "--rules") {
      opts.rulesPath = path.resolve(requireValue(arg, i));
      i++;
    } else if (arg.startsWith("--rules=")) {
      const val = arg.slice("--rules=".length);
      if (!val) {
        throw new ImportError("CLI_ARGUMENT_ERROR", 'Option "--rules=" requires a non-empty value.', {
          stage: "cli_parse",
          seedWriteState: "not_attempted",
          rulesState: "not_attempted",
        });
      }
      opts.rulesPath = path.resolve(val);
    } else if (arg === "--reset") {
      opts.reset = true;
    } else if (arg === "--help" || arg === "-h") {
      opts.help = true;
    } else {
      throw new ImportError("CLI_ARGUMENT_ERROR", `Unknown or unsupported CLI argument: "${arg}".`, {
        stage: "cli_parse",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      });
    }
  }
  return opts;
}

async function main() {
  let opts;
  try {
    opts = parseCliArgs(process.argv.slice(2));
  } catch (err) {
    console.error(`[${err.code ?? "CLI_ARGUMENT_ERROR"}] ${err.message}`);
    process.exit(2);
  }
  if (opts.help) {
    console.log(
      "Usage: node scripts/firebase/import-seed-emulator.mjs [--emulator-url http://127.0.0.1:9000] [--namespace demo-uilovefoodapp-default-rtdb] [--seed docs/seed/firebase-seed.json] [--rules database.rules.json] [--reset]"
    );
    console.log(
      "Note: Verifies Firebase RTDB Emulator, audits & applies Security Rules, and atomically PATCHes Category, Foods, and StoreSettings only (sibling non-seed nodes are always preserved)."
    );
    process.exit(0);
  }
  try {
    const res = await importSeedToEmulator(opts);
    console.log("=== FIREBASE EMULATOR ATOMIC SEED IMPORT SUCCESS ===");
    console.log(`Target Emulator : ${res.origin}`);
    console.log(`Namespace       : ${res.namespace}`);
    console.log(
      `Write Mode      : Single atomic root PATCH (${res.writeRequestCount} request, 3 seed nodes only)`
    );
    console.log(`Categories      : ${res.readBackCounts.categories}`);
    console.log(`Foods           : ${res.readBackCounts.foods}`);
    console.log(`StoreSettings   : ${res.readBackCounts.storeSettingsKeys} fields`);
    if (res.scopedResetRequested) {
      console.log("Reset Scope     : Scoped to Category, Foods, StoreSettings (non-seed nodes preserved)");
    }
    console.log(
      "[PASS] Verified Emulator, applied Security Rules, atomically updated 3 seed nodes, and verified 100% deep-equal read-back."
    );
  } catch (err) {
    const code = err instanceof ImportError ? err.code : "UNEXPECTED_ERROR";
    const stage = err?.details?.stage ?? "unknown";
    const seedState = err?.details?.seedWriteState ?? "unknown";
    const rulesState = err?.details?.rulesState ?? "unknown";
    console.error(
      `[IMPORT FAILED:${code}] (stage=${stage}, seedWriteState=${seedState}, rulesState=${rulesState}) ${err.message}`
    );
    process.exit(1);
  }
}

if (path.resolve(process.argv[1] ?? "") === __filename) {
  main();
}
