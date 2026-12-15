import crypto from "node:crypto";
import fs from "node:fs";
import http from "node:http";
import os from "node:os";
import path from "node:path";
import {
  assertSafeEmulatorTarget,
  assertSafeTestEmulatorTarget,
  assertSafeTestNamespace,
  DEFAULT_EMULATOR_URL,
  DEFAULT_NAMESPACE,
  DEFAULT_PROJECT_ID,
  DEFAULT_TEST_NAMESPACE,
  ImportError,
  safeEmulatorFetch,
  verifyFirebaseEmulator,
} from "../import-seed-emulator.mjs";

export const TEST_EMULATOR_URL = process.env.FOODAPP_TEST_EMULATOR_URL || DEFAULT_EMULATOR_URL;
export const TEST_NAMESPACE = DEFAULT_TEST_NAMESPACE;

export const NON_SEED_FIXTURE = Object.freeze({
  Users: {
    review_user: { name: "Review User" },
  },
  Roles: {
    review_user: "CUSTOMER",
    admin_test_01: "ADMIN",
  },
  Orders: {
    review_order: { status: "PENDING" },
  },
  Addresses: {
    review_user: {
      addr_01: { label: "Nhà riêng", line1: "123 Lê Lợi, Q.1" },
    },
  },
  Favorites: {
    review_user: {
      food_001: true,
    },
  },
  NotificationReads: {
    review_user: {
      notif_01: 1797159600000,
    },
  },
  PublicStats: {
    BestSelling: {
      food_001: { orderCount: 12 },
    },
  },
  ReviewProbe: {
    preserved: true,
  },
});

export function makeEmulatorJwt(uid) {
  const header = Buffer.from(JSON.stringify({ alg: "none", typ: "JWT" })).toString("base64url");
  const payload = Buffer.from(
    JSON.stringify({
      iss: `https://securetoken.google.com/${DEFAULT_PROJECT_ID}`,
      aud: DEFAULT_PROJECT_ID,
      user_id: uid,
      sub: uid,
      iat: Math.floor(Date.now() / 1000) - 60,
      exp: Math.floor(Date.now() / 1000) + 3600,
    })
  ).toString("base64url");
  return `${header}.${payload}.`;
}

export async function ensureEmulatorAvailable(emulatorUrl = TEST_EMULATOR_URL) {
  const target = assertSafeTestEmulatorTarget(emulatorUrl, TEST_NAMESPACE);
  await verifyFirebaseEmulator(target.origin, DEFAULT_PROJECT_ID);
  return target;
}

/**
 * Centralized test admin helper.
 * STRICT GUARD (P2-01 & P2-02):
 *  - Any write operation (PUT, PATCH, POST, DELETE) MUST target an isolated `demo-uilovefoodapp-test-*`
 *    namespace via `assertSafeTestEmulatorTarget`. Writing to `DEFAULT_NAMESPACE` is strictly forbidden.
 *  - Only read-only `GET` is allowed via `readNamespaceSnapshotReadOnly` when inspecting dev namespace isolation.
 */
export async function adminRequest(
  namespace,
  nodePath,
  method,
  body = undefined,
  { emulatorUrl = TEST_EMULATOR_URL, fetchImpl = globalThis.fetch } = {}
) {
  const normalizedMethod = String(method || "GET").toUpperCase();
  if (normalizedMethod !== "GET") {
    assertSafeTestNamespace(namespace);
  }
  const target = assertSafeEmulatorTarget(emulatorUrl, namespace);
  const cleanPath = nodePath.startsWith("/") ? nodePath : `/${nodePath}`;
  const url = `${target.origin}${cleanPath}.json?ns=${encodeURIComponent(target.namespace)}`;
  const options = {
    method: normalizedMethod,
    headers: {
      Authorization: "Bearer owner",
      "Content-Type": "application/json; charset=utf-8",
    },
  };
  if (body !== undefined) {
    options.body = JSON.stringify(body);
  }
  const res = await safeEmulatorFetch(url, options, {
    expectedOrigin: target.origin,
    fetchImpl,
    stage: "test_admin_request",
  });
  const text = await res.text();
  let json = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    json = text;
  }
  return { status: res.status, ok: res.ok, data: json, raw: text };
}

/**
 * Read-only snapshot helper for verifying development namespace preservation (P2-01).
 * Performs strictly HTTP GET only; never writes data or modifies Rules.
 * Returns raw data (for in-memory deep equality) plus an opaque SHA-256 digest safe for logging.
 */
export async function readDevelopmentNamespaceSnapshotReadOnly({
  emulatorUrl = TEST_EMULATOR_URL,
  fetchImpl = globalThis.fetch,
} = {}) {
  const target = assertSafeEmulatorTarget(emulatorUrl, DEFAULT_NAMESPACE);
  const dataRes = await safeEmulatorFetch(
    `${target.origin}/.json?ns=${encodeURIComponent(DEFAULT_NAMESPACE)}`,
    {
      method: "GET",
      headers: { Authorization: "Bearer owner", Accept: "application/json" },
    },
    { expectedOrigin: target.origin, fetchImpl, stage: "dev_readonly_snapshot" }
  );
  if (!dataRes.ok) {
    throw new ImportError(
      "CONNECTION_ERROR",
      `Read-only snapshot of development namespace failed (HTTP ${dataRes.status}).`
    );
  }
  const rawDataText = await dataRes.text();
  const data = JSON.parse(rawDataText);
  const sha256 = crypto.createHash("sha256").update(rawDataText, "utf8").digest("hex");
  return { data, sha256, isEmpty: data === null };
}

/**
 * Reads current Security Rules for a namespace via read-only GET.
 */
export async function readNamespaceRulesReadOnly(
  namespace,
  { emulatorUrl = TEST_EMULATOR_URL, fetchImpl = globalThis.fetch } = {}
) {
  const target = assertSafeEmulatorTarget(emulatorUrl, namespace);
  const res = await safeEmulatorFetch(
    `${target.origin}/.settings/rules.json?ns=${encodeURIComponent(namespace)}`,
    {
      method: "GET",
      headers: { Authorization: "Bearer owner", Accept: "application/json" },
    },
    { expectedOrigin: target.origin, fetchImpl, stage: "rules_readonly_snapshot" }
  );
  const raw = await res.text();
  return { status: res.status, ok: res.ok, raw, parsed: res.ok ? JSON.parse(raw) : null };
}

export async function readNonSeedSnapshot(
  namespace,
  keys = Object.keys(NON_SEED_FIXTURE),
  { emulatorUrl = TEST_EMULATOR_URL } = {}
) {
  assertSafeTestNamespace(namespace);
  const snapshot = {};
  for (const key of keys) {
    const res = await adminRequest(namespace, `/${key}`, "GET", undefined, { emulatorUrl });
    if (!res.ok) {
      throw new Error(`Failed to read snapshot node "${key}": HTTP ${res.status}`);
    }
    snapshot[key] = res.data;
  }
  return snapshot;
}

export function withTempDir(prefix, fn) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), prefix));
  try {
    return fn(dir);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
}

export async function withTempDirAsync(prefix, fn) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), prefix));
  try {
    return await fn(dir);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
}

/**
 * Starts a real ephemeral localhost HTTP server on an OS-assigned free port (`127.0.0.1:0`)
 * and records every incoming request (method, url) for independent zero-write verification.
 */
export async function withLocalHttpServer(handler, fn) {
  const requests = [];
  const server = http.createServer((req, res) => {
    requests.push({ method: req.method, url: req.url, headers: { ...req.headers } });
    handler(req, res);
  });

  await new Promise((resolve, reject) => {
    server.once("error", reject);
    server.listen(0, "127.0.0.1", resolve);
  });

  const { port } = server.address();
  const origin = `http://127.0.0.1:${port}`;
  try {
    return await fn({ origin, port, requests });
  } finally {
    await new Promise((resolve) => server.close(() => resolve()));
  }
}
